import XCTest
@testable import Readify

/// Whether bookmarks stay with their book when a sync or a restore gives the book another id and is cut short.
/// Tests named KnownDefect record what happens today, not what should happen; whoever fixes it has to change them.
/// The same scenarios run on Android and desktop in their BookmarkDecouplingTest(s).
/// The restores that fail and are repeated are in LocalBackupRestoreTests.
@MainActor
final class BookmarkDecouplingTests: XCTestCase {
    private let repo = AppRepository.shared
    private var cloud = FakeCloud()
    private var originalSettings = ReaderSettings()
    private var originalExtensionMeta: Data?

    private nonisolated static let together = ["mark-cloud": "cloud", "mark-local": "cloud"]
    private nonisolated static let stuck = ["mark-cloud": "cloud", "mark-local": "local"]
    /// What a sync saves on this device.
    private nonisolated static let stateFiles = ["sync_meta.json", "bookshelf.json", "online_library.json", "bookmarks.json"]
    private nonisolated static let bookIds = ["local", "cloud", "other"]

    override func setUp() async throws {
        originalSettings = repo.loadSettings()
        originalExtensionMeta = try? Data(contentsOf: url("extension_backup_meta.json"))
        clear()
    }

    override func tearDown() async throws {
        clear()
        repo.saveSettings(originalSettings)
        for file in ["device_settings_profiles.json", "extension_backup_meta.json"] {
            try? FileManager.default.removeItem(at: url(file))
        }
        try originalExtensionMeta?.write(to: url("extension_backup_meta.json"))
    }

    // MARK: - One device, one cloud

    private let text = Data(String(repeating: "第一章 同一本書\n內文\n", count: 40).utf8)

    private func url(_ file: String) -> URL { repo.appSupportDir.appendingPathComponent(file) }
    private func bookURL(_ id: String) -> URL { repo.booksDir.appendingPathComponent("\(id).txt") }

    private func setReadable(_ isReadable: Bool) {
        try? FileManager.default.setAttributes([.posixPermissions: isReadable ? 0o644 : 0], ofItemAtPath: url("bookmarks.json").path)
    }

    /// Makes `file` readable but impossible to replace, while everything else can still be written.
    private func setBlocked(_ file: String, _ isBlocked: Bool) {
        try? FileManager.default.setAttributes([.immutable: isBlocked], ofItemAtPath: url(file).path)
    }

    private func block(_ file: String) throws {
        let content = try Data(contentsOf: url(file))
        setBlocked(file, true)
        XCTAssertThrowsError(try content.write(to: url(file), options: .atomic), "\(file) is not blocked")
    }

    private func clear() {
        for file in Self.stateFiles { setBlocked(file, false) }
        setReadable(true)
        repo.saveBooks([])
        repo.saveAllBookmarks([])
        repo.saveDeletedBookmarkIds([])
        repo.saveDeletedBookTombstones([])
        repo.saveSavedFolderTimestamps([:])
        repo.saveDeletedFolderTimestamps([:])
        OnlineLibraryStore.shared.replaceSyncedState(mergedWorks: [], mergedDeletedSyncKeys: [], repository: repo)
        repo.saveCloudSyncConfig(CloudSyncConfig())
        for id in Self.bookIds { try? FileManager.default.removeItem(at: bookURL(id)) }
        cloud = FakeCloud()
    }

    private func bookRecord(_ id: String, _ content: Data) -> [String: Any] {
        [
            "id": id, "title": "書", "author": "x", "format": "TXT", "contentType": "TEXT", "ext": "txt",
            "remoteFileName": "\(id).txt", "addedTime": 1000, "lastReadTime": 1000, "contentHash": repo.fingerprint(of: content)
        ]
    }

    private func markRecord(_ id: String, _ bookId: String) -> [String: Any] {
        [
            "id": id, "bookId": bookId, "chapterIndex": 0, "chapterTitle": "第一章", "charOffset": 5, "preview": id,
            "createdAt": 1000
        ]
    }

    private func mark(_ id: String, _ bookId: String) -> BookmarkItem {
        BookmarkItem(id: id, bookId: bookId, chapterIndex: 0, chapterTitle: "第一章", charOffset: 5, preview: id, createdAt: 1000)
    }

