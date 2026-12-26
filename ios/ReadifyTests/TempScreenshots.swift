import SwiftUI
import XCTest
@testable import Readify

/// Temporary: prints panel screenshots into the CI log. Removed before the PR is ready.
@MainActor
final class TempScreenshots: XCTestCase {
    private let fonts = (1...6).map { LocalFontItem(displayName: "字體名稱 \($0)", pathOrUri: "/Fonts/\($0).ttf", sourceLabel: "t") }

    private func shoot<V: View>(_ name: String, _ size: CGSize, dark: Bool = false, scrollTo: Bool = false, _ view: V) async throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(origin: .zero, size: size)
        window.overrideUserInterfaceStyle = dark ? .dark : .light
        window.rootViewController = UIHostingController(rootView: view)
        window.makeKeyAndVisible()
        try await Task.sleep(nanoseconds: 1_500_000_000)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.5
        let image = UIGraphicsImageRenderer(size: size, format: format).image { _ in
            window.drawHierarchy(in: CGRect(origin: .zero, size: size), afterScreenUpdates: true)
        }
        let b64 = Array(image.jpegData(compressionQuality: 0.6)!.base64EncodedString())
        for (i, start) in stride(from: 0, to: b64.count, by: 900).enumerated() {
            print("SHOT|\(name)|\(i)|" + String(b64[start..<min(b64.count, start + 900)]) + "|")
        }
        window.isHidden = true
        window.rootViewController = nil
    }

    private func text(_ s: ReaderSettings, _ theme: ReaderTheme, tab: ReaderSettingsTab? = nil, anchor: ReaderSettingsAnchor = .fullLayer) -> some View {
        var layers = ReaderSettingsLayersState()
        if tab != nil { layers.expand(to: anchor) }
        return ReaderTypographySheet(
            settings: s, resolvedTheme: theme, availableFonts: fonts, isScanningFonts: false, onSettingsChange: { _ in },
            onRescanFonts: {}, onImportFontFiles: {}, onPickFontsFolder: {}, onEditTapZones: {},
            layers: layers, selectedTab: tab ?? .themeAndTurn
        )
    }

    private func visual(_ s: ReaderSettings, pdf: Bool, expanded: Bool = false, online: Bool = false) -> some View {
        var layers = ReaderSettingsLayersState()
        if expanded { layers.expand() }
        return VisualSettingsSheet(
            isPdf: pdf, settings: s, onSettingsChange: { _ in }, onSwitchToPdfReflow: pdf ? {} : nil,
            isVerticalScrollMode: online ? false : nil, onToggleVerticalScrollMode: online ? { _ in } : nil, layers: layers
        )
    }

    /// Opens the full layer through a real state change, as a tap does.
    private struct Expanding<V: View>: View {
        let anchor: ReaderSettingsAnchor
        @ViewBuilder let content: (Binding<ReaderSettingsLayersState>) -> V
        @State private var state = ReaderSettingsLayersState()
        var body: some View {
            content($state).task {
                try? await Task.sleep(nanoseconds: 400_000_000)
                state.expand(to: anchor)
            }
        }
    }

    func testShots() async throws {
        let phone = CGSize(width: 390, height: 480), small = CGSize(width: 375, height: 413), tall = CGSize(width: 390, height: 1050)
        var s = ReaderSettings()
        try await shoot("text-quick", phone, text(s, .DAY))
        try await shoot("text-quick-small", small, text(s, .DAY))
        try await shoot("text-turn", tall, text(s, .DAY, tab: .themeAndTurn))
        try await shoot("text-layout", tall, text(s, .SEPIA, tab: .layout))
        try await shoot("text-typo-night", tall, dark: true, text(s, .NIGHT, tab: .typography))
        s.eInkMode = true; s.theme = .EINK
        try await shoot("text-eink", tall, text(s, .EINK, tab: .themeAndTurn))
        try await shoot("comic-eink", tall, visual(s, pdf: false, expanded: true))
        s = ReaderSettings()
        try await shoot("comic-quick", phone, visual(s, pdf: false))
        try await shoot("pdf-quick", phone, visual(s, pdf: true))
        try await shoot("online-full", tall, visual(s, pdf: false, expanded: true, online: true))
        try await shoot("scroll-text", phone, Expanding(anchor: .fontList) { state in
            ReaderSettingsLayers(state: state, palette: ReadifyTheme.readerPalette(for: .DAY)) {
                ScrollView {
                    VStack {
                        Color.green.frame(height: 300).id(ReaderSettingsAnchor.quickLayer)
                        if state.wrappedValue.isExpanded {
                            VStack(spacing: 0) {
                                Color.blue.frame(height: 300)
                                Color.red.frame(height: 600).id(ReaderSettingsAnchor.fontList)
                            }.id(ReaderSettingsAnchor.fullLayer)
                        }
                    }
                }
            }
        })
        try await shoot("scroll-form", phone, Expanding(anchor: .fullLayer) { state in
            ReaderSettingsLayers(state: state, palette: ReadifyTheme.readerPalette(for: .DAY)) {
                Form {
                    Section { ForEach(0..<6) { Text("quick \($0)") } }.id(ReaderSettingsAnchor.quickLayer)
                    if state.wrappedValue.isExpanded {
                        Section("更多設定") { ForEach(0..<9) { Text("full \($0)") } }.id(ReaderSettingsAnchor.fullLayer)
                    }
                }
            }
        })
    }
}
