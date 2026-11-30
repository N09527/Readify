import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct ExtensionsHubScreen: View {
    let eInkMode: Bool
    var initialRepoUrlToAdd: String? = nil
    var onConsumeInitialRepoUrl: () -> Void = {}
    let onOpenSource: (ExtensionSource) -> Void
    let onBack: () -> Void

    @ObservedObject private var model = ExtensionsModel.shared

    @State private var selectedTab = 0
    @State private var searchQuery = ""
    @State private var showAddRepoAlert = false
    @State private var addRepoDraft = ""
    @State private var showLocalFilePicker = false
    @State private var showUserAgentAlert = false
    @State private var userAgentDraft = ""
    @State private var showRuntimeInfo = false

    @State private var trustPromptExtension: InstalledExtension?
    @State private var configuringSource: ExtensionSource?
    @State private var browserTarget: SourceWebBrowserTarget?

    private var bgColor: Color { eInkMode ? .white : Color(uiColor: .systemBackground) }
    private var fgColor: Color { eInkMode ? .black : .primary }

    private var updateCount: Int {
        model.visibleInstalled.filter(\.hasUpdate).count
    }

    var body: some View {
        ZStack {
            bgColor.ignoresSafeArea()

            VStack(spacing: 0) {
                headerBar

                if model.state == .starting || model.busy {
                    ProgressView()
                        .progressViewStyle(.linear)
                        .padding(.horizontal, 14)
                        .padding(.bottom, 4)
                }

                if let msg = model.message {
                    HStack {
                        Text(msg)
                            .font(.footnote)
                            .foregroundStyle(fgColor)
                        Spacer()
                        Button {
                            model.message = nil
                        } label: {
                            Image(systemName: "xmark")
                                .font(.caption.weight(.bold))
                                .foregroundStyle(fgColor)
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(eInkMode ? Color(white: 0.92) : Color.accentColor.opacity(0.12))
                    .clipShape(RoundedRectangle(cornerRadius: 8))
                    .padding(.horizontal, 14)
                    .padding(.bottom, 6)
                }

                Picker("分頁", selection: $selectedTab) {
                    Text("來源瀏覽").tag(0)
                    Text(updateCount > 0 ? "擴充套件 (\(updateCount))" : "擴充套件").tag(1)
                    Text("儲存庫 (\(model.repos.count))").tag(2)
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 14)
                .padding(.vertical, 6)

                if model.state == .notIncluded {
                    Spacer()
                    VStack(spacing: 12) {
                        Image(systemName: "cpu")
                            .font(.system(size: 40))
                            .foregroundStyle(.secondary)
                        Text("此建置尚未內嵌 Java 擴充執行環境")
                            .font(.headline)
                        Text("正式發佈版本會自動封裝 OpenJ9 擴充執行環境，即可在 iOS 直接安裝並執行 Tachiyomi / Mihon 擴充套件。")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 28)
                    }
                    Spacer()
                } else {
                    if selectedTab != 2 {
                        HStack(spacing: 8) {
                            Image(systemName: "magnifyingglass")
                                .foregroundStyle(.secondary)
                            TextField(
                                selectedTab == 0 ? "搜尋來源名稱或語言（如 zh、ja、en）…" : "搜尋擴充套件名稱或語言…",
                                text: $searchQuery
                            )
                            .textFieldStyle(.plain)
                            if !searchQuery.isEmpty {
                                Button {
                                    searchQuery = ""
                                } label: {
                                    Image(systemName: "xmark.circle.fill")
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .background(Color(uiColor: .secondarySystemFill))
                        .clipShape(RoundedRectangle(cornerRadius: 10))
                        .padding(.horizontal, 14)
                        .padding(.vertical, 4)
                    }

                    switch selectedTab {
                    case 0:
                        sourcesTabView
                    case 1:
                        extensionsTabView
                    default:
                        reposTabView
                    }
                }
            }
        }
        .task {
            await model.load()
        }
        .onAppear {
            if let url = initialRepoUrlToAdd, !url.isEmpty {
                selectedTab = 2
                addRepoDraft = url
                showAddRepoAlert = true
                onConsumeInitialRepoUrl()
            }
        }
        .onChange(of: initialRepoUrlToAdd) { url in
            if let url, !url.isEmpty {
                selectedTab = 2
                addRepoDraft = url
                showAddRepoAlert = true
                onConsumeInitialRepoUrl()
            }
        }
        .alert("新增擴充儲存庫", isPresented: $showAddRepoAlert) {
            TextField("https://.../index.min.json", text: $addRepoDraft)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
            Button("取消", role: .cancel) {}
            Button("新增") {
                let target = addRepoDraft
                addRepoDraft = ""
                Task {
                    if await model.addRepo(target) {
                        selectedTab = 1
                    }
                }
            }
        } message: {
            Text("請輸入相容於 Tachiyomi / Mihon 的儲存庫網址（支援 repo.json、index.pb 或 index.min.json）。")
        }
        .alert(
            "信任此擴充套件？",
            isPresented: Binding(
                get: { trustPromptExtension != nil },
                set: { if !$0 { trustPromptExtension = nil } }
            )
        ) {
            Button("取消", role: .cancel) { trustPromptExtension = nil }
            Button("信任並啟用") {
                if let ext = trustPromptExtension {
                    trustPromptExtension = nil
                    Task { await model.trust(ext) }
                }
            }
        } message: {
            if let ext = trustPromptExtension {
                Text("擴充套件會在應用程式內執行程式碼，請僅信任您認可的來源。\n\n\(ext.name) (\(ext.versionName))\nSHA-256：\n\(ext.signatureHash ?? "-")")
            }
        }
        .alert("預設 User-Agent", isPresented: $showUserAgentAlert) {
            TextField("User-Agent", text: $userAgentDraft)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
            Button("重設預設") {
                Task { await ExtensionRuntime.shared.updateCustomUserAgent("") }
            }
            Button("取消", role: .cancel) {}
            Button("儲存") {
                let next = userAgentDraft
                Task { await ExtensionRuntime.shared.updateCustomUserAgent(next) }
            }
        } message: {
            Text("留空或點擊「重設預設」將使用預設行動瀏覽器 User-Agent。")
        }
        .sheet(isPresented: $showLocalFilePicker) {
            ExtensionPackageDocumentPicker { url in
                showLocalFilePicker = false
                if let url {
                    selectedTab = 1
                    Task { await model.installLocalFile(url) }
                }
            }
        }
        .sheet(item: $configuringSource) { src in
            SourcePreferencesSheet(source: src) { _ in }
        }
        .sheet(item: $browserTarget) { target in
            SourceWebBrowserSheet(target: target) {}
        }
        .sheet(isPresented: $showRuntimeInfo) {
            RuntimeInfoAndLicensesSheet()
        }
    }

    private var headerBar: some View {
        HStack(spacing: 10) {
            Button(action: onBack) {
                Image(systemName: "chevron.left")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(fgColor)
                    .frame(width: 36, height: 36)
            }

            VStack(alignment: .leading, spacing: 2) {
                Text("擴充來源")
                    .font(.headline.weight(.bold))
                    .foregroundStyle(fgColor)
                Text("\(model.visibleSources.count) 個來源 · \(model.repos.count) 個儲存庫")
                    .font(.caption)
                    .foregroundStyle(fgColor.opacity(0.65))
            }

            Spacer()

            Button {
                Task { await model.refresh() }
            } label: {
                Image(systemName: "arrow.clockwise")
                    .font(.system(size: 16, weight: .medium))
                    .foregroundStyle(fgColor)
                    .frame(width: 34, height: 34)
            }
            .disabled(model.busy || model.state == .starting)

            Button {
                showAddRepoAlert = true
            } label: {
                Image(systemName: "link.badge.plus")
                    .font(.system(size: 16, weight: .medium))
                    .foregroundStyle(fgColor)
                    .frame(width: 34, height: 34)
            }

            Menu {
                Button {
                    showLocalFilePicker = true
                } label: {
                    Label("從檔案匯入擴充套件 (.apk / .jar)…", systemImage: "doc.badge.plus")
                }

                Button {
                    model.setShowNsfw(!model.showNsfw)
                } label: {
                    Label(
                        model.showNsfw ? "顯示成人來源 (18+)：開啟" : "顯示成人來源 (18+)：關閉",
                        systemImage: model.showNsfw ? "checkmark.square" : "square"
                    )
                }

                Button {
                    userAgentDraft = ExtensionRuntime.shared.effectiveUserAgent
                    showUserAgentAlert = true
                } label: {
                    Label("自訂預設 User-Agent…", systemImage: "network")
                }

                Divider()

                Button {
                    showRuntimeInfo = true
                } label: {
                    Label("執行環境診斷與開源授權", systemImage: "info.circle")
                }
            } label: {
                Image(systemName: "ellipsis.circle")
                    .font(.system(size: 17, weight: .medium))
                    .foregroundStyle(fgColor)
                    .frame(width: 34, height: 34)
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
    }

    // MARK: - Tab 0: Sources

    @ViewBuilder
    private var sourcesTabView: some View {
        let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        let filtered = model.visibleSources.filter { src in
            q.isEmpty ||
                src.name.localizedCaseInsensitiveContains(q) ||
                src.lang.localizedCaseInsensitiveContains(q) ||
                src.pkgName.localizedCaseInsensitiveContains(q)
        }
        let grouped = Dictionary(grouping: filtered) { $0.lang.lowercased().isEmpty ? "all" : $0.lang.lowercased() }
        let sortedLangs = grouped.keys.sorted { a, b in
            func rank(_ l: String) -> String {
                if l.hasPrefix("zh") { return "0_\(l)" }
                if l == "all" { return "1_all" }
                return "2_\(l)"
            }
            return rank(a) < rank(b)
        }

        if sortedLangs.isEmpty {
            Spacer()
            VStack(spacing: 12) {
                Image(systemName: "globe.asia.australia")
                    .font(.system(size: 42))
                    .foregroundStyle(.secondary)
                Text(model.state == .starting ? "正在啟動內嵌擴充執行環境…" : "尚無已啟用的擴充來源")
                    .font(.headline)
                Text("請先至「儲存庫」分頁新增擴充套件來源網址，再於「擴充套件」分頁安裝所需套件。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 28)
                HStack(spacing: 12) {
                    Button("管理儲存庫") { selectedTab = 2 }
                        .buttonStyle(.bordered)
                    Button("前往擴充套件") { selectedTab = 1 }
                        .buttonStyle(.borderedProminent)
                }
            }
            Spacer()
        } else {
            List {
                ForEach(sortedLangs, id: \.self) { lang in
                    Section(ExtensionsModel.languageDisplayName(lang)) {
                        ForEach(grouped[lang] ?? []) { src in
                            HStack(spacing: 12) {
                                Button {
                                    onOpenSource(src)
                                } label: {
                                    HStack(spacing: 12) {
                                        installedExtensionIcon(pkgName: src.pkgName)
                                        VStack(alignment: .leading, spacing: 2) {
                                            HStack(spacing: 6) {
                                                Text(verbatim: src.name)
                                                    .font(.subheadline.weight(.semibold))
                                                    .foregroundStyle(fgColor)
                                                if src.contentWarning != .safe {
                                                    Text("18+")
                                                        .font(.caption2.weight(.bold))
                                                        .foregroundStyle(.red)
                                                }
                                            }
                                            Text(verbatim: "\(src.lang.uppercased()) · \(src.baseUrl ?? src.pkgName)")
                                                .font(.caption)
                                                .foregroundStyle(.secondary)
                                                .lineLimit(1)
                                        }
                                    }
                                }
                                .buttonStyle(.plain)

                                Spacer()

                                if let rawBase = src.baseUrl, let webURL = URL(string: rawBase),
                                   rawBase.hasPrefix("http") {
                                    Button {
                                        browserTarget = SourceWebBrowserTarget(title: src.name, url: webURL)
                                    } label: {
                                        Image(systemName: "safari")
                                            .foregroundStyle(.secondary)
                                    }
                                    .buttonStyle(.borderless)
                                }

                                if src.isConfigurable {
                                    Button {
                                        configuringSource = src
                                    } label: {
                                        Image(systemName: "gearshape")
                                            .foregroundStyle(.secondary)
                                    }
                                    .buttonStyle(.borderless)
                                }
                            }
                        }
                    }
                }
            }
            .listStyle(.insetGrouped)
        }
    }

    // MARK: - Tab 1: Extensions

    @ViewBuilder
    private var extensionsTabView: some View {
        let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        let instList = model.visibleInstalled.filter { ext in
            q.isEmpty ||
                ext.name.localizedCaseInsensitiveContains(q) ||
                ext.pkgName.localizedCaseInsensitiveContains(q) ||
                ext.lang.localizedCaseInsensitiveContains(q)
        }
        let availList = model.installable.filter { ext in
            q.isEmpty ||
                ext.name.localizedCaseInsensitiveContains(q) ||
                ext.pkgName.localizedCaseInsensitiveContains(q) ||
                ext.lang.localizedCaseInsensitiveContains(q) ||
                ext.sources.contains(where: { $0.name.localizedCaseInsensitiveContains(q) })
        }

        if instList.isEmpty && availList.isEmpty {
            Spacer()
            VStack(spacing: 12) {
                Image(systemName: "puzzlepiece.extension")
                    .font(.system(size: 42))
                    .foregroundStyle(.secondary)
                Text(model.repos.isEmpty ? "尚未設定擴充儲存庫" : "找不到符合條件的擴充套件")
                    .font(.headline)
                if model.repos.isEmpty {
                    Button("新增擴充儲存庫") { showAddRepoAlert = true }
                        .buttonStyle(.borderedProminent)
                }
            }
            Spacer()
        } else {
            List {
                if !instList.isEmpty {
                    Section("已安裝 (\(instList.count))") {
                        ForEach(instList) { ext in
                            HStack(spacing: 12) {
                                installedExtensionIcon(pkgName: ext.pkgName)
                                VStack(alignment: .leading, spacing: 2) {
                                    HStack(spacing: 6) {
                                        Text(verbatim: ext.name)
                                            .font(.subheadline.weight(.semibold))
                                        if ext.contentWarning != .safe {
                                            Text("18+").font(.caption2.weight(.bold)).foregroundStyle(.red)
                                        }
                                    }
                                    Text(verbatim: "\(ext.lang.uppercased()) · v\(ext.versionName)\(ext.isTrusted ? "" : " · 未信任")")
                                        .font(.caption)
                                        .foregroundStyle(ext.isTrusted ? Color.secondary : Color.red)
                                }
                                Spacer()
                                if model.progress[ext.pkgName] != nil {
                                    ProgressView()
                                } else if !ext.isTrusted {
                                    Button("信任") { trustPromptExtension = ext }
                                        .buttonStyle(.borderedProminent)
                                        .controlSize(.small)
                                } else if ext.hasUpdate {
                                    Button("更新") { Task { await model.update(ext) } }
                                        .buttonStyle(.borderedProminent)
                                        .controlSize(.small)
                                }
                            }
                            .swipeActions(edge: .trailing) {
                                Button("移除", role: .destructive) {
                                    Task { await model.uninstall(ext) }
                                }
                            }
                        }
                    }
                }

                if !availList.isEmpty {
                    Section("可安裝 (\(availList.count))") {
                        ForEach(availList) { offer in
                            HStack(spacing: 12) {
                                AsyncImage(url: URL(string: offer.iconUrl)) { phase in
                                    if let img = phase.image {
                                        img.resizable().scaledToFit()
                                    } else {
                                        Image(systemName: "puzzlepiece.extension")
                                            .foregroundStyle(.secondary)
                                    }
                                }
                                .frame(width: 36, height: 36)
                                .clipShape(RoundedRectangle(cornerRadius: 8))

                                VStack(alignment: .leading, spacing: 2) {
                                    HStack(spacing: 6) {
                                        Text(verbatim: offer.name)
                                            .font(.subheadline.weight(.semibold))
                                        if offer.contentWarning != .safe {
                                            Text("18+").font(.caption2.weight(.bold)).foregroundStyle(.red)
                                        }
                                    }
                                    Text(verbatim: "\(offer.lang.uppercased()) · v\(offer.versionName)")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                                Spacer()
                                if model.progress[offer.pkgName] != nil {
                                    ProgressView()
                                } else {
                                    Button("安裝") {
                                        Task { await model.install(offer) }
                                    }
                                    .buttonStyle(.bordered)
                                    .controlSize(.small)
                                }
                            }
                        }
                    }
                }
            }
            .listStyle(.insetGrouped)
        }
    }

    // MARK: - Tab 2: Repositories

    @ViewBuilder
    private var reposTabView: some View {
        if model.repos.isEmpty {
            Spacer()
            VStack(spacing: 12) {
                Image(systemName: "externaldrive.badge.plus")
                    .font(.system(size: 42))
                    .foregroundStyle(.secondary)
                Text("尚未加入任何擴充儲存庫")
                    .font(.headline)
                Text("點擊下方按鈕輸入 index.min.json、index.pb 或 repo.json 網址即可加入。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 28)
                Button("新增擴充儲存庫") {
                    showAddRepoAlert = true
                }
                .buttonStyle(.borderedProminent)
            }
            Spacer()
        } else {
            List {
                Section("已設定的儲存庫 (\(model.repos.count))") {
                    ForEach(model.repos) { repo in
                        HStack {
                            VStack(alignment: .leading, spacing: 3) {
                                Text(verbatim: repo.name).font(.subheadline.weight(.semibold))
                                Text(verbatim: repo.indexUrl)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(2)
                            }
                            Spacer()
                            Toggle(
                                "",
                                isOn: Binding(
                                    get: { repo.enabled },
                                    set: { enabled in Task { await model.setRepoEnabled(repo, enabled) } }
                                )
                            )
                            .labelsHidden()
                        }
                        .contextMenu {
                            Button {
                                UIPasteboard.general.string = repo.indexUrl
                                model.message = "已複製儲存庫網址"
                            } label: {
                                Label("複製網址", systemImage: "doc.on.doc")
                            }
                            Button(role: .destructive) {
                                Task { await model.removeRepo(repo) }
                            } label: {
                                Label("刪除儲存庫", systemImage: "trash")
                            }
                        }
                        .swipeActions(edge: .trailing) {
                            Button("刪除", role: .destructive) {
                                Task { await model.removeRepo(repo) }
                            }
                        }
                    }
                }
            }
            .listStyle(.insetGrouped)
        }
    }

    @ViewBuilder
    private func installedExtensionIcon(pkgName: String) -> some View {
        if let path = model.installed.first(where: { $0.pkgName == pkgName })?.iconPath,
           let uiImg = UIImage(contentsOfFile: path) {
            Image(uiImage: uiImg)
                .resizable()
                .scaledToFit()
                .frame(width: 36, height: 36)
                .clipShape(RoundedRectangle(cornerRadius: 8))
        } else {
            Image(systemName: "puzzlepiece.extension")
                .font(.title3)
                .foregroundStyle(.secondary)
                .frame(width: 36, height: 36)
                .background(Color(uiColor: .secondarySystemFill))
                .clipShape(RoundedRectangle(cornerRadius: 8))
        }
    }
}

private struct ExtensionPackageDocumentPicker: UIViewControllerRepresentable {
    let onComplete: (URL?) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(onComplete: onComplete)
    }

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let apkType = UTType(filenameExtension: "apk") ?? .data
        let jarType = UTType(filenameExtension: "jar") ?? .data
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [apkType, jarType, .data], asCopy: false)
        picker.allowsMultipleSelection = false
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}

    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        let onComplete: (URL?) -> Void
        init(onComplete: @escaping (URL?) -> Void) { self.onComplete = onComplete }

        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            onComplete(urls.first)
        }

        func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
            onComplete(nil)
        }
    }
}