    private func writeCloud(books: [[String: Any]], marks: [[String: Any]], deletedBooks: [[String: Any]] = []) throws {
        cloud.files["sync_state.json"] = try JSONSerialization.data(withJSONObject: [
            "schemaVersion": 2, "books": books, "bookmarks": marks, "deletedBooks": deletedBooks,
            "deletedBookmarkIds": ["mark-gone"]
        ] as [String: Any])
    }

    /// The same file was imported on both devices, so the first sync replaces "local" with the id in the cloud.
    private func sameBookOnBothDevices() throws {
        clear()
        try writeCloud(books: [bookRecord("cloud", text)], marks: [markRecord("mark-cloud", "cloud")])
        cloud.files["books/cloud.txt"] = text
        try text.write(to: bookURL("local"))
        var book = BookItem(id: "local", title: "書", format: .TXT, localPath: "Books/local.txt")
        book.addedTime = 1000
        book.lastReadTime = 1000
        book.contentHash = repo.computeFastFingerprint(fileURL: bookURL("local"))
        repo.saveBooks([book])
        repo.addBookmark(mark("mark-local", "local"))
        // The other device has deleted this one.
        repo.addBookmark(mark("mark-gone", "local"))
    }

    private func sync() async throws -> SyncReport {
        var config = CloudSyncConfig()
        config.autoSyncOnBookOpenClose = false
        config.syncReaderSettings = false
        config.syncExtensions = false
        config.webDav.serverUrl = "https://dav.example.com"
        let cloud = self.cloud
        return try await CloudSyncManager(repository: repo, clientFactory: { _ in cloud })
            .syncNow(config: config, onConfigUpdated: { _ in }, onProgress: { _ in })
    }

    private func assertSyncFails(_ label: String) async {
        do {
            _ = try await sync()
            XCTFail("\(label): not reported")
        } catch {}
    }

    private func syncTwice(_ label: String) async throws {
        for _ in 1...2 {
            let report = try await sync()
            XCTAssertEqual(report.errors, [], label)
        }
    }

    private func shelf() -> Set<String> { Set(repo.loadBooks().map(\.id)) }

    private func marks() -> [String: String] {
        Dictionary(uniqueKeysWithValues: repo.loadAllBookmarks().map { ($0.id, $0.bookId) })
    }

    private func cloudMarks() throws -> [String: String] {
        let state = try JSONSerialization.jsonObject(with: XCTUnwrap(cloud.files["sync_state.json"])) as? [String: Any]
        let marks = try XCTUnwrap(state?["bookmarks"] as? [[String: Any]])
        return try Dictionary(uniqueKeysWithValues: marks.map {
            (try XCTUnwrap($0["id"] as? String), try XCTUnwrap($0["bookId"] as? String))
        })
    }

    // MARK: - Outcomes

    private func assertTogether(_ label: String) {
        XCTAssertEqual(shelf(), ["cloud"], label)
        XCTAssertEqual(marks(), Self.together, label)
    }

    /// The next syncs put everything right, here and in the cloud.
    private func assertHeals(_ label: String) async throws {
        try await syncTwice(label)
        assertTogether(label)
        XCTAssertEqual(try cloudMarks(), Self.together, "\(label): cloud")
    }

    /// KNOWN DEFECT: the bookmark is still stored, but under an id that no book has, so the reader does not show it. Syncs
    /// report no error, do not repair it, and pass it on to the cloud. A fix has to turn this into `assertHeals`.
    private func assertStuck(_ label: String) async throws {
        try await syncTwice(label)
        XCTAssertEqual(shelf(), ["cloud"], label)
        XCTAssertEqual(marks(), Self.stuck, label)
        XCTAssertEqual(try cloudMarks(), Self.stuck, "\(label): cloud")
        XCTAssertEqual(repo.loadBookmarksForBook("cloud").map(\.id), ["mark-cloud"], "\(label): shown in the reader")
    }

    // MARK: - Sync

    func testS0BookmarksFollowABookThatTakesTheIdInTheCloud() async throws {
        try sameBookOnBothDevices()
        _ = try await sync()
        assertTogether("first sync")
        try await assertHeals("later")
    }

