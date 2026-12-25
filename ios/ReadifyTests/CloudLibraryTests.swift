import XCTest
@testable import Readify

/// Books stay in the cloud until the user removes them: no sync may delete a book file just because no record
/// refers to it.
final class CloudLibraryTests: XCTestCase {
    private static let stateFile = "sync_state.json"
    private let repo = AppRepository.shared
    private var cloud = FakeCloud()

    /// Another device has synced A and B. C is only a file, as left behind by a rebuild. This device has "local".
    override func setUpWithError() throws {
        for id in ["A", "B", "C"] {
            try? FileManager.default.removeItem(at: repo.booksDir.appendingPathComponent("\(id).txt"))
        }
        let fileURL = repo.booksDir.appendingPathComponent("local.txt")
        try text("本機").write(to: fileURL)
        var local = BookItem(id: "local", title: "L", format: .TXT, localPath: "Books/local.txt")
        local.contentHash = repo.computeFastFingerprint(fileURL: fileURL)
        repo.saveBooks([local])
        repo.saveAllBookmarks([])
        repo.saveDeletedBookmarkIds([])
        repo.saveDeletedBookTombstones([])
        repo.saveSavedFolderTimestamps([:])
        repo.saveDeletedFolderTimestamps([:])
        OnlineLibraryStore.shared.replaceSyncedState(mergedWorks: [], mergedDeletedSyncKeys: [], repository: repo)
        repo.saveCloudSyncConfig(config())

        cloud = FakeCloud()
        for id in ["A", "B", "C"] { cloud.files["books/\(id).txt"] = text(id) }
        try setState(books: [record("A"), record("B")])
    }

    private func text(_ name: String) -> Data {
        Data(String(repeating: "第一章 \(name) 的書\n", count: 40).utf8)
    }

    private func record(_ id: String) -> [String: Any] {
        [
            "id": id, "title": "書 \(id)", "author": "x", "format": "TXT", "contentType": "TEXT", "ext": "txt",
            "remoteFileName": "\(id).txt", "addedTime": 1000, "lastReadTime": 1000, "contentHash": "hash-\(id)",
            "readingProgress": 0.5, "hasStartedReading": true
        ]
    }

    private func setState(books: [[String: Any]], deletedBooks: [[String: Any]] = []) throws {
        cloud.files[Self.stateFile] = try JSONSerialization.data(withJSONObject: [
            "schemaVersion": 2, "books": books, "deletedBooks": deletedBooks, "bookmarks": [Any](),
            "folderTimestamps": ["小說": 1000]
        ] as [String: Any])
    }

    private func config(bookFiles: Bool = true) -> CloudSyncConfig {
        var cfg = CloudSyncConfig()
        cfg.autoSyncOnBookOpenClose = false
        cfg.syncBookFiles = bookFiles
        cfg.syncReaderSettings = false
        cfg.syncExtensions = false
        return cfg
    }

    private var manager: CloudSyncManager {
        let cloud = self.cloud
        return CloudSyncManager(repository: repo, clientFactory: { _ in cloud })
    }

    private func sync(bookFiles: Bool = true) async throws {
        let report = try await manager.syncNow(
            config: config(bookFiles: bookFiles), onConfigUpdated: { _ in }, onProgress: { _ in }
        )
        XCTAssertEqual(report.errors, [])
    }

    private func shelf() -> Set<String> { Set(repo.loadBooks().map(\.id)) }

    private func bookFiles() -> Set<String> {
        Set(cloud.files.keys.filter { $0.hasPrefix("books/") }.map { String($0.dropFirst("books/".count)) })
    }

    // MARK: - Syncing never deletes a book only the cloud has

    func testFileWithoutARecordSurvivesRepeatedSyncs() async throws {
        for round in 1...3 {
            try await sync()
            try await sync(bookFiles: false)
            XCTAssertEqual(cloud.deletions, [], "第 \(round) 輪")
        }
        XCTAssertEqual(bookFiles(), ["A.txt", "B.txt", "C.txt", "local.txt"])
        XCTAssertEqual(cloud.files["books/C.txt"], text("C"))
        XCTAssertEqual(shelf(), ["A", "B", "local"])
    }

    func testAllFilesSurviveWhenTheStateWasRebuiltByADeviceWithoutThem() async throws {
        try setState(books: [])
        for _ in 1...3 { try await sync() }
        XCTAssertEqual(cloud.deletions, [])
        XCTAssertEqual(bookFiles(), ["A.txt", "B.txt", "C.txt", "local.txt"])
    }

    func testAllFilesSurviveSyncsFromAnEmptyShelf() async throws {
        repo.saveBooks([])
        try setState(books: [])
        for _ in 1...2 { try await sync() }
        XCTAssertEqual(cloud.deletions, [])
        XCTAssertEqual(bookFiles(), ["A.txt", "B.txt", "C.txt"])
    }

    func testDeletingABookOnTheShelfDeletesOnlyItsFile() async throws {
        try await sync()
        repo.deleteBook("A")
        for _ in 1...2 { try await sync() }
        XCTAssertEqual(cloud.deletions, ["deleteFile books/A.txt"])
        XCTAssertEqual(bookFiles(), ["B.txt", "C.txt", "local.txt"])
    }

    func testDeletionRecordFromAnotherDeviceDeletesOnlyThatFile() async throws {
        try await sync()
        try setState(books: [record("B")], deletedBooks: [["id": "A", "remoteFileName": "A.txt", "deletedAtMs": 2000]])
        for _ in 1...2 { try await sync() }
        XCTAssertEqual(cloud.deletions, ["deleteFile books/A.txt"])
        XCTAssertEqual(bookFiles(), ["B.txt", "C.txt", "local.txt"])
        XCTAssertEqual(shelf(), ["B", "local"])
    }

    /// The control: without a file that lacks a record, deleting a book behaves as it always has.
    func testDeletedBookIsStillRemovedFromTheCloud() async throws {
        cloud.files["books/C.txt"] = nil
        try await sync()
        repo.deleteBook("A")
        try await sync()
        XCTAssertEqual(cloud.deletions, ["deleteFile books/A.txt"])
    }
}
