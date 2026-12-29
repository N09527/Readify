import CryptoKit
import ImageIO
import SwiftUI
import UIKit
import WebKit

// MARK: - Remote Cover Image with Memory & Disk Cache (Calm Skeleton, Zero Simultaneous Spinners)

struct SourceCoverView: View {
    let sourceId: String
    let url: String?
    var eInkMode: Bool = false
    var cornerRadius: CGFloat = 8
    var showSpineCrease: Bool = true

    @Environment(\.colorScheme) private var colorScheme
    @State private var image: UIImage?

    private static let cache: NSCache<NSString, UIImage> = {
        let c = NSCache<NSString, UIImage>()
        c.countLimit = 240
        c.totalCostLimit = 72 * 1024 * 1024
        return c
    }()

    static func diskFile(sourceId: String, url: String) -> URL {
        let key = "\(sourceId) \(url)"
        let name = SHA256.hash(data: Data(key.utf8)).map { String(format: "%02x", $0) }.joined()
        return FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("online-covers", isDirectory: true)
            .appendingPathComponent(name)
    }

    static func fetchRawCoverData(sourceId: String, url: String) async -> Data? {
        let disk = diskFile(sourceId: sourceId, url: url)
        if let existing = try? Data(contentsOf: disk), !existing.isEmpty {
            return existing
        }
        try? await ExtensionRuntime.shared.start()
        guard ExtensionRuntime.shared.isRunning,
              let fetched = try? await ExtensionRuntime.shared.client.fetchCover(sourceId, url: url) else {
            return nil
        }
        defer { try? FileManager.default.removeItem(atPath: fetched.path) }
        guard let data = try? Data(contentsOf: URL(fileURLWithPath: fetched.path)), !data.isEmpty else {
            return nil
        }
        try? FileManager.default.createDirectory(at: disk.deletingLastPathComponent(), withIntermediateDirectories: true)
        try? data.write(to: disk, options: .atomic)
        return data
    }

    private static func decodeDownsampled(_ data: Data, maxPixelSize: Int = 520) -> UIImage? {
        let srcOpts: [CFString: Any] = [kCGImageSourceShouldCache: false]
        if let src = CGImageSourceCreateWithData(data as CFData, srcOpts as CFDictionary) {
            let thumbOpts: [CFString: Any] = [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceShouldCacheImmediately: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceThumbnailMaxPixelSize: maxPixelSize
            ]
            if let cgImg = CGImageSourceCreateThumbnailAtIndex(src, 0, thumbOpts as CFDictionary) {
                return UIImage(cgImage: cgImg)
            }
        }
        return UIImage(data: data)
    }

    private var immediateImage: UIImage? {
        if let image { return image }
        guard let url, !url.isEmpty else { return nil }
        return Self.cache.object(forKey: "\(sourceId) \(url)" as NSString)
    }

