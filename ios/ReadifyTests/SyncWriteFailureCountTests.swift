import XCTest
@testable import Readify

/// Files a sync writes next to the shelf: extension records, the settings of all devices, the id of this device and
/// covers. If one cannot be written, the sync says so, and the status strip still counts it after the app is reopened.
@MainActor
final class SyncWriteFailureCountTests: XCTestCase {
    private let repo = AppRepository.shared
    private var cloud = FakeCloud()
    private var originals: [String: Data] = [:]

    private nonisolated static let extensionMeta = "extension_backup_meta.json"
    private nonisolated static let profiles = "device_settings_profiles.json"
    private nonisolated static let identity = "device_identity.json"
    private nonisolated static let files = [extensionMeta, profiles, identity]

    /// A CBZ whose only page, and so its cover, is "cover".
    private let comic = Data(base64Encoded: "UEsDBBQAAAAAAAAAIVzFhgiNBQAAAAUAAAAHAAAAMDAxLmpwZ2NvdmVyUEsBAhQDFAAAAAAAAAAhXMWGCI0FAAAABQAAAAcAAAAAAAAAAAAAAIABAAAAADAwMS5qcGdQSwUGAAAAAAEAAQA1AAAAKgAAAAAA")!
    private let cover = Data("cover".utf8)
    private let onlineWork = OnlineWorkRecord(
        sourceId: "1", sourceName: "來源", workUrl: "/work", title: "線上作品",
        thumbnailUrl: "https://\(CoverStub.host)/cover.jpg", inShelf: true
    )

    override func setUp() async throws {
        clear()
        for file in Self.files { originals[file] = try? Data(contentsOf: url(file)) }
        repo.saveCloudSyncConfig(config())
        cloud = FakeCloud()
        URLProtocol.registerClass(CoverStub.self)
    }

    override func tearDown() async throws {
        URLProtocol.unregisterClass(CoverStub.self)
        clear()
        for file in Self.files {
            if let original = originals[file] {
                try original.write(to: url(file))
            } else {
                try? FileManager.default.removeItem(at: url(file))
            }
        }
    }

    private func clear() {
        for file in Self.files { setBlocked(file, false) }
        setCoversWritable(true)
        repo.saveBooks([])
        repo.saveAllBookmarks([])
        repo.saveDeletedBookmarkIds([])
        repo.saveDeletedBookTombstones([])
        repo.saveSavedFolderTimestamps([:])
        repo.saveDeletedFolderTimestamps([:])
        OnlineLibraryStore.shared.replaceSyncedState(mergedWorks: [], mergedDeletedSyncKeys: [], repository: repo)
        repo.saveCloudSyncConfig(CloudSyncConfig())
        for file in [bookURL, coverURL("A"), coverURL(onlineWork.bookId)] { try? FileManager.default.removeItem(at: file) }
    }

    private func url(_ file: String) -> URL { repo.appSupportDir.appendingPathComponent(file) }
    private var bookURL: URL { repo.booksDir.appendingPathComponent("A.cbz") }
    private func coverURL(_ id: String) -> URL { repo.coversDir.appendingPathComponent("\(id).img") }

    private func setBlocked(_ file: String, _ isBlocked: Bool) {
        try? FileManager.default.setAttributes([.immutable: isBlocked], ofItemAtPath: url(file).path)
    }

    /// Makes `file` readable but impossible to replace, while everything else can still be written.
    private func block(_ file: String, content: Data? = nil) throws {
        let content = content ?? (try? Data(contentsOf: url(file))) ?? Data("{}".utf8)
        try content.write(to: url(file), options: .atomic)
        setBlocked(file, true)
        XCTAssertThrowsError(try content.write(to: url(file), options: .atomic), "\(file) is not blocked")
    }

    private func setCoversWritable(_ isWritable: Bool) {
        try? FileManager.default.setAttributes(
            [.posixPermissions: isWritable ? 0o755 : 0o555], ofItemAtPath: repo.coversDir.path
        )
    }

    private func config(readerSettings: Bool = false, extensions: Bool = false) -> CloudSyncConfig {
        var cfg = CloudSyncConfig()
        cfg.autoSyncOnBookOpenClose = false
        cfg.syncReaderSettings = readerSettings
        cfg.syncExtensions = extensions
        cfg.webDav.serverUrl = "https://dav.example.com"
        return cfg
    }

    private func sync(_ config: CloudSyncConfig, repository: AppRepository? = nil) async throws -> SyncReport {
        let cloud = self.cloud
        let report = try await CloudSyncManager(repository: repository ?? repo, clientFactory: { _ in cloud })
            .syncNow(config: config, onConfigUpdated: { _ in }, onProgress: { _ in })
        XCTAssertEqual(cloud.deletions, [])
        return report
    }

