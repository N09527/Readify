import XCTest
@testable import Readify

/// Covers item 8 (no full re-upload when listing fails, bounded retry, no re-download of local books)
/// and the shared iron-rule scenarios across read failure, parse failure, app termination, and truly empty lists.
@MainActor
final class SyncListRetryAndEfficiencyTests: XCTestCase {
    private let repo = AppRepository.shared
    private var cloud = TrackingCloud(providerType: .WEBDAV)

    override func setUp() async throws {
        try await tearDown()
        let localURL = repo.booksDir.appendingPathComponent("local.txt")
        try Data(String(repeating: "第一章 本機\n內文\n", count: 40).utf8).write(to: localURL)
        var local = BookItem(id: "local", title: "本機", format: .TXT, localPath: "Books/local.txt")
        local.contentHash = repo.computeFastFingerprint(fileURL: localURL)
        repo.saveBooks([local])
        repo.saveCloudSyncConfig(config())

        cloud = makeSeededCloud(providerType: .WEBDAV)
    }

    override func tearDown() async throws {
        repo.saveBooks([])
        repo.saveAllBookmarks([])
        repo.saveDeletedBookmarkIds([])
        repo.saveDeletedBookTombstones([])
        repo.saveSavedFolderTimestamps([:])
        repo.saveDeletedFolderTimestamps([:])
        OnlineLibraryStore.shared.replaceSyncedState(mergedWorks: [], mergedDeletedSyncKeys: [], repository: repo)
        repo.saveCloudSyncConfig(CloudSyncConfig())
        for id in ["A", "C", "local"] {
            try? FileManager.default.removeItem(at: repo.booksDir.appendingPathComponent("\(id).txt"))
        }
    }

    private func config(provider: CloudProviderType = .WEBDAV) -> CloudSyncConfig {
        var cfg = CloudSyncConfig()
        cfg.activeProvider = provider
        cfg.autoSyncOnBookOpenClose = false
        cfg.syncReaderSettings = false
        cfg.syncExtensions = false
        cfg.webDav.serverUrl = "https://dav.example.com"
        cfg.googleDrive.accessToken = "token"
        return cfg
    }

    private func makeSeededCloud(providerType: CloudProviderType) -> TrackingCloud {
        let c = TrackingCloud(providerType: providerType)
        for id in ["A", "C"] {
            c.files["books/\(id).txt"] = Data(String(repeating: "第一章 \(id)\n內文\n", count: 40).utf8)
        }
        c.files["sync_state.json"] = try! JSONSerialization.data(withJSONObject: [
            "schemaVersion": 2, "deletedBooks": [Any](), "bookmarks": [Any](),
            "books": [[
                "id": "A", "title": "書 A", "author": "x", "format": "TXT", "contentType": "TEXT", "ext": "txt",
                "remoteFileName": "A.txt", "addedTime": 1000, "lastReadTime": 1000, "contentHash": repo.fingerprint(of: c.files["books/A.txt"]!)
            ] as [String: Any]]
        ] as [String: Any])
        return c
    }

    private func sync(_ target: TrackingCloud, provider: CloudProviderType = .WEBDAV) async throws -> SyncReport {
        let manager = CloudSyncManager(repository: repo, clientFactory: { _ in target })
        return try await manager.syncNow(
            config: config(provider: provider), onConfigUpdated: { _ in }, onProgress: { _ in }
        )
    }

    func testListReadFailureRetriesUpToCapAndDoesNotReuploadAllBooks() async throws {
        let originalCloud = cloud.files.filter { $0.key.hasPrefix("books/") }
        let localData = try Data(contentsOf: repo.booksDir.appendingPathComponent("local.txt"))
        cloud.listErrors = [
            CloudSyncError("HTTP 500"),
            CloudSyncError("HTTP 500"),
            CloudSyncError("HTTP 500"),
            CloudSyncError("HTTP 500")
        ]

        let report = try await sync(cloud)

        XCTAssertEqual(cloud.listCalls, 3, "list retries must be capped at 3 attempts")
        XCTAssertEqual(cloud.bookUploads, [], "must not re-upload all local books when listing fails")
        XCTAssertEqual(cloud.downloads.filter { $0.contains("local") }, [], "must not re-download existing local book")
        XCTAssertEqual(cloud.deletions, [])
        XCTAssertEqual(report.deletedBooks, 0)
        XCTAssertEqual(report.errors.count, 1)
        XCTAssertTrue(report.errors.first?.contains("清單") ?? false)
        XCTAssertTrue(report.errors.first?.contains("HTTP 500") ?? false)
        XCTAssertEqual(try Data(contentsOf: repo.booksDir.appendingPathComponent("local.txt")), localData)
        XCTAssertTrue(repo.loadBooks().contains { $0.id == "local" })
        for (path, data) in originalCloud { XCTAssertEqual(cloud.files[path], data, path) }
    }

