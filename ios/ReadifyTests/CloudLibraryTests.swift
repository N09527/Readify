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
            "remoteFileName": "\(id).txt", "addedTime": 1000, "lastReadTime": 1000, "contentHash": repo.fingerprint(of: text(id)),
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

    // MARK: - The cloud library list

    private func list() async throws -> [CloudOnlyBook] {
        try await manager.listCloudOnlyBooks(config: config(), onConfigUpdated: { _ in })
    }

    private func listed(_ id: String) async throws -> CloudOnlyBook {
        let books = try await list()
        return try XCTUnwrap(books.first { $0.bookId == id }, "\(id) 應在清單中")
    }

    private func retrieve(_ book: CloudOnlyBook) async throws -> BookItem {
        try await manager.retrieveCloudOnlyBook(config: config(), book: book, onConfigUpdated: { _ in })
    }

    private func delete(_ book: CloudOnlyBook) async throws {
        try await manager.deleteCloudOnlyBook(config: config(), book: book, onConfigUpdated: { _ in })
    }

    private func state() throws -> [String: Any] {
        let data = try XCTUnwrap(cloud.files[Self.stateFile])
        return try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private func recordIds() throws -> Set<String> {
        let books = try XCTUnwrap(state()["books"] as? [[String: Any]])
        return Set(books.compactMap { $0["id"] as? String })
    }

    private func assertFails(_ what: String, _ action: () async throws -> Void) async {
        do {
            try await action()
            XCTFail("\(what)：應失敗")
        } catch {}
    }

    func testListShowsOnlyBooksMissingFromThisShelf() async throws {
        cloud.files["books/_ext_some.pkg.apk"] = Data("apk".utf8)
        cloud.files["books/notes.dat"] = Data("not a book".utf8)
        try await sync(bookFiles: false)
        cloud.files["books/local.txt"] = text("本機")

        let books = try await list()

        XCTAssertEqual(Set(books.map(\.title)), ["書 A", "書 B", "C.txt"])
        XCTAssertTrue(books.allSatisfy { $0.fileInCloud && $0.sizeBytes > 0 })
        XCTAssertEqual(cloud.deletions, [])
    }

    func testListIsEmptyOnceEveryBookIsHere() async throws {
        cloud.files["books/C.txt"] = nil
        try await sync()
        let books = try await list()
        XCTAssertEqual(books, [])
    }

    func testListIsEmptyForAnEmptyCloud() async throws {
        cloud = FakeCloud()
        let books = try await list()
        XCTAssertEqual(books, [])
        XCTAssertEqual(cloud.writes, [])
    }

    func testBookImportedSeparatelyIsNotListed() async throws {
        var same = record("A")
        same["contentHash"] = repo.loadBooks()[0].contentHash
        try setState(books: [same, record("B")])
        let books = try await list()
        XCTAssertEqual(Set(books.map(\.bookId)), ["B", "C"])
    }

    func testBookDeletedHereIsNotOfferedBeforeTheNextSync() async throws {
        try await sync()
        repo.deleteBook("A")
        let books = try await list()
        XCTAssertEqual(books.map(\.bookId), ["C"])
    }

    func testRecordWithoutAFileCannotBeRetrieved() async throws {
        cloud.files["books/A.txt"] = nil
        let a = try await listed("A")
        XCTAssertFalse(a.fileInCloud)
        await assertFails("取回") { _ = try await self.retrieve(a) }
        XCTAssertEqual(shelf(), ["local"])
    }

    func testRetrievedBookKeepsItsCloudDataAndLeavesTheList() async throws {
        let book = try await retrieve(try await listed("A"))

        let onShelf = try XCTUnwrap(repo.loadBooks().first { $0.id == "A" })
        XCTAssertEqual(book.id, "A")
        XCTAssertEqual(onShelf.title, "書 A")
        XCTAssertEqual(onShelf.readingProgress, 0.5, accuracy: 0.001)
        XCTAssertEqual(try Data(contentsOf: repo.resolveBookFileURL(onShelf)), text("A"))
        XCTAssertEqual(shelf(), ["A", "local"])
        XCTAssertEqual(cloud.writes, [], "取回不改動雲端")
        let books = try await list()
        XCTAssertEqual(Set(books.map(\.bookId)), ["B", "C"])
    }

    func testRetrievedFileWithoutARecordGetsOneWithTheNextSync() async throws {
        _ = try await retrieve(try await listed("C"))
        XCTAssertTrue(shelf().contains("C"))
        try await sync()
        XCTAssertTrue(try recordIds().contains("C"))
        XCTAssertFalse(cloud.writes.contains("uploadFile books/C.txt"), "不應重複上傳取回的書")
        XCTAssertEqual(cloud.deletions, [])
    }

    func testRetrievedFileThatWasDeletedHereBeforeIsNotDeletedAgain() async throws {
        repo.saveDeletedBookTombstones([
            DeletedBookTombstone(id: "other", contentHash: try hash(of: text("C")), deletedAtMs: BookItem.nowMs())
        ])
        _ = try await retrieve(try await listed("C"))
        for _ in 1...2 { try await sync() }
        XCTAssertTrue(shelf().contains("C"))
        XCTAssertTrue(bookFiles().contains("C.txt"))
    }

    private func hash(of data: Data) throws -> String {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try data.write(to: url)
        defer { try? FileManager.default.removeItem(at: url) }
        return repo.computeFastFingerprint(fileURL: url)
    }

    /// A shelf entry whose file went missing is listed; retrieving brings it back with this device's progress.
    func testRetrievingRestoresAShelfEntryThatLostItsFile() async throws {
        try await sync()
        repo.updateBookProgress(bookId: "A", chapterIndex: 0, charOffset: 9, progressFraction: 0.8)
        let entry = try XCTUnwrap(repo.loadBooks().first { $0.id == "A" })
        try FileManager.default.removeItem(at: repo.resolveBookFileURL(entry))

        _ = try await retrieve(try await listed("A"))

        let restored = repo.loadBooks().filter { $0.id == "A" }
        XCTAssertEqual(restored.count, 1)
        XCTAssertEqual(try XCTUnwrap(restored.first).readingProgress, 0.8, accuracy: 0.001)
    }

    @MainActor
    func testDeletingNeedsAConfirmationThenRemovesOnlyThatBook() async throws {
        let manager = self.manager, cfg = config()
        let model = CloudLibraryModel(
            list: { try await manager.listCloudOnlyBooks(config: cfg, onConfigUpdated: { _ in }) },
            retrieve: { try await manager.retrieveCloudOnlyBook(config: cfg, book: $0, onConfigUpdated: { _ in }) },
            delete: { try await manager.deleteCloudOnlyBook(config: cfg, book: $0, onConfigUpdated: { _ in }) }
        )
        let before = cloud.files
        await model.refresh()
        let a = try XCTUnwrap(model.state.books?.first { $0.bookId == "A" })

        model.askDelete(a)
        XCTAssertEqual(model.state.pendingDelete, a)
        XCTAssertEqual(cloud.writes, [], "只開啟確認時不得改動雲端")
        model.cancelDelete()
        XCTAssertNil(model.state.pendingDelete)
        XCTAssertEqual(cloud.files, before, "取消後雲端不變")

        model.askDelete(a)
        await model.confirmDelete(a)

        XCTAssertFalse(model.state.isError, model.state.message ?? "")
        XCTAssertNil(model.state.pendingDelete)
        XCTAssertEqual(Set(model.state.books?.map(\.bookId) ?? []), ["B", "C"])
        XCTAssertEqual(bookFiles(), ["B.txt", "C.txt"])
        XCTAssertEqual(try recordIds(), ["B"])
        XCTAssertEqual((try state()["deletedBooks"] as? [Any])?.count, 0, "不得留下會刪除其他裝置副本的刪除紀錄")
        XCTAssertEqual(try state()["folderTimestamps"] as? [String: Int], ["小說": 1000], "其他資料應保留")
    }

    func testDeletedBookDoesNotComeBack() async throws {
        try await delete(try await listed("A"))
        try await sync()
        XCTAssertFalse(try recordIds().contains("A"))
        XCTAssertFalse(bookFiles().contains("A.txt"))
        XCTAssertEqual(shelf(), ["B", "local"])
    }

    func testFileWithoutARecordCanBeDeleted() async throws {
        let stateBefore = cloud.files[Self.stateFile]
        try await delete(try await listed("C"))
        XCTAssertEqual(cloud.writes, ["deleteFile books/C.txt"])
        XCTAssertEqual(cloud.files[Self.stateFile], stateBefore)
    }

    func testDeleteThatFailsHalfwayCanBeRepeated() async throws {
        let a = try await listed("A")

        cloud.failUpload = true
        await assertFails("移除紀錄") { try await self.delete(a) }
        XCTAssertTrue(bookFiles().contains("A.txt"), "紀錄移除失敗時不得先刪書檔")
        XCTAssertTrue(try recordIds().contains("A"))

        cloud.failUpload = false
        cloud.failDelete = true
        await assertFails("刪除書檔") { try await self.delete(a) }

        cloud.failDelete = false
        try await delete(try await listed("A"))
        XCTAssertFalse(bookFiles().contains("A.txt"))
    }

    func testBookThatReachedThisShelfSinceItWasListedIsNotDeleted() async throws {
        let a = try await listed("A")
        try await sync()
        await assertFails("刪除") { try await self.delete(a) }
        XCTAssertEqual(cloud.deletions, [])
    }

    func testNothingIsListedOrDeletedWhenTheCloudOrTheShelfCannotBeRead() async throws {
        let a = try await listed("A")
        let valid = try XCTUnwrap(cloud.files[Self.stateFile])

        cloud.files[Self.stateFile] = valid.prefix(valid.count / 2)
        await assertFails("狀態檔損壞時列出") { _ = try await self.list() }
        await assertFails("狀態檔損壞時刪除") { try await self.delete(a) }
        cloud.files[Self.stateFile] = valid

        cloud.failList = true
        await assertFails("讀不到檔案清單時列出") { _ = try await self.list() }
        await assertFails("讀不到檔案清單時刪除") { try await self.delete(a) }
        cloud.failList = false

        let shelfURL = repo.appSupportDir.appendingPathComponent("bookshelf.json")
        let shelfData = try Data(contentsOf: shelfURL)
        try Data("{".utf8).write(to: shelfURL)
        await assertFails("讀不到書架時列出") { _ = try await self.list() }
        await assertFails("讀不到書架時刪除") { try await self.delete(a) }
        try shelfData.write(to: shelfURL)

        XCTAssertEqual(cloud.writes, [])
        XCTAssertEqual(shelf(), ["local"])
    }
}
