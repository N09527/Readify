import SwiftUI

/// The study tab: sync, cloud library, backup, preferences and the way into the extensions.
struct StudyScreen: View {
    let repository: AppRepository
    let settings: ReaderSettings
    /// Changes when this screen has to reload the stored configuration.
    let storedConfigVersion: Int
    let fontScanVersion: Int
    /// Set to show the sync settings. This screen sets it back once they are showing.
    @Binding var showsSyncSettings: Bool
    let onConfigChanged: (CloudSyncConfig) -> Void
    let onSyncCompleted: () -> Void
    let onSettingsChange: (ReaderSettings) -> Void
    let onImportFontFiles: () -> Void
    let onPickFontsFolder: () -> Void
    let onOpenExtensions: () -> Void
    @State var path: [StudyPage] = []

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorSchemeContrast) private var contrast
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @ObservedObject private var syncCoordinator = CloudSyncCoordinator.shared

    @State private var config: CloudSyncConfig = CloudSyncConfig()
    /// True while an action of this screen runs. A sync runs in the coordinator instead.
    @State private var isWorking = false
    @State private var statusMessage: String?
    @State private var statusIsError = false
    @State private var remoteFiles: [RemoteFileEntry]?
    /// Kept here, so that leaving the list does not lose what a retrieval or deletion reports.
    @State private var cloudLibrary: CloudLibraryModel?
    @State private var localBackupIncludeBooks = true
    @State private var exportBackupItem: ExportBackupFileItem?
    @State private var showImportBackupPicker = false
    @State private var showAbout = false

    private var isBusy: Bool { isWorking || syncCoordinator.isSyncing }

    private var palette: ReadifyPalette {
        ReadifyTheme.palette(eInkMode: settings.eInkMode, colorScheme: colorScheme)
    }

    private var motion: ReadifyMotion {
        ReadifyMotion(eInkMode: settings.eInkMode, reduceMotion: reduceMotion)
    }

    private var banner: StudyStatusBanner? {
        statusMessage.map {
            StudyStatusBanner(message: $0, isError: statusIsError, isBusy: isBusy, palette: palette)
        }
    }

    var body: some View {
        NavigationStack(path: $path) {
            home
                .toolbar(.hidden, for: .navigationBar)
                .navigationDestination(for: StudyPage.self) { subpage($0) }
        }
        .onAppear {
            config = repository.loadCloudSyncConfig()
            if cloudLibrary == nil { cloudLibrary = makeCloudLibraryModel() }
            if let bgMsg = syncCoordinator.statusMessage {
                statusMessage = bgMsg
                statusIsError = syncCoordinator.isError
            }
        }
        .onChange(of: storedConfigVersion) { _ in
            config = repository.loadCloudSyncConfig()
        }
        .onChange(of: config) { updated in
            onConfigChanged(updated)
        }
        .onChange(of: cloudLibraryIdentity(config)) { _ in
            remoteFiles = nil
            cloudLibrary = makeCloudLibraryModel()
        }
        .onChange(of: path) { [path] updated in
            // Leaving a service's settings gives up a sign-in that is still waiting for the browser.
            if case .provider? = path.last, updated.count < path.count {
                OAuthPkceHelper.cancelActiveSession()
            }
        }
        .onChange(of: syncCoordinator.statusMessage) { bgMsg in
            if syncCoordinator.isSyncing, let bgMsg {
                statusIsError = false
                statusMessage = bgMsg
            }
        }
        .onChange(of: syncCoordinator.lastCompletedVersion) { _ in
            config = repository.loadCloudSyncConfig()
            statusIsError = syncCoordinator.isError
            statusMessage = syncCoordinator.statusMessage
            onSyncCompleted()
            // While it is showing, the list refreshes itself.
            if path.last != .cloudLibrary, let cloudLibrary, cloudLibrary.state.books != nil {
                Task { await cloudLibrary.refresh(quiet: true) }
            }
        }
        .sheet(item: $exportBackupItem) { item in
            BackupExportDocumentPicker(fileURL: item.fileURL) { saved in
                try? FileManager.default.removeItem(at: item.fileURL)
                if saved {
                    statusIsError = false
                    statusMessage = item.summaryText
                }
                exportBackupItem = nil
            }
        }
        .sheet(isPresented: $showImportBackupPicker) {
            BackupImportDocumentPicker { pickedURL in
                showImportBackupPicker = false
                if let pickedURL {
                    runImportLocalBackup(pickedURL)
                }
            }
        }
        .alert("關於 Readify", isPresented: $showAbout) {
            Button("關閉", role: .cancel) {}
        } message: {
            Text("版本 \(Self.appVersion)\n\n支援格式：TXT · EPUB · PDF · CBZ · CBR · ZIP · MOBI · AZW3 · 線上來源")
        }
    }

    private static var appVersion: String {
        let info = Bundle.main.infoDictionary
        let version = info?["CFBundleShortVersionString"] as? String ?? "?"
        let build = info?["CFBundleVersion"] as? String ?? "?"
        return "v\(version)（\(build)）"
    }

    @ViewBuilder
    private func subpage(_ page: StudyPage) -> some View {
        switch page {
        case .cloudLibrary:
            StudyCloudLibraryPage(
                config: config,
                library: cloudLibrary,
                syncVersion: syncCoordinator.lastCompletedVersion,
                files: remoteFiles,
                isBusy: isBusy,
                palette: palette,
                banner: banner,
                onOpenProvider: { open(.provider(config.activeProvider)) },
                onListFiles: runListCloudFiles,
                onCloseFiles: { remoteFiles = nil }
            )
        case .provider(let provider):
            StudyProviderPage(
                provider: provider,
                config: config,
                isBusy: isBusy,
                palette: palette,
                banner: banner,
                saveConfig: updateConfig,
                onStatus: { message in
                    statusIsError = false
                    statusMessage = message
                },
                onSyncNow: runSyncNow,
                onTestConnection: { runTestConnection(provider) },
                onSignIn: { await signIn(provider) }
            )
        case .readingPreferences:
            StudyReadingPreferencesPage(settings: settings, palette: palette, onChange: onSettingsChange)
        case .appearanceAndFont:
            StudyAppearancePage(
                settings: settings,
                palette: palette,
                fontScanVersion: fontScanVersion,
                onChange: onSettingsChange,
                onImportFontFiles: onImportFontFiles,
                onPickFontsFolder: onPickFontsFolder
            )
        }
    }

    // MARK: - Home

    private var home: some View {
        let p = palette
        return ZStack {
            p.background.ignoresSafeArea()

            VStack(spacing: 0) {
                headerBar

                ScrollViewReader { proxy in
                    ScrollView {
                        VStack(alignment: .leading, spacing: 22) {
                            ForEach(StudySection.allCases) { section in
                                VStack(alignment: .leading, spacing: 10) {
                                    Text(section.rawValue)
                                        .font(.headline)
                                        .foregroundStyle(p.textPrimary)
                                        .accessibilityAddTraits(.isHeader)
                                    content(of: section)
                                }
                                .id(section)
                            }
                        }
                        .frame(maxWidth: 700, alignment: .leading)
                        .frame(maxWidth: .infinity)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 12)
                    }
                    .onAppear { showSyncSettingsIfAsked(proxy) }
                    .onChange(of: showsSyncSettings) { _ in showSyncSettingsIfAsked(proxy) }
                }
            }
        }
    }

    /// Rows call this instead of being a `NavigationLink`, whose push cannot be told to skip the animation.
    private func open(_ page: StudyPage) {
        motion.perform { path.append(page) }
    }

    private func showSyncSettingsIfAsked(_ proxy: ScrollViewProxy) {
        guard showsSyncSettings else { return }
        motion.perform { path = [] }
        // The sections have no position yet when the tab has just been created.
        DispatchQueue.main.async {
            motion.perform(.easeOut(duration: 0.2)) {
                proxy.scrollTo(StudySection.syncSettings, anchor: .top)
            }
            showsSyncSettings = false
        }
    }

    private var headerBar: some View {
        let p = palette
        return VStack(alignment: .leading, spacing: 2) {
            Text("書房")
                .font(.title3.weight(.bold))
                .foregroundStyle(p.textPrimary)
                .accessibilityAddTraits(.isHeader)
            Text("同步 · 雲端書庫 · 備份 · 偏好設定 · 擴充")
                .font(.caption)
                .foregroundStyle(p.textSecondary)
        }
        .frame(maxWidth: 700, alignment: .leading)
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 6)
    }

    @ViewBuilder
    private func content(of section: StudySection) -> some View {
        let p = palette
        switch section {
        case .overview:
            overviewCard
            if let banner { banner }
        case .cloud:
            row(
                .cloudLibrary, title: "雲端書庫", subtitle: "同步不會自動刪除只存在雲端的書。點進檢視、取回或手動刪除。",
                systemImage: "icloud"
            )
            .studyCard(p, padding: 0)
        case .syncSettings:
            VStack(spacing: 0) {
                ForEach(CloudProviderType.allCases) { provider in
                    if provider != CloudProviderType.allCases.first {
                        Divider().overlay(p.border)
                    }
                    let summary = StudyProviderSummary(provider, in: config)
                    row(
                        .provider(provider), title: provider.label,
                        subtitle: "\(summary.status) · 遠端目錄：/\(summary.remoteFolder)",
                        systemImage: "externaldrive.connected.to.line.below",
                        badge: config.activeProvider == provider ? "使用中" : nil
                    )
                }
            }
            .studyCard(p, padding: 0)
            syncScopeCard
        case .backup:
            StudyBackupCard(
                includeBooks: $localBackupIncludeBooks,
                isBusy: isBusy,
                palette: p,
                onExport: runExportLocalBackup,
                onImport: { showImportBackupPicker = true }
            )
        case .preferences:
            VStack(spacing: 0) {
                row(
                    .readingPreferences, title: "閱讀偏好", subtitle: StudySummaries.readingPreferences(settings),
                    systemImage: "book"
                )
                Divider().overlay(p.border)
                row(
                    .appearanceAndFont, title: "外觀與字體", subtitle: StudySummaries.appearance(settings),
                    systemImage: "paintpalette"
                )
                Divider().overlay(p.border)
                Button { showAbout = true } label: {
                    StudyRowLabel(
                        title: "關於 Readify", subtitle: "版本 \(Self.appVersion)", systemImage: "info.circle", palette: p
                    )
                }
                .buttonStyle(.plain)
            }
            .studyCard(p, padding: 0)
        case .extensions:
            // The extensions take the place of the tabs, which would lose the result of a running action.
            StudyExtensionsRow(palette: p, action: onOpenExtensions)
                .disabled(isWorking)
                .studyCard(p, padding: 0)
        }
    }

    private func row(
        _ page: StudyPage, title: String, subtitle: String, systemImage: String, badge: String? = nil
    ) -> some View {
        Button { open(page) } label: {
            StudyRowLabel(title: title, subtitle: subtitle, systemImage: systemImage, badge: badge, palette: palette)
        }
        .buttonStyle(.plain)
    }

    private var overviewCard: some View {
        let p = palette
        let connected = config.isActiveProviderConfigured
        let statusTitle: String = {
            switch config.activeProvider {
            case .WEBDAV:
                return connected ? "已設定 WebDAV 伺服器" : "尚未設定 WebDAV 伺服器"
            case .GOOGLE_DRIVE:
                return connected ? "已連線 Google Drive" : "尚未授權 Google Drive"
            case .ONEDRIVE:
                return connected ? "已連線 Microsoft OneDrive" : "尚未授權 Microsoft OneDrive"
            }
        }()

        return VStack(alignment: .leading, spacing: 12) {
            let badgeView = HStack(spacing: 6) {
                Circle()
                    .fill(connected ? (p.isEInk ? Color.black : p.success) : p.textSecondary.opacity(contrast == .increased ? 1 : 0.45))
                    .frame(width: 8, height: 8)
                Text(connected ? "已就緒" : "待設定")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(connected ? p.onPrimaryContainer : p.textSecondary)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(connected ? p.primaryContainer : p.surfaceContainer)
            .clipShape(Capsule())
            .overlay(
                Capsule().strokeBorder(p.isEInk ? Color.black : p.border, lineWidth: p.isEInk ? 1.0 : 0.6)
            )
            let titleView = Text(statusTitle)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(p.textPrimary)
                .lineLimit(dynamicTypeSize.isAccessibilitySize ? nil : 1)
                .fixedSize(horizontal: false, vertical: true)

            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 6) {
                    badgeView
                    titleView
                }
            } else {
                HStack(spacing: 8) {
                    badgeView
                    titleView
                    Spacer()
                }
            }

            if config.lastSyncTimeMs > 0 {
                VStack(alignment: .leading, spacing: 2) {
                    Text("上次同步：\(formatTimestamp(config.lastSyncTimeMs))")
                        .font(.caption.monospacedDigit().weight(.medium))
                        .foregroundStyle(p.textSecondary)
                    if !config.lastSyncSummary.isEmpty {
                        Text(config.lastSyncSummary)
                            .font(.caption2)
                            .foregroundStyle(p.textSecondary)
                            .lineLimit(dynamicTypeSize.isAccessibilitySize ? nil : 2)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
            } else {
                Text("支援跨 iOS、iPadOS、Android 與桌面端雙向合併閱讀進度、書架結構、書籤與擴充套件。")
                    .font(.caption)
                    .foregroundStyle(p.textSecondary)
            }

            Divider().overlay(p.border)

            StudyToggleRow(
                title: "自動同步",
                subtitle: "新增書籍、開書與離開閱讀時背景同步",
                isOn: configBinding(\.autoSyncOnBookOpenClose),
                palette: p
            )

            let actions = Group {
                Button {
                    runSyncNow()
                } label: {
                    Label("立即雙向同步", systemImage: "arrow.triangle.2.circlepath")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(p.onControlTint)
                        .frame(maxWidth: .infinity, minHeight: 38)
                }
                .buttonStyle(.borderedProminent)
                .tint(p.controlTint)
                .disabled(isBusy)

                Button {
                    runTestConnection(config.activeProvider)
                } label: {
                    Label("測試連線", systemImage: "wifi")
                        .font(.subheadline.weight(.medium))
                        .frame(maxWidth: dynamicTypeSize.isAccessibilitySize ? .infinity : nil, minHeight: 38)
                }
                .buttonStyle(.bordered)
                .disabled(isBusy)
            }
            if dynamicTypeSize.isAccessibilitySize {
                VStack(spacing: 10) { actions }
            } else {
                HStack(spacing: 10) { actions }
            }
        }
        .studyCard(p)
    }

    private var syncScopeCard: some View {
        let p = palette
        return VStack(alignment: .leading, spacing: 12) {
            Text("自動與雙向同步範圍")
                .font(.subheadline.weight(.bold))
                .foregroundStyle(p.textPrimary)

            StudyToggleRow(
                title: "新增書籍、開啟與離開書本時自動同步",
                subtitle: "匯入或新增書籍後、開書前與返回書架時自動於背景雙向同步（無須停留在書房）",
                isOn: configBinding(\.autoSyncOnBookOpenClose),
                palette: p
            )

            Divider().overlay(p.border)

            StudyToggleRow(
                title: "同步電子書／漫畫書檔本體",
                subtitle: "關閉時僅同步書架分組、閱讀進度與書籤（最省流量）",
                isOn: configBinding(\.syncBookFiles),
                palette: p
            )

            Divider().overlay(p.border)

            StudyToggleRow(
                title: "依裝置獨立備份排版與閱讀設定",
                subtitle: "自動辨識不同裝置與平台並各自記憶專屬字級、邊界、主題與排版，變更設定後自動於背景同步",
                isOn: configBinding(\.syncReaderSettings),
                palette: p
            )

            Divider().overlay(p.border)

            StudyToggleRow(
                title: "同步儲存庫、擴充套件與來源瀏覽",
                subtitle: "同步儲存庫清單、已安裝擴充套件（含安裝包備份）、釘選來源與來源設定",
                isOn: configBinding(\.syncExtensions),
                palette: p
            )
        }
        .studyCard(p)
    }

    private func configBinding(_ field: WritableKeyPath<CloudSyncConfig, Bool>) -> Binding<Bool> {
        Binding(
            get: { config[keyPath: field] },
            set: { value in
                var updated = config
                updated[keyPath: field] = value
                updateConfig(updated)
            }
        )
    }

    private func formatTimestamp(_ ms: Int64) -> String {
        let date = Date(timeIntervalSince1970: Double(ms) / 1000.0)
        let df = DateFormatter()
        df.dateFormat = "yyyy/MM/dd HH:mm:ss"
        return df.string(from: date)
    }

    // MARK: - Actions

    /// What the user entered stays on the screen even if it cannot be saved. Returns whether it was.
    @discardableResult
    private func updateConfig(_ updated: CloudSyncConfig) -> Bool {
        config = updated
        return SaveNotice.shared.check(repository.saveCloudSyncConfig(updated))
    }

    private func makeCloudLibraryModel() -> CloudLibraryModel {
        .forStudy(
            repository: repository,
            manager: CloudSyncManager(repository: repository),
            onConfigUpdated: { updated in
                Task { @MainActor in config = updated }
            },
            onRetrieved: {
                onSyncCompleted()
                _ = CloudSyncCoordinator.shared.enqueueAutoSyncIfConfigured()
            }
        )
    }

    private func runExportLocalBackup() {
        let includeBooks = localBackupIncludeBooks
        let repo = repository
        Task {
            await MainActor.run {
                isWorking = true
                statusIsError = false
                statusMessage = "準備建立本機完整備份檔…"
            }
            let manager = CloudSyncManager(repository: repo)
            do {
                let (zipURL, summary) = try await manager.exportLocalBackupZip(
                    includeBookFiles: includeBooks,
                    onProgress: { msg in
                        await MainActor.run { statusMessage = msg }
                    }
                )
                await MainActor.run {
                    statusIsError = false
                    statusMessage = summary
                    isWorking = false
                    exportBackupItem = ExportBackupFileItem(fileURL: zipURL, summaryText: summary)
                }
            } catch {
                await MainActor.run {
                    statusIsError = true
                    statusMessage = "匯出備份失敗：\(error.localizedDescription)"
                    isWorking = false
                }
            }
        }
    }

    private func runImportLocalBackup(_ pickedURL: URL) {
        let repo = repository
        Task {
            await MainActor.run {
                isWorking = true
                statusIsError = false
                statusMessage = "準備還原備份檔案…"
            }
            let manager = CloudSyncManager(repository: repo)
            do {
                let summary = try await manager.importLocalBackupURL(
                    pickedURL,
                    onProgress: { msg in
                        await MainActor.run { statusMessage = msg }
                    }
                )
                await MainActor.run {
                    statusIsError = false
                    statusMessage = summary
                    onSyncCompleted()
                    isWorking = false
                }
            } catch {
                await MainActor.run {
                    statusIsError = true
                    statusMessage = "還原備份失敗：\(error.localizedDescription)"
                    // Part of the backup may have been restored.
                    onSyncCompleted()
                    isWorking = false
                }
            }
        }
    }

    /// Returns whether the user is signed in.
    private func signIn(_ provider: CloudProviderType) async -> Bool {
        isWorking = true
        statusIsError = false
        defer { isWorking = false }
        let isSaved: Bool
        do {
            switch provider {
            case .WEBDAV:
                return false
            case .GOOGLE_DRIVE:
                statusMessage = "正在開啟授權視窗進行 Google 登入…"
                let token = try await OAuthPkceHelper.authorizeGoogle(config: config.googleDrive)
                var updated = config
                updated.googleDrive.accessToken = token.accessToken
                updated.googleDrive.refreshToken = token.refreshToken
                updated.googleDrive.tokenExpiresAtMs = token.expiresAtMs
                isSaved = updateConfig(updated)
            case .ONEDRIVE:
                statusMessage = "正在開啟授權視窗進行 Microsoft OneDrive 登入…"
                let token = try await OAuthPkceHelper.authorizeOneDrive(config: config.oneDrive)
                var updated = config
                updated.oneDrive.accessToken = token.accessToken
                updated.oneDrive.refreshToken = token.refreshToken
                updated.oneDrive.tokenExpiresAtMs = token.expiresAtMs
                isSaved = updateConfig(updated)
            }
            guard isSaved else {
                statusIsError = true
                statusMessage = SaveNotice.text
                return false
            }
            statusMessage = config.activeProvider == provider
                ? "\(provider.label) 授權成功！現在可以點「立即雙向同步」。"
                : "\(provider.label) 授權成功！點「設為目前服務」後就能用它同步。"
            return true
        } catch {
            statusIsError = true
            statusMessage = "\(provider.label) 授權失敗：\(error.localizedDescription)"
            return false
        }
    }

    private func runTestConnection(_ provider: CloudProviderType) {
        let currentCfg = config.using(provider)
        let repo = repository
        Task {
            await MainActor.run {
                isWorking = true
                statusIsError = false
                statusMessage = "正在測試 \(currentCfg.activeProvider.label) 連線…"
            }
            let manager = CloudSyncManager(repository: repo)
            do {
                let msg = try await manager.testConnection(config: currentCfg) { updated in
                    Task { @MainActor in config = updated }
                }
                await MainActor.run {
                    statusIsError = false
                    statusMessage = msg
                    isWorking = false
                }
            } catch {
                await MainActor.run {
                    statusIsError = true
                    statusMessage = "連線測試失敗：\(error.localizedDescription)"
                    isWorking = false
                }
            }
        }
    }

    private func runSyncNow() {
        statusIsError = false
        syncCoordinator.startManualSync(config: config)
    }

    private func runListCloudFiles() {
        let currentCfg = config
        let repo = repository
        Task {
            await MainActor.run {
                isWorking = true
                statusIsError = false
                statusMessage = "正在讀取雲端同步資料夾清單…"
            }
            let manager = CloudSyncManager(repository: repo)
            do {
                let list = try await manager.listCloudFiles(config: currentCfg) { updated in
                    Task { @MainActor in config = updated }
                }
                await MainActor.run {
                    remoteFiles = list
                    statusIsError = false
                    statusMessage = "雲端共偵測到 \(list.count) 個項目"
                    isWorking = false
                }
            } catch {
                await MainActor.run {
                    statusIsError = true
                    statusMessage = "讀取雲端清單失敗：\(error.localizedDescription)"
                    isWorking = false
                }
            }
        }
    }
}

private struct StudyExtensionsRow: View {
    let palette: ReadifyPalette
    let action: () -> Void

    @ObservedObject private var model = ExtensionsModel.shared

    var body: some View {
        Button(action: action) {
            StudyRowLabel(
                title: "擴充探索中心",
                subtitle: StudySummaries.extensions(
                    sources: model.visibleSources.count, repos: model.repos.filter(\.enabled).count
                ),
                systemImage: "puzzlepiece.extension",
                palette: palette
            )
        }
        .buttonStyle(.plain)
    }
}
