import UIKit
import XCTest
@testable import Readify

/// What is left on this device, and what the next sync makes of it, when something the user does cannot be saved, or is
/// done while a sync is running.
/// Only some actions report the failure, so the other tests look at the shelf and the cloud instead.
/// Tests named KnownDefect record what happens today, not what should happen; whoever fixes it has to change them.
@MainActor
final class UserActionWriteFailureTests: XCTestCase {
    private let repo = AppRepository.shared
    private var extensions: ExtensionsModel { .shared }
    private var cloud = FakeCloud()
    private var originals: [String: Data] = [:]
    private var bookFilesBefore: Set<String> = []

    private nonisolated static let meta = "sync_meta.json"
    private nonisolated static let shelf = "bookshelf.json"
    private nonisolated static let bookmarks = "bookmarks.json"
    private nonisolated static let onlineLibrary = "online_library.json"
    private nonisolated static let settings = "reader_settings.json"
    private nonisolated static let syncConfig = "cloud_sync_config.json"
    private nonisolated static let profiles = "device_settings_profiles.json"
    private nonisolated static let extensionMeta = "extension_backup_meta.json"
    private nonisolated static let stateFiles = [meta, shelf, bookmarks, onlineLibrary]
    private nonisolated static let otherFiles = [settings, syncConfig, profiles, extensionMeta]

    override func setUp() async throws {
        for file in Self.otherFiles { originals[file] = try? Data(contentsOf: url(file)) }
        clear()
        bookFilesBefore = bookFiles()
    }

    override func tearDown() async throws {
        clear()
        for source in extensions.pinnedSourceIds where source.hasPrefix("test-") { extensions.togglePinSource(source) }
        for file in Self.otherFiles {
            try? FileManager.default.removeItem(at: url(file))
            try originals[file]?.write(to: url(file))
        }
        for file in bookFiles().subtracting(bookFilesBefore) {
            try? FileManager.default.removeItem(at: repo.booksDir.appendingPathComponent(file))
        }
    }

    // MARK: - One device, one cloud

    private func url(_ file: String) -> URL { repo.appSupportDir.appendingPathComponent(file) }
    private func bookURL(_ id: String) -> URL { repo.booksDir.appendingPathComponent("\(id).txt") }
    private func text(_ name: String) -> Data { Data(String(repeating: "第一章 \(name)\n內文\n", count: 40).utf8) }

    private func bookFiles() -> Set<String> {
        Set((try? FileManager.default.contentsOfDirectory(atPath: repo.booksDir.path)) ?? [])
    }

    private func setBlocked(_ file: String, _ isBlocked: Bool) {
        try? FileManager.default.setAttributes([.immutable: isBlocked], ofItemAtPath: url(file).path)
    }

    /// While `action` runs, `files` can be read but not replaced. Everything else can still be written.
    private func blocking(_ files: [String], _ action: () async throws -> Void) async throws {
        defer { for file in files { setBlocked(file, false) } }
        for file in files {
            let content = (try? Data(contentsOf: url(file))) ?? Data("{}".utf8)
            try content.write(to: url(file), options: .atomic)
            setBlocked(file, true)
            XCTAssertThrowsError(try content.write(to: url(file), options: .atomic), "\(file) is not blocked")
        }
        try await action()
    }

    private func assertNotSaved<Value>(
        _ saved: Result<Value, Error>?, _ label: String = "", file: StaticString = #filePath, line: UInt = #line
    ) {
        if case .failure? = saved { return }
        XCTFail("\(label): not reported", file: file, line: line)
    }

    private func assertSaved<Value>(
        _ saved: Result<Value, Error>?, _ label: String = "", file: StaticString = #filePath, line: UInt = #line
    ) {
        if case .success? = saved { return }
        XCTFail("\(label): \(String(describing: saved))", file: file, line: line)
    }

    private func clear() {
        for file in Self.stateFiles + Self.otherFiles { setBlocked(file, false) }
        repo.saveBooks([])
        repo.saveAllBookmarks([])
        repo.saveDeletedBookmarkIds([])
        repo.saveDeletedBookTombstones([])
        repo.saveSavedFolderTimestamps([:])
        repo.saveDeletedFolderTimestamps([:])
        OnlineLibraryStore.shared.replaceSyncedState(mergedWorks: [], mergedDeletedSyncKeys: [], repository: repo)
        repo.saveCloudSyncConfig(CloudSyncConfig())
        for id in ["A", "keep", "new", "old"] { try? FileManager.default.removeItem(at: bookURL(id)) }
        try? FileManager.default.removeItem(at: extractedPages)
        cloud = FakeCloud()
    }

    private func sync(_ change: (inout CloudSyncConfig) -> Void = { _ in }) async throws -> SyncReport {
        let cloud = self.cloud
        return try await CloudSyncManager(repository: repo, clientFactory: { _ in cloud })
            .syncNow(config: config(change), onConfigUpdated: { _ in }, onProgress: { _ in })
    }

    private func config(_ change: (inout CloudSyncConfig) -> Void = { _ in }) -> CloudSyncConfig {
        var config = CloudSyncConfig()
        config.autoSyncOnBookOpenClose = false
        config.syncReaderSettings = false
        config.syncExtensions = false
        config.webDav.serverUrl = "https://dav.example.com"
        change(&config)
        return config
    }

    /// Books A and "keep" with a bookmark in A, all of it synced.
    private func syncedShelf(folder: String = "") async throws {
        clear()
        repo.saveCloudSyncConfig(config())
        let books: [BookItem] = try ["A", "keep"].map { id in
            try text(id).write(to: bookURL(id))
            var book = BookItem(id: id, title: "書 \(id)", format: .TXT, localPath: "Books/\(id).txt")
            book.folderPath = folder
            book.addedTime = 1000
            book.lastReadTime = 1000
            book.sourceFileName = "\(id).txt"
            book.fileSizeBytes = Int64(text(id).count)
            book.contentHash = repo.computeFastFingerprint(fileURL: bookURL(id))
            return book
        }
        repo.saveBooks(books)
        if !folder.isEmpty { repo.createFolder(folder) }
        repo.addBookmark(bookmark("mark"))
        try await assertSyncs("seed")
        XCTAssertEqual(try recordedIds("books"), ["A", "keep"])
        XCTAssertEqual(try recordedIds("bookmarks"), ["mark"])
        cloud.writes = []
    }

    private func bookmark(_ id: String) -> BookmarkItem {
        BookmarkItem(id: id, bookId: "A", chapterIndex: 0, chapterTitle: "第一章", charOffset: 5, preview: id, createdAt: 1000)
    }

    /// A sync that finds nothing wrong, neither now nor after the app is reopened.
    private func assertSyncs(_ label: String) async throws {
        let report = try await sync()
        XCTAssertEqual(report.errors, [], label)
        XCTAssertEqual(repo.loadCloudSyncConfig().lastSyncErrorCount, 0, label)
    }

    private func record() throws -> [String: Any] {
        try XCTUnwrap(JSONSerialization.jsonObject(with: XCTUnwrap(cloud.files["sync_state.json"])) as? [String: Any])
    }

    private func recordedIds(_ key: String) throws -> Set<String> {
        Set((try record()[key] as? [[String: Any]] ?? []).compactMap { $0["id"] as? String })
    }

    private func shelfIds() -> Set<String> { Set(repo.loadBooks().map(\.id)) }
    private func bookmarkIds() -> Set<String> { Set(repo.loadAllBookmarks().map(\.id)) }
    private func book(_ id: String) -> BookItem? { repo.loadBooks().first { $0.id == id } }

    private func assertBookAIsKept(_ label: String) throws {
        XCTAssertEqual(shelfIds(), ["A", "keep"], label)
        XCTAssertEqual(try Data(contentsOf: bookURL("A")), text("A"), label)
        XCTAssertEqual(bookmarkIds(), ["mark"], label)
        XCTAssertEqual(try recordedIds("books"), ["A", "keep"], label)
        XCTAssertEqual(cloud.deletions, [], label)
    }

