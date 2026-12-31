import SwiftUI
import XCTest
@testable import Readify

/// "Increase Contrast" and "Reduce Motion" are two settings: the first changes colors only, the second animations only.
@MainActor
final class SystemAccessibilityTests: XCTestCase {
    private let palettes: [(String, ReadifyPalette)] = [
        ("light", .light), ("dark", .dark), ("sepia", .sepia), ("paper", .paper), ("visualStudio", .visualStudio), ("eInk", .eInk)
    ]

    // MARK: - Increase Contrast

    func testIncreasedContrastMakesTextAndBordersStandOut() {
        for (name, p) in palettes {
            for (ground, background) in [
                ("background", p.background), ("surface", p.surface), ("surfaceContainer", p.surfaceContainer)
            ] {
                for (token, color) in [
                    ("textPrimary", p.textPrimary), ("textSecondary", p.textSecondary), ("primary", p.primary),
                    ("accentAmber", p.accentAmber), ("success", p.success), ("danger", p.danger)
                ] {
                    XCTAssertGreaterThanOrEqual(contrast(color, background, .high), 7, "\(name) \(token) on \(ground)")
                }
                XCTAssertGreaterThanOrEqual(contrast(p.border, background, .high), 4.5, "\(name) border on \(ground)")
                XCTAssertGreaterThanOrEqual(contrast(p.controlTint, background, .high), 7, "\(name) controlTint fg on \(ground)")
            }
            XCTAssertGreaterThanOrEqual(contrast(p.onControlTint, p.controlTint, .normal), 4.5, "\(name) normal onControlTint")
            XCTAssertGreaterThanOrEqual(contrast(p.onControlTint, p.controlTint, .high), 7, "\(name) high onControlTint")
            XCTAssertGreaterThanOrEqual(contrast(p.onPrimaryContainer, p.primaryContainer, .high), 7, name)
        }
    }

    func testSepiaSecondaryTextMeetsAAAndOtherThemesStayUnchanged() {
        for (ground, background) in [
            ("background", ReadifyPalette.sepia.background),
            ("surface", ReadifyPalette.sepia.surface),
            ("surfaceContainer", ReadifyPalette.sepia.surfaceContainer)
        ] {
            XCTAssertGreaterThanOrEqual(
                contrast(ReadifyPalette.sepia.textSecondary, background, .normal), 4.5, "sepia normal textSecondary on \(ground)"
            )
            XCTAssertGreaterThanOrEqual(
                contrast(ReadifyPalette.sepia.textSecondary, background, .high), 7, "sepia high textSecondary on \(ground)"
            )
        }
        // Dark themes stay untouched.
        XCTAssertEqual(components(ReadifyPalette.dark.textSecondary, .normal), components(Color(uiColor: UIColor(hex: 0x9AA3A1)), .normal))
        XCTAssertEqual(components(ReadifyPalette.visualStudio.textSecondary, .normal), components(Color(uiColor: UIColor(hex: 0x9BA6A4)), .normal))
    }

    func testStudyStatusBannerCompositedBackgroundContrastOnAllGrounds() {
        for (name, p) in palettes where !p.isEInk {
            for reduceTransparency in [false, true] {
                let errBg = Color(uiColor: StudyStatusBanner.effectiveBackground(isError: true, palette: p, reduceTransparency: reduceTransparency))
                let okBg = Color(uiColor: StudyStatusBanner.effectiveBackground(isError: false, palette: p, reduceTransparency: reduceTransparency))
                XCTAssertGreaterThanOrEqual(contrast(p.danger, errBg, .normal), 4.5, "\(name) err normal rt=\(reduceTransparency)")
                XCTAssertGreaterThanOrEqual(contrast(p.danger, errBg, .high), 7, "\(name) err high rt=\(reduceTransparency)")
                XCTAssertGreaterThanOrEqual(contrast(p.textPrimary, okBg, .normal), 4.5, "\(name) ok normal rt=\(reduceTransparency)")
                XCTAssertGreaterThanOrEqual(contrast(p.textPrimary, okBg, .high), 7, "\(name) ok high rt=\(reduceTransparency)")
                XCTAssertGreaterThanOrEqual(contrast(p.primary, okBg, .normal), 4.5, "\(name) ok icon normal rt=\(reduceTransparency)")
                XCTAssertGreaterThanOrEqual(contrast(p.primary, okBg, .high), 7, "\(name) ok icon high rt=\(reduceTransparency)")
            }
        }
    }

