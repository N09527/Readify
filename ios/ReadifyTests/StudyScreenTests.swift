import SwiftUI
import XCTest
@testable import Readify

final class StudySummaryTests: XCTestCase {
    /// Every field differs from its default, so that a lost one shows.
    private func fullConfig() -> CloudSyncConfig {
        CloudSyncConfig(
            activeProvider: .GOOGLE_DRIVE, autoSyncOnBookOpenClose: false, syncBookFiles: false, syncReaderSettings: false,
            syncExtensions: false, lastSyncTimeMs: 1234, lastSyncSummary: "摘要",
            webDav: WebDavConfig(serverUrl: "https://dav.example.com", username: "u", password: "p", remoteFolder: "W"),
            googleDrive: GoogleDriveConfig(
                clientId: "gid", clientSecret: "gs", redirectUri: "http://127.0.0.1:1/cb", accessToken: "ga",
                refreshToken: "gr", tokenExpiresAtMs: 5, remoteFolder: "G"
            ),
            oneDrive: OneDriveConfig(
                clientId: "oid", tenantId: "consumers", redirectUri: "x://cb", accessToken: "oa", refreshToken: "or",
                tokenExpiresAtMs: 6, remoteFolder: "O"
            )
        )
    }

    func testEachServiceShowsItsOwnState() {
        let empty = CloudSyncConfig()
        XCTAssertEqual(CloudProviderType.allCases.map { StudyProviderSummary($0, in: empty).isConfigured }, [false, false, false])
        XCTAssertEqual(
            CloudProviderType.allCases.map { StudyProviderSummary($0, in: empty).status },
            ["尚未設定", "尚未授權登入", "尚未授權登入"]
        )
        let full = fullConfig()
        XCTAssertEqual(CloudProviderType.allCases.map { StudyProviderSummary($0, in: full).isConfigured }, [true, true, true])
        XCTAssertEqual(CloudProviderType.allCases.map { StudyProviderSummary($0, in: full).remoteFolder }, ["W", "G", "O"])

        var blank = full
        blank.webDav.remoteFolder = "  "
        XCTAssertEqual(StudyProviderSummary(.WEBDAV, in: blank).remoteFolder, "Readify")
    }

    func testChangingTheServiceKeepsEveryOtherSetting() {
        let repo = AppRepository.shared
        defer { repo.saveCloudSyncConfig(CloudSyncConfig()) }
        let full = fullConfig()
        for provider in CloudProviderType.allCases {
            repo.saveCloudSyncConfig(full.using(provider))
            let stored = repo.loadCloudSyncConfig()
            XCTAssertEqual(stored.activeProvider, provider)
            XCTAssertEqual(stored.using(full.activeProvider), full)
        }
    }

    func testPreferenceSummariesFollowTheSettings() {
        var settings = ReaderSettings()
        XCTAssertEqual(StudySummaries.readingPreferences(settings), "直排 · 仿真翻頁 · 20 pt · 音量鍵翻頁")
        XCTAssertEqual(StudySummaries.appearance(settings), "跟隨系統 · 標準書封 · 系統預設明體")
        settings.eInkMode = true
        settings.volumeKeyPageTurn = false
        settings.shelfCoverSize = .LARGE
        settings.customFontName = "源樣明體"
        XCTAssertEqual(StudySummaries.readingPreferences(settings), "直排 · 無動畫（電子紙） · 20 pt")
        XCTAssertEqual(StudySummaries.appearance(settings), "電子紙模式 · 大書封 · 源樣明體")
    }

    func testExtensionSummary() {
        XCTAssertEqual(StudySummaries.extensions(sources: 3, repos: 2), "已啟用來源：3 個 · 2 個儲存庫")
        XCTAssertEqual(StudySummaries.extensions(sources: 0, repos: 0), "已啟用來源：0 個 · 管理儲存庫與擴充套件")
    }
}