    var body: some View {
        let p = ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
        ZStack {
            p.surfaceContainer

            if let uiImg = immediateImage {
                Image(uiImage: uiImg)
                    .resizable()
                    .scaledToFill()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .clipped()
                    .overlay {
                        if showSpineCrease {
                            BookSpineHighlightOverlay(eInkMode: eInkMode)
                        }
                    }
            } else {
                // Calm static archival skeleton frame (prevents dozens of simultaneous 60fps spinners & E-Ink ghosting)
                ZStack {
                    if !eInkMode {
                        RoundedRectangle(cornerRadius: max(3, cornerRadius - 3))
                            .strokeBorder(p.border.opacity(0.65), lineWidth: 0.8)
                            .padding(7)
                    }
                    VStack(spacing: 6) {
                        Image(systemName: "book.closed")
                            .font(.system(size: 20, weight: .regular))
                            .foregroundStyle(eInkMode ? Color.black.opacity(0.6) : p.textSecondary.opacity(0.55))
                    }
                }
            }
        }
        .aspectRatio(2.0 / 3.0, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: cornerRadius))
        .overlay {
            RoundedRectangle(cornerRadius: cornerRadius)
                .strokeBorder(p.border, lineWidth: eInkMode ? 1.25 : 0.8)
        }
        .task(id: url) {
            guard let url, !url.isEmpty else {
                image = nil
                return
            }
            let memKey = "\(sourceId) \(url)" as NSString
            if let cached = Self.cache.object(forKey: memKey) {
                image = cached
                return
            }
            let disk = Self.diskFile(sourceId: sourceId, url: url)
            if let diskImg = await Task.detached(priority: .utility, operation: { () -> UIImage? in
                guard let d = try? Data(contentsOf: disk), !d.isEmpty else { return nil }
                return Self.decodeDownsampled(d)
            }).value {
                Self.cache.setObject(diskImg, forKey: memKey)
                image = diskImg
                return
            }
            guard let rawData = await Self.fetchRawCoverData(sourceId: sourceId, url: url),
                  let loaded = await Task.detached(priority: .utility, operation: { Self.decodeDownsampled(rawData) }).value else {
                return
            }
            Self.cache.setObject(loaded, forKey: memKey)
            image = loaded
        }
    }
}

// MARK: - Async Cached Extension Icon

struct ExtensionIconView: View {
    let iconPath: String?
    var iconUrl: String? = nil
    var eInkMode: Bool = false
    var size: CGFloat = 38

    @Environment(\.colorScheme) private var colorScheme
    @State private var localImage: UIImage?

    private var immediateLocal: UIImage? {
        if let localImage { return localImage }
        guard let iconPath, !iconPath.isEmpty else { return nil }
        return LocalCoverImageCache.shared.cachedImage(forPath: iconPath, maxPixelSize: 128)
    }

    var body: some View {
        let p = ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
        Group {
            if let uiImg = immediateLocal {
                Image(uiImage: uiImg)
                    .resizable()
                    .scaledToFit()
            } else if let iconUrl, !iconUrl.isEmpty, let remoteURL = URL(string: iconUrl) {
                AsyncImage(url: remoteURL) { phase in
                    if let img = phase.image {
                        img.resizable().scaledToFit()
                    } else {
                        placeholderIcon(palette: p)
                    }
                }
            } else {
                placeholderIcon(palette: p)
            }
        }
        .frame(width: size, height: size)
        .background(p.surfaceContainer)
        .clipShape(RoundedRectangle(cornerRadius: 9))
        .overlay(
            RoundedRectangle(cornerRadius: 9)
                .strokeBorder(p.border, lineWidth: eInkMode ? 1.0 : 0.6)
        )
        .task(id: iconPath) {
            guard let iconPath, !iconPath.isEmpty else {
                localImage = nil
                return
            }
            if let hit = LocalCoverImageCache.shared.cachedImage(forPath: iconPath, maxPixelSize: 128) {
                localImage = hit
                return
            }
            localImage = await LocalCoverImageCache.shared.loadImage(atPath: iconPath, maxPixelSize: 128)
        }
    }

