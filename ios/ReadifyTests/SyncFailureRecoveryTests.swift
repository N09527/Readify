import XCTest
@testable import Readify

/// Whatever step of a sync fails, and however often, no sync deletes a cloud file the user did not delete.
/// Another device has synced A and B, left C as a file without a record, and deleted D, whose file is still there.
/// This device has only "local".
@MainActor
final class SyncFailureRecoveryTests: XCTestCase {
    private enum FailurePoint: CaseIterable {
        case folder, stateDownload, list, bookUpload, oneBookDownload, stateUpload, delete

        func matches(_ call: String) -> Bool {
            switch self {
            case .folder: return call == "ensureRootFolder"
            case .stateDownload: return call.hasPrefix("downloadBytes")
            case .list: return call.hasPrefix("listFiles")
            case .bookUpload: return call.hasPrefix("uploadFile")
            case .oneBookDownload: return call == "downloadFile books/A.txt"
            case .stateUpload: return call.hasPrefix("uploadBytes")
            case .delete: return call.hasPrefix("deleteFile")
            }
        }
    }

    private let repo = AppRepository.shared
    private var cloud = FakeCloud()

    override func setUp() async throws { try await reset() }
    override func tearDown() async throws { clear() }

    private func text(_ name: String) -> Data {
        Data(String(repeating: "第一章 \(name)\n內文\n", count: 40).utf8)
    }

    private func reset() async throws {
        clear()
        let localURL = repo.booksDir.appendingPathComponent("local.txt")
        try text("本機").write(to: localURL)
        var local = BookItem(id: "local", title: "本機", format: .TXT, localPath: "Books/local.txt")
        local.contentHash = repo.computeFastFingerprint(fileURL: localURL)
        repo.saveBooks([local])
        repo.saveCloudSyncConfig(config)

        cloud = FakeCloud()
        for id in ["A", "B", "C", "D"] { cloud.files["books/\(id).txt"] = text(id) }
        let records: [[String: Any]] = ["A", "B"].map { id in
            [
                "id": id, "title": "書 \(id)", "author": "x", "format": "TXT", "contentType": "TEXT", "ext": "txt",
                "remoteFileName": "\(id).txt", "addedTime": 1000, "lastReadTime": 1000, "contentHash": repo.fingerprint(of: text(id))
            ]
        }
        cloud.files["sync_state.json"] = try JSONSerialization.data(withJSONObject: [
            "schemaVersion": 2, "books": records, "bookmarks": [Any](),
            "deletedBooks": [["id": "D", "remoteFileName": "D.txt", "deletedAtMs": 2000] as [String: Any]]
        ] as [String: Any])
    }

