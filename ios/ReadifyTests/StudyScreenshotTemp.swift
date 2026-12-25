import SwiftUI
import XCTest
@testable import Readify

/// Temporary: prints the study tab to the CI log. Removed before the PR is handed over.
@MainActor
final class StudyScreenshotTemp: XCTestCase {
    private final class Box: ObservableObject {
        @Published var settings: ReaderSettings
        init(_ s: ReaderSettings) { settings = s }
    }

    private struct Host: View {
        @ObservedObject var box: Box
        let path: [StudyPage]
        @State var toSync: Bool
        var body: some View {
            TabView {
                VStack(spacing: 0) {
                    SyncStatusStrip(config: AppRepository.shared.loadCloudSyncConfig(), eInkMode: box.settings.eInkMode,
                                    onSyncNow: {}, onSetAutoSync: { _ in }, onOpenSyncSettings: nil)
                    StudyScreen(
                        repository: .shared, settings: box.settings, storedConfigVersion: 0, fontScanVersion: 0,
                        showsSyncSettings: $toSync, onConfigChanged: { _ in }, onSyncCompleted: {},
                        onSettingsChange: { box.settings = $0 }, onImportFontFiles: {}, onPickFontsFolder: {},
                        onOpenExtensions: {}, path: path
                    )
                }
                .tabItem { Label("書房", systemImage: "slider.horizontal.3") }
            }
            .tint(box.settings.eInkMode ? Color.black : nil)
        }
    }

    private func shot(_ name: String, _ path: [StudyPage] = [], sync: Bool = false, eInk: Bool = false, dark: Bool = false,
                      size: CGSize = CGSize(width: 393, height: 1500), change: Bool = false) async throws {
        var s = ReaderSettings()
        s.eInkMode = eInk
        let box = Box(s)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(origin: .zero, size: size)
        window.overrideUserInterfaceStyle = dark ? .dark : .light
        window.rootViewController = UIHostingController(rootView: Host(box: box, path: path, toSync: sync))
        window.makeKeyAndVisible()
        try await Task.sleep(nanoseconds: 1_500_000_000)
        if change {
            box.settings.fontSizeSp = 33
            box.settings.writingMode = .HORIZONTAL
            try await Task.sleep(nanoseconds: 700_000_000)
        }
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.5
        let image = UIGraphicsImageRenderer(size: size, format: format).image { _ in
            window.drawHierarchy(in: CGRect(origin: .zero, size: size), afterScreenUpdates: true)
        }
        window.isHidden = true
        window.rootViewController = nil
        let text = Array(try XCTUnwrap(image.jpegData(compressionQuality: 0.6)).base64EncodedString())
        for (i, start) in stride(from: 0, to: text.count, by: 2000).enumerated() {
            print("SHOT|\(name)|\(i)|\(String(text[start..<min(start + 2000, text.count)]))|")
        }
    }

    func testShots() async throws {
        let repo = AppRepository.shared
        repo.saveCloudSyncConfig(CloudSyncConfig())
        try await shot("home-unset")
        try await shot("library-unset", [.cloudLibrary], size: CGSize(width: 393, height: 852))
        var c = CloudSyncConfig()
        c.webDav.serverUrl = "https://nas.example.com:5006/dav"
        c.webDav.username = "reader"
        c.webDav.password = "x"
        c.lastSyncTimeMs = 1_798_000_000_000
        c.lastSyncSummary = "[WebDAV] 上傳書檔 2 本 · 已同步 12 本進度 · 8 筆書籤 · 已同步閱讀設定"
        repo.saveCloudSyncConfig(c)
        try await shot("home-dark", dark: true)
        try await shot("home-eink", eInk: true)
        try await shot("home-phone-sync", sync: true, size: CGSize(width: 393, height: 852))
        try await shot("webdav", [.provider(.WEBDAV)], size: CGSize(width: 393, height: 852))
        try await shot("google", [.provider(.GOOGLE_DRIVE)], size: CGSize(width: 393, height: 1000))
        try await shot("library", [.cloudLibrary], size: CGSize(width: 393, height: 852))
        try await shot("reading-changed", [.readingPreferences], size: CGSize(width: 393, height: 1200), change: true)
        try await shot("appearance-eink", [.appearanceAndFont], eInk: true, size: CGSize(width: 393, height: 852))
        try await shot("appearance", [.appearanceAndFont], dark: true, size: CGSize(width: 393, height: 852))
        try await shot("pad", size: CGSize(width: 820, height: 1100))
        try await shot("low", size: CGSize(width: 852, height: 393))
        repo.saveCloudSyncConfig(CloudSyncConfig())
    }
}