    private func assertNotRecorded(_ result: Result<Void, Error>, _ label: String) {
        XCTAssertThrowsError(try result.get(), label) {
            XCTAssertTrue($0.localizedDescription.contains("請確認儲存空間"), "\(label): \($0.localizedDescription)")
        }
    }

    private func assertBookAIsGoneEverywhere(_ label: String) throws {
        XCTAssertEqual(shelfIds(), ["keep"], label)
        XCTAssertFalse(FileManager.default.fileExists(atPath: bookURL("A").path), label)
        XCTAssertEqual(bookmarkIds(), [], label)
        XCTAssertEqual(try recordedIds("books"), ["keep"], label)
        XCTAssertEqual(try recordedIds("bookmarks"), [], label)
        XCTAssertEqual(cloud.deletions, ["deleteFile books/A.txt"], label)
        XCTAssertNotNil(cloud.files["books/keep.txt"], label)
    }

    // MARK: - Deleting a book

    func testADeletedBookStaysDeleted() async throws {
        try await syncedShelf()
        repo.deleteBook("A")
        for round in 1...2 {
            try await assertSyncs("\(round)")
            try assertBookAIsGoneEverywhere("\(round)")
        }
    }

    func testABookIsKeptIfItsDeletionCannotBeRecorded() async throws {
        for files in [[Self.meta], Self.stateFiles] {
            let label = "\(files)"
            try await syncedShelf()
            try await blocking(files) { assertNotRecorded(repo.deleteBook("A"), label) }
            try assertBookAIsKept(label)
            XCTAssertEqual(repo.loadDeletedBookTombstones(), [], label)
            XCTAssertEqual(repo.loadDeletedBookmarkIds(), [], label)

            let report = try await sync()
            XCTAssertEqual(report.errors, [], label)
            XCTAssertEqual(report.downloadedBooks, 0, label)
            try assertBookAIsKept("\(label), after a sync")

            // Deleting it again works.
            XCTAssertNoThrow(try repo.deleteBook("A").get(), label)
            try await assertSyncs(label)
            try assertBookAIsGoneEverywhere(label)
        }
    }

    /// One record for all books of a selection: either all of them are deleted or none.
    func testNoBookOfASelectionIsDeletedIfTheDeletionsCannotBeRecorded() async throws {
        try await syncedShelf()
        try await blocking([Self.meta]) { assertNotRecorded(repo.deleteBooks(["A", "keep"]), "selection") }
        try assertBookAIsKept("selection")
        try await assertSyncs("selection")
        try assertBookAIsKept("selection, after a sync")
    }

    func testNoSyncDownloadsTheBookAgainWhileItsDeletionStillCannotBeRecorded() async throws {
        try await syncedShelf()
        let recordBefore = cloud.files["sync_state.json"]
        var downloads = 0
        cloud.onCall = { call, isDone in
            if isDone && call == "downloadFile books/A.txt" { downloads += 1 }
        }
        try await blocking([Self.meta]) {
            assertNotRecorded(repo.deleteBook("A"), "deletion")
            for round in 1...2 {
                do {
                    _ = try await sync()
                    XCTFail("\(round): not reported")
                } catch {
                    XCTAssertTrue(error.localizedDescription.contains("無法寫入"), error.localizedDescription)
                }
                XCTAssertEqual(repo.loadCloudSyncConfig().lastSyncErrorCount, 1)
                XCTAssertEqual(downloads, 0)
                try assertBookAIsKept("\(round)")
                XCTAssertEqual(cloud.files["sync_state.json"], recordBefore)
                XCTAssertEqual(cloud.writes, [])
            }
        }
        cloud.onCall = { _, _ in }
        try await assertSyncs("written again")
        try assertBookAIsKept("written again")
    }

    /// Without book files, as when a book is opened.
    func testASyncWithoutBookFilesKeepsTheBookWhoseDeletionCouldNotBeRecorded() async throws {
        try await syncedShelf()
        try await blocking([Self.meta]) { assertNotRecorded(repo.deleteBook("A"), "deletion") }
        for syncsBookFiles in [false, false, true] {
            let report = try await sync { $0.syncBookFiles = syncsBookFiles }
            XCTAssertEqual(report.errors, [])
            try assertBookAIsKept("book files: \(syncsBookFiles)")
        }
    }

    // MARK: - Deleting a book on a full disk

    private var extractedPages: URL {
        FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("cbr_cache/A")
    }

    private func extractPages() throws {
        try FileManager.default.createDirectory(at: extractedPages, withIntermediateDirectories: true)
        try text("page").write(to: extractedPages.appendingPathComponent("page_00000.jpg"))
    }

    /// The same files as `repo`, but deletions can only be recorded if `canWrite` allows it.
    private func repository(canWrite: @escaping () -> Bool) -> AppRepository {
        AppRepository(stateWriter: { data, url in
            if url.lastPathComponent == Self.meta && !canWrite() { throw CocoaError(.fileWriteOutOfSpace) }
            try data.write(to: url, options: .atomic)
        })
    }

    func testTheExtractedPagesOfABookMakeRoomToRecordItsDeletion() async throws {
        for ids in [["A"], ["A", "keep"]] as [Set<String>] {
            let label = "\(ids.sorted())"
            try await syncedShelf()
            try extractPages()
            let pages = extractedPages
            let bookFile = bookURL("A")
            var attempts = 0
            let full = repository {
                attempts += 1
                XCTAssertTrue(FileManager.default.fileExists(atPath: bookFile.path), "\(label): deleted before it is recorded")
                return !FileManager.default.fileExists(atPath: pages.path)
            }
            XCTAssertNoThrow(try full.deleteBooks(ids).get(), label)
            XCTAssertEqual(attempts, 2, label)
            XCTAssertEqual(Set(repo.loadDeletedBookTombstones().map(\.id)), ids, label)
            XCTAssertEqual(shelfIds(), Set(["A", "keep"]).subtracting(ids), label)
            try await assertSyncs(label)
            XCTAssertEqual(try recordedIds("books"), Set(["A", "keep"]).subtracting(ids), label)
            XCTAssertEqual(cloud.deletions.count, ids.count, label)
        }
    }

    func testABookIsKeptIfItsExtractedPagesDoNotMakeEnoughRoom() async throws {
        try await syncedShelf()
        try extractPages()
        var attempts = 0
        let full = repository {
            attempts += 1
            return false
        }
        assertNotRecorded(full.deleteBook("A"), "full")
        XCTAssertEqual(attempts, 2)
        XCTAssertFalse(FileManager.default.fileExists(atPath: extractedPages.path), "can be extracted again")
        try assertBookAIsKept("full")
        try await assertSyncs("full")
        try assertBookAIsKept("full, after a sync")
    }

    /// Nothing can bring the book back, and deleting it is how the user makes room.
    func testWithoutACloudBooksAndBookmarksAreDeletedEvenIfThatCannotBeRecorded() async throws {
        try await syncedShelf()
        repo.saveCloudSyncConfig(CloudSyncConfig())
        try await blocking([Self.meta]) { XCTAssertNoThrow(try repo.deleteBookmarks(["mark"]).get()) }
        XCTAssertEqual(bookmarkIds(), [])
        XCTAssertEqual(shelfIds(), ["A", "keep"])
        try await blocking([Self.meta]) { XCTAssertNoThrow(try repo.deleteBook("A").get()) }
        XCTAssertEqual(shelfIds(), ["keep"])
        XCTAssertFalse(FileManager.default.fileExists(atPath: bookURL("A").path))
        XCTAssertEqual(cloud.deletions, [])
    }