    func testS1S2ASyncThatCannotSaveTheDeletionsOrTheShelfIsMadeUpFor() async throws {
        for file in ["sync_meta.json", "bookshelf.json"] {
            try sameBookOnBothDevices()
            try block(file)
            for _ in 1...2 { await assertSyncFails(file) }
            XCTAssertEqual(shelf(), ["local"], file)
            XCTAssertEqual(marks(), ["mark-local": "local", "mark-gone": "local"], file)
            setBlocked(file, false)
            try await assertHeals(file)
        }
    }

    func testS3S4KnownDefectASyncThatSavesTheShelfButNotTheOnlineWorksOrBookmarksLosesTheConnection() async throws {
        for file in ["online_library.json", "bookmarks.json"] {
            try sameBookOnBothDevices()
            try block(file)
            await assertSyncFails(file)
            XCTAssertEqual(shelf(), ["cloud"], file)
            XCTAssertEqual(marks(), ["mark-local": "local", "mark-gone": "local"], file)
            setBlocked(file, false)
            try await assertStuck(file)
        }
    }

    func testS5AnAppKilledWhileItSavesASyncLosesTheConnectionOnlyBetweenTheShelfAndTheBookmarks() async throws {
        func contents() throws -> [String: Data] {
            try Dictionary(uniqueKeysWithValues: Self.stateFiles.map { ($0, try Data(contentsOf: url($0))) })
        }
        for done in 0...5 {
            try sameBookOnBothDevices()
            let inCloud = cloud.files
            let unsaved = try contents()
            cloud.fails = { $0.hasPrefix("uploadBytes") }
            await assertSyncFails("upload")
            let saved = try contents()
            // The last step only adds the deleted bookmarks to the first file.
            var firstMeta = try XCTUnwrap(
                JSONSerialization.jsonObject(with: XCTUnwrap(saved["sync_meta.json"])) as? [String: Any]
            )
            firstMeta["deletedBookmarkIds"] = [String]()
            let steps: [(String, Data)] = [
                ("sync_meta.json", try JSONSerialization.data(withJSONObject: firstMeta)),
                ("bookshelf.json", try XCTUnwrap(saved["bookshelf.json"])),
                ("online_library.json", try XCTUnwrap(saved["online_library.json"])),
                ("bookmarks.json", try XCTUnwrap(saved["bookmarks.json"])),
                ("sync_meta.json", try XCTUnwrap(saved["sync_meta.json"]))
            ]
            for (file, data) in unsaved { try data.write(to: url(file)) }
            for (file, data) in steps.prefix(done) { try data.write(to: url(file)) }
            cloud = FakeCloud()
            cloud.files = inCloud
            if done == 2 || done == 3 {
                try await assertStuck("\(done) files saved")
            } else {
                try await assertHeals("\(done) files saved")
            }
        }
    }

    func testS6ACloudRecordThatCannotBeUploadedIsMadeUpFor() async throws {
        try sameBookOnBothDevices()
        cloud.fails = { $0.hasPrefix("uploadBytes") }
        for _ in 1...2 { await assertSyncFails("upload") }
        assertTogether("upload failed")
        cloud.fails = { _ in false }
        try await assertHeals("uploaded")
    }

    func testS7BookmarksOfABookThatIsNotDownloadedYetWaitForIt() async throws {
        try sameBookOnBothDevices()
        let other = Data(String(repeating: "第一章 另一本\n", count: 40).utf8)
        try writeCloud(
            books: [bookRecord("cloud", text), bookRecord("other", other)],
            marks: [markRecord("mark-cloud", "cloud"), markRecord("mark-other", "other")]
        )
        let expected = Self.together.merging(["mark-other": "other"]) { $1 }
        _ = try await sync()
        XCTAssertEqual(shelf(), ["cloud"])
        XCTAssertEqual(marks(), expected)
        cloud.files["books/other.txt"] = other
        try await syncTwice("the book file has arrived")
        XCTAssertEqual(shelf(), ["cloud", "other"])
        XCTAssertEqual(marks(), expected)
    }

    /// The other device deleted the book under the id it has there.
    private func deletedElsewhere(_ id: String) throws {
        try sameBookOnBothDevices()
        try writeCloud(books: [], marks: [], deletedBooks: [
            ["id": id, "contentHash": repo.fingerprint(of: text), "deletedAtMs": 5000]
        ])
    }

