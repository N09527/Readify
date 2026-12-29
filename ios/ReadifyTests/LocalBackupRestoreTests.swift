import XCTest
@testable import Readify

/// Restoring a local backup when this device cannot save all of it.
/// The backup holds book A with a cover, a bookmark, a folder and larger text. This device has only "local".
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
        for id in ["A", "local"] { try? FileManager.default.removeItem(at: bookURL(id)) }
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
}
