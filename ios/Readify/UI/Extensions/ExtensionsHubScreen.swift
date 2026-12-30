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
    @Environment(\.colorScheme) private var colorScheme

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

    private var palette: ReadifyPalette {
        ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
    }

    private var updateCount: Int {
        model.visibleInstalled.filter(\.hasUpdate).count
    }

    var body: some View {
        let p = palette
        ZStack {
            p.background.ignoresSafeArea()

            VStack(spacing: 0) {
                headerBar

                if model.state == .starting || model.busy {
                    ProgressView()
                        .progressViewStyle(.linear)
                        .tint(p.controlTint)
                        .padding(.horizontal, 16)
                        .padding(.bottom, 4)
                }

                if let msg = model.message {
                    HStack(spacing: 8) {
                        Image(systemName: "info.circle.fill")
                            .font(.footnote)
                            .foregroundStyle(p.isEInk ? Color.black : p.primary)
                        Text(msg)
                            .font(.footnote)
                            .foregroundStyle(p.textPrimary)
                        Spacer()
                        Button {
                            model.message = nil
                        } label: {
                            Image(systemName: "xmark")
                                .font(.caption.weight(.bold))
                                .foregroundStyle(p.textSecondary)
                                .frame(width: 28, height: 28)
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(p.isEInk ? p.surfaceContainer : p.primaryContainer.opacity(0.6))
                    .clipShape(RoundedRectangle(cornerRadius: 10))
                    .overlay(RoundedRectangle(cornerRadius: 10).strokeBorder(p.border, lineWidth: p.borderWidth))
                    .padding(.horizontal, 16)
                    .padding(.bottom, 6)
                }

                Picker("分頁", selection: $selectedTab) {
                    Text("來源瀏覽").tag(0)
                    Text(updateCount > 0 ? "擴充套件 (\(updateCount))" : "擴充套件").tag(1)
                    Text("儲存庫 (\(model.repos.count))").tag(2)
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 16)
                .padding(.vertical, 6)

                if model.state == .notIncluded {
                    Spacer()
                    ReadifyEmptyStateView(
                        systemImage: "cpu",
                        title: "此建置尚未內嵌 Java 擴充執行環境",
                        subtitle: "正式發佈版本會自動封裝 OpenJ9 擴充執行環境，即可在 iOS 直接安裝並執行 Tachiyomi / Mihon 擴充套件。",
                        eInkMode: eInkMode,
                        palette: p
                    )
                    Spacer()
                } else {
                    if selectedTab != 2 {
                        HStack(spacing: 8) {
                            Image(systemName: "magnifyingglass")
                                .foregroundStyle(p.textSecondary)
                            TextField(
                                selectedTab == 0 ? "搜尋來源名稱或語言（如 zh、ja、en）…" : "搜尋擴充套件名稱或語言…",
                                text: $searchQuery
                            )
                            .textFieldStyle(.plain)
                            .foregroundStyle(p.textPrimary)
                            if !searchQuery.isEmpty {
                                Button {
                                    searchQuery = ""
                                } label: {
                                    Image(systemName: "xmark.circle.fill")
                                        .foregroundStyle(p.textSecondary)
                                        .frame(width: 30, height: 30)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 7)
                        .background(p.surface)
                        .clipShape(Capsule())
                        .overlay(Capsule().strokeBorder(p.border, lineWidth: p.borderWidth))
                        .padding(.horizontal, 16)
                        .padding(.vertical, 5)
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
            SourcePreferencesSheet(source: src, eInkMode: eInkMode) { _ in }
        }
        .sheet(item: $browserTarget) { target in
            SourceWebBrowserSheet(target: target) {}
        }
        .sheet(isPresented: $showRuntimeInfo) {
            RuntimeInfoAndLicensesSheet(eInkMode: eInkMode)
        }
    }

    // MARK: - Top Header (40pt HIG Hit Targets)

    private var headerBar: some View {
        let p = palette
        return HStack(spacing: 8) {
            HeaderIconButton(
                systemImage: "chevron.left",
                accessibilityTitle: "返回書架",
                eInkMode: eInkMode,
                palette: p,
                size: 40,
                action: onBack
            )

            VStack(alignment: .leading, spacing: 2) {
                Text("擴充來源中心")
                    .font(.headline.weight(.bold))
                    .foregroundStyle(p.textPrimary)
                    .lineLimit(1)
                Text(
                    updateCount > 0
                        ? "\(model.visibleSources.count) 個來源 · \(updateCount) 項可更新"
                        : "\(model.visibleSources.count) 個來源 · \(model.repos.count) 個儲存庫"
                )
                .font(.caption)
                .foregroundStyle(updateCount > 0 ? (eInkMode ? p.textPrimary : p.accentAmber) : p.textSecondary)
                .lineLimit(1)
            }

            Spacer(minLength: 4)

            HeaderIconButton(
                systemImage: "arrow.clockwise",
                accessibilityTitle: "重新整理套件與來源",
                eInkMode: eInkMode,
                palette: p,
                size: 40
            ) {
                Task { await model.refresh() }
            }
            .disabled(model.busy || model.state == .starting)

            HeaderIconButton(
                systemImage: "link.badge.plus",
                accessibilityTitle: "新增擴充儲存庫",
                eInkMode: eInkMode,
                palette: p,
                size: 40
            ) {
                showAddRepoAlert = true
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
                    userAgentDraft = ExtensionRuntime.shared.customUserAgentOverride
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
                Image(systemName: "ellipsis")
                    .font(.system(size: 16.5, weight: .medium))
                    .foregroundStyle(p.textPrimary)
                    .frame(width: 40, height: 40)
                    .background(p.surfaceContainer)
                    .clipShape(Circle())
                    .overlay(Circle().strokeBorder(p.border, lineWidth: p.isEInk ? 1.25 : 0.8))
            }
            .accessibilityLabel("更多擴充選項")
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 6)
    }

    // MARK: - Badges

    private func nsfwBadge(palette p: ReadifyPalette) -> some View {
        Text("18+")
            .font(.system(size: 10, weight: .bold))
            .foregroundStyle(p.isEInk ? Color.black : p.danger)
            .padding(.horizontal, 5.5)
            .padding(.vertical, 1.5)
            .background(p.isEInk ? Color.white : p.danger.opacity(0.14))
            .clipShape(Capsule())
            .overlay(
                Capsule()
                    .strokeBorder(p.isEInk ? Color.black : p.danger.opacity(0.45), lineWidth: p.isEInk ? 1.0 : 0.7)
            )
    }

    private func untrustedBadge(palette p: ReadifyPalette) -> some View {
        Text("未信任")
            .font(.system(size: 10, weight: .bold))
            .foregroundStyle(p.isEInk ? Color.black : p.accentAmber)
            .padding(.horizontal, 6)
            .padding(.vertical, 1.5)
            .background(p.isEInk ? Color.white : p.accentAmber.opacity(0.15))
            .clipShape(Capsule())
            .overlay(
                Capsule()
                    .strokeBorder(p.isEInk ? Color.black : p.accentAmber.opacity(0.45), lineWidth: p.isEInk ? 1.0 : 0.7)
            )
    }

    // MARK: - Tab 0: Sources

    @ViewBuilder
    private func sourceRow(_ src: ExtensionSource) -> some View {
        let p = palette
        let isPinned = model.pinnedSourceIds.contains(src.id)
        let iconPath = model.installed.first(where: { $0.pkgName == src.pkgName })?.iconPath

        HStack(spacing: 8) {
            Button {
                onOpenSource(src)
            } label: {
                HStack(spacing: 12) {
                    ExtensionIconView(iconPath: iconPath, eInkMode: eInkMode, size: 38)
                    VStack(alignment: .leading, spacing: 3) {
                        HStack(spacing: 6) {
                            Text(verbatim: src.name)
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(p.textPrimary)
                                .lineLimit(1)
                            if src.contentWarning != .safe {
                                nsfwBadge(palette: p)
                            }
                        }
                        Text(verbatim: "\(src.lang.uppercased()) · \(src.baseUrl ?? src.pkgName)")
                            .font(.caption)
                            .foregroundStyle(p.textSecondary)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 4)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            HStack(spacing: 2) {
                Button {
                    SaveNotice.shared.check(model.togglePinSource(src.id))
                } label: {
                    Image(systemName: isPinned ? "star.fill" : "star")
                        .font(.system(size: 16, weight: .medium))
                        .foregroundStyle(isPinned ? p.accentAmber : p.textSecondary)
                        .frame(width: 40, height: 40)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.borderless)
                .accessibilityLabel(isPinned ? "取消釘選來源" : "釘選來源")

                if let rawBase = src.baseUrl, let webURL = URL(string: rawBase),
                   rawBase.hasPrefix("http") {
                    Button {
                        browserTarget = SourceWebBrowserTarget(title: src.name, url: webURL)
                    } label: {
                        Image(systemName: "safari")
                            .font(.system(size: 16, weight: .medium))
                            .foregroundStyle(p.textSecondary)
                            .frame(width: 40, height: 40)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.borderless)
                    .accessibilityLabel("開啟網站瀏覽器")
                }

                if src.isConfigurable {
                    Button {
                        configuringSource = src
                    } label: {
                        Image(systemName: "gearshape")
                            .font(.system(size: 16, weight: .medium))
                            .foregroundStyle(p.textSecondary)
                            .frame(width: 40, height: 40)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.borderless)
                    .accessibilityLabel("來源偏好設定")
                }
            }
        }
        .listRowBackground(p.surface)
    }

    @ViewBuilder
    private var sourcesTabView: some View {
        let p = palette
        let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        let filtered = model.visibleSources.filter { src in
            q.isEmpty ||
                src.name.localizedCaseInsensitiveContains(q) ||
                src.lang.localizedCaseInsensitiveContains(q) ||
                src.pkgName.localizedCaseInsensitiveContains(q)
        }
        let pinnedList = filtered.filter { model.pinnedSourceIds.contains($0.id) }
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
            ReadifyEmptyStateView(
                systemImage: "globe.asia.australia",
                title: model.state == .starting ? "正在啟動內嵌擴充執行環境…" : "尚無已啟用的擴充來源",
                subtitle: "請先至「儲存庫」分頁新增擴充套件來源網址，再於「擴充套件」分頁安裝所需套件。",
                eInkMode: eInkMode,
                palette: p
            ) {
                HStack(spacing: 12) {
                    Button("管理儲存庫") { selectedTab = 2 }
                        .buttonStyle(.bordered)
                    Button("前往擴充套件") { selectedTab = 1 }
                        .foregroundStyle(p.onControlTint)
                        .buttonStyle(.borderedProminent)
                        .tint(p.controlTint)
                }
            }
            Spacer()
        } else {
            List {
                if !pinnedList.isEmpty {
                    Section("★ 已釘選來源 (\(pinnedList.count))") {
                        ForEach(pinnedList) { src in
                            sourceRow(src)
                        }
                    }
                }
                ForEach(sortedLangs, id: \.self) { lang in
                    Section(ExtensionsModel.languageDisplayName(lang)) {
                        ForEach(grouped[lang] ?? []) { src in
                            sourceRow(src)
                        }
                    }
                }
            }
            .listStyle(.insetGrouped)
            .scrollContentBackground(.hidden)
            .scrollDismissesKeyboard(.interactively)
            .background(p.background)
        }
    }

    // MARK: - Tab 1: Extensions (with Priority Updates Section)

    @ViewBuilder
    private var extensionsTabView: some View {
        let p = palette
        let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        let instList = model.visibleInstalled.filter { ext in
            q.isEmpty ||
                ext.name.localizedCaseInsensitiveContains(q) ||
                ext.pkgName.localizedCaseInsensitiveContains(q) ||
                ext.lang.localizedCaseInsensitiveContains(q)
        }
        let updatableList = instList.filter { $0.isTrusted && $0.hasUpdate }
        let regularInstalledList = instList.filter { !($0.isTrusted && $0.hasUpdate) }
        let availList = model.installable.filter { ext in
            q.isEmpty ||
                ext.name.localizedCaseInsensitiveContains(q) ||
                ext.pkgName.localizedCaseInsensitiveContains(q) ||
                ext.lang.localizedCaseInsensitiveContains(q) ||
                ext.sources.contains(where: { $0.name.localizedCaseInsensitiveContains(q) })
        }

        if instList.isEmpty && availList.isEmpty {
            Spacer()
            ReadifyEmptyStateView(
                systemImage: "puzzlepiece.extension",
                title: model.repos.isEmpty ? "尚未設定擴充儲存庫" : "找不到符合條件的擴充套件",
                subtitle: model.repos.isEmpty ? "新增儲存庫網址即可一鍵瀏覽並安裝相容擴充套件" : "請嘗試其他語言代碼或關鍵字",
                eInkMode: eInkMode,
                palette: p
            ) {
                if model.repos.isEmpty {
                    Button("新增擴充儲存庫") { showAddRepoAlert = true }
                        .foregroundStyle(p.onControlTint)
                        .buttonStyle(.borderedProminent)
                        .tint(p.controlTint)
                }
            }
            Spacer()
        } else {
            List {
                if !updatableList.isEmpty {
                    Section {
                        ForEach(updatableList) { ext in
                            installedExtensionRow(ext, palette: p)
                        }
                    } header: {
                        HStack {
                            Text("可更新 (\(updatableList.count))")
                                .font(.caption.weight(.bold))
                                .foregroundStyle(p.isEInk ? p.textPrimary : p.accentAmber)
                            Spacer()
                            if updatableList.count > 1 {
                                Button("全部更新") {
                                    Task {
                                        for item in updatableList {
                                            await model.update(item)
                                        }
                                    }
                                }
                                .font(.caption.weight(.semibold))
                            }
                        }
                    }
                }

                if !regularInstalledList.isEmpty {
                    Section("已安裝 (\(regularInstalledList.count))") {
                        ForEach(regularInstalledList) { ext in
                            installedExtensionRow(ext, palette: p)
                        }
                    }
                }

                if !availList.isEmpty {
                    Section("可安裝 (\(availList.count))") {
                        ForEach(availList) { offer in
                            HStack(spacing: 12) {
                                ExtensionIconView(iconPath: nil, iconUrl: offer.iconUrl, eInkMode: eInkMode, size: 38)

                                VStack(alignment: .leading, spacing: 3) {
                                    HStack(spacing: 6) {
                                        Text(verbatim: offer.name)
                                            .font(.subheadline.weight(.semibold))
                                            .foregroundStyle(p.textPrimary)
                                            .lineLimit(1)
                                        if offer.contentWarning != .safe {
                                            nsfwBadge(palette: p)
                                        }
                                    }
                                    Text(verbatim: "\(offer.lang.uppercased()) · v\(offer.versionName)")
                                        .font(.caption)
                                        .foregroundStyle(p.textSecondary)
                                }

                                Spacer()

                                if model.progress[offer.pkgName] != nil {
                                    if eInkMode {
                                        Text("處理中…").font(.caption2.weight(.bold)).foregroundStyle(Color.black)
                                    } else {
                                        ProgressView()
                                    }
                                } else {
                                    Button("安裝") {
                                        Task { await model.install(offer) }
                                    }
                                    .buttonStyle(.bordered)
                                    .controlSize(.small)
                                }
                            }
                            .listRowBackground(p.surface)
                        }
                    }
                }
            }
            .listStyle(.insetGrouped)
            .scrollContentBackground(.hidden)
            .scrollDismissesKeyboard(.interactively)
            .background(p.background)
        }
    }

    private func installedExtensionRow(_ ext: InstalledExtension, palette p: ReadifyPalette) -> some View {
        HStack(spacing: 12) {
            ExtensionIconView(iconPath: ext.iconPath, eInkMode: eInkMode, size: 38)

            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Text(verbatim: ext.name)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(p.textPrimary)
                        .lineLimit(1)
                    if ext.contentWarning != .safe {
                        nsfwBadge(palette: p)
                    }
                    if !ext.isTrusted {
                        untrustedBadge(palette: p)
                    }
                }
                Text(verbatim: "\(ext.lang.uppercased()) · v\(ext.versionName)")
                    .font(.caption)
                    .foregroundStyle(p.textSecondary)
            }

            Spacer()

            if model.progress[ext.pkgName] != nil {
                if eInkMode {
                    Text("更新中…").font(.caption2.weight(.bold)).foregroundStyle(Color.black)
                } else {
                    ProgressView()
                }
            } else if !ext.isTrusted {
                Button("信任") { trustPromptExtension = ext }
                    .foregroundStyle(p.onControlTint)
                    .buttonStyle(.borderedProminent)
                    .tint(p.controlTint)
                    .controlSize(.small)
            } else if ext.hasUpdate {
                Button("更新") { Task { await model.update(ext) } }
                    .foregroundStyle(p.onControlTint)
                    .buttonStyle(.borderedProminent)
                    .tint(p.controlTint)
                    .controlSize(.small)
            }
        }
        .listRowBackground(p.surface)
        .swipeActions(edge: .trailing) {
            Button("移除", role: .destructive) {
                Task { await model.uninstall(ext) }
            }
        }
    }

    // MARK: - Tab 2: Repositories

    @ViewBuilder
    private var reposTabView: some View {
        let p = palette
        if model.repos.isEmpty {
            Spacer()
            ReadifyEmptyStateView(
                systemImage: "externaldrive.badge.plus",
                title: "尚未加入任何擴充儲存庫",
                subtitle: "點擊下方按鈕輸入 index.min.json、index.pb 或 repo.json 網址即可加入。",
                eInkMode: eInkMode,
                palette: p
            ) {
                Button("新增擴充儲存庫") {
                    showAddRepoAlert = true
                }
                .foregroundStyle(p.onControlTint)
                .buttonStyle(.borderedProminent)
                .tint(p.controlTint)
            }
            Spacer()
        } else {
            List {
                Section("已設定的儲存庫 (\(model.repos.count))") {
                    ForEach(model.repos) { repo in
                        HStack(spacing: 12) {
                            VStack(alignment: .leading, spacing: 3) {
                                Text(verbatim: repo.name)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(p.textPrimary)
                                Text(verbatim: repo.indexUrl)
                                    .font(.caption)
                                    .foregroundStyle(p.textSecondary)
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
                            .tint(p.controlTint)
                        }
                        .listRowBackground(p.surface)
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
            .scrollContentBackground(.hidden)
            .background(p.background)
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