    /// It is still recorded if deleting the book makes room, because a cloud may be set up later.
    func testWithoutACloudADeletionIsRecordedOnceTheBookHasMadeRoom() async throws {
        try await syncedShelf()
        repo.saveCloudSyncConfig(CloudSyncConfig())
        let bookFile = bookURL("A")
        let full = repository { !FileManager.default.fileExists(atPath: bookFile.path) }
        XCTAssertNoThrow(try full.deleteBook("A").get())
        XCTAssertEqual(shelfIds(), ["keep"])
        XCTAssertEqual(repo.loadDeletedBookTombstones().map(\.id), ["A"])
        XCTAssertEqual(repo.loadDeletedBookmarkIds(), ["mark"])
    }

    /// The user may switch back to a cloud that is signed in but not the selected one.
    func testACloudThatIsNotSelectedAlsoNeedsTheRecord() async throws {
        try await syncedShelf()
        var config = CloudSyncConfig()
        config.googleDrive.refreshToken = "test"
        XCTAssertFalse(config.isActiveProviderConfigured)
        repo.saveCloudSyncConfig(config)
        try await blocking([Self.meta]) {
            assertNotRecorded(repo.deleteBook("A"), "book")
            assertNotRecorded(repo.deleteBookmarks(["mark"]), "bookmark")
        }
        try assertBookAIsKept("not selected")
    }

    /// The deletion is recorded, and that is enough.
    func testADeletionThatOnlyTheShelfOrTheBookmarksMissIsCompletedByTheNextSync() async throws {
        for file in [Self.shelf, Self.bookmarks] {
            try await syncedShelf()
            try await blocking([file]) { repo.deleteBook("A") }
            XCTAssertEqual(shelfIds(), ["keep"], file)
            try await assertSyncs(file)
            try assertBookAIsGoneEverywhere(file)
        }
    }

    /// The app is closed after the deletion is recorded, but before anything is deleted.
    func testADeletionThatIsOnlyRecordedIsCompletedByTheNextSync() async throws {
        try await syncedShelf()
        repo.saveDeletedBookTombstones([
            DeletedBookTombstone(id: "A", remoteFileName: "A.txt", deletedAtMs: BookItem.nowMs())
        ])
        XCTAssertEqual(shelfIds(), ["A", "keep"])
        try await assertSyncs("reopened")
        try assertBookAIsGoneEverywhere("reopened")
    }

    /// Nobody deleted this book in the app, so the cloud still has it.
    func testABookWhoseFileIsMissingIsDownloadedAgain() async throws {
        try await syncedShelf()
        try FileManager.default.removeItem(at: bookURL("A"))
        XCTAssertEqual(shelfIds(), ["keep"])
        try await assertSyncs("missing")
        try assertBookAIsKept("missing")
    }

    // MARK: - Changes made while a sync is running

    /// The answers of the cloud during a sync that transfers no book files. After the last one, the result has been saved.
    private nonisolated static let answers = [
        "ensureRootFolder", "downloadBytes sync_state.json", "listFiles books", "uploadBytes sync_state.json"
    ]

    /// One sync during which the user does `change`, as soon as the cloud has answered `call`.
    private func syncs(_ call: String, during change: @escaping () -> Void) async throws {
        var isChanged = false
        cloud.onCall = { answered, isDone in
            guard isDone, !isChanged, answered == call else { return }
            isChanged = true
            change()
        }
        try await assertSyncs("during \(call)")
        cloud.onCall = { _, _ in }
        XCTAssertTrue(isChanged, call)
    }

    /// Changes the record of book A in the cloud, as another device would.
    private func changeRecordOfBookA(_ changes: [String: Any]) throws {
        var state = try record()
        state["books"] = try XCTUnwrap(state["books"] as? [[String: Any]]).map { book in
            book["id"] as? String == "A" ? book.merging(changes) { $1 } : book
        }
        cloud.files["sync_state.json"] = try JSONSerialization.data(withJSONObject: state)
    }

    /// Takes "keep" off this device without deleting it, so that the next sync downloads it.
    private func forgetBookKeep() throws {
        try FileManager.default.removeItem(at: bookURL("keep"))
        repo.saveBooks(repo.loadBooks())
        XCTAssertEqual(shelfIds(), ["A"])
    }

    func testABookDeletedDuringASyncStaysDeleted() async throws {
        let repo = self.repo
        for call in Self.answers {
            try await syncedShelf()
            try await syncs(call) { repo.deleteBook("A") }
            XCTAssertEqual(shelfIds(), ["keep"], call)
            XCTAssertEqual(bookmarkIds(), [], call)
            XCTAssertEqual(repo.loadDeletedBookTombstones().map(\.id), ["A"], call)
            for round in 1...2 {
                try await assertSyncs("\(call) \(round)")
                try assertBookAIsGoneEverywhere("\(call) \(round)")
            }
        }
    }

    func testABookmarkAddedDuringASyncIsKept() async throws {
        let repo = self.repo
        let new = bookmark("new")
        for call in Self.answers {
            try await syncedShelf()
            try await syncs(call) { repo.addBookmark(new) }
            XCTAssertEqual(bookmarkIds(), ["mark", "new"], call)
            try await assertSyncs(call)
            XCTAssertEqual(bookmarkIds(), ["mark", "new"], call)
            XCTAssertEqual(try recordedIds("bookmarks"), ["mark", "new"], call)
        }
    }

    /// The extension records are in a file of their own, which is merged earlier in the sync.
    func testTheRereadBeforeSavingDoesNotCoverTheExtensionRecords() async throws {
        try await syncedShelf()
        _ = try await sync { $0.syncExtensions = true }
        let (cloud, repo, extensions, new) = (self.cloud, self.repo, self.extensions, bookmark("new"))
        _ = try await CloudSyncManager(repository: repo, clientFactory: { _ in cloud }).syncNow(
            config: config { $0.syncExtensions = true },
            onConfigUpdated: { _ in },
            onProgress: { message in
                guard message == "正在合併書籤資料…" else { return }
                await MainActor.run {
                    repo.addBookmark(new)
                    extensions.togglePinSource("test-new")
                }
            }
        )
        XCTAssertEqual(try recordedIds("bookmarks"), ["mark", "new"])
        let backup = try XCTUnwrap(try record()["extensionsBackup"] as? [String: Any])
        let browse = try XCTUnwrap(backup["sourceBrowse"] as? [String: Any])
        XCTAssertNil((browse["pinnedSources"] as? [String: Any])?["test-new"])
        XCTAssertTrue(extensions.pinnedSourceIds.contains("test-new"))
    }

    func testABookmarkDeletedDuringASyncStaysDeleted() async throws {
        let repo = self.repo
        for call in Self.answers {
            try await syncedShelf()
            try await syncs(call) { repo.deleteBookmarks(["mark"]) }
            XCTAssertEqual(bookmarkIds(), [], call)
            try await assertSyncs(call)
            XCTAssertEqual(bookmarkIds(), [], call)
            XCTAssertEqual(try recordedIds("bookmarks"), [], call)
        }
    }

    func testProgressMadeDuringASyncIsKept() async throws {
        let repo = self.repo
        for call in Self.answers {
            try await syncedShelf()
            // Another device has read less recently than the user does now.
            try changeRecordOfBookA(["readingProgress": 0.2, "lastReadTime": 2000])
            try await syncs(call) {
                repo.updateBookProgress(bookId: "A", chapterIndex: 0, charOffset: 50, progressFraction: 0.5)
            }
            for round in 0...1 {
                XCTAssertEqual(book("A")?.readingProgress, 0.5, "\(call) \(round)")
                XCTAssertEqual(book("A")?.lastCharOffset, 50, "\(call) \(round)")
                try await assertSyncs(call)
            }
            let recorded = try XCTUnwrap(record()["books"] as? [[String: Any]]).first { $0["id"] as? String == "A" }
            XCTAssertEqual((recorded?["readingProgress"] as? NSNumber)?.floatValue, 0.5, call)
        }
    }

