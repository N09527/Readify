import SwiftUI
import XCTest
@testable import Readify

final class ReaderSettingsLayersTests: XCTestCase {
    private let fonts = (1...6).map { LocalFontItem(displayName: "Font \($0)", pathOrUri: "/Fonts/\($0).ttf", sourceLabel: "test") }

    func testEveryTextSettingIsInExactlyOnePlace() {
        let layers: [ReaderSettingsTab?] = [nil] + ReaderSettingsTab.allCases
        let vertical = layers.flatMap { TextPanelItem.visible(in: $0, vertical: true) }
        XCTAssertEqual(vertical.count, TextPanelItem.allCases.count)
        XCTAssertEqual(Set(vertical), Set(TextPanelItem.allCases))
        XCTAssertEqual(TextPanelItem.visible(in: nil, vertical: true), [.fontSize, .quickFonts, .themeSwatches])

        let horizontal = layers.flatMap { TextPanelItem.visible(in: $0, vertical: false) }
        XCTAssertEqual(horizontal, vertical.filter { $0 != .verticalNaturalSwipe })
    }

    func testVisualSettingsFollowTheBookType() {
        func items(quick: Bool, isPdf: Bool = false, canReflow: Bool = false, canScroll: Bool = false) -> [VisualPanelItem] {
            VisualPanelItem.visible(quick: quick, isPdf: isPdf, canReflow: canReflow, canScroll: canScroll)
        }
        let shared: [VisualPanelItem] = [.pageTurnAnimation, .spineShadow, .volumeKeys, .eInkMode]
        XCTAssertEqual(items(quick: true), [.comicDirection, .dualPage, .appTheme])
        XCTAssertEqual(items(quick: false), shared)
        XCTAssertEqual(items(quick: false, canScroll: true), [.presentationMode] + shared)
        XCTAssertEqual(
            items(quick: true, isPdf: true, canReflow: true),
            [.pdfAutoCrop, .pdfNightInvert, .pdfReflow, .dualPage, .appTheme]
        )
        XCTAssertEqual(items(quick: true, isPdf: true), [.pdfAutoCrop, .pdfNightInvert, .dualPage, .appTheme])
        XCTAssertEqual(items(quick: false, isPdf: true), shared)
    }

    func testQuickFontsAlwaysShowTheSelectedFont() {
        XCTAssertEqual(quickFontChoices(fonts, selectedPath: nil), Array(fonts.prefix(4)))
        XCTAssertEqual(quickFontChoices(fonts, selectedPath: fonts[2].pathOrUri), Array(fonts.prefix(4)))
        XCTAssertEqual(quickFontChoices(fonts, selectedPath: fonts[5].pathOrUri), [fonts[5], fonts[0], fonts[1], fonts[2]])
        XCTAssertEqual(quickFontChoices(fonts, selectedPath: "/Fonts/removed.ttf"), Array(fonts.prefix(4)))
        XCTAssertEqual(quickFontChoices([], selectedPath: "/Fonts/removed.ttf"), [])
    }

    func testPanelStartsCollapsedAndRepeatedRequestsScrollAgain() {
        var state = ReaderSettingsLayersState()
        XCTAssertFalse(state.isExpanded)
        XCTAssertNil(state.scrollRequest)
        state.expand(to: .fontList)
        let first = state.scrollRequest
        XCTAssertTrue(state.isExpanded)
        XCTAssertEqual(first?.anchor, .fontList)
        state.expand(to: .fontList)
        XCTAssertNotEqual(state.scrollRequest, first)
        state.collapse()
        XCTAssertFalse(state.isExpanded)
        XCTAssertEqual(state.scrollRequest?.anchor, .quickLayer)
    }
}

/// The real reader screen: changing settings and reopening the book must not move the saved position.
@MainActor
final class ReaderPositionTests: XCTestCase {
    private final class Model: ObservableObject {
        @Published var settings = ReaderSettings()
    }