    func testParseFailureAndNetworkInterruptionStopWithoutReuploadOrDeletion() async throws {
        let originalCloud = cloud.files.filter { $0.key.hasPrefix("books/") }
        let localData = try Data(contentsOf: repo.booksDir.appendingPathComponent("local.txt"))
        // Matches PR #55 (claude-29 item 7) error contract for unparseable listings.
        cloud.listErrors = [
            CloudSyncError("Google Drive 回傳的檔案清單無法解析"),
            URLError(.notConnectedToInternet)
        ]

        let report = try await sync(cloud, provider: .GOOGLE_DRIVE)

        XCTAssertEqual(cloud.listCalls, 1, "parse failure should not trigger blind retries")
        XCTAssertEqual(cloud.bookUploads, [])
        XCTAssertEqual(cloud.deletions, [])
        XCTAssertEqual(report.deletedBooks, 0)
        XCTAssertEqual(report.errors.count, 1)
        XCTAssertTrue(report.errors.first?.contains("解析") ?? false)
        XCTAssertTrue(report.errors.first?.contains("清單") ?? false)
        XCTAssertEqual(try Data(contentsOf: repo.booksDir.appendingPathComponent("local.txt")), localData)
        for (path, data) in originalCloud { XCTAssertEqual(cloud.files[path], data, path) }

        // Parse failure followed by network loss while uploading sync_state.json
        cloud.writes.removeAll()
        cloud.listCalls = 0
        cloud.listErrors = [CloudSyncError("WebDAV 伺服器回傳的檔案清單無法解析")]
        cloud.uploadBytesError = URLError(.notConnectedToInternet)
        do {
            _ = try await sync(cloud, provider: .WEBDAV)
            XCTFail("expected network interruption error")
        } catch {}
        XCTAssertEqual(cloud.bookUploads, [])
        XCTAssertEqual(cloud.deletions, [])
        XCTAssertEqual(try Data(contentsOf: repo.booksDir.appendingPathComponent("local.txt")), localData)
        for (path, data) in originalCloud { XCTAssertEqual(cloud.files[path], data, path) }
    }

    func testReadFailureWithSimulatedAppKillAndRecoveryDeletesNothing() async throws {
        let originalCloud = cloud.files.filter { $0.key.hasPrefix("books/") }
        let localData = try Data(contentsOf: repo.booksDir.appendingPathComponent("local.txt"))
        cloud.listErrors = [
            CloudSyncError("read timeout"),
            CloudSyncError("read timeout"),
            CloudSyncError("read timeout")
        ]
        cloud.uploadBytesError = CancellationError()

        do {
            _ = try await sync(cloud)
            XCTFail("expected cancellation simulating app kill")
        } catch is CancellationError {}

        XCTAssertEqual(cloud.bookUploads, [])
        XCTAssertEqual(cloud.deletions, [])
        XCTAssertEqual(try Data(contentsOf: repo.booksDir.appendingPathComponent("local.txt")), localData)
        for (path, data) in originalCloud { XCTAssertEqual(cloud.files[path], data, path) }

        // Recovery run succeeds with no deletions and no redundant re-download of local book.
        cloud.listErrors = []
        cloud.uploadBytesError = nil
        let recovered = try await sync(cloud)
        XCTAssertEqual(recovered.errors, [])
        XCTAssertEqual(recovered.deletedBooks, 0)
        XCTAssertEqual(cloud.deletions, [])
        XCTAssertEqual(cloud.downloads.filter { $0.contains("local") }, [])
        for (path, data) in originalCloud { XCTAssertEqual(cloud.files[path], data, path) }
    }

    func testDrive500AndWebDav401SimultaneouslyDeleteNothingAndKeepLocalFiles() async throws {
        let localData = try Data(contentsOf: repo.booksDir.appendingPathComponent("local.txt"))
        let driveCloud = makeSeededCloud(providerType: .GOOGLE_DRIVE)
        let webDavCloud = makeSeededCloud(providerType: .WEBDAV)
        driveCloud.listErrors = Array(repeating: CloudSyncError("HTTP 500"), count: 4)
        webDavCloud.listErrors = Array(repeating: CloudSyncError("HTTP 401"), count: 4)

        let driveReport = try await sync(driveCloud, provider: .GOOGLE_DRIVE)
        let webDavReport = try await sync(webDavCloud, provider: .WEBDAV)

        for (name, target, report) in [
            ("Drive 500", driveCloud, driveReport),
            ("WebDAV 401", webDavCloud, webDavReport)
        ] {
            XCTAssertEqual(target.listCalls, 3, name)
            XCTAssertEqual(target.bookUploads, [], name)
            XCTAssertEqual(target.deletions, [], name)
            XCTAssertEqual(report.deletedBooks, 0, name)
            XCTAssertEqual(report.errors.count, 1, name)
            let outcome = CloudSyncCoordinator.outcome(of: report)
            XCTAssertTrue(outcome.hasWarnings, name)
        }
        XCTAssertEqual(try Data(contentsOf: repo.booksDir.appendingPathComponent("local.txt")), localData)
        XCTAssertTrue(repo.loadBooks().contains { $0.id == "local" })
    }