    func testAFolderCreatedDuringASyncIsKept() async throws {
        let repo = self.repo
        for call in Self.answers {
            try await syncedShelf()
            try await syncs(call) { repo.createFolder("新") }
            XCTAssertEqual(repo.loadSavedFolders(), ["新"], call)
            try await assertSyncs(call)
            XCTAssertEqual(repo.loadSavedFolders(), ["新"], call)
            XCTAssertEqual(Set(try XCTUnwrap(record()["folderTimestamps"] as? [String: Any]).keys), ["新"], call)
        }
    }

    func testAFolderRenamedDuringASyncStaysRenamed() async throws {
        let repo = self.repo
        for call in Self.answers {
            try await syncedShelf(folder: "舊")
            try await syncs(call) { repo.renameFolder(oldFolderPath: "舊", newSegmentName: "新") }
            for round in 0...1 {
                XCTAssertEqual(book("A")?.folderPath, "新", "\(call) \(round)")
                XCTAssertEqual(repo.loadSavedFolders(), ["新"], "\(call) \(round)")
                try await assertSyncs(call)
            }
        }
    }

    func testABookImportedDuringASyncIsKeptAndThenUploaded() async throws {
        let repo = self.repo
        for call in Self.answers {
            try await syncedShelf()
            let content = text("新書")
            var new = BookItem(id: "new", title: "新書", format: .TXT, localPath: "Books/new.txt")
            new.contentHash = repo.fingerprint(of: content)
            let file = bookURL("new")
            try await syncs(call) {
                try? content.write(to: file)
                repo.saveBooks([new] + repo.loadBooks())
            }
            XCTAssertEqual(shelfIds(), ["A", "keep", "new"], call)
            try await assertSyncs(call)
            XCTAssertEqual(shelfIds(), ["A", "keep", "new"], call)
            XCTAssertEqual(cloud.files["books/new.txt"], content, call)
        }
    }

    func testOnlineWorksChangedDuringASyncStayChanged() async throws {
        let (repo, work) = (self.repo, self.work)
        for call in Self.answers {
            try await syncedShelf()
            try await syncs(call) {
                _ = OnlineLibraryStore.shared.setInShelf(work: work, inShelf: true, repository: repo)
            }
            XCTAssertTrue(shelfIds().contains(work.bookId), call)
            try await assertSyncs(call)
            XCTAssertTrue(shelfIds().contains(work.bookId), call)

            try await syncs(call) { repo.deleteBook(work.bookId) }
            XCTAssertFalse(shelfIds().contains(work.bookId), call)
            try await assertSyncs(call)
            XCTAssertFalse(shelfIds().contains(work.bookId), call)
        }
    }

    /// What the sync brings from the cloud and what the user does meanwhile both count.
    func testASyncStillAppliesTheCloudWhenTheUserChangesSomethingElse() async throws {
        let repo = self.repo
        try await syncedShelf()
        try changeRecordOfBookA(["readingProgress": 0.7, "lastReadTime": 2000])
        try forgetBookKeep()
        let new = bookmark("new")
        try await syncs("downloadFile books/keep.txt") { repo.addBookmark(new) }
        XCTAssertEqual(shelfIds(), ["A", "keep"])
        XCTAssertEqual(try Data(contentsOf: bookURL("keep")), text("keep"))
        XCTAssertEqual(book("A")?.readingProgress, 0.7)
        XCTAssertEqual(bookmarkIds(), ["mark", "new"])
        XCTAssertEqual(try recordedIds("bookmarks"), ["mark", "new"])
    }

    func testABookDeletedWhileAnotherIsDownloadedStaysDeletedAndTheOtherArrives() async throws {
        let repo = self.repo
        try await syncedShelf()
        try forgetBookKeep()
        try await syncs("downloadFile books/keep.txt") { repo.deleteBook("A") }
        for round in 0...1 {
            try assertBookAIsGoneEverywhere("\(round)")
            try await assertSyncs("\(round)")
        }
    }

    /// The downloaded file must not stay behind without an entry on the shelf.
    func testABookDeletedWhileItsFileIsRepairedLeavesNoFile() async throws {
        let repo = self.repo
        try await syncedShelf()
        try text("A").prefix(100).write(to: bookURL("A"))
        try await syncs("downloadFile books/A.txt") { repo.deleteBook("A") }
        for round in 0...1 {
            try assertBookAIsGoneEverywhere("\(round)")
            try await assertSyncs("\(round)")
        }
    }

    /// The sync gives this device's copy of a book the id it has in the cloud. The reader still uses the old one.
    func testABookmarkAddedWhileItsBookGetsItsIdFromTheCloudIsKept() async throws {
        let repo = self.repo
        try await syncedShelf()
        try FileManager.default.moveItem(at: bookURL("A"), to: bookURL("old"))
        var old = try XCTUnwrap(repo.loadBooks().first)
        old.id = "old"
        old.localPath = "Books/old.txt"
        old.sourceFileName = "A.txt"
        old.contentHash = repo.fingerprint(of: text("A"))
        repo.saveBooks([old] + repo.loadBooks())
        var new = bookmark("new")
        new.bookId = "old"
        let added = new
        try await syncs("listFiles books") { repo.addBookmark(added) }
        XCTAssertEqual(shelfIds(), ["A", "keep"])
        XCTAssertEqual(Set(repo.loadBookmarksForBook("A").map(\.id)), ["mark", "new"])
    }

    // MARK: - Bookmarks

    func testABookmarkIsKeptIfItsDeletionCannotBeRecorded() async throws {
        try await syncedShelf()
        try await blocking([Self.meta]) { assertNotRecorded(repo.deleteBookmarks(["mark"]), "bookmark") }
        XCTAssertEqual(bookmarkIds(), ["mark"])
        try await assertSyncs("bookmark")
        XCTAssertEqual(bookmarkIds(), ["mark"])

        XCTAssertNoThrow(try repo.deleteBookmarks(["mark"]).get())
        try await assertSyncs("again")
        XCTAssertEqual(bookmarkIds(), [])
        XCTAssertEqual(try recordedIds("bookmarks"), [])
    }

    func testABookmarkWhoseDeletionIsRecordedIsDeletedByTheNextSync() async throws {
        try await syncedShelf()
        try await blocking([Self.bookmarks]) { XCTAssertNoThrow(try repo.deleteBookmarks(["mark"]).get()) }
        XCTAssertEqual(bookmarkIds(), ["mark"], "still shown")
        try await assertSyncs("bookmark")
        XCTAssertEqual(bookmarkIds(), [])
        XCTAssertEqual(try recordedIds("bookmarks"), [])
    }

    func testANewBookmarkThatCannotBeWrittenIsReported() async throws {
        try await syncedShelf()
        try await blocking([Self.bookmarks]) { assertNotSaved(repo.addBookmark(bookmark("new"))) }
        try await assertSyncs("bookmark")
        XCTAssertEqual(bookmarkIds(), ["mark"])
        XCTAssertEqual(try recordedIds("bookmarks"), ["mark"])

        assertSaved(repo.addBookmark(bookmark("new")))
        XCTAssertEqual(bookmarkIds(), ["mark", "new"])
    }

    // MARK: - Progress, status, tags and folders

    /// Not reported on purpose: turning the next page saves the progress again.
    func testKnownDefectProgressThatCannotBeWrittenIsLost() async throws {
        let repo = self.repo
        let changes: [(String, () -> Void)] = [
            ("text progress", { repo.updateBookProgress(bookId: "A", chapterIndex: 0, charOffset: 50, progressFraction: 0.5) }),
            ("page progress", { repo.updateVisualBookProgress(bookId: "A", pageIndex: 3, progressFraction: 0.5) })
        ]
        for (label, change) in changes {
            try await syncedShelf()
            let before = try XCTUnwrap(book("A"), label)
            try await blocking([Self.shelf]) { change() }
            XCTAssertEqual(book("A"), before, label)
            try await assertSyncs(label)
            XCTAssertEqual(book("A"), before, "\(label), after a sync")

            change()
            XCTAssertNotEqual(book("A"), before, "\(label), written")
        }
    }