/// A sync never deletes a book that only the cloud has, with the list of the study tab in use between the syncs.
/// A and B are recorded and have files, C has only a file. This shelf starts empty.
@MainActor
final class StudyCloudLibraryTests: XCTestCase {
    private let repo = AppRepository.shared
    private var cloud = FakeCloud()
    private var retrievals = 0

    override func setUp() async throws {
        removeBookFiles()
        repo.saveBooks([])
        repo.saveAllBookmarks([])
        repo.saveDeletedBookmarkIds([])
        repo.saveDeletedBookTombstones([])
        repo.saveSavedFolderTimestamps([:])
        repo.saveDeletedFolderTimestamps([:])
        OnlineLibraryStore.shared.replaceSyncedState(mergedWorks: [], mergedDeletedSyncKeys: [], repository: repo)
        repo.saveCloudSyncConfig(config)
        retrievals = 0
        cloud = FakeCloud()
        for id in ["A", "B", "C"] {
            cloud.files["books/\(id).txt"] = Data(String(repeating: "第一章 \(id)\n內文\n", count: 40).utf8)
        }
        cloud.files["sync_state.json"] = try JSONSerialization.data(withJSONObject: [
            "schemaVersion": 2, "deletedBooks": [Any](), "bookmarks": [Any](),
            "books": ["A", "B"].map { id in
                [
                    "id": id, "title": "書 \(id)", "author": "x", "format": "TXT", "contentType": "TEXT", "ext": "txt",
                    "remoteFileName": "\(id).txt", "addedTime": 1000, "lastReadTime": 1000, "contentHash": cloud.files["books/\(id).txt"].map { repo.fingerprint(of: $0) } ?? "hash-\(id)"
                ] as [String: Any]
            }
        ] as [String: Any])
    }

    override func tearDown() async throws {
        repo.saveBooks([])
        repo.saveDeletedBookTombstones([])
        repo.saveCloudSyncConfig(CloudSyncConfig())
        removeBookFiles()
    }