    func testTrulyEmptyFolderIsDistinguishedFromListFailure() async throws {
        let emptyCloud = TrackingCloud(providerType: .WEBDAV)
        emptyCloud.files["sync_state.json"] = try JSONSerialization.data(withJSONObject: [
            "schemaVersion": 2, "deletedBooks": [Any](), "bookmarks": [Any](), "books": [Any]()
        ] as [String: Any])

        // Truly empty folder: listing succeeds with [] and uploads local book once.
        let emptyReport = try await sync(emptyCloud)
        XCTAssertEqual(emptyReport.errors, [])
        XCTAssertEqual(emptyReport.deletedBooks, 0)
        XCTAssertEqual(emptyCloud.listCalls, 1)
        XCTAssertEqual(emptyCloud.bookUploads, ["uploadFile books/local.txt"])
        XCTAssertEqual(emptyCloud.deletions, [])
        let emptyStrip = SyncStripModel.resolve(
            isSyncing: false,
            isError: CloudSyncCoordinator.outcome(of: emptyReport).hasWarnings,
            statusMessage: CloudSyncCoordinator.outcome(of: emptyReport).message,
            config: repo.loadCloudSyncConfig()
        )
        XCTAssertEqual(emptyStrip.kind, .synced)

        // Failed list (fake empty): must NOT upload or appear synced.
        cloud.listErrors = Array(repeating: CloudSyncError("HTTP 500"), count: 3)
        let failedReport = try await sync(cloud)
        XCTAssertEqual(failedReport.errors.count, 1)
        XCTAssertEqual(cloud.bookUploads, [])
        XCTAssertEqual(cloud.deletions, [])
        let failedStrip = SyncStripModel.resolve(
            isSyncing: false,
            isError: CloudSyncCoordinator.outcome(of: failedReport).hasWarnings,
            statusMessage: CloudSyncCoordinator.outcome(of: failedReport).message,
            config: repo.loadCloudSyncConfig()
        )
        XCTAssertEqual(failedStrip.kind, .error)
    }

    func testExistingLocalBookIsNotRedownloaded() async throws {
        let localURL = repo.booksDir.appendingPathComponent("local.txt")
        let localHash = repo.computeFastFingerprint(fileURL: localURL)
        cloud.files["books/local.txt"] = try Data(contentsOf: localURL)
        cloud.files["sync_state.json"] = try JSONSerialization.data(withJSONObject: [
            "schemaVersion": 2, "deletedBooks": [Any](), "bookmarks": [Any](),
            "books": [[
                "id": "local", "title": "本機", "author": "x", "format": "TXT", "contentType": "TEXT", "ext": "txt",
                "remoteFileName": "local.txt", "addedTime": 1000, "lastReadTime": 1000, "contentHash": localHash
            ] as [String: Any]]
        ] as [String: Any])

        let report = try await sync(cloud)
        XCTAssertEqual(report.errors, [])
        XCTAssertEqual(cloud.downloads, [])
        XCTAssertEqual(cloud.bookUploads, [])
        XCTAssertEqual(cloud.deletions, [])
    }
}

private final class TrackingCloud: CloudStorageClient {
    let providerType: CloudProviderType
    var files: [String: Data] = [:]
    var writes: [String] = []
    var downloads: [String] = []
    var listCalls = 0
    var listErrors: [Error] = []
    var uploadBytesError: Error?

    var bookUploads: [String] { writes.filter { $0.hasPrefix("uploadFile books/") } }
    var deletions: [String] { writes.filter { $0.hasPrefix("deleteFile") } }

    init(providerType: CloudProviderType) {
        self.providerType = providerType
    }

    func testConnection() async throws -> String { "ok" }
    func ensureRootFolder() async throws {}

    func listFiles(subFolder: String) async throws -> [RemoteFileEntry] {
        listCalls += 1
        if !listErrors.isEmpty {
            throw listErrors.removeFirst()
        }
        let prefix = subFolder.isEmpty ? "" : "\(subFolder)/"
        return files
            .filter { $0.key.hasPrefix(prefix) && !$0.key.dropFirst(prefix.count).contains("/") }
            .map { RemoteFileEntry(name: String($0.key.dropFirst(prefix.count)), sizeBytes: Int64($0.value.count)) }
    }

    func downloadBytes(remotePath: String) async throws -> Data? { files[remotePath] }

    func uploadBytes(remotePath: String, data: Data, contentType: String) async throws {
        if let uploadBytesError { throw uploadBytesError }
        writes.append("uploadBytes \(remotePath)")
        files[remotePath] = data
    }

    func downloadFile(remotePath: String, destURL: URL) async throws -> Bool {
        downloads.append(remotePath)
        guard let data = files[remotePath] else { return false }
        try data.write(to: destURL)
        return true
    }

    func uploadFile(remotePath: String, sourceURL: URL, contentType: String) async throws {
        writes.append("uploadFile \(remotePath)")
        files[remotePath] = try Data(contentsOf: sourceURL)
    }

    func deleteFile(remotePath: String) async throws {
        writes.append("deleteFile \(remotePath)")
        files[remotePath] = nil
    }
}