    private func placeholderIcon(palette p: ReadifyPalette) -> some View {
        Image(systemName: "puzzlepiece.extension")
            .font(.system(size: size * 0.45, weight: .medium))
            .foregroundStyle(p.textSecondary)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

// MARK: - Interactive Visible WebView Sheet (Cookie Sync on Dismiss)

struct SourceWebBrowserTarget: Identifiable {
    let id = UUID()
    let title: String
    let url: URL
}

struct SourceWebBrowserSheet: View {
    let target: SourceWebBrowserTarget
    let onFinished: () -> Void

    @State private var webViewHolder = WebViewHolder()
    @State private var hasCompletedDismissFlow = false
    @Environment(\.dismiss) private var dismiss

    final class WebViewHolder {
        var webView: WKWebView?
    }

    var body: some View {
        NavigationStack {
            InteractiveSourceWebView(url: target.url, holder: webViewHolder)
                .navigationTitle(Text(verbatim: target.title))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .navigationBarLeading) {
                        Button {
                            webViewHolder.webView?.reload()
                        } label: {
                            Image(systemName: "arrow.clockwise")
                        }
                    }
                    ToolbarItem(placement: .navigationBarTrailing) {
                        Button("完成") {
                            hasCompletedDismissFlow = true
                            let initialURL = target.url
                            let wv = webViewHolder.webView
                            Task { @MainActor in
                                if let wv {
                                    await Self.syncCookies(from: wv, initialURL: initialURL)
                                }
                                dismiss()
                                onFinished()
                            }
                        }
                        .fontWeight(.semibold)
                    }
                }
        }
        .onDisappear {
            guard !hasCompletedDismissFlow else { return }
            hasCompletedDismissFlow = true
            let initialURL = target.url
            let wv = webViewHolder.webView
            let finishCallback = onFinished
            Task { @MainActor in
                if let wv {
                    await Self.syncCookies(from: wv, initialURL: initialURL)
                }
                finishCallback()
            }
        }
    }

    @MainActor
    static func syncCookies(from wv: WKWebView, initialURL: URL) async {
        let currentURL = wv.url
        let store = wv.configuration.websiteDataStore.httpCookieStore
        let allCookies = await store.allCookies().map(HostCookie.init)
        guard !allCookies.isEmpty else { return }

        try? await ExtensionRuntime.shared.start()
        guard ExtensionRuntime.shared.isRunning else { return }

        var candidateURLs: [URL] = [initialURL]
        if let currentURL, currentURL.host?.lowercased() != initialURL.host?.lowercased() {
            candidateURLs.append(currentURL)
        }

        for url in candidateURLs {
            guard let host = url.host else { continue }
            let matching = allCookies.filter { $0.applies(to: host) }
            if !matching.isEmpty {
                try? await ExtensionRuntime.shared.client.setCookies(matching, for: url.absoluteString)
            }
        }
    }
}

private struct InteractiveSourceWebView: UIViewRepresentable {
    let url: URL
    let holder: SourceWebBrowserSheet.WebViewHolder

    func makeCoordinator() -> Coordinator {
        Coordinator(initialURL: url)
    }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .default()
        let wv = WKWebView(frame: .zero, configuration: config)
        wv.customUserAgent = ExtensionRuntime.shared.userAgent(for: url)
        wv.allowsBackForwardNavigationGestures = true
        wv.navigationDelegate = context.coordinator
        holder.webView = wv
        wv.load(URLRequest(url: url))
        return wv
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {}

    @MainActor
    final class Coordinator: NSObject, WKNavigationDelegate {
        let initialURL: URL

        init(initialURL: URL) {
            self.initialURL = initialURL
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            let targetURL = initialURL
            Task { @MainActor in
                await SourceWebBrowserSheet.syncCookies(from: webView, initialURL: targetURL)
            }
        }
    }
}

// MARK: - Source Preferences Sheet

@MainActor
final class SourcePreferencesViewModel: ObservableObject {
    let source: ExtensionSource
    @Published private(set) var preferences: [SourcePreference] = []
    @Published private(set) var loading = false
    @Published var error: String?
    private(set) var didChange = false

    init(source: ExtensionSource) {
        self.source = source
    }

    func load() async {
        loading = true
        defer { loading = false }
        do {
            try await ExtensionRuntime.shared.start()
            preferences = try await ExtensionRuntime.shared.client.preferences(source.id)
            self.error = nil
        } catch let err {
            self.error = ExtensionsModel.describe(err)
        }
    }

