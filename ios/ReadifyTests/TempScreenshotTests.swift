import SwiftUI
import XCTest
@testable import Readify

/// TEMPORARY: prints screenshots to the log. Removed before delivery.
@MainActor
final class TempScreenshotTests: XCTestCase {
    func testShots() async throws {
        let repo = AppRepository.shared
        var cfg = CloudSyncConfig()
        cfg.autoSyncOnBookOpenClose = false
        repo.saveCloudSyncConfig(cfg)
        var book = BookItem(id: "s", title: "測試用的一本書", format: .EPUB, localPath: "Books/s.epub", lastReadTime: 5)
        book.hasStartedReading = true
        book.readingProgress = 0.4
        repo.saveBooks([book])
        defer { repo.saveBooks([]); repo.saveCloudSyncConfig(CloudSyncConfig()) }

        func study(_ path: [StudyPage] = []) -> AnyView {
            AnyView(StudyScreen(
                repository: .shared, settings: ReaderSettings(), storedConfigVersion: 0, fontScanVersion: 0,
                showsSyncSettings: .constant(false), onConfigChanged: { _ in }, onSyncCompleted: {},
                onSettingsChange: { _ in }, onImportFontFiles: {}, onPickFontsFolder: {}, onOpenExtensions: {}, path: path
            ))
        }
        let reading = AnyView(ReadingTabScreen(book: nil, eInkMode: false, onContinueReading: { _ in }, onGoToShelf: {}))
        var expanded = ReaderSettingsLayersState()
        expanded.expand()
        func visual(_ pdf: Bool) -> AnyView {
            AnyView(VisualSettingsSheet(
                isPdf: pdf, settings: ReaderSettings(), onSettingsChange: { _ in }, onSwitchToPdfReflow: pdf ? {} : nil,
                isVerticalScrollMode: nil, onToggleVerticalScrollMode: nil, layers: expanded
            ))
        }
        func text(_ theme: ReaderTheme) -> AnyView {
            var s = ReaderSettings()
            s.theme = theme
            return AnyView(ReaderTypographySheet(
                settings: s, resolvedTheme: theme, availableFonts: [], isScanningFonts: false, onSettingsChange: { _ in },
                onRescanFonts: {}, onImportFontFiles: {}, onPickFontsFolder: {}, onEditTapZones: {}, layers: expanded
            ))
        }
        let ax = UIContentSizeCategory.accessibilityExtraExtraExtraLarge
        let shots: [(String, AnyView, UIAccessibilityContrast, UIUserInterfaceStyle, UIContentSizeCategory)] = [
            ("app_normal", AnyView(ContentView()), .normal, .light, .large),
            ("app_hc", AnyView(ContentView()), .high, .light, .large),
            ("app_hc_dark", AnyView(ContentView()), .high, .dark, .large),
            ("app_ax", AnyView(ContentView()), .normal, .light, ax),
            ("study_hc", study(), .high, .light, .large),
            ("study_hc_dark", study(), .high, .dark, .large),
            ("study_ax", study(), .normal, .light, ax),
            ("cloudlib_hc", study([.cloudLibrary]), .high, .light, .large),
            ("reading_ax", reading, .normal, .light, ax),
            ("text_hc_sepia", text(.SEPIA), .high, .light, .large),
            ("text_hc_night", text(.NIGHT), .high, .dark, .large),
            ("text_ax", text(.DAY), .normal, .light, ax),
            ("comic", visual(false), .normal, .light, .large),
            ("pdf_hc_dark", visual(true), .high, .dark, .large)
        ]
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        for (name, view, contrast, style, size) in shots {
            let window = UIWindow(windowScene: scene)
            window.overrideUserInterfaceStyle = style
            let parent = UIViewController()
            let child = UIHostingController(rootView: view)
            parent.addChild(child)
            parent.setOverrideTraitCollection(UITraitCollection(traitsFrom: [
                UITraitCollection(accessibilityContrast: contrast), UITraitCollection(userInterfaceStyle: style),
                UITraitCollection(preferredContentSizeCategory: size)
            ]), forChild: child)
            child.view.frame = parent.view.bounds
            child.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
            parent.view.addSubview(child.view)
            child.didMove(toParent: parent)
            window.rootViewController = parent
            window.makeKeyAndVisible()
            try await Task.sleep(nanoseconds: 1_800_000_000)
            let format = UIGraphicsImageRendererFormat()
            format.scale = 1
            let image = UIGraphicsImageRenderer(bounds: window.bounds, format: format).image { _ in
                window.drawHierarchy(in: window.bounds, afterScreenUpdates: true)
            }
            window.isHidden = true
            window.rootViewController = nil
            let base64 = image.jpegData(compressionQuality: 0.6)!.base64EncodedString()
            print("SHOT-BEGIN \(name)")
            var rest = Substring(base64)
            while !rest.isEmpty { print("SHOT:" + rest.prefix(900)); rest = rest.dropFirst(900) }
            print("SHOT-END \(name)")
        }
    }
}