    func testChangesToABookThatCannotBeWrittenAreReported() async throws {
        let repo = self.repo
        let changes: [(String, () -> Result<Void, Error>)] = [
            ("read", { repo.setBookReadStatus(bookId: "A", isRead: true) }),
            ("read, several", { repo.setBooksReadStatus(["A", "keep"], isRead: true) }),
            ("tags", { repo.updateBookTags(bookId: "A", newTags: ["標籤"]) }),
            ("tags, several", { repo.addTagsToBooks(["A", "keep"], tagsToAdd: ["標籤"]) }),
            ("content type", { repo.updateBookContentType(bookId: "A", newType: .COMIC) })
        ]
        for (label, change) in changes {
            try await syncedShelf()
            let before = try XCTUnwrap(book("A"), label)
            try await blocking([Self.shelf]) { assertNotSaved(change(), label) }
            XCTAssertEqual(book("A"), before, label)
            try await assertSyncs(label)
            XCTAssertEqual(book("A"), before, "\(label), after a sync")

            assertSaved(change(), label)
            XCTAssertNotEqual(book("A"), before, "\(label), written")
        }
        assertSaved(repo.addTagsToBooks(["A"], tagsToAdd: ["標籤"]))
        try await blocking([Self.shelf]) { assertNotSaved(repo.removeTagsFromBooks(["A"], tagsToRemove: ["標籤"])) }
        XCTAssertEqual(book("A")?.tags, ["標籤"])
        assertSaved(repo.removeTagsFromBooks(["A"], tagsToRemove: ["標籤"]))
        XCTAssertEqual(book("A")?.tags, [])
    }

    func testANewFolderThatCannotBeWrittenIsReported() async throws {
        try await syncedShelf()
        try await blocking([Self.meta]) { assertNotSaved(repo.createFolder("新")) }
        XCTAssertEqual(repo.loadSavedFolders(), [])
        try await assertSyncs("folder")
        XCTAssertEqual(repo.loadSavedFolders(), [])

        XCTAssertEqual(try repo.createFolder("新").get(), "新")
        XCTAssertEqual(repo.loadSavedFolders(), ["新"])
    }

    func testMovingABookThatCannotBeWrittenIsReportedAndLeavesNoEmptyFolder() async throws {
        try await syncedShelf()
        try await blocking([Self.shelf]) { assertNotSaved(repo.moveBooksToFolder(["A"], targetFolderPath: "新")) }
        try await assertSyncs("move")
        XCTAssertEqual(book("A")?.folderPath, "")
        XCTAssertEqual(repo.loadSavedFolders(), [])

        assertSaved(repo.moveBooksToFolder(["A"], targetFolderPath: "新"))
        XCTAssertEqual(book("A")?.folderPath, "新")
        assertSaved(repo.moveBooksToFolder(["A"], targetFolderPath: ""))
        XCTAssertEqual(book("A")?.folderPath, "")
    }

    /// The folder still exists, because the book is in it.
    func testABookIsMovedEvenIfTheFoldersCannotBeWritten() async throws {
        try await syncedShelf()
        try await blocking([Self.meta]) { assertNotSaved(repo.moveBooksToFolder(["A"], targetFolderPath: "新")) }
        try await assertSyncs("move")
        XCTAssertEqual(book("A")?.folderPath, "新")
        XCTAssertEqual(repo.loadSavedFolders(), ["新"])
    }

    /// Otherwise an empty folder stays behind: the old one, or the new one.
    func testAFolderAndItsBooksStayAsTheyAreIfEitherCannotBeWritten() async throws {
        let repo = self.repo
        let actions: [(String, () -> Result<Void, Error>)] = [
            ("rename", { repo.renameFolder(oldFolderPath: "舊", newSegmentName: "新").map { _ in } }),
            ("move", { repo.moveFolder(oldFolderPath: "舊", newParentFolderPath: "上").map { _ in } }),
            ("dissolve", { repo.deleteFolder("舊", deleteBooksInside: false) })
        ]
        for (name, action) in actions {
            for file in [Self.meta, Self.shelf] {
                let label = "\(name), \(file)"
                try await syncedShelf(folder: "舊")
                try await blocking([file]) { assertNotSaved(action(), label) }
                for round in 1...2 {
                    XCTAssertEqual(book("A")?.folderPath, "舊", "\(label) \(round)")
                    XCTAssertEqual(repo.loadSavedFolders(), ["舊"], "\(label) \(round)")
                    try await assertSyncs(label)
                }
            }
        }
    }

    func testChangingAFolderReturnsItsNewPath() async throws {
        try await syncedShelf(folder: "舊")
        XCTAssertEqual(try repo.renameFolder(oldFolderPath: "舊", newSegmentName: "新").get(), "新")
        XCTAssertEqual(try repo.moveFolder(oldFolderPath: "新", newParentFolderPath: "上").get(), "上/新")
        XCTAssertEqual(try repo.moveFolder(oldFolderPath: "上/新", newParentFolderPath: "上").get(), "上/新", "unchanged")
        XCTAssertEqual(book("A")?.folderPath, "上/新")
        assertSaved(repo.deleteFolder("上/新", deleteBooksInside: false))
        XCTAssertEqual(book("A")?.folderPath, "上")
    }

    func testAFolderIsKeptWithItsBooksIfTheirDeletionCannotBeRecorded() async throws {
        try await syncedShelf(folder: "舊")
        try await blocking([Self.meta]) {
            assertNotRecorded(repo.deleteFolder("舊", deleteBooksInside: true), "folder")
        }
        for label in ["folder", "folder, after a sync"] {
            try assertBookAIsKept(label)
            XCTAssertEqual(book("A")?.folderPath, "舊", label)
            XCTAssertEqual(repo.loadSavedFolders(), ["舊"], label)
            try await assertSyncs(label)
        }

        XCTAssertNoThrow(try repo.deleteFolder("舊", deleteBooksInside: true).get())
        try await assertSyncs("again")
        XCTAssertEqual(shelfIds(), [])
        XCTAssertEqual(repo.loadSavedFolders(), [])
        XCTAssertEqual(try recordedIds("books"), [])
    }

    /// Like a book: first the extracted pages make room, and without a cloud the books make it.
    func testAFolderIsDeletedOnceThereIsRoomForItsRecord() async throws {
        let bookFile = bookURL("A")
        for hasCloud in [true, false] {
            let label = "cloud: \(hasCloud)"
            try await syncedShelf(folder: "舊")
            try extractPages()
            if !hasCloud { repo.saveCloudSyncConfig(CloudSyncConfig()) }
            let blocker = hasCloud ? extractedPages : bookFile
            let full = repository { !FileManager.default.fileExists(atPath: blocker.path) }
            XCTAssertNoThrow(try full.deleteFolder("舊", deleteBooksInside: true).get(), label)
            XCTAssertEqual(shelfIds(), [], label)
            XCTAssertEqual(repo.loadSavedFolders(), [], label)
            XCTAssertEqual(Set(repo.loadDeletedBookTombstones().map(\.id)), ["A", "keep"], label)
        }
    }

    /// The user may want to keep an empty folder, and nothing tells it apart from one that was made empty on purpose.
    func testAFolderStaysWhenItsLastBookIsDeletedOrMovedAway() async throws {
        let repo = self.repo
        let actions: [(String, () -> Void)] = [
            ("delete", { repo.deleteBooks(["A", "keep"]) }),
            ("move", { repo.moveBooksToFolder(["A", "keep"], targetFolderPath: "") })
        ]
        for (label, action) in actions {
            try await syncedShelf(folder: "舊")
            action()
            for round in 1...2 {
                try await assertSyncs("\(label) \(round)")
                XCTAssertEqual(repo.loadSavedFolders(), ["舊"], "\(label) \(round)")
            }
            repo.deleteFolder("舊", deleteBooksInside: true)
            for round in 1...2 {
                try await assertSyncs("\(label) \(round), folder deleted")
                XCTAssertEqual(repo.loadSavedFolders(), [], "\(label) \(round), folder deleted")
            }
        }
    }