    func testS8ABookDeletedElsewhereTakesItsBookmarksWithIt() async throws {
        try deletedElsewhere("cloud")
        try await syncTwice("deleted")
        XCTAssertEqual(shelf(), [])
        XCTAssertEqual(marks(), [:])
        XCTAssertEqual(try cloudMarks(), [:])
    }

    func testS9BookmarksOfABookDeletedElsewhereUnderTheSameIdGoAwayLaterIfTheyCannotBeWritten() async throws {
        try deletedElsewhere("local")
        try block("bookmarks.json")
        await assertSyncFails("bookmarks.json")
        setBlocked("bookmarks.json", false)
        try await syncTwice("writable again")
        XCTAssertEqual(shelf(), [])
        XCTAssertEqual(marks(), [:])
        XCTAssertEqual(try cloudMarks(), [:])
    }

    /// The sync deletes the book file before it saves anything, and a book without a file is no longer read from the shelf.
    /// So whatever stops this sync, the next one does not know that "local" was the deleted book.
    func testS10KnownDefectBookmarksOfABookDeletedElsewhereUnderAnotherIdStayIfThatSyncIsCutShort() async throws {
        for file in Self.stateFiles + ["killed"] {
            try deletedElsewhere("cloud")
            if file == "killed" {
                try FileManager.default.removeItem(at: bookURL("local"))
            } else {
                try block(file)
                await assertSyncFails(file)
                setBlocked(file, false)
            }
            try await syncTwice(file)
            XCTAssertEqual(shelf(), [], file)
            XCTAssertEqual(marks(), ["mark-local": "local"], file)
            XCTAssertEqual(try cloudMarks(), ["mark-local": "local"], file)
        }
    }

    // MARK: - Damaged or unreadable files

    /// iOS keeps no copy of the file. What the cloud has comes back; what was added since the last sync does not.
    func testF1KnownDefectBookmarksAddedSinceTheLastSyncAreLostWithADamagedFile() async throws {
        try sameBookOnBothDevices()
        _ = try await sync()
        repo.addBookmark(mark("mark-new", "cloud"))
        try Data("[{".utf8).write(to: url("bookmarks.json"))
        try await assertHeals("damaged")
    }

    func testF2ADamagedShelfIsMadeUpFor() async throws {
        try sameBookOnBothDevices()
        _ = try await sync()
        try Data("[{".utf8).write(to: url("bookshelf.json"))
        XCTAssertEqual(shelf(), [])
        try await assertHeals("damaged")
    }

    /// The file is whole, but a sync takes it for empty and replaces it. Android and desktop stop instead.
    func testF3KnownDefectASyncWhileTheBookmarksAreUnreadableLosesThoseThatAreNotInTheCloud() async throws {
        try sameBookOnBothDevices()
        setReadable(false)
        XCTAssertThrowsError(try Data(contentsOf: url("bookmarks.json")), "still readable")
        let report = try await sync()
        XCTAssertEqual(report.errors, [])
        setReadable(true)
        try await syncTwice("readable again")
        XCTAssertEqual(shelf(), ["cloud"])
        XCTAssertEqual(marks(), ["mark-cloud": "cloud"])
        XCTAssertEqual(try cloudMarks(), ["mark-cloud": "cloud"])
    }

    // MARK: - Restoring a local backup

    /// `id` is what the book is called in the backup.
    private func makeBackup(_ id: String, mark markId: String) async throws -> URL {
        clear()
        try text.write(to: bookURL(id))
        var book = BookItem(id: id, title: "書", format: .TXT, localPath: "Books/\(id).txt")
        book.addedTime = 1000
        book.lastReadTime = 1000
        book.contentHash = repo.computeFastFingerprint(fileURL: bookURL(id))
        repo.saveBooks([book])
        repo.addBookmark(mark(markId, id))
        let backup = try await CloudSyncManager(repository: repo)
            .exportLocalBackupZip(includeBookFiles: true, onProgress: { _ in }).0
        addTeardownBlock { try? FileManager.default.removeItem(at: backup) }
        return backup
    }

    private func restore(_ backup: URL) async throws {
        let summary = try await CloudSyncManager(repository: repo).importLocalBackupURL(backup, onProgress: { _ in })
        XCTAssertTrue(summary.hasPrefix("備份還原完成"), summary)
    }