    func setValue(at index: Int, value: JSONValue) async {
        guard index < preferences.count else { return }
        let key = preferences[index].key
        do {
            let result = try await ExtensionRuntime.shared.client.setPreference(source.id, index: index, key: key, value: value)
            preferences = result.preferences
            if result.accepted {
                didChange = true
                ExtensionsModel.shared.recordSourcePreferencesChanged(sourceId: source.id, preferences: result.preferences)
            }
            self.error = nil
        } catch let err {
            self.error = ExtensionsModel.describe(err)
        }
    }
}

struct SourcePreferencesSheet: View {
    @StateObject private var viewModel: SourcePreferencesViewModel
    let eInkMode: Bool
    let onDismissChanged: (Bool) -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    @State private var editingTextIndex: Int?
    @State private var textDraft = ""

    init(source: ExtensionSource, eInkMode: Bool = false, onDismissChanged: @escaping (Bool) -> Void) {
        _viewModel = StateObject(wrappedValue: SourcePreferencesViewModel(source: source))
        self.eInkMode = eInkMode
        self.onDismissChanged = onDismissChanged
    }

    var body: some View {
        let p = ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
        NavigationStack {
            Group {
                if viewModel.loading && viewModel.preferences.isEmpty {
                    VStack(spacing: 10) {
                        if !eInkMode { ProgressView() }
                        Text("正在載入來源偏好設定…")
                            .font(.subheadline)
                            .foregroundStyle(p.textSecondary)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else if let err = viewModel.error, viewModel.preferences.isEmpty {
                    ReadifyEmptyStateView(
                        systemImage: "exclamationmark.triangle",
                        title: "無法載入偏好設定",
                        subtitle: err,
                        eInkMode: eInkMode,
                        palette: p
                    ) {
                        Button("重試") { Task { await viewModel.load() } }
                            .foregroundStyle(p.onControlTint)
                            .buttonStyle(.borderedProminent)
                            .tint(p.controlTint)
                    }
                } else if viewModel.preferences.isEmpty {
                    ReadifyEmptyStateView(
                        systemImage: "slider.horizontal.3",
                        title: "沒有可調整的偏好設定",
                        subtitle: "此擴充來源使用預設連線參數運作",
                        eInkMode: eInkMode,
                        palette: p
                    )
                } else {
                    Form {
                        ForEach(Array(viewModel.preferences.enumerated()), id: \.offset) { idx, pref in
                            if pref.visible {
                                preferenceRow(index: idx, pref: pref, palette: p)
                            }
                        }
                    }
                    .scrollContentBackground(.hidden)
                }
            }
            .background(p.background.ignoresSafeArea())
            .navigationTitle("\(viewModel.source.name) 設定")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button("完成") {
                        let changed = viewModel.didChange
                        dismiss()
                        onDismissChanged(changed)
                    }
                    .fontWeight(.semibold)
                }
            }
            .task { await viewModel.load() }
            .alert(
                editingTextIndex.flatMap { viewModel.preferences[$0].dialogTitle ?? viewModel.preferences[$0].title } ?? "編輯設定",
                isPresented: Binding(
                    get: { editingTextIndex != nil },
                    set: { if !$0 { editingTextIndex = nil } }
                )
            ) {
                TextField("輸入內容", text: $textDraft)
                Button("取消", role: .cancel) { editingTextIndex = nil }
                Button("儲存") {
                    if let idx = editingTextIndex {
                        let value = textDraft
                        editingTextIndex = nil
                        Task { await viewModel.setValue(at: idx, value: .string(value)) }
                    }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }

    @ViewBuilder
    private func preferenceRow(index: Int, pref: SourcePreference, palette p: ReadifyPalette) -> some View {
        let title = pref.title ?? pref.key ?? "設定項目"
        switch pref.type {
        case "switch", "checkBox":
            Toggle(
                isOn: Binding(
                    get: { pref.boolValue },
                    set: { next in Task { await viewModel.setValue(at: index, value: .bool(next)) } }
                )
            ) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: title).foregroundStyle(p.textPrimary)
                    if let sum = pref.shownSummary, !sum.isEmpty {
                        Text(verbatim: sum).font(.caption).foregroundStyle(p.textSecondary)
                    }
                }
            }
            .tint(p.controlTint)
            .disabled(!pref.enabled)

        case "list":
            let entries = pref.entries ?? []
            let values = pref.entryValues ?? []
            Picker(
                selection: Binding(
                    get: { pref.stringValue ?? "" },
                    set: { next in Task { await viewModel.setValue(at: index, value: .string(next)) } }
                )
            ) {
                ForEach(Array(values.enumerated()), id: \.offset) { optIdx, val in
                    let label = optIdx < entries.count ? entries[optIdx] : val
                    Text(verbatim: label).tag(val)
                }
            } label: {
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: title).foregroundStyle(p.textPrimary)
                    if let sum = pref.shownSummary, !sum.isEmpty {
                        Text(verbatim: sum).font(.caption).foregroundStyle(p.textSecondary)
                    }
                }
            }
            .disabled(!pref.enabled)