    // MARK: - Settings

    /// The font size in the record of this device in the cloud.
    private func recordedFontSize() throws -> Float? {
        let profiles = try record()["deviceSettingsProfiles"] as? [String: Any]
        let profile = profiles?[repo.getDeviceSettingsIdentity().deviceId] as? [String: Any]
        return ((profile?["settings"] as? [String: Any])?["fontSizeSp"] as? NSNumber)?.floatValue
    }

    func testReaderSettingsThatCannotBeWrittenAreReported() async throws {
        try await syncedShelf()
        var changed = ReaderSettings()
        repo.saveSettings(changed)
        let before = changed.fontSizeSp
        changed.fontSizeSp = before + 3
        try await blocking([Self.settings]) { assertNotSaved(repo.saveSettings(changed)) }
        let report = try await sync { $0.syncReaderSettings = true }
        XCTAssertEqual(report.errors, [])
        XCTAssertEqual(repo.loadSettings().fontSizeSp, before)
        XCTAssertEqual(try recordedFontSize(), before)

        assertSaved(repo.saveSettings(changed))
        XCTAssertEqual(repo.loadSettings().fontSizeSp, before + 3)
    }

    /// Only the time of the change is lost. The settings are kept, here and in the cloud.
    func testReaderSettingsWhoseTimeCannotBeWrittenAreKept() async throws {
        try await syncedShelf()
        var changed = ReaderSettings()
        repo.saveSettings(changed)
        _ = try await sync { $0.syncReaderSettings = true }
        changed.fontSizeSp += 3
        try await blocking([Self.meta]) { assertSaved(repo.saveSettings(changed)) }
        let report = try await sync { $0.syncReaderSettings = true }
        XCTAssertEqual(report.errors, [])
        XCTAssertEqual(repo.loadSettings().fontSizeSp, changed.fontSizeSp)
        XCTAssertEqual(try recordedFontSize(), changed.fontSizeSp)
    }

    /// A sync reads the configuration from this file, so it would use the old one.
    func testASyncWithAConfigurationThatCannotBeWrittenIsNotStarted() async throws {
        SaveNotice.shared.hide()
        defer { SaveNotice.shared.hide() }
        let stored = CloudSyncConfig()
        repo.saveCloudSyncConfig(stored)
        let changed = config { $0.webDav.serverUrl = "https://new.example.com" }
        try await blocking([Self.syncConfig]) {
            assertNotSaved(repo.saveCloudSyncConfig(changed))
            CloudSyncCoordinator.shared.startManualSync(config: changed)
            XCTAssertFalse(CloudSyncCoordinator.shared.isSyncing)
            XCTAssertTrue(SaveNotice.shared.isShowing)
        }
        XCTAssertEqual(repo.loadCloudSyncConfig(), stored)
    }

    // MARK: - The notice

    func testOnlyAFailureShowsTheNotice() {
        let notice = SaveNotice.shared
        notice.hide()
        defer { notice.hide() }
        XCTAssertEqual(SaveNotice.text, "沒有存到，請確認儲存空間")
        XCTAssertTrue(notice.check(Result<Void, Error>.success(())))
        XCTAssertFalse(notice.isShowing)
        XCTAssertFalse(notice.check(Result<String, Error>.failure(CocoaError(.fileWriteOutOfSpace))))
        XCTAssertTrue(notice.isShowing)
        XCTAssertTrue(notice.check(Result<Void, Error>.success(())))
        XCTAssertTrue(notice.isShowing, "another save does not hide it")
    }

    // MARK: - Fonts

    func testAFontThatCannotBeCopiedIsReportedAndLeavesTheOldOne() throws {
        let fm = FileManager.default
        let fonts = FontManager.publicFontsDirectory
        let name = "test-\(UUID().uuidString).ttf"
        let dir = fm.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try fm.createDirectory(at: dir, withIntermediateDirectories: true)
        let source = dir.appendingPathComponent(name)
        let installed = fonts.appendingPathComponent(name)
        defer {
            try? fm.setAttributes([.immutable: false], ofItemAtPath: fonts.path)
            try? fm.removeItem(at: dir)
            try? fm.removeItem(at: installed)
        }
        func assertImport(_ imported: Int, _ failed: Int, _ label: String) {
            let result = FontManager.importFontFiles([source])
            XCTAssertEqual(result.imported, imported, label)
            XCTAssertEqual(result.failed, failed, label)
        }
        let filesBefore = Set(try fm.contentsOfDirectory(atPath: fonts.path))
        try Data("old".utf8).write(to: source)
        assertImport(1, 0, "new")
        XCTAssertEqual(try Data(contentsOf: installed), Data("old".utf8))

        try fm.removeItem(at: source)
        assertImport(0, 1, "unreadable")
        XCTAssertEqual(try? Data(contentsOf: installed), Data("old".utf8), "unreadable")

        try Data("new".utf8).write(to: source)
        try fm.setAttributes([.immutable: true], ofItemAtPath: fonts.path)
        assertImport(0, 1, "not writable")
        try fm.setAttributes([.immutable: false], ofItemAtPath: fonts.path)
        XCTAssertEqual(try? Data(contentsOf: installed), Data("old".utf8), "not writable")

        assertImport(1, 0, "replaced")
        XCTAssertEqual(try Data(contentsOf: installed), Data("new".utf8))
        XCTAssertEqual(Set(try fm.contentsOfDirectory(atPath: fonts.path)), filesBefore.union([name]))
    }

    // MARK: - Importing books

    private func importBook(_ content: Data) async throws -> BatchImportResult {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let file = dir.appendingPathComponent("新書.txt")
        try content.write(to: file)
        return await repo.importBooksFromURLs([file]) { _, _, _ in }
    }

    private func coverFiles() -> Set<String> {
        Set((try? FileManager.default.contentsOfDirectory(atPath: repo.coversDir.path)) ?? [])
    }

