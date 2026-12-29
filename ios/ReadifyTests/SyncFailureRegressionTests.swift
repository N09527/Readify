import XCTest
@testable import Readify

/// What the strip and the shelf do when a sync fails or the device is offline.
final class SyncFailureStripTests: XCTestCase {
    private func resolve(message: String?, config: CloudSyncConfig) -> SyncStripModel {
        SyncStripModel.resolve(isSyncing: false, isError: true, statusMessage: message, config: config)
    }

    func testAnErrorIsShownBeforeTheOtherStates() {
        var synced = CloudSyncConfig()
        synced.webDav.serverUrl = "https://dav.example.com"
        synced.lastSyncTimeMs = 1000
        synced.lastSyncSummary = "上次的摘要"
        XCTAssertEqual(resolve(message: "同步失敗：離線", config: synced).primaryText, "同步失敗：離線")

        let unconfigured = resolve(message: "尚未完成 WebDAV 連線設定", config: CloudSyncConfig())
        XCTAssertEqual(unconfigured.kind, .error, "a failed manual sync must not look like nothing was asked for")
        XCTAssertEqual(unconfigured.primaryText, "尚未完成 WebDAV 連線設定")
    }

    func testAnErrorWithoutAMessageFallsBackToTheLastSummary() {
        var config = CloudSyncConfig()
        config.lastSyncSummary = "同步已完成（部分異常）\n細節"
        let model = resolve(message: " ", config: config)
        XCTAssertEqual(model.primaryText, "同步已完成（部分異常）")
        XCTAssertTrue(model.summaryText.contains("細節"))
    }
}

/// The shelf's cloud list in use between syncs that fail and syncs that work. A is recorded, C is only a file.
@MainActor
final class SyncFailureShelfTests: XCTestCase {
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

    /// Whether the sync ended without any error.
    private func sync() async -> Bool {
        let report = try? await manager.syncNow(config: config, onConfigUpdated: { _ in }, onProgress: { _ in })
        return report?.errors.isEmpty ?? false
    }

    func testFailedSyncsDeleteNothingAndKeepTheShelf() async throws {
        let original = cloud.files.filter { $0.key.hasPrefix("books/") }
        let library = ShelfCloudLibrary(repository: repo, manager: manager)

        for failure in [\FakeCloud.failList, \FakeCloud.failUpload] {
            cloud[keyPath: failure] = true
            let succeeded = await sync()
            // A book file list that cannot be read is skipped without an error, so only the upload is reported.
            if failure == \FakeCloud.failUpload { XCTAssertFalse(succeeded) }
            await library.refreshInBackground()
            XCTAssertTrue(repo.loadBooks().contains { $0.id == "local" })
            cloud[keyPath: failure] = false
            XCTAssertEqual(cloud.deletions, [])
        }

        for _ in 1...2 {
            let succeeded = await sync()
            XCTAssertTrue(succeeded)
            await library.refreshInBackground()
        }
        XCTAssertEqual(library.model.state.books?.map(\.bookId), ["C"])
        XCTAssertEqual(Set(repo.loadBooks().map(\.id)), ["A", "local"])
        XCTAssertEqual(cloud.deletions, [])
        for (path, data) in original { XCTAssertEqual(cloud.files[path], data, path) }
    }
}
