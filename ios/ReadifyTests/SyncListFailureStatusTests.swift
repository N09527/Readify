import XCTest
@testable import Readify

/// A sync that cannot read the list of book files must not be reported as a success. A is recorded, C is only a file.
@MainActor
final class SyncListFailureStatusTests: XCTestCase {
    private let repo = AppRepository.shared
    private var cloud = FakeCloud()

    override func setUp() async throws {
        try await tearDown()
        let localURL = repo.booksDir.appendingPathComponent("local.txt")
        try Data(String(repeating: "第一章 本機\n內文\n", count: 40).utf8).write(to: localURL)
        var local = BookItem(id: "local", title: "本機", format: .TXT, localPath: "Books/local.txt")
        local.contentHash = repo.computeFastFingerprint(fileURL: localURL)
        repo.saveBooks([local])
        repo.saveCloudSyncConfig(config)

        cloud = FakeCloud()
        for id in ["A", "C"] {
            cloud.files["books/\(id).txt"] = Data(String(repeating: "第一章 \(id)\n內文\n", count: 40).utf8)
        }
        cloud.files["sync_state.json"] = try JSONSerialization.data(withJSONObject: [
            "schemaVersion": 2, "deletedBooks": [Any](), "bookmarks": [Any](),
            "books": [[
                "id": "A", "title": "書 A", "author": "x", "format": "TXT", "contentType": "TEXT", "ext": "txt",
                "remoteFileName": "A.txt", "addedTime": 1000, "lastReadTime": 1000, "contentHash": repo.fingerprint(of: cloud.files["books/A.txt"]!)
            ] as [String: Any]]
        ] as [String: Any])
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

    private var config: CloudSyncConfig {
        var cfg = CloudSyncConfig()
        cfg.autoSyncOnBookOpenClose = false
        cfg.syncReaderSettings = false
        cfg.syncExtensions = false
        cfg.webDav.serverUrl = "https://dav.example.com"
        return cfg
    }

    private var manager: CloudSyncManager {
        let cloud = self.cloud
        return CloudSyncManager(repository: repo, clientFactory: { _ in cloud })
    }

    private func sync(bookFiles: Bool? = nil) async throws -> SyncReport {
        try await manager.syncNow(
            config: config, syncBookFilesOverride: bookFiles, onConfigUpdated: { _ in }, onProgress: { _ in }
        )
    }

    private func strip(_ report: SyncReport) -> SyncStripModel {
        let outcome = CloudSyncCoordinator.outcome(of: report)
        return SyncStripModel.resolve(
            isSyncing: false, isError: outcome.hasWarnings, statusMessage: outcome.message,
            config: repo.loadCloudSyncConfig()
        )
    }

    func testAnUnreadableFileListIsReportedAndDeletesNothing() async throws {
        let original = cloud.files.filter { $0.key.hasPrefix("books/") }
        cloud.failList = true
        let report = try await sync()

        XCTAssertEqual(report.errors.count, 1)
        XCTAssertTrue(report.errors.first?.contains("list failed") ?? false, "the cause must reach the user")
        let model = strip(report)
        XCTAssertEqual(model.kind, .error)
        XCTAssertFalse(model.primaryText.contains("同步完成"))
        XCTAssertTrue(model.summaryText.contains("清單"))
        XCTAssertTrue(repo.loadCloudSyncConfig().lastSyncSummary.contains("1 項異常"))

        XCTAssertEqual(report.deletedBooks, 0)
        XCTAssertEqual(cloud.deletions, [])
        for (path, data) in original { XCTAssertEqual(cloud.files[path], data, path) }
        XCTAssertTrue(repo.loadBooks().contains { $0.id == "local" })
    }

    func testTheNextReadableListIsASuccessAgain() async throws {
        cloud.failList = true
        _ = try await sync()
        cloud.failList = false
        let report = try await sync()
        XCTAssertEqual(report.errors, [])
        XCTAssertEqual(strip(report).kind, .synced)
        XCTAssertEqual(cloud.deletions, [])
    }

    func testASyncWithoutBookFilesDoesNotNeedTheList() async throws {
        cloud.failList = true
        let report = try await sync(bookFiles: false)
        XCTAssertEqual(report.errors, [])
        XCTAssertEqual(cloud.deletions, [])
    }
}