    private func assertRestoreFails(_ backup: URL, _ label: String) async {
        do {
            try await restore(backup)
            XCTFail("\(label): not reported")
        } catch {}
    }

    private func sameBookInTheBackup() async throws -> URL {
        let backup = try await makeBackup("cloud", mark: "mark-cloud")
        try sameBookOnBothDevices()
        repo.deleteBookmark("mark-gone")
        // The cloud knows nothing, so only the backup can bring the other id.
        cloud = FakeCloud()
        return backup
    }

    func testR0ToR4BookmarksFollowABookThatTakesTheIdInTheBackupEvenAfterAFailedRestore() async throws {
        for file in [nil, "sync_meta.json", "bookshelf.json", "online_library.json", "bookmarks.json"] {
            let label = file ?? "nothing blocked"
            let backup = try await sameBookInTheBackup()
            if let file {
                try block(file)
                await assertRestoreFails(backup, label)
                setBlocked(file, false)
            }
            try await restore(backup)
            assertTogether(label)
            try await assertHeals(label)
        }
    }

    /// The file is whole, but a restore takes it for empty and replaces it.
    func testR5KnownDefectARestoreWhileTheBookmarksAreUnreadableLosesThem() async throws {
        let backup = try await sameBookInTheBackup()
        setReadable(false)
        try await restore(backup)
        setReadable(true)
        XCTAssertEqual(shelf(), ["cloud"])
        XCTAssertEqual(marks(), ["mark-cloud": "cloud"])
    }

    /// Here the bookmarks are saved first, so it is the shelf that keeps the old id until the backup is restored again.
    func testR6KnownDefectAFailedRestoreThatIsNotRepeatedLeavesTheBookmarksUnderTheIdInTheBackup() async throws {
        let backup = try await sameBookInTheBackup()
        try block("bookshelf.json")
        await assertRestoreFails(backup, "bookshelf.json")
        setBlocked("bookshelf.json", false)
        try await syncTwice("not restored again")
        XCTAssertEqual(shelf(), ["local"])
        XCTAssertEqual(marks(), Self.together)
        XCTAssertEqual(try cloudMarks(), Self.together)
        XCTAssertEqual(repo.loadBookmarksForBook("local"), [])
        try await restore(backup)
        assertTogether("restored again")
    }

    /// Nothing fails here. The backup brings the book back, but the bookmarks count as deleted together with it.
    func testR7KnownDefectADeletedBookComesBackFromTheBackupWithoutItsBookmarks() async throws {
        let backup = try await makeBackup("local", mark: "mark-local")
        repo.deleteBook("local")
        try await restore(backup)
        XCTAssertEqual(shelf(), ["local"])
        XCTAssertEqual(marks(), [:])
    }

    /// What a user can do about it: a backup made while the book had its old id gives that id back to the book.
    func testR8ABackupMadeBeforeTheBookTookAnotherIdRepairsTheConnection() async throws {
        let backup = try await makeBackup("local", mark: "mark-local")
        try sameBookOnBothDevices()
        try block("bookmarks.json")
        await assertSyncFails("bookmarks.json")
        setBlocked("bookmarks.json", false)
        try await assertStuck("not connected")
        try await restore(backup)
        XCTAssertEqual(shelf(), ["local"])
        XCTAssertEqual(marks(), ["mark-local": "local", "mark-cloud": "local"])
        try await assertHeals("restored")
    }

    // MARK: - A reader that still has the old id

    /// Nothing fails here. This is what the reader stores if it was opened with the book as it was before the sync.
    func testU1KnownDefectABookmarkAddedUnderTheOldIdAfterASyncIsNeverConnected() async throws {
        try sameBookOnBothDevices()
        _ = try await sync()
        XCTAssertEqual(repo.loadBookmarksForBook("local"), [])
        repo.addBookmark(mark("mark-new", "local"))
        try await syncTwice("later")
        let expected = Self.together.merging(["mark-new": "local"]) { $1 }
        XCTAssertEqual(marks(), expected)
        XCTAssertEqual(try cloudMarks(), expected)
        XCTAssertEqual(shelf(), ["cloud"])
    }
}