    func testWithoutIncreasedContrastTheColorsAreAsBefore() {
        for (color, hex) in [
            (ReadifyPalette.light.textSecondary, 0x575E5C), (ReadifyPalette.light.border, 0xD6D2C9),
            (ReadifyPalette.dark.textSecondary, 0x9AA3A1), (ReadifyPalette.dark.border, 0x2E3638),
            // v1.7.2 item 12 lifted sepia normal textSecondary from 0x756452 (4.10:1) to 0x6A5948 (4.84:1 on surfaceContainer).
            (ReadifyPalette.sepia.textSecondary, 0x6A5948), (ReadifyPalette.sepia.border, 0xD3C3A8)
        ] as [(Color, UInt32)] {
            XCTAssertEqual(components(color, .normal), components(Color(uiColor: UIColor(hex: hex)), .normal))
        }
    }

    /// SwiftUI has to pass the setting on to the colors, also after they went through a `Color`.
    func testViewsFollowIncreasedContrastWithoutChangingTheirMotion() async throws {
        final class Seen { var contrast: ColorSchemeContrast?; var reduceMotion: Bool? }
        struct Probe: View {
            let seen: Seen
            @Environment(\.colorSchemeContrast) private var contrast
            @Environment(\.accessibilityReduceMotion) private var reduceMotion

            var body: some View {
                seen.contrast = contrast
                seen.reduceMotion = reduceMotion
                return Rectangle().fill(ReadifyPalette.light.border).ignoresSafeArea()
            }
        }
        for (setting, expected, hex) in [
            (UIAccessibilityContrast.normal, ColorSchemeContrast.standard, 0xD6D2C9), (.high, .increased, 0x575E5C)
        ] as [(UIAccessibilityContrast, ColorSchemeContrast, UInt32)] {
            let seen = Seen()
            let traits = UITraitCollection(accessibilityContrast: setting)
            try await withWindow(Probe(seen: seen), traits: traits) { window in
                try await Task.sleep(nanoseconds: 300_000_000)
                XCTAssertEqual(seen.contrast, expected)
                XCTAssertEqual(seen.reduceMotion, UIAccessibility.isReduceMotionEnabled)
                let pixel = self.centerPixel(of: window)
                let wanted = [hex >> 16 & 0xFF, hex >> 8 & 0xFF, hex & 0xFF].map(Int.init)
                for (got, want) in zip(pixel, wanted) {
                    XCTAssertLessThanOrEqual(abs(got - want), 3, "\(pixel) instead of \(wanted)")
                }
            }
        }
    }

    // MARK: - Reduce Motion

    func testEInkAndReducedMotionEachStopTheAnimations() {
        for (eInk, reduce, expected) in [(false, false, true), (true, false, false), (false, true, false), (true, true, false)] {
            let motion = ReadifyMotion(eInkMode: eInk, reduceMotion: reduce)
            XCTAssertEqual(motion.isOn, expected)
            XCTAssertEqual(motion.perform { 7 }, 7)
        }
    }

    func testReducedMotionTurnsPagesWithoutAnimationAndKeepsTheChoice() {
        for animation in PageTurnAnimation.allCases {
            var settings = ReaderSettings()
            settings.pageTurnAnimation = animation
            XCTAssertEqual(ReadifyMotion.pageTurn(settings, reduceMotion: true), .NONE)
            XCTAssertEqual(ReadifyMotion.pageTurn(settings, reduceMotion: false), animation)
            XCTAssertEqual(settings.pageTurnAnimation, animation)
            settings.eInkMode = true
            XCTAssertEqual(ReadifyMotion.pageTurn(settings, reduceMotion: false), .NONE)
        }
    }