        case "multiSelectList":
            NavigationLink {
                MultiSelectPrefView(
                    title: title,
                    entries: pref.entries ?? [],
                    values: pref.entryValues ?? [],
                    selected: Set(pref.stringsValue),
                    eInkMode: eInkMode
                ) { updated in
                    Task {
                        await viewModel.setValue(
                            at: index,
                            value: .array(updated.sorted().map(JSONValue.string))
                        )
                    }
                }
            } label: {
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: title).foregroundStyle(p.textPrimary)
                    Text("已選取 \(pref.stringsValue.count) 項")
                        .font(.caption)
                        .foregroundStyle(p.textSecondary)
                }
            }
            .disabled(!pref.enabled)

        case "editText":
            Button {
                textDraft = pref.stringValue ?? ""
                editingTextIndex = index
            } label: {
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: title).foregroundStyle(p.textPrimary)
                    Text(verbatim: pref.stringValue ?? pref.shownSummary ?? "點擊輸入…")
                        .font(.caption)
                        .foregroundStyle(p.textSecondary)
                }
            }
            .disabled(!pref.enabled)

        default:
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: title).foregroundStyle(p.textPrimary)
                if let sum = pref.shownSummary, !sum.isEmpty {
                    Text(verbatim: sum).font(.caption).foregroundStyle(p.textSecondary)
                }
            }
        }
    }
}

private struct MultiSelectPrefView: View {
    let title: String
    let entries: [String]
    let values: [String]
    @State var selected: Set<String>
    let eInkMode: Bool
    let onCommit: (Set<String>) -> Void

    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let p = ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
        List {
            ForEach(Array(values.enumerated()), id: \.offset) { idx, val in
                let label = idx < entries.count ? entries[idx] : val
                Button {
                    if selected.contains(val) {
                        selected.remove(val)
                    } else {
                        selected.insert(val)
                    }
                    onCommit(selected)
                } label: {
                    HStack {
                        Text(verbatim: label).foregroundStyle(p.textPrimary)
                        Spacer()
                        if selected.contains(val) {
                            Image(systemName: "checkmark").foregroundStyle(p.primary)
                        }
                    }
                }
                .listRowBackground(p.surface)
            }
        }
        .scrollContentBackground(.hidden)
        .background(p.background.ignoresSafeArea())
        .navigationTitle(Text(verbatim: title))
        .navigationBarTitleDisplayMode(.inline)
    }
}

// MARK: - Runtime Diagnostics & Open-Source Licenses Sheet

struct RuntimeInfoAndLicensesSheet: View {
    var eInkMode: Bool = false

    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme
    @State private var hello: HostHello?
    @State private var logText: String = ""