    /// Book A, which another device has uploaded, and whatever else `more` puts in the record.
    private func putInCloud(_ more: [String: Any] = [:]) throws {
        let book: [String: Any] = [
            "id": "A", "title": "書 A", "author": "x", "format": "CBZ", "contentType": "COMIC", "ext": "cbz",
            "remoteFileName": "A.cbz", "addedTime": 1000, "lastReadTime": 1000, "contentHash": repo.fingerprint(of: comic)
        ]
        cloud.files["books/A.cbz"] = comic
        var state: [String: Any] = ["schemaVersion": 2, "books": [book]]
        state.merge(more) { _, new in new }
        cloud.files["sync_state.json"] = try JSONSerialization.data(withJSONObject: state)
    }

    private func recordInCloud() throws -> [String: Any] {
        try XCTUnwrap(JSONSerialization.jsonObject(with: XCTUnwrap(cloud.files["sync_state.json"])) as? [String: Any])
    }

    private func shelf() -> Set<String> { Set(repo.loadBooks().map(\.id)) }

    private func assertCounted(_ count: Int, _ label: String) {
        let config = repo.loadCloudSyncConfig()
        XCTAssertEqual(config.lastSyncErrorCount, count, label)
        let strip = SyncStripModel.resolve(isSyncing: false, isError: false, statusMessage: nil, config: config)
        XCTAssertEqual(strip.kind, count == 0 ? .synced : .error, label)
        if count > 0 {
            XCTAssertTrue(strip.primaryText.hasPrefix("上次同步有 \(count) 項異常 · "), "\(label): \(strip.primaryText)")
        }
    }

    // MARK: - Extension records

    /// The cloud record is made from this file, so going on would undo in the cloud what another device has changed.
    func testExtensionRecordsThatCannotBeWrittenStopTheSyncAndCount() async throws {
        let repoKey = "https://extensions.example.com/repo"
        try putInCloud(["extensionsBackup": ["deletedRepos": [repoKey: 5000]]])
        let record = cloud.files["sync_state.json"]
        try block(Self.extensionMeta)
        for failsToDownload in [false, true] {
            cloud.fails = { failsToDownload && $0 == "downloadFile books/A.cbz" }
            do {
                _ = try await sync(config(extensions: true))
                XCTFail("not reported")
            } catch {
                XCTAssertTrue(error.localizedDescription.contains("無法寫入"), error.localizedDescription)
            }
            assertCounted(failsToDownload ? 2 : 1, "another error: \(failsToDownload)")
            XCTAssertEqual(cloud.files["sync_state.json"], record)
            XCTAssertEqual(cloud.writes, [])
        }

        cloud.fails = { _ in false }
        setBlocked(Self.extensionMeta, false)
        let report = try await sync(config(extensions: true))
        XCTAssertEqual(report.errors, [])
        assertCounted(0, "recovered")
        XCTAssertEqual(shelf(), ["A"])
        let backup = try XCTUnwrap(try recordInCloud()["extensionsBackup"] as? [String: Any])
        XCTAssertEqual((backup["deletedRepos"] as? [String: Any])?[repoKey] as? Int, 5000)
    }

    // MARK: - Settings of all devices, id of this device

    /// A sync does not depend on these files, so the books are still synced.
    private func assertBooksSyncedWithOneError(_ report: SyncReport, _ label: String) throws {
        XCTAssertEqual(report.errors.count, 1, "\(label): \(report.errors)")
        XCTAssertTrue(report.errors.first?.contains("無法寫入") ?? false, "\(label): \(report.errors)")
        assertCounted(1, label)
        XCTAssertEqual(shelf(), ["A"], label)
        XCTAssertNotNil(try recordInCloud()["updatedAtMs"], "\(label): the cloud record was not replaced")
    }

    func testSettingsOfOtherDevicesThatCannotBeWrittenCountButDoNotStopTheSync() async throws {
        let other: [String: Any] = [
            "deviceId": "ios_other", "platform": "ios", "formFactor": "other", "deviceModel": "other", "updatedAtMs": 1000,
            "settings": repo.serializePortableSettings(ReaderSettings())
        ]
        for readerSettings in [true, false] {
            let label = "settings are synced: \(readerSettings)"
            try putInCloud(["deviceSettingsProfiles": ["ios_other": other]])
            try block(Self.profiles, content: Data("{}".utf8))
            for _ in 1...2 {
                let report = try await sync(config(readerSettings: readerSettings))
                try assertBooksSyncedWithOneError(report, label)
                XCTAssertNotNil((try recordInCloud()["deviceSettingsProfiles"] as? [String: Any])?["ios_other"], label)
            }
            setBlocked(Self.profiles, false)
            let report = try await sync(config(readerSettings: readerSettings))
            XCTAssertEqual(report.errors, [], label)
            assertCounted(0, label)
            XCTAssertNotNil(repo.loadCachedDeviceSettingsProfiles()["ios_other"], label)
        }
    }