    /// Opening a page slides it in, unless the motion is off. The first case shows that the check can tell.
    func testPagesOpenWithoutSlidingWhenMotionIsOff() async throws {
        final class Remote { var push: (() -> Void)?; var homeAppeared = false }
        struct AppearanceReporter: UIViewControllerRepresentable {
            let remote: Remote
            final class Controller: UIViewController {
                var remote: Remote?
                override func viewDidAppear(_ animated: Bool) {
                    super.viewDidAppear(animated)
                    remote?.homeAppeared = true
                }
            }
            func makeUIViewController(context: Context) -> Controller {
                let controller = Controller()
                controller.remote = remote
                return controller
            }
            func updateUIViewController(_ controller: Controller, context: Context) {}
        }
        struct Host: View {
            let remote: Remote
            let motion: ReadifyMotion
            @State private var path: [Int] = []

            var body: some View {
                NavigationStack(path: $path) {
                    Text("home")
                        .background(AppearanceReporter(remote: remote))
                        .navigationDestination(for: Int.self) { Text("page \($0)") }
                }
                .onAppear { remote.push = { motion.perform { path.append(1) } } }
            }
        }
        for reduceMotion in [false, true] {
            let remote = Remote()
            let host = Host(remote: remote, motion: ReadifyMotion(eInkMode: false, reduceMotion: reduceMotion))
            try await withWindow(host) { window in
                // UIKit does not animate a push made before the home page has appeared. Right after the simulator starts
                // that takes longer than any short fixed wait, so wait for the page itself.
                let deadline = Date().addingTimeInterval(30)
                while !remote.homeAppeared, Date() < deadline { try await Task.sleep(nanoseconds: 5_000_000) }
                XCTAssertTrue(remote.homeAppeared, "the home page did not appear")
                let navigation = try XCTUnwrap(self.navigation(window.rootViewController))
                try XCTUnwrap(remote.push)()
                var slid = false
                for _ in 0..<200 {
                    try await Task.sleep(nanoseconds: 5_000_000)
                    if navigation.transitionCoordinator?.isAnimated == true { slid = true }
                }
                XCTAssertEqual(navigation.viewControllers.count, 2)
                XCTAssertEqual(slid, !reduceMotion)
            }
        }
    }

    // MARK: - Dynamic Type

    /// The largest text on the narrowest phone may wrap or be shortened, but must not push a component off the screen.
    func testNewComponentsStayOnTheScreenWithTheLargestText() {
        let width: CGFloat = 320
        var config = CloudSyncConfig()
        config.webDav.serverUrl = "https://dav.example.com"
        var book = BookItem(id: "a", title: "一本書名很長很長很長的測試用書", format: .EPUB, localPath: "Books/a.epub")
        book.readingProgress = 0.4
        let cloudBook = CloudOnlyBook(
            bookId: "c", title: "只存在雲端而且書名很長的一本書", author: "作者", format: .EPUB, fileName: "c.epub",
            sizeBytes: 1_000_000, fileInCloud: true
        )
        for p in [ReadifyPalette.light, .eInk] {
            let components: [(String, AnyView)] = [
                ("strip", AnyView(SyncStatusStrip(
                    config: config, eInkMode: p.isEInk, onSyncNow: {}, onSetAutoSync: { _ in }, onOpenSyncSettings: {}
                ))),
                ("continue reading", AnyView(ContinueReadingCard(
                    book: book, position: "第 12 章 · 40%", coverURL: nil, palette: p, onContinue: {}
                ))),
                ("source tabs", AnyView(ShelfSourceTabs(selected: .all, palette: p, onSelect: { _ in }))),
                ("cloud row", AnyView(CloudBookListRow(
                    book: cloudBook, palette: p, enabled: true, onRetrieve: {}, onDelete: {}
                ))),
                ("study row", AnyView(StudyRowLabel(
                    title: "Microsoft OneDrive", subtitle: "尚未授權登入 · 遠端目錄：/Readify", systemImage: "icloud",
                    badge: "使用中", palette: p
                ))),
                ("study banner", AnyView(StudyStatusBanner(
                    message: "同步失敗：無法連線到伺服器", isError: true, isBusy: true, palette: p
                )))
            ]
            for (name, view) in components {
                let host = UIHostingController(rootView: view.environment(\.dynamicTypeSize, .accessibility5))
                let size = host.sizeThatFits(in: CGSize(width: width, height: 5000))
                XCTAssertLessThanOrEqual(size.width, width + 0.5, name)
                XCTAssertGreaterThanOrEqual(size.height, 44, name)
            }
        }
    }

    func testSyncStripSpinnerFollowsReadifyMotion() {
        for (eInk, reduceMotion) in [(false, false), (true, false), (false, true), (true, true)] {
            XCTAssertEqual(
                SyncStatusStrip.showsSyncSpinner(eInkMode: eInk, reduceMotion: reduceMotion),
                ReadifyMotion(eInkMode: eInk, reduceMotion: reduceMotion).isOn
            )
        }
    }

