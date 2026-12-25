import SwiftUI
import XCTest
@testable import Readify

final class SyncStripAndTabsTests: XCTestCase {
    private let utc = TimeZone(identifier: "UTC")!

    private func configured(lastSync: Date? = nil, summary: String = "") -> CloudSyncConfig {
        var cfg = CloudSyncConfig()
        cfg.webDav.serverUrl = "https://dav.example.com"
        cfg.lastSyncTimeMs = lastSync.map { Int64($0.timeIntervalSince1970 * 1000) } ?? 0
        cfg.lastSyncSummary = summary
        return cfg
    }

    private func date(_ day: Int, _ hour: Int, _ minute: Int) -> Date {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = utc
        return calendar.date(from: DateComponents(year: 2026, month: 12, day: day, hour: hour, minute: minute))!
    }

    private func resolve(
        syncing: Bool = false, error: Bool = false, message: String? = nil, config: CloudSyncConfig
    ) -> SyncStripModel {
        SyncStripModel.resolve(
            isSyncing: syncing, isError: error, statusMessage: message, config: config,
            now: date(25, 14, 30), timeZone: utc
        )
    }

    private func book(
        _ id: String, read: Int64, added: Int64 = 100, started: Bool = true, progress: Float = 0.3, isRead: Bool = false
    ) -> BookItem {
        BookItem(
            id: id, title: id, format: .EPUB, localPath: "Books/\(id).epub", lastReadTime: read, addedTime: added,
            readingProgress: progress, isRead: isRead, hasStartedReading: started
        )
    }

    // MARK: - Strip

    func testUnconfiguredIsNotAnError() {
        let model = resolve(config: CloudSyncConfig())
        XCTAssertEqual(model.kind, .unconfigured)
        XCTAssertEqual(model.primaryText, "未設定雲端同步")
    }

    func testSyncedShowsTheTimeOfTheLastSync() {
        let sameDay = resolve(config: configured(lastSync: date(25, 9, 5), summary: "[WebDAV] 已同步 3 本進度"))
        XCTAssertEqual(sameDay.kind, .synced)
        XCTAssertEqual(sameDay.primaryText, "已同步 · 09:05")
        XCTAssertEqual(sameDay.summaryText, "上次同步：09:05 · [WebDAV] 已同步 3 本進度")

        XCTAssertEqual(resolve(config: configured(lastSync: date(24, 21, 45))).primaryText, "已同步 · 12/24 21:45")
        XCTAssertEqual(resolve(config: configured()).primaryText, "已連線 · 尚未同步")
    }

    func testSyncingShowsTheLiveMessage() {
        let live = resolve(syncing: true, message: "正在上傳書檔 2/5…", config: configured())
        XCTAssertEqual(live.kind, .syncing)
        XCTAssertEqual(live.primaryText, "正在上傳書檔 2/5…")
        XCTAssertEqual(resolve(syncing: true, message: "  ", config: configured()).primaryText, "正在背景同步…")
    }

    func testErrorShowsItsFirstLineAndKeepsTheRest() {
        let model = resolve(error: true, message: "\n同步失敗：HTTP 500\n詳細原因", config: configured())
        XCTAssertEqual(model.kind, .error)
        XCTAssertEqual(model.primaryText, "同步失敗：HTTP 500")
        XCTAssertTrue(model.summaryText.contains("詳細原因"))
        XCTAssertEqual(resolve(error: true, config: configured()).primaryText, "同步發生異常")
    }

    // MARK: - Reading tab

    func testLatestUnfinishedBookSkipsUnreadAndFinishedBooks() {
        XCTAssertNil(findLatestUnfinishedBook([]))
        let skipped = [
            book("unread", read: 9999, started: false, progress: 0),
            book("marked", read: 8888, progress: 0.5, isRead: true),
            book("finished", read: 7777, progress: 0.99)
        ]
        XCTAssertNil(findLatestUnfinishedBook(skipped))
        XCTAssertEqual(findLatestUnfinishedBook(skipped + [book("a", read: 1), book("b", read: 2)])?.id, "b")
    }

