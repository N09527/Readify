import XCTest
@testable import Readify

/// Restoring a local backup when this device cannot save all of it.
/// The backup holds book A with a cover, a bookmark, a folder and larger text. This device has only "local".
/// Also restoring while the user, or a sync, changes something.
@MainActor
final class LocalBackupRestoreTests: XCTestCase {
    private let repo = AppRepository.shared
    private var backup = URL(fileURLWithPath: "/")
    private var originalSettings = ReaderSettings()
    private var originalExtensionMeta: Data?

    private var manager: CloudSyncManager { CloudSyncManager(repository: repo) }

    private nonisolated static let extensionMeta = "extension_backup_meta.json"
    private nonisolated static let settingsFiles = ["reader_settings.json", "device_settings_profiles.json"]

    /// Everything a restore saves next to the book files and covers.
    private nonisolated static let stateFiles = [
        "sync_meta.json", "bookshelf.json", "online_library.json", "bookmarks.json", extensionMeta
    ] + settingsFiles

    override func setUp() async throws {
        clear()
        originalSettings = repo.loadSettings()
        originalExtensionMeta = try? Data(contentsOf: url(Self.extensionMeta))
        try await reset()
    }

    override func tearDown() async throws {
        URLProtocol.unregisterClass(CoverRequest.self)
        CoverRequest.onRequest = {}
        clear()
        repo.saveSettings(originalSettings)
        try? FileManager.default.removeItem(at: url("device_settings_profiles.json"))
        if let originalExtensionMeta {
            try originalExtensionMeta.write(to: url(Self.extensionMeta))
        } else {
            try? FileManager.default.removeItem(at: url(Self.extensionMeta))
        }
        try? FileManager.default.removeItem(at: backup)
    }

    private func url(_ file: String) -> URL { repo.appSupportDir.appendingPathComponent(file) }
    private func bookURL(_ id: String) -> URL { repo.booksDir.appendingPathComponent("\(id).txt") }
    private var coverURL: URL { repo.coversDir.appendingPathComponent("A.img") }

    private func text(_ name: String) -> Data {
        Data(String(repeating: "第一章 \(name)\n內文\n", count: 40).utf8)
    }

    private func setBlocked(_ file: String, _ isBlocked: Bool) {
        try? FileManager.default.setAttributes([.immutable: isBlocked], ofItemAtPath: url(file).path)
    }

    /// Makes `file` readable but impossible to replace, while everything else can still be written.
    private func block(_ file: String) throws {
        let content = try Data(contentsOf: url(file))
        setBlocked(file, true)
        XCTAssertThrowsError(try content.write(to: url(file), options: .atomic), "\(file) is not blocked")
    }

    private func setWritable(_ dir: URL, _ isWritable: Bool) {
        try? FileManager.default.setAttributes([.posixPermissions: isWritable ? 0o755 : 0o555], ofItemAtPath: dir.path)
    }

    private func clear() {
        for file in Self.stateFiles { setBlocked(file, false) }
        for dir in [repo.booksDir, repo.coversDir] { setWritable(dir, true) }
        repo.saveBooks([])
        repo.saveAllBookmarks([])
        repo.saveDeletedBookmarkIds([])
        repo.saveDeletedBookTombstones([])
        repo.saveSavedFolderTimestamps([:])
        repo.saveDeletedFolderTimestamps([:])
        OnlineLibraryStore.shared.replaceSyncedState(mergedWorks: [], mergedDeletedSyncKeys: [], repository: repo)
        for id in ["A", "local", "shared", "new"] { try? FileManager.default.removeItem(at: bookURL(id)) }
        try? FileManager.default.removeItem(at: coverURL)
    }