    private func removeBookFiles() {
        for id in ["A", "B", "C"] {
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

    private func sync(bookFiles: Bool) async throws {
        let report = try await manager.syncNow(
            config: config, syncBookFilesOverride: bookFiles, onConfigUpdated: { _ in }, onProgress: { _ in }
        )
        XCTAssertEqual(report.errors, [])
    }

    private func library() -> CloudLibraryModel {
        .forStudy(repository: repo, manager: manager, onConfigUpdated: { _ in }, onRetrieved: { self.retrievals += 1 })
    }

    private func listed(_ library: CloudLibraryModel) -> Set<String> {
        Set(library.state.books?.map(\.bookId) ?? [])
    }

    func testSyncsNeverDeleteABookOnlyTheCloudHas() async throws {
        let library = library()
        let original = cloud.files.filter { $0.key.hasPrefix("books/") }
        for round in 1...3 {
            await library.refresh()
            XCTAssertFalse(library.state.isError, library.state.message ?? "")
            XCTAssertEqual(listed(library), ["A", "B", "C"], "第 \(round) 輪")

            let book = try XCTUnwrap(library.state.books?.first { $0.bookId == "C" })
            library.askDelete(book)
            library.cancelDelete()

            try await sync(bookFiles: false)
            XCTAssertEqual(cloud.deletions, [], "第 \(round) 輪")
        }
        // The full sync brings A and B to this shelf. C stays in the cloud, and only there.
        for _ in 1...2 { try await sync(bookFiles: true) }
        await library.refresh(quiet: true)
        XCTAssertEqual(listed(library), ["C"])
        XCTAssertEqual(cloud.deletions, [])
        XCTAssertEqual(cloud.files.filter { $0.key.hasPrefix("books/") }, original)
    }

    func testRetrievingLeavesTheCloudAsItIs() async throws {
        let library = library()
        await library.refresh()
        await library.retrieve(try XCTUnwrap(library.state.books?.first { $0.bookId == "A" }))
        XCTAssertFalse(library.state.isError, library.state.message ?? "")
        XCTAssertEqual(retrievals, 1)
        XCTAssertEqual(repo.loadBooks().map(\.id), ["A"])
        XCTAssertEqual(listed(library), ["B", "C"])
        XCTAssertEqual(cloud.writes, [])
    }

    func testOnlyAConfirmedDeletionRemovesABook() async throws {
        let library = library()
        await library.refresh()
        let book = try XCTUnwrap(library.state.books?.first { $0.bookId == "C" })
        library.askDelete(book)
        XCTAssertEqual(cloud.writes, [])
        await library.confirmDelete(book)
        XCTAssertEqual(cloud.writes, ["deleteFile books/C.txt"])
        XCTAssertEqual(retrievals, 0)
        try await sync(bookFiles: true)
        XCTAssertEqual(cloud.deletions, ["deleteFile books/C.txt"])
        XCTAssertNotNil(cloud.files["books/A.txt"])
        XCTAssertNotNil(cloud.files["books/B.txt"])
    }
}

/// The pages of the study tab, shown in a window.
@MainActor
final class StudyNavigationTests: XCTestCase {
    private struct Host: View {
        let path: [StudyPage]
        let asked: () -> Void
        @State var showsSyncSettings: Bool

        var body: some View {
            StudyScreen(
                repository: .shared, settings: ReaderSettings(), storedConfigVersion: 0, fontScanVersion: 0,
                showsSyncSettings: Binding(
                    get: { showsSyncSettings },
                    set: {
                        showsSyncSettings = $0
                        if !$0 { asked() }
                    }
                ),
                onConfigChanged: { _ in }, onSyncCompleted: {}, onSettingsChange: { _ in }, onImportFontFiles: {},
                onPickFontsFolder: {}, onOpenExtensions: {}, path: path
            )
        }
    }

    override func setUp() async throws {
        AppRepository.shared.saveCloudSyncConfig(CloudSyncConfig())
    }

    func testEveryPageOpens() async throws {
        let pages: [(StudyPage, String)] = [
            (.cloudLibrary, "雲端書庫"), (.provider(.WEBDAV), "WebDAV"), (.provider(.GOOGLE_DRIVE), "Google Drive"),
            (.provider(.ONEDRIVE), "OneDrive"), (.readingPreferences, "閱讀偏好"), (.appearanceAndFont, "外觀與字體")
        ]
        for (page, title) in pages {
            try await withWindow(Host(path: [page], asked: {}, showsSyncSettings: false)) { window in
                let opened = await self.waitUntil {
                    self.navigation(window.rootViewController)?.topViewController?.navigationItem.title == title
                }
                XCTAssertTrue(opened, title)
            }
        }
    }

    func testAskingForTheSyncSettingsLeavesASubpage() async throws {
        var asked = false
        let host = Host(path: [.readingPreferences], asked: { asked = true }, showsSyncSettings: true)
        try await withWindow(host) { window in
            let back = await self.waitUntil {
                asked && self.navigation(window.rootViewController)?.viewControllers.count == 1
            }
            XCTAssertTrue(back)
        }
    }

    private func withWindow<Root: View>(_ root: Root, _ body: (UIWindow) async throws -> Void) async throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = UIHostingController(rootView: root)
        window.makeKeyAndVisible()
        defer {
            window.isHidden = true
            window.rootViewController = nil
        }
        try await body(window)
    }

    private func waitUntil(_ condition: () -> Bool) async -> Bool {
        for _ in 0..<50 {
            if condition() { return true }
            try? await Task.sleep(nanoseconds: 100_000_000)
        }
        return condition()
    }

    private func navigation(_ root: UIViewController?) -> UINavigationController? {
        guard let root else { return nil }
        if let found = root as? UINavigationController { return found }
        return root.children.lazy.compactMap { self.navigation($0) }.first
    }
}