    func testLatestUnfinishedBookBreaksTiesByAddedTimeThenId() {
        XCTAssertEqual(findLatestUnfinishedBook([book("z", read: 5, added: 10), book("a", read: 5, added: 20)])?.id, "a")
        XCTAssertEqual(findLatestUnfinishedBook([book("b", read: 5), book("a", read: 5)])?.id, "b")
        XCTAssertEqual(
            findLatestUnfinishedBook([book("a", read: 5, progress: 0), book("b", read: 5, progress: 0.98)])?.id, "b"
        )
    }

    func testClosingABookReturnsToTheTabItWasOpenedFrom() {
        var tabs = TopTabState()
        tabs.select(.study)
        tabs.select(.reading)
        tabs.select(.reading)
        XCTAssertEqual(tabs.selected, .reading)
        tabs.didCoverTabs()
        XCTAssertEqual(tabs.selected, .study)

        tabs.select(.shelf)
        tabs.didCoverTabs()
        XCTAssertEqual(tabs.selected, .shelf)
    }

    // MARK: - Root view

    @MainActor
    func testReadingTabStaysOnItsEmptyStateWithoutAnUnfinishedBook() async throws {
        try await withRootView(books: []) { window in
            let tabBar = try await self.tabBarController(in: window)
            XCTAssertEqual(tabBar.tabBar.items?.map(\.title), ["書架", "閱讀", "書房"])
            self.select(1, in: tabBar)
            try await Task.sleep(nanoseconds: 1_500_000_000)
            XCTAssertEqual(self.findTabBarController(window.rootViewController)?.selectedIndex, 1)
        }
    }

    @MainActor
    func testReadingTabOpensTheReaderInPlaceOfTheTabs() async throws {
        let repo = AppRepository.shared
        let fileURL = repo.booksDir.appendingPathComponent("tabs-test.txt")
        try Data(String(repeating: "第一章 測試\n內文\n", count: 40).utf8).write(to: fileURL)
        defer { try? FileManager.default.removeItem(at: fileURL) }
        var item = BookItem(id: "tabs-test", title: "測試", format: .TXT, localPath: "Books/tabs-test.txt")
        item.hasStartedReading = true

        try await withRootView(books: [item]) { window in
            let tabBar = try await self.tabBarController(in: window)
            self.select(1, in: tabBar)
            let covered = await self.waitUntil { self.findTabBarController(window.rootViewController) == nil }
            XCTAssertTrue(covered, "the reader should take the place of the tabs")
        }
    }

    @MainActor
    private func withRootView(books: [BookItem], _ body: (UIWindow) async throws -> Void) async throws {
        let repo = AppRepository.shared
        repo.saveCloudSyncConfig(CloudSyncConfig())
        repo.saveBooks(books)
        defer { repo.saveBooks([]) }
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = UIHostingController(rootView: ContentView())
        window.makeKeyAndVisible()
        defer {
            window.isHidden = true
            window.rootViewController = nil
        }
        try await body(window)
    }

    @MainActor
    private func waitUntil(_ condition: () -> Bool) async -> Bool {
        for _ in 0..<100 {
            if condition() { return true }
            try? await Task.sleep(nanoseconds: 100_000_000)
        }
        return condition()
    }

    @MainActor
    private func tabBarController(in window: UIWindow) async throws -> UITabBarController {
        _ = await waitUntil { self.findTabBarController(window.rootViewController) != nil }
        return try XCTUnwrap(findTabBarController(window.rootViewController))
    }

    @MainActor
    private func findTabBarController(_ root: UIViewController?) -> UITabBarController? {
        guard let root else { return nil }
        if let found = root as? UITabBarController { return found }
        return root.children.lazy.compactMap { self.findTabBarController($0) }.first
    }

    /// Selects a tab the way a tap does: UIKit changes the selection, then tells its delegate.
    @MainActor
    private func select(_ index: Int, in controller: UITabBarController) {
        let previous = controller.selectedIndex
        controller.selectedIndex = index
        if #available(iOS 18.0, *), controller.tabs.indices.contains(index), controller.tabs.indices.contains(previous) {
            controller.delegate?.tabBarController?(
                controller, didSelectTab: controller.tabs[index], previousTab: controller.tabs[previous]
            )
        }
        if let selected = controller.viewControllers?[index] {
            controller.delegate?.tabBarController?(controller, didSelect: selected)
        }
    }
}