    private func addBook(_ id: String, content: Data) throws {
        try content.write(to: bookURL(id))
        var book = BookItem(id: id, title: id, format: .TXT, localPath: "Books/\(id).txt")
        book.addedTime = 1000
        book.contentHash = repo.computeFastFingerprint(fileURL: bookURL(id))
        repo.saveBooks(repo.loadBooks() + [book])
        repo.addBookmark(BookmarkItem(
            id: "mark-\(id)", bookId: id, chapterIndex: 0, chapterTitle: "第一章", charOffset: 0, preview: id
        ))
    }

    /// Makes the backup, then leaves this device as it is before the backup is restored.
    private func reset() async throws {
        clear()
        try addBook("A", content: text("A"))
        try Data("cover".utf8).write(to: coverURL)
        repo.saveSavedFolderTimestamps(["小說": 1000])
        var larger = originalSettings
        larger.fontSizeSp = originalSettings.fontSizeSp + 3
        repo.saveSettings(larger)
        let exportedAt = repo.loadSettingsUpdatedAtMs()
        backup = try await manager.exportLocalBackupZip(includeBookFiles: true, onProgress: { _ in }).0

        clear()
        repo.saveSettingsWithTimestamp(originalSettings, timestampMs: exportedAt - 1000)
        try addBook("local", content: text("本機"))
        if !FileManager.default.fileExists(atPath: url(Self.extensionMeta).path) {
            try Data("{}".utf8).write(to: url(Self.extensionMeta))
        }
    }

    private func restore() async throws -> String {
        try await manager.importLocalBackupURL(backup, onProgress: { _ in })
    }

    /// The message of a restore that must fail.
    private func failedRestore(_ label: String) async -> String {
        do {
            let summary = try await restore()
            XCTFail("\(label): reported as done: \(summary)")
            return ""
        } catch {
            let message = error.localizedDescription
            XCTAssertTrue(message.contains("無法寫入"), "\(label): \(message)")
            XCTAssertTrue(message.contains("還原已中止"), "\(label): \(message)")
            return message
        }
    }

    private func assertLocalBookKept(_ label: String) {
        XCTAssertTrue(repo.loadBooks().contains { $0.id == "local" }, label)
        XCTAssertEqual(try? Data(contentsOf: bookURL("local")), text("本機"), label)
        XCTAssertTrue(repo.loadAllBookmarks().contains { $0.id == "mark-local" }, label)
    }

    private func assertRestores(_ label: String) async throws {
        let summary = try await restore()
        XCTAssertTrue(summary.hasPrefix("備份還原完成"), "\(label): \(summary)")
        assertLocalBookKept(label)
        XCTAssertEqual(Set(repo.loadBooks().map(\.id)), ["A", "local"], label)
        XCTAssertEqual(try? Data(contentsOf: bookURL("A")), text("A"), label)
        XCTAssertEqual(try? Data(contentsOf: coverURL), Data("cover".utf8), label)
        XCTAssertEqual(Set(repo.loadAllBookmarks().map(\.id)), ["mark-A", "mark-local"], label)
        XCTAssertNotNil(repo.loadSavedFolderTimestamps()["小說"], label)
        XCTAssertEqual(repo.loadSettings().fontSizeSp, originalSettings.fontSizeSp + 3, label)
    }

    func testABackupIsRestored() async throws {
        try await assertRestores("nothing blocked")
    }

    func testAnyStateFileThatCannotBeWrittenStopsTheRestoreAndASecondOneCompletesIt() async throws {
        for file in Self.stateFiles {
            try await reset()
            try block(file)
            for _ in 1...2 {
                _ = await failedRestore(file)
                assertLocalBookKept(file)
            }
            setBlocked(file, false)
            try await assertRestores(file)
        }
    }

    func testBookFilesOrCoversThatCannotBeWrittenStopTheRestore() async throws {
        for dir in [repo.booksDir, repo.coversDir] {
            let label = dir.lastPathComponent
            try await reset()
            setWritable(dir, false)
            _ = await failedRestore(label)
            assertLocalBookKept(label)
            XCTAssertEqual(repo.loadBooks().map(\.id), ["local"], label)
            setWritable(dir, true)
            try await assertRestores(label)
        }
    }