    private struct Host: View {
        @ObservedObject var model: Model
        let book: BookItem

        var body: some View {
            ReaderScreen(
                book: book, repository: .shared, settings: model.settings, fontScanVersion: 0,
                onSettingsChange: { model.settings = $0 }, onImportFontFiles: {}, onPickFontsFolder: {},
                onSwitchBackToPdfOriginal: nil, onMenuVisibilityChange: { _ in }, onExitReader: {}
            )
        }
    }

    private let repo = AppRepository.shared
    private var fileURL: URL { repo.booksDir.appendingPathComponent("position-test.txt") }
    private var savedOffset: Int { repo.loadBooks().first?.lastCharOffset ?? -1 }

    override func setUp() async throws {
        let paragraphs = (1...30).map { "段落\($0)" + String(repeating: "閱讀位置不應該因為調整設定而改變，", count: 12 + $0) }
        try Data(("第一章 測試\n" + paragraphs.joined(separator: "\n")).utf8).write(to: fileURL)
    }

    override func tearDown() async throws {
        repo.saveBooks([])
        try? FileManager.default.removeItem(at: fileURL)
    }

    func testChangingSettingsAndReopeningKeepsThePosition() async throws {
        for mode in WritingMode.allCases {
            for dual in [DualPageMode.SINGLE, .DUAL] {
                let model = Model()
                model.settings.writingMode = mode
                model.settings.dualPageMode = dual
                let label = "\(mode) \(dual)"

                let start = try await withReader(model, openedAt: 5000) {
                    let opened = try await self.settledOffset()
                    for _ in 0..<3 {
                        model.settings.fontSizeSp = 27
                        _ = try await self.settledOffset()
                        model.settings.fontSizeSp = 20
                        _ = try await self.settledOffset()
                    }
                    XCTAssertEqual(self.savedOffset, opened, "after changing the font size, \(label)")
                    return opened
                }
                XCTAssertGreaterThan(start, 3000, label)
                XCTAssertLessThanOrEqual(start, 5000, label)

                try await withReader(model, openedAt: start) {
                    let reopened = try await self.settledOffset()
                    XCTAssertEqual(reopened, start, "after reopening, \(label)")
                }
            }
        }
    }

    func testTempLegacyNumbers() async throws {
        for legacy in [true, false] {
            ReadingAnchor.legacy = legacy
            defer { ReadingAnchor.legacy = false }
            for mode in WritingMode.allCases {
                let model = Model()
                model.settings.writingMode = mode
                model.settings.dualPageMode = .SINGLE
                try await withReader(model, openedAt: 5000) {
                    var seen = [try await self.settledOffset()]
                    for i in 0..<6 {
                        model.settings.fontBold = i % 2 == 0
                        seen.append(try await self.settledOffset())
                    }
                    print("LEGACY|\(legacy)|\(mode)|\(seen)|")
                }
            }
        }
    }

    private func withReader<Result>(
        _ model: Model, openedAt offset: Int, _ body: () async throws -> Result
    ) async throws -> Result {
        var book = BookItem(id: "position-test", title: "測試", format: .TXT, localPath: "Books/position-test.txt")
        book.lastCharOffset = offset
        repo.saveBooks([book])
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = UIHostingController(rootView: Host(model: model, book: book))
        window.makeKeyAndVisible()
        defer {
            window.isHidden = true
            window.rootViewController = nil
        }
        return try await body()
    }

    /// The saved position once the reader has opened the book and saved nothing new for a while.
    private func settledOffset() async throws -> Int {
        var last = -1
        var unchanged = 0
        for _ in 0..<150 {
            try await Task.sleep(nanoseconds: 100_000_000)
            let now = repo.loadBooks().first?.hasStartedReading == true ? savedOffset : -1
            unchanged = now == last ? unchanged + 1 : 0
            last = now
            if now >= 0 && unchanged >= 8 { return now }
        }
        XCTFail("the reader did not settle")
        return last
    }
}
