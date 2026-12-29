import XCTest
@testable import Readify

/// An interrupted transfer can leave a file that is too small, in the cloud or on a device. It must be replaced by the
/// whole file and must not spread. No sync here may delete a file in the cloud.
/// The Android, desktop and iOS versions of this test have the same scenarios.
@MainActor
final class PartialBookFileTests: XCTestCase {
    private let repo = AppRepository.shared
    private var cloud = FakeCloud()
    private let whole = Data(String(repeating: "第一章 書\n內文\n", count: 4000).utf8)
    private var half: Data { Data(whole.prefix(whole.count / 2)) }
    private var localURL: URL { repo.booksDir.appendingPathComponent("A.txt") }

    private var config: CloudSyncConfig {
        var cfg = CloudSyncConfig()
        cfg.autoSyncOnBookOpenClose = false
        cfg.syncReaderSettings = false
        cfg.syncExtensions = false
        cfg.webDav.serverUrl = "https://dav.example.com"
        return cfg
    }

    override func setUp() async throws {
        clear()
        repo.saveCloudSyncConfig(config)
        cloud = FakeCloud()
    }

    override func tearDown() async throws { clear() }

    private func clear() {
        repo.saveBooks([])
        repo.saveAllBookmarks([])
        repo.saveDeletedBookmarkIds([])
        repo.saveDeletedBookTombstones([])
        repo.saveSavedFolderTimestamps([:])
        repo.saveDeletedFolderTimestamps([:])
        OnlineLibraryStore.shared.replaceSyncedState(mergedWorks: [], mergedDeletedSyncKeys: [], repository: repo)
        repo.saveCloudSyncConfig(CloudSyncConfig())
        try? FileManager.default.removeItem(at: localURL)
    }

    /// Book A on this device's shelf, with the fingerprint of the whole file.
    private func putOnShelf(_ content: Data) throws {
        try content.write(to: localURL)
        var book = BookItem(id: "A", title: "書 A", format: .TXT, localPath: "Books/A.txt")
        book.sourceFileName = "A.txt"
        book.addedTime = 1000
        book.lastReadTime = 1000
        book.readingProgress = 0.4
        book.hasStartedReading = true
        book.fileSizeBytes = Int64(content.count)
        book.contentHash = repo.fingerprint(of: whole)
        repo.saveBooks([book])
    }

    /// The record another device has uploaded.
    private func putInRecord(contentHash: String? = nil) throws {
        let book: [String: Any] = [
            "id": "A", "title": "書 A", "author": "x", "format": "TXT", "contentType": "TEXT", "ext": "txt",
            "remoteFileName": "A.txt", "sourceFileName": "A.txt", "addedTime": 1000, "lastReadTime": 1000,
            "contentHash": contentHash ?? repo.fingerprint(of: whole), "fileSizeBytes": whole.count
        ]
        cloud.files["sync_state.json"] = try JSONSerialization.data(
            withJSONObject: ["schemaVersion": 2, "books": [book]] as [String: Any]
        )
    }

    private var fileInCloud: Data? {
        get { cloud.files["books/A.txt"] }
        set { cloud.files["books/A.txt"] = newValue }
    }

    private var uploads: [String] { cloud.writes.filter { $0.hasPrefix("uploadFile") } }

    private func sync() async throws -> SyncReport {
        let cloud = self.cloud
        let report = try await CloudSyncManager(repository: repo, clientFactory: { _ in cloud })
            .syncNow(config: config, onConfigUpdated: { _ in }, onProgress: { _ in })
        XCTAssertEqual(cloud.deletions, [])
        let books = try FileManager.default.contentsOfDirectory(atPath: repo.booksDir.path)
        XCTAssertEqual(books.filter { $0.hasSuffix(".download") }, [])
        return report
    }

    private func shelf() -> [String] { repo.loadBooks().map(\.id) }