    /// A book that comes with a cover.
    private func pdf() -> Data {
        UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: 200, height: 300)).pdfData { context in
            context.beginPage()
            UIColor.red.setFill()
            context.fill(CGRect(x: 20, y: 20, width: 100, height: 100))
        }
    }

    private func temporaryFolder(_ files: [String: Data]) throws -> URL {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        for (name, content) in files { try content.write(to: dir.appendingPathComponent(name)) }
        return dir
    }

    private func assertOnlyTheSyncedBooksAreHere(files: Set<String>, covers: Set<String>) {
        XCTAssertEqual(shelfIds(), ["A", "keep"])
        XCTAssertEqual(bookFiles(), files, "book files")
        XCTAssertEqual(coverFiles(), covers, "covers")
    }

    func testAnImportedBookThatCannotBePutOnTheShelfFailsAndLeavesNothingBehind() async throws {
        try await syncedShelf()
        let (files, covers) = (bookFiles(), coverFiles())
        let content = ["一.txt": text("一"), "二.pdf": pdf(), "三.txt": text("三"), "四.txt": text("四")]
        let dir = try temporaryFolder(content)
        defer { try? FileManager.default.removeItem(at: dir) }
        let sources = content.keys.sorted().map { dir.appendingPathComponent($0) }

        try await blocking([Self.shelf]) {
            let result = await repo.importBooksFromURLs(sources) { _, _, _ in }
            XCTAssertEqual(result.importedCount, 0)
            XCTAssertEqual(result.failedCount, 4)
            XCTAssertTrue(result.shelfNotSaved)
            XCTAssertNil(result.lastImportedTitle)
        }
        assertOnlyTheSyncedBooksAreHere(files: files, covers: covers)
        for (name, data) in content {
            XCTAssertEqual(try Data(contentsOf: dir.appendingPathComponent(name)), data, "\(name) of the user was touched")
        }
        try await assertSyncs("after the failure")
        XCTAssertEqual(cloud.writes.filter { $0.hasPrefix("uploadFile") }, [])
        XCTAssertEqual(cloud.deletions, [])

        let again = await repo.importBooksFromURLs(sources) { _, _, _ in }
        XCTAssertEqual(again.importedCount, 4)
        XCTAssertEqual(again.failedCount, 0)
        XCTAssertFalse(again.shelfNotSaved)
        XCTAssertEqual(shelfIds().count, 6)
        XCTAssertEqual(bookFiles().subtracting(files).count, 4)
        XCTAssertEqual(coverFiles().subtracting(covers).count, 1, "the PDF has a cover")
        for file in coverFiles().subtracting(covers) {
            try? FileManager.default.removeItem(at: repo.coversDir.appendingPathComponent(file))
        }
    }

    func testAnImportedFolderThatCannotBePutOnTheShelfFailsAndLeavesNothingBehind() async throws {
        try await syncedShelf()
        let (files, covers) = (bookFiles(), coverFiles())
        let dir = try temporaryFolder(["一.txt": text("一"), "二.txt": text("二")])
        defer { try? FileManager.default.removeItem(at: dir) }
        try await blocking([Self.shelf]) {
            let result = await repo.importBooksFromFolderURL(dir) { _, _, _ in }
            XCTAssertEqual(result.importedCount, 0)
            XCTAssertEqual(result.failedCount, 2)
            XCTAssertTrue(result.shelfNotSaved)
        }
        assertOnlyTheSyncedBooksAreHere(files: files, covers: covers)
        XCTAssertEqual(repo.loadSavedFolders(), [])
        XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath: dir.path).count, 2)

        let again = await repo.importBooksFromFolderURL(dir) { _, _, _ in }
        XCTAssertEqual(again.importedCount, 2)
        XCTAssertEqual(shelfIds().count, 4)
    }

    /// This import moves the file, so it has to go back to where the user put it.
    func testAFileDroppedIntoTheAppFolderGoesBackIfItCannotBePutOnTheShelf() async throws {
        try await syncedShelf()
        let (files, covers) = (bookFiles(), coverFiles())
        let dropped = repo.documentsDir.appendingPathComponent("放進來的書.txt")
        defer { try? FileManager.default.removeItem(at: dropped) }
        try text("放進來的書").write(to: dropped)
        try await blocking([Self.shelf]) {
            for round in 1...2 {
                let result = await repo.scanDroppedFilesInDocuments()
                XCTAssertEqual(result.importedCount, 0, "\(round)")
                XCTAssertEqual(result.failedCount, 1, "\(round)")
                XCTAssertTrue(result.shelfNotSaved, "\(round)")
                XCTAssertEqual(try? Data(contentsOf: dropped), text("放進來的書"), "\(round)")
                assertOnlyTheSyncedBooksAreHere(files: files, covers: covers)
            }
        }

        let again = await repo.scanDroppedFilesInDocuments()
        XCTAssertEqual(again.importedCount, 1)
        XCTAssertEqual(again.failedCount, 0)
        XCTAssertFalse(FileManager.default.fileExists(atPath: dropped.path))
        XCTAssertEqual(shelfIds().count, 3)
        XCTAssertEqual(bookFiles().subtracting(files).count, 1)
    }

    /// iOS puts files that are opened with the app in this folder; it can be the only copy, for example after AirDrop.
    func testAFileOpenedWithTheAppGoesBackIfItCannotBePutOnTheShelf() async throws {
        try await syncedShelf()
        let (files, covers) = (bookFiles(), coverFiles())
        let inbox = repo.documentsDir.appendingPathComponent("Inbox", isDirectory: true)
        try FileManager.default.createDirectory(at: inbox, withIntermediateDirectories: true)
        let opened = inbox.appendingPathComponent("開啟的書.txt")
        defer { try? FileManager.default.removeItem(at: opened) }
        try text("開啟的書").write(to: opened)
        try await blocking([Self.shelf]) {
            let result = await repo.importBooksFromURLs([opened]) { _, _, _ in }
            XCTAssertEqual(result.importedCount, 0)
            XCTAssertEqual(result.failedCount, 1)
        }
        assertOnlyTheSyncedBooksAreHere(files: files, covers: covers)
        XCTAssertEqual(try? Data(contentsOf: opened), text("開啟的書"))
    }

    /// The last step of saving a chapter as CBZ. Fetching the pages needs the extension runtime, which tests do not have.
    func testASavedChapterThatCannotBePutOnTheShelfFailsAndLeavesNothingBehind() async throws {
        try await syncedShelf()
        let (files, covers) = (bookFiles(), coverFiles())
        let cover = repo.coversDir.appendingPathComponent("chapter.img")
        let file = repo.booksDir.appendingPathComponent("chapter.cbz")
        defer { try? FileManager.default.removeItem(at: cover) }
        let chapter = BookItem(
            id: "chapter", title: "作品 - 第 1 話", format: .CBZ, contentType: .COMIC,
            localPath: "Books/chapter.cbz", coverPath: "Covers/chapter.img"
        )
        func create() throws {
            try text("chapter").write(to: file)
            try Data("cover".utf8).write(to: cover)
        }
        try create()
        try await blocking([Self.shelf]) {
            XCTAssertThrowsError(try repo.addNewBook(chapter)) { error in
                XCTAssertEqual(ExtensionsModel.describe(error), "沒有存到書架，請確認儲存空間")
            }
        }
        assertOnlyTheSyncedBooksAreHere(files: files, covers: covers)

        try create()
        try repo.addNewBook(chapter)
        XCTAssertEqual(shelfIds(), ["A", "keep", "chapter"])
    }

    /// The failed import must not take back the deletion, or the next sync would download the deleted book again.
    func testAFailedImportOfADeletedBookLeavesItDeleted() async throws {
        try await syncedShelf()
        repo.deleteBook("A")
        try await blocking([Self.shelf]) { _ = try await importBook(text("A")) }
        XCTAssertEqual(repo.loadDeletedBookTombstones().map(\.id), ["A"])
        try await assertSyncs("after the failure")
        try assertBookAIsGoneEverywhere("after the failure")
    }

    /// An import takes a while; what the user does to other books meanwhile must stay.
    func testChangesMadeDuringAnImportAreKept() async throws {
        try await syncedShelf()
        let dir = try temporaryFolder(["一.txt": text("一"), "二.txt": text("二")])
        defer { try? FileManager.default.removeItem(at: dir) }
        let repo = self.repo
        let result = await repo.importBooksFromURLs(["一.txt", "二.txt"].map { dir.appendingPathComponent($0) }) { count, _, _ in
            if count == 2 { repo.updateBookProgress(bookId: "A", chapterIndex: 3, charOffset: 7, progressFraction: 0.5) }
        }
        XCTAssertEqual(result.importedCount, 2)
        XCTAssertEqual(book("A")?.lastChapterIndex, 3)
        XCTAssertEqual(shelfIds().count, 4)
    }

    /// The record that the book was deleted cannot be taken back, but the imported book is newer than it.
    func testABookImportedAgainAfterItsDeletionIsNotDeletedByTheNextSync() async throws {
        try await syncedShelf()
        repo.deleteBook("A")
        try await blocking([Self.meta]) { _ = try await importBook(text("A")) }
        XCTAssertEqual(repo.loadDeletedBookTombstones().map(\.id), ["A"])
        let imported = shelfIds()
        XCTAssertEqual(imported.count, 2)
        for round in 1...2 {
            try await assertSyncs("\(round)")
            XCTAssertEqual(shelfIds(), imported, "\(round)")
            XCTAssertEqual(try recordedIds("books"), imported, "\(round)")
        }
    }

    // MARK: - Extensions

    func testPinningASourceThatCannotBeWrittenIsReportedAndLooksUnchanged() async throws {
        try await syncedShelf()
        extensions.togglePinSource("test-old")
        _ = try await sync { $0.syncExtensions = true }
        for (source, wasPinned) in [("test-new", false), ("test-old", true)] {
            XCTAssertEqual(extensions.pinnedSourceIds.contains(source), wasPinned, source)
            try await blocking([Self.extensionMeta]) { assertNotSaved(extensions.togglePinSource(source), source) }
            XCTAssertEqual(extensions.pinnedSourceIds.contains(source), wasPinned, "\(source) looks changed")
            let report = try await sync { $0.syncExtensions = true }
            XCTAssertEqual(report.errors, [], source)
            XCTAssertEqual(extensions.pinnedSourceIds.contains(source), wasPinned, "\(source) after a sync")

            assertSaved(extensions.togglePinSource(source), source)
            XCTAssertEqual(extensions.pinnedSourceIds.contains(source), !wasPinned, "\(source) written")
        }
    }

    // MARK: - Online works

    private let work = OnlineWorkRecord(sourceId: "1", sourceName: "來源", workUrl: "/work", title: "線上作品")

    private struct OnlineLibraryFile: Decodable {
        var works: [OnlineWorkRecord]
        var deletedWorkKeys: Set<String>
    }

    /// What reopening the app does: it reads the works from the file and makes the shelf agree with them.
    private func reopenOnlineLibrary() throws {
        let file = try JSONDecoder().decode(OnlineLibraryFile.self, from: Data(contentsOf: url(Self.onlineLibrary)))
        OnlineLibraryStore.shared.replaceSyncedState(
            mergedWorks: file.works, mergedDeletedSyncKeys: file.deletedWorkKeys, repository: repo
        )
    }

    @discardableResult
    private func putWorkOnShelf() -> Result<Void, Error> {
        OnlineLibraryStore.shared.setInShelf(work: work, inShelf: true, repository: repo).saved
    }

    /// The app keeps the works in memory, so a sync before it is closed still saves them.
    func testAnOnlineWorkThatCannotBeWrittenIsReported() async throws {
        for syncsFirst in [false, true] {
            let label = "syncs first: \(syncsFirst)"
            try await syncedShelf()
            try await blocking([Self.onlineLibrary]) { assertNotSaved(putWorkOnShelf(), label) }
            XCTAssertTrue(shelfIds().contains(work.bookId), label)
            if syncsFirst { try await assertSyncs(label) }
            try reopenOnlineLibrary()
            XCTAssertEqual(shelfIds().contains(work.bookId), syncsFirst, label)
        }
    }

    /// Deleted from the shelf or from the page of the work. It would come back when the app is reopened.
    func testAnOnlineWorkIsKeptIfItsDeletionCannotBeWritten() async throws {
        let repo = self.repo
        let work = self.work
        let actions: [(String, () -> Result<Void, Error>?)] = [
            ("shelf", { repo.deleteBook(work.bookId) }),
            ("with a book", { repo.deleteBooks([work.bookId, "A"]) }),
            ("page", {
                guard let current = OnlineLibraryStore.shared.getWork(work.workKey) else { return nil }
                return OnlineLibraryStore.shared.setInShelf(work: current, inShelf: false, repository: repo).saved
            })
        ]
        for (label, action) in actions {
            try await syncedShelf()
            putWorkOnShelf()
            try await assertSyncs(label)
            let all: Set<String> = ["A", "keep", work.bookId]
            try await blocking([Self.onlineLibrary]) { assertNotSaved(action(), label) }
            XCTAssertEqual(shelfIds(), all, label)
            try await assertSyncs(label)
            XCTAssertEqual(shelfIds(), all, "\(label), after a sync")
            try reopenOnlineLibrary()
            XCTAssertEqual(shelfIds(), all, "\(label), reopened")

            assertSaved(action(), label)
            for round in 1...2 {
                XCTAssertFalse(shelfIds().contains(work.bookId), "\(label) \(round), written")
                try await assertSyncs("\(label) \(round), written")
                try reopenOnlineLibrary()
            }
        }
    }

    /// So does deleting the folder that the work is in.
    func testAFolderIsKeptIfTheDeletionOfAWorkInItCannotBeWritten() async throws {
        try await syncedShelf(folder: "舊")
        putWorkOnShelf()
        repo.moveBooksToFolder([work.bookId], targetFolderPath: "舊")
        try await blocking([Self.onlineLibrary]) {
            for result in [repo.deleteBook(work.bookId), repo.deleteFolder("舊", deleteBooksInside: true)] {
                guard case .failure(let error) = result else { return XCTFail("not reported") }
                XCTAssertTrue(error.localizedDescription.contains("線上書庫沒有存到"), error.localizedDescription)
            }
        }
        try await assertSyncs("folder")
        try reopenOnlineLibrary()
        XCTAssertEqual(shelfIds(), ["A", "keep", work.bookId])
        XCTAssertEqual(repo.loadSavedFolders(), ["舊"])
    }

    func testChangesToAnOnlineWorkOnTheShelfAreReportedIfTheWorksCannotBeWritten() async throws {
        let repo = self.repo
        let id: Set<String> = [work.bookId]
        let changes: [(String, () -> Result<Void, Error>)] = [
            ("read", { repo.setBooksReadStatus(id, isRead: true) }),
            ("tags", { repo.addTagsToBooks(id, tagsToAdd: ["標籤"]) }),
            ("folder", { repo.moveBooksToFolder(id, targetFolderPath: "新") }),
            ("folder and books", { repo.deleteFolder("新", deleteBooksInside: true) })
        ]
        try await syncedShelf()
        assertSaved(putWorkOnShelf())
        for (label, change) in changes {
            try await blocking([Self.onlineLibrary]) { assertNotSaved(change(), label) }
        }
        XCTAssertTrue(shelfIds().contains(work.bookId), "not deleted")
        XCTAssertEqual(repo.loadSavedFolders(), ["新"])

        // The folder is gone all the same, so the message must not say that it stays as it is.
        try await blocking([Self.onlineLibrary]) {
            XCTAssertThrowsError(try repo.deleteFolder("新", deleteBooksInside: false).get()) {
                XCTAssertTrue($0 is WorkFoldersNotSavedError, "\($0)")
            }
        }
        XCTAssertEqual(book(work.bookId)?.folderPath, "")
        XCTAssertEqual(repo.loadSavedFolders(), [])
    }

    /// Whatever only the shelf misses is put right when the app is reopened.
    func testChangesToOnlineWorksThatOnlyTheShelfMissesAreCompletedWhenTheAppIsReopened() async throws {
        try await syncedShelf()
        try await blocking([Self.shelf]) { putWorkOnShelf() }
        XCTAssertFalse(shelfIds().contains(work.bookId))
        try reopenOnlineLibrary()
        XCTAssertTrue(shelfIds().contains(work.bookId))

        try await blocking([Self.shelf]) { repo.deleteBook(work.bookId) }
        XCTAssertTrue(shelfIds().contains(work.bookId), "still shown")
        try reopenOnlineLibrary()
        XCTAssertFalse(shelfIds().contains(work.bookId))
    }

    func testProgressInAnOnlineWorkThatCannotBeWrittenIsReported() async throws {
        try await syncedShelf()
        putWorkOnShelf()
        try await blocking([Self.onlineLibrary]) {
            assertNotSaved(OnlineLibraryStore.shared.saveChapterProgress(
                workKey: work.workKey, chapterUrl: "/1", pageIndex: 3, pageCount: 10, repository: repo
            )?.saved)
            assertNotSaved(OnlineLibraryStore.shared.setChapterReadStatus(
                workKey: work.workKey, chapterUrl: "/2", read: true, repository: repo
            )?.saved)
        }
        XCTAssertEqual(OnlineLibraryStore.shared.getWork(work.workKey)?.chapterProgress["/1"]?.lastPageRead, 3)
        try reopenOnlineLibrary()
        XCTAssertNotNil(OnlineLibraryStore.shared.getWork(work.workKey))
        XCTAssertNil(OnlineLibraryStore.shared.getWork(work.workKey)?.chapterProgress["/1"])
    }
}