    func testAnIdOfThisDeviceThatCannotBeSavedAnywhereCountsButDoesNotStopTheSync() async throws {
        let other = AppRepository(deviceIdKeychain: DeviceIdKeychain(load: { nil }, save: { _ in false }))
        try putInCloud()
        try block(Self.identity, content: Data("{}".utf8))
        for _ in 1...2 {
            let report = try await sync(config(readerSettings: true), repository: other)
            try assertBooksSyncedWithOneError(report, "blocked")
        }
        setBlocked(Self.identity, false)
        let report = try await sync(config(readerSettings: true), repository: other)
        XCTAssertEqual(report.errors, [])
        assertCounted(0, "recovered")
        XCTAssertEqual(other.getDeviceSettingsIdentity(), other.getDeviceSettingsIdentity(), "the id is kept")
    }

    /// The file is only a second copy.
    func testAnIdOfThisDeviceThatIsInTheKeychainIsNotAnError() async throws {
        let other = AppRepository(deviceIdKeychain: DeviceIdKeychain(load: { nil }, save: { _ in true }))
        try putInCloud()
        try block(Self.identity, content: Data("{}".utf8))
        let report = try await sync(config(readerSettings: true), repository: other)
        XCTAssertEqual(report.errors, [])
        assertCounted(0, "in the keychain")
    }

    // MARK: - Covers

    func testACoverOfADownloadedBookThatCannotBeWrittenCountsAndTheBookIsKept() async throws {
        try putInCloud()
        setCoversWritable(false)
        let report = try await sync(config())
        XCTAssertEqual(report.errors.count, 1, "\(report.errors)")
        XCTAssertTrue(report.errors.first?.contains("封面") ?? false, "\(report.errors)")
        XCTAssertEqual(report.downloadedBooks, 1)
        assertCounted(1, "cover")
        XCTAssertEqual(shelf(), ["A"])
        XCTAssertEqual(try Data(contentsOf: bookURL), comic)

        setCoversWritable(true)
        let next = try await sync(config())
        XCTAssertEqual(next.errors, [])
        assertCounted(0, "recovered")
    }

    func testACoverOfADownloadedBookIsSaved() async throws {
        try putInCloud()
        let report = try await sync(config())
        XCTAssertEqual(report.errors, [])
        assertCounted(0, "nothing blocked")
        XCTAssertEqual(try Data(contentsOf: coverURL("A")), cover)
    }

    /// The file on this device is incomplete, so the book is downloaded again.
    func testACoverOfABookThatIsDownloadedAgainCounts() async throws {
        try putInCloud()
        _ = try await sync(config())
        try comic.prefix(comic.count / 2).write(to: bookURL)
        setCoversWritable(false)
        let report = try await sync(config())
        XCTAssertEqual(report.errors.count, 1, "\(report.errors)")
        XCTAssertEqual(report.downloadedBooks, 1)
        assertCounted(1, "downloaded again")
        XCTAssertEqual(try Data(contentsOf: bookURL), comic)
        XCTAssertEqual(try Data(contentsOf: coverURL("A")), cover, "the cover from before stays")
    }

    /// With extensions, a sync tries every missing cover twice. That is still one error.
    func testACoverOfAnOnlineWorkThatCannotBeWrittenCountsOnceAndIsWrittenByTheNextSync() async throws {
        for extensions in [false, true] {
            let label = "extensions are synced: \(extensions)"
            try? FileManager.default.removeItem(at: coverURL(onlineWork.bookId))
            cloud.files = [:]
            OnlineLibraryStore.shared.replaceSyncedState(
                mergedWorks: [onlineWork], mergedDeletedSyncKeys: [], repository: repo
            )
            setCoversWritable(false)
            for _ in 1...2 {
                let report = try await sync(config(extensions: extensions))
                XCTAssertEqual(report.errors.count, 1, "\(label): \(report.errors)")
                XCTAssertTrue(report.errors.first?.contains("封面") ?? false, "\(label): \(report.errors)")
                assertCounted(1, label)
            }
            setCoversWritable(true)
            let report = try await sync(config(extensions: extensions))
            XCTAssertEqual(report.errors, [], label)
            assertCounted(0, label)
            XCTAssertEqual(try Data(contentsOf: coverURL(onlineWork.bookId)), cover, label)
        }
    }
}

/// Answers every request for a cover.
private final class CoverStub: URLProtocol {
    static let host = "covers.example.com"

    override class func canInit(with request: URLRequest) -> Bool { request.url?.host == host }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let response = HTTPURLResponse(url: request.url!, statusCode: 200, httpVersion: nil, headerFields: nil)!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data("cover".utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}