    private func recordedBooks() throws -> [String] {
        let state = try JSONSerialization.jsonObject(with: XCTUnwrap(cloud.files["sync_state.json"])) as? [String: Any]
        return (state?["books"] as? [[String: Any]] ?? []).compactMap { $0["id"] as? String }
    }

    // MARK: - The file in the cloud is incomplete

    func testAnIncompleteFileInTheCloudIsReplacedOnce() async throws {
        for content in [half, Data()] {
            cloud.writes = []
            try putOnShelf(whole)
            try putInRecord()
            fileInCloud = content

            let report = try await sync()
            XCTAssertEqual(report.errors, [])
            XCTAssertEqual(report.uploadedBooks, 1)
            XCTAssertEqual(fileInCloud, whole)

            let next = try await sync()
            XCTAssertEqual(next.uploadedBooks, 0)
            XCTAssertEqual(uploads, ["uploadFile books/A.txt"])
        }
    }

    func testAnIncompleteDownloadIsReportedKeptOffTheShelfAndRepeatedOnceTheCloudIsRepaired() async throws {
        try putInRecord()
        for content in [half, Data()] {
            fileInCloud = content
            for _ in 1...2 {
                let report = try await sync()
                XCTAssertEqual(report.errors.count, 1)
                XCTAssertEqual(report.downloadedBooks, 0)
                XCTAssertEqual(shelf(), [])
                XCTAssertEqual(try recordedBooks(), ["A"])
                XCTAssertFalse(FileManager.default.fileExists(atPath: localURL.path))
            }
        }
        fileInCloud = whole
        let report = try await sync()
        XCTAssertEqual(report.errors, [])
        XCTAssertEqual(report.downloadedBooks, 1)
        XCTAssertEqual(shelf(), ["A"])
        XCTAssertEqual(try Data(contentsOf: localURL), whole)
        XCTAssertEqual(uploads, [])
    }

    func testADownloadCutOffOnTheWayIsReportedAndRepeated() async throws {
        try putInRecord()
        fileInCloud = whole
        cloud.cutDownloadsAt = half.count
        let cut = try await sync()
        XCTAssertEqual(cut.errors.count, 1)
        XCTAssertEqual(shelf(), [])
        cloud.cutDownloadsAt = nil
        let report = try await sync()
        XCTAssertEqual(report.errors, [])
        XCTAssertEqual(shelf(), ["A"])
    }

    func testARecordWithoutAFingerprintIsDownloadedAsBefore() async throws {
        try putInRecord(contentHash: "")
        fileInCloud = half
        let report = try await sync()
        XCTAssertEqual(report.errors, [])
        XCTAssertEqual(shelf(), ["A"])
    }

    // MARK: - The file on this device is incomplete

    func testAnIncompleteFileOnThisDeviceIsDownloadedAgainAndNotUploaded() async throws {
        try putOnShelf(half)
        try putInRecord()
        fileInCloud = whole

        let report = try await sync()
        XCTAssertEqual(report.errors, [])
        XCTAssertEqual(report.downloadedBooks, 1)
        XCTAssertEqual(try Data(contentsOf: localURL), whole)
        let book = try XCTUnwrap(repo.loadBooks().first)
        XCTAssertEqual(book.fileSizeBytes, Int64(whole.count))
        XCTAssertEqual(book.contentHash, repo.fingerprint(of: whole))
        XCTAssertEqual(book.readingProgress, 0.4, accuracy: 0.001)

        let next = try await sync()
        XCTAssertEqual(next.errors, [])
        XCTAssertEqual(next.downloadedBooks, 0)
        XCTAssertEqual(uploads, [])
        XCTAssertEqual(fileInCloud, whole)
    }

    func testAnIncompleteFileOnThisDeviceIsReportedAndNotUploadedIfTheCloudHasNoBetterOne() async throws {
        for inCloud in [nil, Data(half.prefix(100))] {
            try putOnShelf(half)
            try putInRecord()
            fileInCloud = inCloud
            for _ in 1...2 {
                let report = try await sync()
                XCTAssertEqual(report.errors.count, 1)
                XCTAssertEqual(try Data(contentsOf: localURL), half)
                XCTAssertEqual(fileInCloud, inCloud)
                XCTAssertEqual(shelf(), ["A"])
            }
        }
        XCTAssertEqual(uploads, [])
    }