    func testAnInterruptedRestoreSaysWhatWasRestored() async throws {
        try block("bookshelf.json")
        let message = await failedRestore("bookshelf.json")
        XCTAssertTrue(message.contains("只還原了一部分"), message)
        XCTAssertTrue(message.contains("1 張封面"), message)
        XCTAssertTrue(message.contains("閱讀設定"), message)
        XCTAssertFalse(FileManager.default.fileExists(atPath: bookURL("A").path), "a book file that is not on the shelf")
    }

    func testARestoreThatFailsAtTheFirstWriteSaysThatNothingWasRestored() async throws {
        setWritable(repo.coversDir, false)
        let message = await failedRestore("covers")
        XCTAssertTrue(message.contains("沒有任何一項還原完成"), message)
        XCTAssertFalse(message.contains("一部分"), message)
    }

    /// Without the deletion record, the second restore would add the book as old as it was, and the next sync would
    /// delete it again because of the same record in the cloud.
    func testABookDeletedEarlierIsNewerThanItsDeletionAfterASecondRestore() async throws {
        repo.saveDeletedBookTombstones([DeletedBookTombstone(id: "A", deletedAtMs: 5000)])
        try block("bookshelf.json")
        _ = await failedRestore("bookshelf.json")
        XCTAssertEqual(repo.loadDeletedBookTombstones().map(\.id), ["A"])

        setBlocked("bookshelf.json", false)
        try await assertRestores("deleted earlier")
        XCTAssertGreaterThan(try XCTUnwrap(repo.loadBooks().first { $0.id == "A" }).addedTime, 5000)
        XCTAssertEqual(repo.loadDeletedBookTombstones(), [])
    }

    /// The same book has another id in the backup, and takes that id.
    func testBookmarksStayWithTheirBookAfterASecondRestore() async throws {
        for file in ["bookmarks.json", "bookshelf.json", "sync_meta.json"] {
            try await reset()
            clear()
            try addBook("local", content: text("A"))
            try block(file)
            _ = await failedRestore(file)
            setBlocked(file, false)
            _ = try await restore()
            XCTAssertEqual(repo.loadBooks().map(\.id), ["A"], file)
            XCTAssertEqual(Set(repo.loadAllBookmarks().map(\.id)), ["mark-A", "mark-local"], file)
            XCTAssertEqual(Set(repo.loadAllBookmarks().map(\.bookId)), ["A"], file)
        }
    }

    // MARK: - Changes made while a backup is being restored

    /// When the user makes the change: before the file of book A is restored, or while the restore waits for the cover
    /// of an online work, which is the last thing it waits for.
    private enum Moment: CaseIterable { case bookFile, cover }

    private let work = OnlineWorkRecord(
        sourceId: "1", sourceName: "來源", workUrl: "/work", title: "線上作品", thumbnailUrl: "https://cover.test/1.jpg"
    )

    /// The backup also has "shared", in a folder, and an online work. This device has both as well, but not A.
    private func resetWithSharedBooks() async throws {
        clear()
        try addBook("A", content: text("A"))
        try addSharedBooks()
        backup = try await manager.exportLocalBackupZip(includeBookFiles: true, onProgress: { _ in }).0
        clear()
        try addBook("local", content: text("本機"))
        try addSharedBooks()
    }

    private func addSharedBooks() throws {
        try addBook("shared", content: text("共用"))
        OnlineLibraryStore.shared.setInShelf(work: work, inShelf: true, repository: repo)
        repo.moveBooksToFolder(["shared"], targetFolderPath: "共用")
    }