    private func clear() {
        setDiskFull(false)
        for file in Self.stateFiles + ["cloud_sync_config.json", "reader_settings.json"] { setBlocked(file, false) }
        repo.saveBooks([])
        repo.saveAllBookmarks([])
        repo.saveDeletedBookmarkIds([])
        repo.saveDeletedBookTombstones([])
        repo.saveSavedFolderTimestamps([:])
        repo.saveDeletedFolderTimestamps([:])
        OnlineLibraryStore.shared.replaceSyncedState(mergedWorks: [], mergedDeletedSyncKeys: [], repository: repo)
        repo.saveCloudSyncConfig(CloudSyncConfig())
        for id in ["A", "B", "C", "D", "local"] {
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

    private func sync(readerSettings: Bool = false) async throws -> SyncReport {
        let cloud = self.cloud
        var config = self.config
        config.syncReaderSettings = readerSettings
        return try await CloudSyncManager(repository: repo, clientFactory: { _ in cloud })
            .syncNow(config: config, onConfigUpdated: { _ in }, onProgress: { _ in })
    }

    private func shelf() -> Set<String> { Set(repo.loadBooks().map(\.id)) }

    private func bookFiles() -> Set<String> { Set(cloud.files.keys.filter { $0.hasPrefix("books/") }) }

    private func assertCloudBooksKept(_ label: String) {
        XCTAssertEqual(Set(cloud.deletions).subtracting(["deleteFile books/D.txt"]), [], label)
        for id in ["A", "B", "C"] { XCTAssertEqual(cloud.files["books/\(id).txt"], text(id), "\(label) \(id)") }
    }

    private func failedRounds(_ point: FailurePoint) async {
        cloud.fails = point.matches
        for round in 1...2 {
            let failedBefore = cloud.failedCalls
            let errors = (try? await sync())?.errors
            // A transfer that an earlier round finished is not tried again, so there may be nothing left to fail.
            if cloud.failedCalls > failedBefore { XCTAssertNotEqual(errors, [], "\(point) \(round): not reported") }
            assertCloudBooksKept("\(point) \(round)")
            XCTAssertTrue(shelf().contains("local"), "\(point) \(round)")
        }
        cloud.fails = { _ in false }
    }

    private func assertRecovers(_ label: String) async throws {
        for _ in 1...2 {
            let report = try await sync()
            XCTAssertEqual(report.errors, [], label)
            assertCloudBooksKept(label)
        }
        XCTAssertEqual(shelf(), ["A", "B", "local"], label)
        XCTAssertEqual(bookFiles(), ["books/A.txt", "books/B.txt", "books/C.txt", "books/local.txt"], label)
        XCTAssertEqual(cloud.deletions, ["deleteFile books/D.txt"], "\(label): only what the user deleted, and only once")
    }

    func testRepeatedFailuresAtOneStepDeleteNothingAndTheNextSyncsCatchUp() async throws {
        for point in FailurePoint.allCases {
            try await reset()
            await failedRounds(point)
            try await assertRecovers("\(point)")
        }
    }

    func testEveryFailurePointIsReached() async throws {
        for point in FailurePoint.allCases {
            try await reset()
            cloud.fails = point.matches
            _ = try? await sync()
            XCTAssertGreaterThan(cloud.failedCalls, 0, "\(point)")
        }
    }

    func testFailuresAtEveryStepInTurnDeleteNothingAndTheNextSyncsCatchUp() async throws {
        for point in FailurePoint.allCases { await failedRounds(point) }
        try await assertRecovers("all")
    }

    func testOneFailedDownloadDoesNotHoldBackTheOtherBooks() async throws {
        cloud.fails = FailurePoint.oneBookDownload.matches
        let report = try await sync()
        XCTAssertEqual(report.errors.count, 1)
        XCTAssertEqual(shelf(), ["B", "local"])
        cloud.fails = { _ in false }
        try await assertRecovers("one download")
    }

    /// A deletion the other device has recorded while its own record of the book is still in the state.
    func testAnUnreadableListDeletesOnlyBooksDeletedElsewhere() async throws {
        var state = try XCTUnwrap(
            JSONSerialization.jsonObject(with: XCTUnwrap(cloud.files["sync_state.json"])) as? [String: Any]
        )
        state["deletedBooks"] = [["id": "B", "remoteFileName": "B.txt", "deletedAtMs": 2000] as [String: Any]]
        cloud.files["sync_state.json"] = try JSONSerialization.data(withJSONObject: state)
        cloud.fails = FailurePoint.list.matches
        for _ in 1...2 { _ = try await sync() }
        cloud.fails = { _ in false }
        _ = try await sync()
        XCTAssertEqual(Set(cloud.deletions), ["deleteFile books/B.txt"])
        XCTAssertEqual(bookFiles(), ["books/A.txt", "books/C.txt", "books/D.txt", "books/local.txt"])
        XCTAssertEqual(shelf(), ["A", "local"])
    }

    private func reopened() -> SyncStripModel {
        SyncStripModel.resolve(isSyncing: false, isError: false, statusMessage: nil, config: repo.loadCloudSyncConfig())
    }

    /// After the app is reopened, only the stored configuration is left to tell how the last sync went.
    func testErrorsOfTheLastSyncAreVisibleOnTheStripAfterReopeningTheApp() async throws {
        cloud.fails = FailurePoint.oneBookDownload.matches
        _ = try await sync()
        XCTAssertEqual(reopened().kind, .error)
        XCTAssertTrue(reopened().primaryText.hasPrefix("上次同步有 1 項異常 · "), reopened().primaryText)

        cloud.fails = { _ in false }
        _ = try await sync()
        XCTAssertEqual(reopened().kind, .synced)
        XCTAssertTrue(reopened().primaryText.hasPrefix("已同步 · "), reopened().primaryText)
    }

    // MARK: - The app is killed

    /// Everything on this device and in the cloud.
    private struct Snapshot {
        var support: [String: Data]
        var books: [String: Data]
        var cloud: [String: Data]
    }

    private nonisolated static func content(of dir: URL) -> [String: Data] {
        let paths = (try? FileManager.default.subpathsOfDirectory(atPath: dir.path)) ?? []
        var files: [String: Data] = [:]
        for path in paths {
            var isDirectory: ObjCBool = false
            let url = dir.appendingPathComponent(path)
            guard FileManager.default.fileExists(atPath: url.path, isDirectory: &isDirectory), !isDirectory.boolValue else { continue }
            files[path] = try? Data(contentsOf: url)
        }
        return files
    }

    private func snapshot() -> Snapshot {
        Snapshot(support: Self.content(of: repo.appSupportDir), books: Self.content(of: repo.booksDir), cloud: cloud.files)
    }

    /// Puts back what was on disk. This is what reopening a killed app finds.
    private func restore(_ snapshot: Snapshot) throws {
        for (dir, files) in [(repo.appSupportDir, snapshot.support), (repo.booksDir, snapshot.books)] {
            for path in Self.content(of: dir).keys where files[path] == nil {
                try FileManager.default.removeItem(at: dir.appendingPathComponent(path))
            }
            for (path, data) in files { try data.write(to: dir.appendingPathComponent(path)) }
        }
        cloud = FakeCloud()
        cloud.files = snapshot.cloud
    }

    private func assertNothingLost(_ label: String) {
        assertCloudBooksKept(label)
        XCTAssertTrue(shelf().contains("local"), label)
        XCTAssertEqual(try? Data(contentsOf: repo.booksDir.appendingPathComponent("local.txt")), text("本機"), label)
    }

    /// Like `assertRecovers`, but D's file may be gone already.
    private func assertCatchesUp(_ label: String) async throws {
        for _ in 1...2 {
            let report = try await sync()
            XCTAssertEqual(report.errors, [], label)
            assertNothingLost(label)
        }
        XCTAssertEqual(shelf(), ["A", "B", "local"], label)
        XCTAssertEqual(bookFiles(), ["books/A.txt", "books/B.txt", "books/C.txt", "books/local.txt"], label)
        XCTAssertLessThanOrEqual(cloud.deletions.count, 1, label)
        XCTAssertEqual(try recordedBooks(), ["A", "B", "local"], label)
    }

    private func recordedBooks() throws -> Set<String> {
        let state = try JSONSerialization.jsonObject(with: XCTUnwrap(cloud.files["sync_state.json"])) as? [String: Any]
        return Set((state?["books"] as? [[String: Any]] ?? []).compactMap { $0["id"] as? String })
    }

    /// What is on disk before and after every call to the cloud during one whole sync.
    private func momentsOfASync() async throws -> [(call: String, isDone: Bool, disk: Snapshot)] {
        var moments: [(call: String, isDone: Bool, disk: Snapshot)] = []
        let (cloud, support, books) = (self.cloud, repo.appSupportDir, repo.booksDir)
        cloud.onCall = { call, isDone in
            let disk = Snapshot(support: Self.content(of: support), books: Self.content(of: books), cloud: cloud.files)
            moments.append((call, isDone, disk))
        }
        let report = try await sync()
        cloud.onCall = { _, _ in }
        XCTAssertEqual(report.errors, [])
        return moments
    }

    func testAnAppKilledAtAnyCallToTheCloudLosesNothingAndCatchesUpWhenReopened() async throws {
        let moments = try await momentsOfASync()
        for point in FailurePoint.allCases {
            XCTAssertTrue(moments.contains { point.matches($0.call) }, "\(point)")
        }
        for (index, moment) in moments.enumerated() {
            let label = "\(index) \(moment.call) done: \(moment.isDone)"
            try restore(moment.disk)
            assertNothingLost(label)
            try await assertCatchesUp(label)
        }
    }

    func testAnAppKilledWhileItSavesTheResultLosesNothingAndCatchesUpWhenReopened() async throws {
        let moments = try await momentsOfASync()
        let saved = try XCTUnwrap(moments.first { $0.call.hasPrefix("uploadBytes") }).disk
        let unsaved = try XCTUnwrap(moments.last { $0.call.hasPrefix("downloadFile") }).disk
        // In the order they are saved. Each is replaced as a whole.
        let files = ["sync_meta.json", "bookshelf.json", "bookmarks.json"]
        for done in 0...files.count {
            var disk = unsaved
            for file in files.prefix(done) { disk.support[file] = try XCTUnwrap(saved.support[file], file) }
            try restore(disk)
            assertNothingLost("\(done) files saved")
            try await assertCatchesUp("\(done) files saved")
        }
    }

    // MARK: - The list of book files is damaged

    /// `entries` as a WebDAV server answers them.
    private nonisolated static func webDavAnswer(_ entries: [RemoteFileEntry]) -> String {
        let responses = entries.map { "<d:response><d:href>/dav/Readify/books/\($0.name)</d:href></d:response>" }
        return "<?xml version=\"1.0\"?><d:multistatus xmlns:d=\"DAV:\">\(responses.joined())</d:multistatus>"
    }

    private nonisolated static func readWebDav(_ answer: String) throws -> [RemoteFileEntry] {
        let folder = try XCTUnwrap(URL(string: "https://dav.example.com/dav/Readify/books/"))
        return try WebDavClient.parseListing(Data(answer.utf8), targetURL: folder)
    }

    func testADamagedListIsReportedAndDeletesNothing() async throws {
        func cut(_ answer: String, before mark: String, _ options: String.CompareOptions = []) -> String {
            String(answer[..<answer.range(of: mark, options: options)!.lowerBound])
        }
        let damages: [(String, (String) -> String)] = [
            ("cut off between two files", { cut($0, before: "<d:response>", .backwards) }),
            ("cut off in a file", { String(cut($0, before: "</d:href>", .backwards).dropLast(3)) }),
            ("only the beginning", { cut($0, before: "<d:response>") }),
            ("a file without a path", { answer in
                var answer = answer
                answer.removeSubrange(answer.range(of: "<d:href>.*?</d:href>", options: .regularExpression)!)
                return answer
            })
        ]
        for (label, damage) in damages {
            try await reset()
            cloud.listing = { try Self.readWebDav(damage(Self.webDavAnswer($0))) }
            for _ in 1...2 {
                let report = try await sync()
                XCTAssertEqual(report.errors.count, 1, label)
                XCTAssertTrue(report.errors.first?.contains("清單") ?? false, label)
                assertNothingLost(label)
                XCTAssertEqual(cloud.deletions, [], label)
            }
            cloud.listing = { try Self.readWebDav(Self.webDavAnswer($0)) }
            try await assertRecovers(label)
        }
    }

    /// For example only the first page. Nothing tells the sync that files are missing from the list.
    func testAReadableListThatLacksFilesDeletesNothing() async throws {
        for missing in [["A.txt"], ["C.txt", "D.txt"], ["A.txt", "B.txt", "C.txt", "D.txt", "local.txt"]] {
            let label = "without \(missing)"
            try await reset()
            cloud.listing = { $0.filter { !missing.contains($0.name) } }
            for _ in 1...2 {
                let report = try await sync()
                XCTAssertEqual(report.errors, [], label)
                assertNothingLost(label)
            }
            cloud.listing = { $0 }
            try await assertRecovers(label)
        }
    }

    // MARK: - The disk is full

    /// Nothing can be written, neither the state files nor, with `books`, the book files.
    private func setDiskFull(_ isFull: Bool, books: Bool = true) {
        for dir in books ? [repo.appSupportDir, repo.booksDir] : [repo.appSupportDir] {
            try? FileManager.default.setAttributes([.posixPermissions: isFull ? 0o555 : 0o755], ofItemAtPath: dir.path)
        }
    }

    func testAFullDiskLeavesTheLocalFilesWholeAndDeletesNothing() async throws {
        for books in [true, false] {
            let label = books ? "nothing can be written" : "the state files cannot be written"
            try await reset()
            let before = snapshot()
            setDiskFull(true, books: books)
            for _ in 1...2 {
                let errors = (try? await sync())?.errors
                XCTAssertNotEqual(errors, [], "\(label): not reported")
                assertNothingLost(label)
                XCTAssertEqual(shelf(), ["local"], label)
                XCTAssertEqual(Self.content(of: repo.appSupportDir), before.support, label)
                XCTAssertEqual(cloud.files["sync_state.json"], before.cloud["sync_state.json"], label)
                XCTAssertEqual(cloud.deletions, [], label)
            }
            setDiskFull(false)
            try await assertRecovers(label)
        }
    }

    /// What a sync saves on this device, in the order it is saved.
    private nonisolated static let stateFiles = ["sync_meta.json", "bookshelf.json", "online_library.json", "bookmarks.json"]

    /// Makes `file` readable but impossible to replace, while everything else can still be written.
    private func setBlocked(_ file: String, _ isBlocked: Bool) {
        let path = repo.appSupportDir.appendingPathComponent(file).path
        try? FileManager.default.setAttributes([.immutable: isBlocked], ofItemAtPath: path)
    }

    private func block(_ file: String) throws {
        let url = repo.appSupportDir.appendingPathComponent(file)
        let content = try Data(contentsOf: url)
        setBlocked(file, true)
        XCTAssertThrowsError(try content.write(to: url, options: .atomic), "\(file) is not blocked")
    }

    private func assertSyncIsStopped(_ label: String, readerSettings: Bool = false) async {
        do {
            _ = try await sync(readerSettings: readerSettings)
            XCTFail("\(label): not reported")
        } catch {
            XCTAssertTrue(error.localizedDescription.contains("無法寫入"), "\(label): \(error.localizedDescription)")
        }
    }

    func testAnyStateFileThatCannotBeWrittenStopsTheSyncAndCountsAsAnError() async throws {
        for file in Self.stateFiles {
            try await reset()
            let record = cloud.files["sync_state.json"]
            try block(file)
            for _ in 1...2 {
                await assertSyncIsStopped(file)
                assertNothingLost(file)
                XCTAssertEqual(cloud.deletions, [], file)
                XCTAssertEqual(cloud.files["sync_state.json"], record, "\(file): the cloud record must stay as it was")
                XCTAssertEqual(repo.loadCloudSyncConfig().lastSyncErrorCount, 1, file)
                XCTAssertEqual(reopened().kind, .error, file)
                XCTAssertTrue(reopened().primaryText.hasPrefix("上次同步有 1 項異常 · "), "\(file): \(reopened().primaryText)")
            }
            setBlocked(file, false)
            try await assertRecovers(file)
            XCTAssertEqual(repo.loadCloudSyncConfig().lastSyncErrorCount, 0, file)
            XCTAssertEqual(reopened().kind, .synced, file)
        }
    }

    func testAStateFileThatCannotBeWrittenIsCountedOnTopOfTheOtherErrorsOfThatSync() async throws {
        cloud.fails = FailurePoint.oneBookDownload.matches
        try block("bookshelf.json")
        await assertSyncIsStopped("bookshelf.json")
        XCTAssertEqual(repo.loadCloudSyncConfig().lastSyncErrorCount, 2)
        assertNothingLost("bookshelf.json")

        cloud.fails = { _ in false }
        setBlocked("bookshelf.json", false)
        try await assertRecovers("bookshelf.json")
    }

    /// The result of a sync is saved last, after the cloud is up to date.
    func testAResultThatCannotBeSavedIsReportedAndLosesNothing() async throws {
        try block("cloud_sync_config.json")
        for _ in 1...2 {
            await assertSyncIsStopped("cloud_sync_config.json")
            assertNothingLost("cloud_sync_config.json")
        }
        setBlocked("cloud_sync_config.json", false)
        try await assertRecovers("cloud_sync_config.json")
    }

    /// If the time of the newer settings were saved without them, they would never be fetched again.
    func testReaderSettingsThatCannotBeWrittenAreReportedAndFetchedAgain() async throws {
        let original = repo.loadSettings()
        repo.saveSettings(original)
        defer {
            setBlocked("reader_settings.json", false)
            repo.saveSettings(original)
            try? FileManager.default.removeItem(at: repo.appSupportDir.appendingPathComponent("device_settings_profiles.json"))
        }
        let savedAt = repo.loadSettingsUpdatedAtMs()
        var newer = original
        newer.fontSizeSp = original.fontSizeSp + 3
        let device = repo.getDeviceSettingsIdentity()
        var state = try XCTUnwrap(
            JSONSerialization.jsonObject(with: XCTUnwrap(cloud.files["sync_state.json"])) as? [String: Any]
        )
        state["deviceSettingsProfiles"] = [device.deviceId: [
            "deviceId": device.deviceId, "platform": device.platform, "formFactor": device.formFactor,
            "deviceModel": device.deviceModel, "updatedAtMs": savedAt + 1000,
            "settings": repo.serializePortableSettings(newer)
        ] as [String: Any]]
        cloud.files["sync_state.json"] = try JSONSerialization.data(withJSONObject: state)

        try block("reader_settings.json")
        await assertSyncIsStopped("reader_settings.json", readerSettings: true)
        XCTAssertEqual(repo.loadSettingsUpdatedAtMs(), savedAt)
        XCTAssertEqual(repo.loadCloudSyncConfig().lastSyncErrorCount, 1)
        assertNothingLost("reader_settings.json")

        setBlocked("reader_settings.json", false)
        let report = try await sync(readerSettings: true)
        XCTAssertEqual(report.errors, [])
        XCTAssertEqual(repo.loadSettings().fontSizeSp, newer.fontSizeSp)
    }

    // MARK: - Half a sync

    /// What Google Drive clients report when the question for the record gets an unreadable answer.
    func testASyncThatCannotLookUpTheCloudRecordTransfersAndChangesNothing() async throws {
        let before = snapshot()
        cloud.fails = FailurePoint.stateDownload.matches
        for _ in 1...2 {
            do {
                _ = try await sync()
                XCTFail("not reported")
            } catch {}
        }
        XCTAssertEqual(cloud.writes, [])
        XCTAssertEqual(cloud.files, before.cloud)
        XCTAssertEqual(Self.content(of: repo.booksDir), before.books)
        XCTAssertEqual(Self.content(of: repo.appSupportDir)["bookshelf.json"], before.support["bookshelf.json"])
        cloud.fails = { _ in false }
        try await assertRecovers("record found again")
    }

    /// The same answer when the record is about to be replaced comes after the book files have been uploaded. Until the
    /// next sync the cloud then holds a book file without a record. That is reported, and nothing depends on it.
    func testASyncThatCannotReplaceTheCloudRecordIsReportedAndTheNextOneCompletesIt() async throws {
        let stateBefore = cloud.files["sync_state.json"]
        cloud.fails = FailurePoint.stateUpload.matches
        for _ in 1...2 {
            do {
                _ = try await sync()
                XCTFail("not reported")
            } catch {}
            assertNothingLost("record not replaced")
            XCTAssertEqual(cloud.writes, ["uploadFile books/local.txt"], "uploaded once, and nothing deleted")
            XCTAssertEqual(cloud.files["sync_state.json"], stateBefore)
        }
        cloud.fails = { _ in false }
        cloud.writes = []
        try await assertRecovers("record replaced")
        XCTAssertFalse(cloud.writes.contains { $0.hasPrefix("uploadFile") }, "nothing is uploaded again")
        XCTAssertEqual(try recordedBooks(), ["A", "B", "local"])
    }
}