    func testAnIncompleteFileOnThisDeviceStaysAsItIsIfTheLargerOneInTheCloudIsIncompleteToo() async throws {
        let start = Data(half.prefix(100))
        try putOnShelf(start)
        try putInRecord()
        fileInCloud = half
        let report = try await sync()
        XCTAssertEqual(report.errors.count, 1)
        XCTAssertEqual(try Data(contentsOf: localURL), start)
        XCTAssertEqual(fileInCloud, half)
        XCTAssertEqual(uploads, [])
    }

    // MARK: - Files that must not be overwritten

    func testALargerFileInTheCloudIsNeverOverwritten() async throws {
        try putOnShelf(whole)
        try putInRecord()
        fileInCloud = whole + half
        let report = try await sync()
        XCTAssertEqual(report.errors, [])
        XCTAssertEqual(report.downloadedBooks, 0)
        XCTAssertEqual(fileInCloud, whole + half)
        XCTAssertEqual(uploads, [])
    }

    func testAFileOfUnknownSizeIsLeftAlone() async throws {
        cloud.listing = { files in files.map { RemoteFileEntry(name: $0.name) } }
        for local in [whole, half] {
            try putOnShelf(local)
            try putInRecord()
            fileInCloud = half
            let report = try await sync()
            XCTAssertEqual(report.errors, [])
            XCTAssertEqual(report.downloadedBooks, 0)
        }
        XCTAssertEqual(uploads, [])
    }

    func testNothingIsUploadedWithoutTheListOfFiles() async throws {
        try putOnShelf(whole)
        try putInRecord()
        fileInCloud = whole + half
        cloud.failList = true
        let report = try await sync()
        XCTAssertEqual(report.errors.count, 1)
        XCTAssertEqual(uploads, [])
    }

    func testAFileAnotherDeviceHasCompletedDuringTheSyncIsNotOverwritten() async throws {
        try putOnShelf(whole)
        try putInRecord()
        fileInCloud = half
        let (cloud, whole) = (self.cloud, self.whole)
        cloud.listing = { files in
            cloud.files["books/A.txt"] = whole
            return files
        }
        let report = try await sync()
        XCTAssertEqual(report.errors, [])
        XCTAssertEqual(report.uploadedBooks, 0)
        XCTAssertEqual(uploads, [])
        cloud.listing = { $0 }
    }

    // MARK: - Sizes and time limits

    func testTheLargestFileOfANameCountsAndAnUnknownSizeStaysUnknown() {
        let files = [
            RemoteFileEntry(name: "twice", sizeBytes: 5), RemoteFileEntry(name: "twice", sizeBytes: 9),
            RemoteFileEntry(name: "empty", sizeBytes: 0), RemoteFileEntry(name: "unknown", sizeBytes: 5),
            RemoteFileEntry(name: "unknown"), RemoteFileEntry(name: "folder", isDirectory: true)
        ]
        XCTAssertEqual(
            CloudLibrary.sizesByName(files), ["twice": .bytes(9), "empty": .bytes(0), "unknown": .unknown]
        )
    }

    /// 1 GB at 0.5 Mbps has to fit, while a connection on which nothing moves is still given up quickly.
    func testABookFileHasEnoughTimeOnASlowNetwork() {
        XCTAssertGreaterThan(WebDavClient.bookFileTimeLimit, 1_000_000_000 * 8 / 500_000)
        let cfg = WebDavClient.sessionConfiguration(timeLimit: WebDavClient.bookFileTimeLimit)
        XCTAssertEqual(cfg.timeoutIntervalForResource, WebDavClient.bookFileTimeLimit)
        XCTAssertEqual(cfg.timeoutIntervalForRequest, 30)
    }
}
