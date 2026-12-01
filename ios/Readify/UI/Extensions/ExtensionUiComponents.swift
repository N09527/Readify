import CryptoKit
import SwiftUI
import UIKit
import WebKit

// MARK: - Remote Cover Image with Memory & Disk Cache

struct SourceCoverView: View {
    let sourceId: String
    let url: String?
    var eInkMode: Bool = false

    @State private var image: UIImage?

    private static let cache = NSCache<NSString, UIImage>()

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

    var body: some View {
        ZStack {
            Rectangle()
                .fill(eInkMode ? Color(white: 0.94) : Color(uiColor: .secondarySystemBackground))
            if let image {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFill()
            } else {
                Image(systemName: "book.closed")
                    .font(.title2)
                    .foregroundStyle(eInkMode ? .black : .secondary)
            }
        }
        .aspectRatio(2.0 / 3.0, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: 8))
        .overlay {
            if eInkMode {
                RoundedRectangle(cornerRadius: 8)
                    .strokeBorder(Color.black, lineWidth: 1)
            }
        }
        .task(id: url) {
            guard let url, !url.isEmpty else { return }
            let memKey = "\(sourceId) \(url)" as NSString
            if let cached = Self.cache.object(forKey: memKey) {
                image = cached
                return
            }
            let disk = Self.diskFile(sourceId: sourceId, url: url)
            if let diskImg = await Task.detached(priority: .utility, operation: { () -> UIImage? in
                guard let d = try? Data(contentsOf: disk) else { return nil }
                return UIImage(data: d)
            }).value {
                Self.cache.setObject(diskImg, forKey: memKey)
                image = diskImg
                return
            }
            guard let rawData = await Self.fetchRawCoverData(sourceId: sourceId, url: url),
                  let loaded = UIImage(data: rawData) else { return }
            Self.cache.setObject(loaded, forKey: memKey)
            image = loaded
        }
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
    let onDismissChanged: (Bool) -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var editingTextIndex: Int?
    @State private var textDraft = ""

    init(source: ExtensionSource, onDismissChanged: @escaping (Bool) -> Void) {
        _viewModel = StateObject(wrappedValue: SourcePreferencesViewModel(source: source))
        self.onDismissChanged = onDismissChanged
    }

    var body: some View {
        NavigationStack {
            Group {
                if viewModel.loading && viewModel.preferences.isEmpty {
                    ProgressView("正在載入來源偏好設定…")
                } else if let err = viewModel.error, viewModel.preferences.isEmpty {
                    VStack(spacing: 12) {
                        Text(err).multilineTextAlignment(.center).padding(.horizontal)
                        Button("重試") { Task { await viewModel.load() } }
                    }
                } else if viewModel.preferences.isEmpty {
                    Text("此來源沒有可調整的偏好設定。")
                        .foregroundStyle(.secondary)
                } else {
                    Form {
                        ForEach(Array(viewModel.preferences.enumerated()), id: \.offset) { idx, pref in
                            if pref.visible {
                                preferenceRow(index: idx, pref: pref)
                            }
                        }
                    }
                }
            }
            .navigationTitle("\(viewModel.source.name) 設定")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button("完成") {
                        let changed = viewModel.didChange
                        dismiss()
                        onDismissChanged(changed)
                    }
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
    }

    @ViewBuilder
    private func preferenceRow(index: Int, pref: SourcePreference) -> some View {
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
                    Text(verbatim: title)
                    if let sum = pref.shownSummary, !sum.isEmpty {
                        Text(verbatim: sum).font(.caption).foregroundStyle(.secondary)
                    }
                }
            }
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
                    Text(verbatim: title)
                    if let sum = pref.shownSummary, !sum.isEmpty {
                        Text(verbatim: sum).font(.caption).foregroundStyle(.secondary)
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
                    selected: Set(pref.stringsValue)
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
                    Text(verbatim: title)
                    Text("已選取 \(pref.stringsValue.count) 項")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            .disabled(!pref.enabled)

        case "editText":
            Button {
                textDraft = pref.stringValue ?? ""
                editingTextIndex = index
            } label: {
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: title).foregroundStyle(.primary)
                    Text(verbatim: pref.stringValue ?? pref.shownSummary ?? "點擊輸入…")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            .disabled(!pref.enabled)

        default:
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: title)
                if let sum = pref.shownSummary, !sum.isEmpty {
                    Text(verbatim: sum).font(.caption).foregroundStyle(.secondary)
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
    let onCommit: (Set<String>) -> Void

    var body: some View {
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
                        Text(verbatim: label).foregroundStyle(.primary)
                        Spacer()
                        if selected.contains(val) {
                            Image(systemName: "checkmark").foregroundStyle(Color.accentColor)
                        }
                    }
                }
            }
        }
        .navigationTitle(Text(verbatim: title))
        .navigationBarTitleDisplayMode(.inline)
    }
}

// MARK: - Runtime Diagnostics & Open-Source Licenses Sheet

struct RuntimeInfoAndLicensesSheet: View {
    @Environment(\.dismiss) private var dismiss
    @State private var hello: HostHello?
    @State private var logText: String = ""

    var body: some View {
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
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .padding()
                            }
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
                                    texts: RuntimeLicenses.texts(of: comp.files)
                                )
                            } label: {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(verbatim: comp.name).font(.subheadline.weight(.medium))
                                    Text(verbatim: "\(comp.license) · \(comp.version)")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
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
                                        texts: bundled.texts(of: lib)
                                    )
                                } label: {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(verbatim: "\(lib.group):\(lib.name)").font(.caption.weight(.medium))
                                        Text(verbatim: "\(lib.usedUnder) · \(lib.version)")
                                            .font(.caption2)
                                            .foregroundStyle(.secondary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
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
    }
}

private struct LicenseTextsDetailView: View {
    let title: String
    let subtitle: String
    let texts: [(title: String, text: String)]

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text(verbatim: subtitle)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                ForEach(Array(texts.enumerated()), id: \.offset) { _, item in
                    Divider()
                    Text(verbatim: item.title).font(.headline)
                    Text(verbatim: item.text).font(.system(.caption, design: .monospaced))
                }
            }
            .padding()
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .navigationTitle(Text(verbatim: title))
        .navigationBarTitleDisplayMode(.inline)
    }
}