    func testSettingsAndBannerStayWithinScreenInPortraitAndLandscapeWithLargestText() {
        var includeBooks = true
        let binding = Binding(get: { includeBooks }, set: { includeBooks = $0 })
        for width in [CGFloat(320), CGFloat(568)] {
            for p in [ReadifyPalette.light, .dark, .sepia, .paper] {
                let views: [(String, AnyView)] = [
                    ("slider", AnyView(NumericSliderControl(
                        label: "字體大小", unit: "pt", value: 20, range: 12...48, decimals: 0, step: 1,
                        eInkMode: p.isEInk, palette: p, onValueChange: { _ in }
                    ))),
                    ("empty state", AnyView(ReadifyEmptyStateView(
                        systemImage: "books.vertical",
                        title: "書架目前尚無藏書",
                        subtitle: "支援 TXT · EPUB（文字與漫畫）· PDF · CBZ · CBR · ZIP · MOBI · AZW3",
                        footnote: "點擊下方按鈕匯入檔案或整個資料夾，亦可前往擴充中心探索線上作品",
                        eInkMode: p.isEInk,
                        palette: p
                    ) {
                        VStack(spacing: 10) {
                            Button("擴充來源") {}.buttonStyle(.bordered)
                            Button("匯入書籍") {}.foregroundStyle(p.onControlTint).buttonStyle(.borderedProminent).tint(p.controlTint)
                        }
                    })),
                    ("study backup", AnyView(StudyBackupCard(
                        includeBooks: binding, isBusy: false, palette: p, onExport: {}, onImport: {}
                    ))),
                    ("study banner", AnyView(StudyStatusBanner(
                        message: "同步失敗：無法連線到伺服器，請檢查網路狀態與 WebDAV 設定後再重試。",
                        isError: true, isBusy: false, palette: p
                    )))
                ]
                for (name, view) in views {
                    let host = UIHostingController(rootView: view.environment(\.dynamicTypeSize, .accessibility5))
                    let size = host.sizeThatFits(in: CGSize(width: width, height: 5000))
                    XCTAssertLessThanOrEqual(size.width, width + 0.5, "\(name) width=\(width)")
                    XCTAssertGreaterThanOrEqual(size.height, 44, "\(name) width=\(width)")
                }
            }
        }
    }

    // MARK: - Helpers

    private func resolved(_ color: Color, _ contrast: UIAccessibilityContrast) -> UIColor {
        UIColor(color).resolvedColor(with: UITraitCollection(accessibilityContrast: contrast))
    }

    private func components(_ color: Color, _ contrast: UIAccessibilityContrast) -> [Int] {
        var (r, g, b, a) = (CGFloat(0), CGFloat(0), CGFloat(0), CGFloat(0))
        resolved(color, contrast).getRed(&r, green: &g, blue: &b, alpha: &a)
        return [r, g, b, a].map { Int(($0 * 255).rounded()) }
    }

    /// WCAG contrast ratio.
    private func contrast(_ a: Color, _ b: Color, _ setting: UIAccessibilityContrast) -> Double {
        let luminances = [a, b].map { color -> Double in
            let linear = components(color, setting).prefix(3).map { value -> Double in
                let c = Double(value) / 255
                return c <= 0.04045 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * linear[0] + 0.7152 * linear[1] + 0.0722 * linear[2]
        }.sorted()
        return (luminances[1] + 0.05) / (luminances[0] + 0.05)
    }

    private func centerPixel(of window: UIWindow) -> [Int] {
        var pixel = [UInt8](repeating: 0, count: 4)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.preferredRange = .standard
        let image = UIGraphicsImageRenderer(bounds: window.bounds, format: format).image { _ in
            window.drawHierarchy(in: window.bounds, afterScreenUpdates: true)
        }
        let center = CGPoint(x: window.bounds.midX, y: window.bounds.midY)
        guard let cropped = image.cgImage?.cropping(to: CGRect(origin: center, size: CGSize(width: 1, height: 1))),
              let context = CGContext(
                  data: &pixel, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4,
                  space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
              ) else { return [] }
        context.draw(cropped, in: CGRect(x: 0, y: 0, width: 1, height: 1))
        return pixel.prefix(3).map(Int.init)
    }

    private func navigation(_ root: UIViewController?) -> UINavigationController? {
        guard let root else { return nil }
        if let found = root as? UINavigationController { return found }
        return root.children.lazy.compactMap { self.navigation($0) }.first
    }

    private func withWindow<Root: View>(
        _ root: Root, traits: UITraitCollection = UITraitCollection(), _ body: (UIWindow) async throws -> Void
    ) async throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        let parent = UIViewController()
        let child = UIHostingController(rootView: root)
        parent.addChild(child)
        parent.setOverrideTraitCollection(traits, forChild: child)
        child.view.frame = parent.view.bounds
        child.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        parent.view.addSubview(child.view)
        child.didMove(toParent: parent)
        window.rootViewController = parent
        window.makeKeyAndVisible()
        defer {
            window.isHidden = true
            window.rootViewController = nil
        }
        try await body(window)
    }
}