    var body: some View {
        let p = ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
        NavigationStack {
            List {
                Section("內嵌 Java 擴充執行環境狀態") {
                    LabeledContent("內嵌 VM 套件", value: ExtensionRuntime.shared.isIncluded ? "已包含" : "未包含")
                    LabeledContent("執行狀態", value: ExtensionRuntime.shared.isRunning ? "運作中" : "待機中")
                    if let hello {
                        LabeledContent("JVM 版本", value: hello.jvm)
                        LabeledContent("擴充主機版本", value: hello.hostVersion)
                        LabeledContent("相容擴充介面", value: "\(hello.libVersionMin) – \(hello.libVersionMax)")
                    }
                    if !logText.isEmpty {
                        NavigationLink("檢視 VM 啟動日誌") {
                            ScrollView {
                                Text(verbatim: logText)
                                    .font(.system(.caption, design: .monospaced))
                                    .foregroundStyle(p.textPrimary)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .padding()
                            }
                            .background(p.background.ignoresSafeArea())
                            .navigationTitle("VM 日誌")
                        }
                    }
                }

                if let bundled = RuntimeLicenses.bundled {
                    Section("核心執行環境開源授權 (\(bundled.components.count))") {
                        ForEach(bundled.components) { comp in
                            NavigationLink {
                                LicenseTextsDetailView(
                                    title: comp.name,
                                    subtitle: "\(comp.version)\n授權：\(comp.license)\n\(comp.url)",
                                    texts: RuntimeLicenses.texts(of: comp.files),
                                    eInkMode: eInkMode
                                )
                            } label: {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(verbatim: comp.name).font(.subheadline.weight(.medium))
                                    Text(verbatim: "\(comp.license) · \(comp.version)")
                                        .font(.caption)
                                        .foregroundStyle(p.textSecondary)
                                }
                            }
                        }
                    }

                    if !bundled.libraries.isEmpty {
                        Section("擴充主機第三方函式庫 (\(bundled.libraries.count))") {
                            ForEach(bundled.libraries) { lib in
                                NavigationLink {
                                    LicenseTextsDetailView(
                                        title: "\(lib.group):\(lib.name)",
                                        subtitle: "版本：\(lib.version)\n授權：\(lib.usedUnder)",
                                        texts: bundled.texts(of: lib),
                                        eInkMode: eInkMode
                                    )
                                } label: {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(verbatim: "\(lib.group):\(lib.name)").font(.caption.weight(.medium))
                                        Text(verbatim: "\(lib.usedUnder) · \(lib.version)")
                                            .font(.caption2)
                                            .foregroundStyle(p.textSecondary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            .scrollContentBackground(.hidden)
            .background(p.background.ignoresSafeArea())
            .navigationTitle("執行環境與開源授權")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button("關閉") { dismiss() }
                }
            }
            .task {
                if let url = ExtensionRuntime.logs.first,
                   let data = try? Data(contentsOf: url),
                   let str = String(data: data, encoding: .utf8) {
                    logText = str
                }
                if ExtensionRuntime.shared.isRunning {
                    hello = try? await ExtensionRuntime.shared.client.hello()
                }
            }
        }
        .presentationDragIndicator(.visible)
    }
}

private struct LicenseTextsDetailView: View {
    let title: String
    let subtitle: String
    let texts: [(title: String, text: String)]
    let eInkMode: Bool

    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let p = ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text(verbatim: subtitle)
                    .font(.footnote)
                    .foregroundStyle(p.textSecondary)
                ForEach(Array(texts.enumerated()), id: \.offset) { _, item in
                    Divider().overlay(p.border)
                    Text(verbatim: item.title)
                        .font(.headline)
                        .foregroundStyle(p.textPrimary)
                    Text(verbatim: item.text)
                        .font(.system(.caption, design: .monospaced))
                        .foregroundStyle(p.textPrimary)
                }
            }
            .padding()
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(p.background.ignoresSafeArea())
        .navigationTitle(Text(verbatim: title))
        .navigationBarTitleDisplayMode(.inline)
    }
}