    private func restore(changing moment: Moment, _ change: @escaping @Sendable () -> Void) async throws {
        let once = Once(change)
        CoverRequest.onRequest = { if moment == .cover { once.run() } }
        URLProtocol.registerClass(CoverRequest.self)
        defer { URLProtocol.unregisterClass(CoverRequest.self) }
        let summary = try await manager.importLocalBackupURL(backup) { message in
            if moment == .bookFile && message.hasPrefix("正在還原書檔") { once.run() }
        }
        XCTAssertTrue(once.hasRun, "\(moment)")
        XCTAssertTrue(summary.hasPrefix("備份還原完成"), "\(moment): \(summary)")
        XCTAssertEqual(try? Data(contentsOf: XCTUnwrap(fileOfBook("A"))), text("A"), "\(moment)")
        assertLocalBookKept("\(moment)")
    }

    private func book(_ id: String) -> BookItem? { repo.loadBooks().first { $0.id == id } }
    private func fileOfBook(_ id: String) -> URL? { book(id).map { repo.resolveBookFileURL($0) } }
    private func bookmarkIds() -> Set<String> { Set(repo.loadAllBookmarks().map(\.id)) }

    func testReadingDuringARestoreIsKept() async throws {
        let repo = self.repo
        let work = self.work
        for moment in Moment.allCases {
            try await resetWithSharedBooks()
            try await restore(changing: moment) {
                repo.updateBookProgress(bookId: "shared", chapterIndex: 0, charOffset: 50, progressFraction: 0.5)
                OnlineLibraryStore.shared.saveChapterProgress(
                    workKey: work.workKey, chapterUrl: "/1", pageIndex: 3, pageCount: 10, repository: repo
                )
            }
            XCTAssertEqual(book("shared")?.lastCharOffset, 50, "\(moment)")
            XCTAssertEqual(book("shared")?.readingProgress, 0.5, "\(moment)")
            XCTAssertEqual(
                OnlineLibraryStore.shared.getWork(work.workKey)?.chapterProgress["/1"]?.lastPageRead, 3, "\(moment)"
            )
        }
    }

    func testBookmarksChangedDuringARestoreStayChanged() async throws {
        let repo = self.repo
        let new = BookmarkItem(
            id: "mark-new", bookId: "shared", chapterIndex: 0, chapterTitle: "第一章", charOffset: 5, preview: "new"
        )
        for moment in Moment.allCases {
            try await resetWithSharedBooks()
            try await restore(changing: moment) {
                repo.addBookmark(new)
                repo.deleteBookmarks(["mark-shared"])
            }
            XCTAssertEqual(bookmarkIds(), ["mark-A", "mark-local", "mark-new"], "\(moment)")
        }
    }

    func testFoldersChangedDuringARestoreStayChanged() async throws {
        let repo = self.repo
        for moment in Moment.allCases {
            try await resetWithSharedBooks()
            try await restore(changing: moment) {
                repo.moveBooksToFolder(["shared"], targetFolderPath: "新")
                repo.createFolder("空")
            }
            XCTAssertEqual(book("shared")?.folderPath, "新", "\(moment)")
            XCTAssertEqual(repo.loadSavedFolders(), ["共用", "新", "空"], "\(moment)")
        }
    }

    func testBooksDeletedDuringARestoreStayDeleted() async throws {
        let repo = self.repo
        let workId = work.bookId
        for moment in Moment.allCases {
            try await resetWithSharedBooks()
            try await restore(changing: moment) {
                repo.deleteFolder("共用", deleteBooksInside: true)
                repo.deleteBook(workId)
            }
            XCTAssertEqual(Set(repo.loadBooks().map(\.id)), ["A", "local"], "\(moment)")
            XCTAssertEqual(repo.loadSavedFolders(), [], "\(moment)")
            XCTAssertEqual(repo.loadDeletedBookTombstones().map(\.id), ["shared"], "\(moment)")
            XCTAssertEqual(bookmarkIds(), ["mark-A", "mark-local"], "\(moment)")
        }
    }

    private func importBook(_ content: Data) -> @Sendable () -> Void {
        let repo = self.repo
        let file = bookURL("new")
        return {
            try? content.write(to: file)
            var book = BookItem(id: "new", title: "new", format: .TXT, localPath: "Books/new.txt")
            book.contentHash = repo.computeFastFingerprint(fileURL: file)
            repo.saveBooks([book] + repo.loadBooks())
        }
    }

    func testABookImportedDuringARestoreIsKept() async throws {
        for moment in Moment.allCases {
            try await resetWithSharedBooks()
            try await restore(changing: moment, importBook(text("new")))
            XCTAssertEqual(try? Data(contentsOf: XCTUnwrap(fileOfBook("new"))), text("new"), "\(moment)")
        }
    }

    /// It is on the shelf once, and the other file does not stay behind.
    func testTheBookBeingRestoredCanBeImportedMeanwhile() async throws {
        for moment in Moment.allCases {
            try await resetWithSharedBooks()
            try await restore(changing: moment, importBook(text("A")))
            XCTAssertEqual(
                Set(repo.loadBooks().map(\.id)), ["A", "local", "shared", work.bookId], "\(moment)"
            )
            let files = ["A", "new"].filter { FileManager.default.fileExists(atPath: bookURL($0).path) }
            XCTAssertEqual(files.count, 1, "\(moment): \(files)")
        }
    }

    /// Both read and save everything, so a sync has to wait until the restore has saved.
    func testASyncStartedDuringARestoreWaitsForIt() async throws {
        let repo = self.repo
        let configBefore = repo.loadCloudSyncConfig()
        defer { repo.saveCloudSyncConfig(configBefore) }
        var config = CloudSyncConfig()
        config.syncReaderSettings = false
        config.syncExtensions = false
        config.webDav.serverUrl = "https://dav.example.com"
        let cloud = FakeCloud()
        var shelfAtFirstCall: Set<String>?
        cloud.onCall = { _, _ in
            if shelfAtFirstCall == nil { shelfAtFirstCall = Set(repo.loadBooks().map(\.id)) }
        }
        let started = StartedSync()
        _ = try await manager.importLocalBackupURL(backup) { [config] message in
            guard message.hasPrefix("正在還原書檔") else { return }
            started.sync = Task {
                try await CloudSyncManager(repository: repo, clientFactory: { _ in cloud })
                    .syncNow(config: config, onConfigUpdated: { _ in }, onProgress: { _ in })
            }
            try? await Task.sleep(nanoseconds: 200_000_000)
        }
        let report = try await XCTUnwrap(started.sync).value
        XCTAssertEqual(report.errors, [])
        XCTAssertEqual(shelfAtFirstCall, ["A", "local"])
        XCTAssertEqual(Set(repo.loadBooks().map(\.id)), ["A", "local"])
        XCTAssertEqual(Set(cloud.files.keys), ["sync_state.json", "books/A.txt", "books/local.txt"])
    }
}

private final class StartedSync: @unchecked Sendable {
    var sync: Task<SyncReport, Error>?
}

/// Runs `action` the first time only.
private final class Once: @unchecked Sendable {
    private let lock = NSLock()
    private let action: @Sendable () -> Void
    private var isDone = false

    init(_ action: @escaping @Sendable () -> Void) { self.action = action }

    var hasRun: Bool { lock.withLock { isDone } }

    func run() {
        let isFirst = lock.withLock { () -> Bool in
            defer { isDone = true }
            return !isDone
        }
        if isFirst { action() }
    }
}

/// Answers requests for covers, which are not found.
private final class CoverRequest: URLProtocol {
    static var onRequest: () -> Void = {}

    override class func canInit(with request: URLRequest) -> Bool { request.url?.host == "cover.test" }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.onRequest()
        guard let url = request.url,
              let response = HTTPURLResponse(url: url, statusCode: 404, httpVersion: nil, headerFields: nil) else { return }
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}
