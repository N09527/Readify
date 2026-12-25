import SwiftUI
import UIKit
import UniformTypeIdentifiers

private struct ExportBackupFileItem: Identifiable {
    let id = UUID()
    let fileURL: URL
    let summaryText: String
}

struct CloudSyncScreen: View {
    let repository: AppRepository
    let eInkMode: Bool
    /// Changes when this screen has to reload the stored configuration.
    let storedConfigVersion: Int
    let onConfigChanged: (CloudSyncConfig) -> Void
    let onSyncCompleted: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @ObservedObject private var syncCoordinator = CloudSyncCoordinator.shared

    @State private var config: CloudSyncConfig = CloudSyncConfig()
    @State private var isBusy = false
    @State private var statusMessage: String?
    @State private var statusIsError = false
    @State private var showWebDavPassword = false
    @State private var showGoogleSecret = false
    @State private var showGuide = false
    @State private var showAdvancedOAuth = false
    @State private var remoteFilesPreview: [RemoteFileEntry]?
    @State private var localBackupIncludeBooks = true
    @State private var exportBackupItem: ExportBackupFileItem?
    @State private var showImportBackupPicker = false

    private var palette: ReadifyPalette {
        ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
    }

    var body: some View {
        let p = palette
        ZStack {
            p.background.ignoresSafeArea()

            VStack(spacing: 0) {
                headerBar

                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        connectionHeroAndQuickSyncCard

                        if let msg = statusMessage {
                            statusBanner(msg)
                        }

                        providerSelectorSection

                        providerConfigCard

                        syncScopeCard

                        if config.isActiveProviderConfigured {
                            CloudLibraryCard(
                                palette: p,
                                enabled: !isBusy,
                                syncVersion: syncCoordinator.lastCompletedVersion,
                                model: makeCloudLibraryModel()
                            )
                            .id(config.activeProvider)
                        }

                        localBackupAndRestoreCard

                        if let files = remoteFilesPreview {
                            cloudFilesPreviewCard(files)
                        }
                    }
                    .frame(maxWidth: 700, alignment: .leading)
                    .frame(maxWidth: .infinity)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
                }
                .scrollDismissesKeyboard(.interactively)
            }
        }
        .onAppear {
            let loaded = repository.loadCloudSyncConfig()
            config = loaded
            showAdvancedOAuth = shouldExpandOAuthFields(loaded)
            isBusy = syncCoordinator.isSyncing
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
        .onChange(of: syncCoordinator.isSyncing) { syncing in
            isBusy = syncing
        }
        .onChange(of: syncCoordinator.statusMessage) { bgMsg in
            if syncCoordinator.isSyncing, let bgMsg {
                isBusy = true
                statusIsError = false
                statusMessage = bgMsg
            }
        }
        .onChange(of: syncCoordinator.lastCompletedVersion) { _ in
            config = repository.loadCloudSyncConfig()
            isBusy = syncCoordinator.isSyncing
            statusIsError = syncCoordinator.isError
            statusMessage = syncCoordinator.statusMessage
            onSyncCompleted()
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
    }

    private func isCurrentOAuthAuthorized(_ cfg: CloudSyncConfig) -> Bool {
        switch cfg.activeProvider {
        case .WEBDAV: return cfg.webDav.isConfigured
        case .GOOGLE_DRIVE: return cfg.googleDrive.isAuthorized
        case .ONEDRIVE: return cfg.oneDrive.isAuthorized
        }
    }

    /// Credential fields start open until the provider is signed in; a built-in Google client needs none.
    private func shouldExpandOAuthFields(_ cfg: CloudSyncConfig) -> Bool {
        if cfg.activeProvider == .GOOGLE_DRIVE && BuiltInGoogleOAuth.isAvailable { return false }
        return !isCurrentOAuthAuthorized(cfg)
    }

    private func updateConfig(_ updated: CloudSyncConfig) {
        config = updated
        repository.saveCloudSyncConfig(updated)
    }

    /// Reads the stored configuration for every action, because the model outlives changes made on this screen.
    private func makeCloudLibraryModel() -> CloudLibraryModel {
        let repo = repository
        let manager = CloudSyncManager(repository: repo)
        let onConfigUpdated: @Sendable (CloudSyncConfig) -> Void = { updated in
            Task { @MainActor in config = updated }
        }
        return CloudLibraryModel(
            list: {
                try await manager.listCloudOnlyBooks(config: repo.loadCloudSyncConfig(), onConfigUpdated: onConfigUpdated)
            },
            retrieve: { book in
                let added = try await manager.retrieveCloudOnlyBook(
                    config: repo.loadCloudSyncConfig(), book: book, onConfigUpdated: onConfigUpdated
                )
                await MainActor.run {
                    onSyncCompleted()
                    _ = CloudSyncCoordinator.shared.enqueueAutoSyncIfConfigured()
                }
                return added
            },
            delete: { book in
                try await manager.deleteCloudOnlyBook(
                    config: repo.loadCloudSyncConfig(), book: book, onConfigUpdated: onConfigUpdated
                )
            }
        )
    }

    // MARK: - Header Bar

    private var headerBar: some View {
        let p = palette
        return HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text("雲端同步與備份")
                    .font(.title3.weight(.bold))
                    .foregroundStyle(p.textPrimary)
                    .lineLimit(1)
                Text("WebDAV · Google Drive · OneDrive · 本機備份（跨平台互通）")
                    .font(.caption)
                    .foregroundStyle(p.textSecondary)
                    .lineLimit(1)
            }

            Spacer()
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 6)
    }

    // MARK: - Top Connection Status & Quick Sync Hero Card

    private var connectionHeroAndQuickSyncCard: some View {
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
            HStack(spacing: 8) {
                HStack(spacing: 6) {
                    Circle()
                        .fill(connected ? (p.isEInk ? Color.black : p.success) : p.textSecondary.opacity(0.45))
                        .frame(width: 8, height: 8)
                    Text(connected ? "● 已就緒" : "○ 待設定")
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

                Text(statusTitle)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(p.textPrimary)
                    .lineLimit(1)

                Spacer()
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
                            .lineLimit(2)
                    }
                }
            } else {
                Text("支援跨 iOS、iPadOS、Android 與桌面端雙向合併閱讀進度、書架結構、書籤與擴充套件。")
                    .font(.caption)
                    .foregroundStyle(p.textSecondary)
            }

            HStack(spacing: 10) {
                Button {
                    runSyncNow()
                } label: {
                    Label("立即雙向同步", systemImage: "arrow.triangle.2.circlepath")
                        .font(.subheadline.weight(.semibold))
                        .frame(maxWidth: .infinity, minHeight: 38)
                }
                .buttonStyle(.borderedProminent)
                .tint(p.controlTint)
                .disabled(isBusy)

                Button {
                    runTestConnection()
                } label: {
                    Label("測試連線", systemImage: "wifi")
                        .font(.subheadline.weight(.medium))
                        .frame(minHeight: 38)
                }
                .buttonStyle(.bordered)
                .disabled(isBusy)

                Button {
                    runListCloudFiles()
                } label: {
                    Image(systemName: "folder.badge.gearshape")
                        .font(.subheadline.weight(.medium))
                        .frame(width: 38, height: 38)
                }
                .buttonStyle(.bordered)
                .disabled(isBusy)
                .accessibilityLabel("檢視雲端檔案清單")
            }
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(p.surface)
        .clipShape(RoundedRectangle(cornerRadius: 14))
        .overlay(
            RoundedRectangle(cornerRadius: 14)
                .strokeBorder(p.border, lineWidth: p.borderWidth)
        )
    }

    // MARK: - Provider Selector

    private var providerSelectorSection: some View {
        let p = palette
        return VStack(alignment: .leading, spacing: 8) {
            Text("雲端儲存服務")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(p.textPrimary)

            HStack(spacing: 8) {
                ForEach(CloudProviderType.allCases) { provider in
                    let selected = config.activeProvider == provider
                    Button {
                        guard !isBusy else { return }
                        showGuide = false
                        remoteFilesPreview = nil
                        var copy = config
                        copy.activeProvider = provider
                        updateConfig(copy)
                        showAdvancedOAuth = shouldExpandOAuthFields(copy)
                    } label: {
                        Text(provider.label)
                            .font(.subheadline.weight(selected ? .semibold : .medium))
                            .lineLimit(1)
                            .minimumScaleFactor(0.85)
                            .frame(maxWidth: .infinity, minHeight: 40)
                            .foregroundStyle(selected ? p.onControlTint : p.textPrimary)
                            .background(selected ? p.controlTint : p.surfaceContainer)
                            .clipShape(RoundedRectangle(cornerRadius: 10))
                            .overlay(
                                RoundedRectangle(cornerRadius: 10)
                                    .strokeBorder(selected ? p.controlTint : p.border, lineWidth: p.borderWidth)
                            )
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    private func statusBanner(_ message: String) -> some View {
        let p = palette
        return VStack(alignment: .leading, spacing: 6) {
            HStack(alignment: .top, spacing: 8) {
                Image(systemName: statusIsError ? "exclamationmark.triangle.fill" : "checkmark.circle.fill")
                    .font(.footnote)
                    .foregroundStyle(p.isEInk ? Color.black : (statusIsError ? p.danger : p.primary))
                Text(message)
                    .font(.footnote)
                    .foregroundStyle(p.isEInk ? Color.black : (statusIsError ? p.danger : p.textPrimary))
                Spacer(minLength: 0)
            }
            if isBusy {
                ProgressView()
                    .progressViewStyle(.linear)
                    .tint(p.controlTint)
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            p.isEInk
                ? p.surfaceContainer
                : (statusIsError ? p.danger.opacity(0.12) : p.primaryContainer.opacity(0.6))
        )
        .clipShape(RoundedRectangle(cornerRadius: 12))
        .overlay(
            RoundedRectangle(cornerRadius: 12)
                .strokeBorder(p.isEInk ? Color.black : (statusIsError ? p.danger.opacity(0.45) : p.border), lineWidth: p.borderWidth)
        )
    }

    // MARK: - Provider Config Card

    private var providerConfigCard: some View {
        let p = palette
        return VStack(alignment: .leading, spacing: 12) {
            switch config.activeProvider {
            case .WEBDAV:
                webDavFields
            case .GOOGLE_DRIVE:
                googleDriveFields
            case .ONEDRIVE:
                oneDriveFields
            }
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(p.surface)
        .clipShape(RoundedRectangle(cornerRadius: 14))
        .overlay(
            RoundedRectangle(cornerRadius: 14)
                .strokeBorder(p.border, lineWidth: p.borderWidth)
        )
    }

    @ViewBuilder
    private var webDavFields: some View {
        let p = palette
        Text("WebDAV 伺服器設定")
            .font(.subheadline.weight(.bold))
            .foregroundStyle(p.textPrimary)

        Text("適用 Nextcloud、Synology / QNAP NAS、Alist、堅果雲或任何標準 WebDAV 服務。")
            .font(.caption)
            .foregroundStyle(p.textSecondary)

        labeledTextField(
            label: "伺服器網址",
            placeholder: "例如：https://nas.example.com:5006/dav",
            text: Binding(
                get: { config.webDav.serverUrl },
                set: { val in var c = config; c.webDav.serverUrl = val; updateConfig(c) }
            ),
            keyboard: .URL
        )

        labeledTextField(
            label: "帳號",
            placeholder: "輸入 WebDAV 帳號",
            text: Binding(
                get: { config.webDav.username },
                set: { val in var c = config; c.webDav.username = val; updateConfig(c) }
            )
        )

        labeledSecureField(
            label: "密碼 / 應用程式密碼",
            placeholder: "輸入密碼",
            text: Binding(
                get: { config.webDav.password },
                set: { val in var c = config; c.webDav.password = val; updateConfig(c) }
            ),
            isRevealed: $showWebDavPassword
        )

        labeledTextField(
            label: "遠端同步資料夾名稱",
            placeholder: "Readify",
            text: Binding(
                get: { config.webDav.remoteFolder },
                set: { val in var c = config; c.webDav.remoteFolder = val; updateConfig(c) }
            )
        )
    }

    @ViewBuilder
    private var googleDriveFields: some View {
        let p = palette
        let authorized = config.googleDrive.isAuthorized
        // Release builds carry Readify's own OAuth client, so users only sign in; the client fields become an advanced option.
        let builtIn = BuiltInGoogleOAuth.isAvailable
        let showClientFields = builtIn ? showAdvancedOAuth : (!authorized || showAdvancedOAuth)

        HStack {
            Text("Google Drive 授權設定")
                .font(.subheadline.weight(.bold))
                .foregroundStyle(p.textPrimary)
            Spacer()
            if !builtIn {
                Button(showGuide ? "收合申請說明" : "申請步驟說明") {
                    showGuide.toggle()
                }
                .font(.caption.weight(.semibold))
                .buttonStyle(.bordered)
            }
        }

        if builtIn {
            Text("點下方按鈕，在瀏覽器登入 Google 帳號即可，不需要自己申請 API。")
                .font(.caption)
                .foregroundStyle(p.textSecondary)
        } else if showGuide {
            guideCallout(
                "1. 前往 Google Cloud Console 建立專案並啟用「Google Drive API」。\n" +
                "2. 在「OAuth 同意畫面」把發布狀態改為「實際運作中」（只用 drive.file 權限不需送審；停在「測試中」的話，授權 7 天就會失效）。\n" +
                "3. 到「憑證 → 建立憑證 → OAuth 用戶端 ID」，可直接選用與 Android 相同的「電腦版應用程式 (Desktop app)」（Redirect URI 維持 http://127.0.0.1:48123/callback），或建立「iOS」憑證。\n" +
                "4. 貼上 Client ID 與 Client Secret 後點「授權登入 Google」，完成後自動返回 Readify。"
            )
        }

        labeledTextField(
            label: "Google Drive 同步資料夾名稱",
            placeholder: "Readify",
            text: Binding(
                get: { config.googleDrive.remoteFolder },
                set: { val in var c = config; c.googleDrive.remoteFolder = val; updateConfig(c) }
            )
        )

        if authorized || builtIn {
            Button {
                showAdvancedOAuth.toggle()
            } label: {
                HStack {
                    Image(systemName: "key")
                        .font(.caption.weight(.semibold))
                    Text(
                        builtIn
                            ? (showAdvancedOAuth ? "收合進階設定" : "進階：自訂 OAuth 用戶端")
                            : (showAdvancedOAuth ? "收合進階 OAuth 憑證設定" : "展開進階 OAuth 憑證設定（已儲存）")
                    )
                    .font(.caption.weight(.semibold))
                    Spacer()
                    Image(systemName: showAdvancedOAuth ? "chevron.up" : "chevron.down")
                        .font(.caption2.weight(.bold))
                }
                .foregroundStyle(p.textSecondary)
                .padding(.horizontal, 12)
                .padding(.vertical, 9)
                .background(p.surfaceContainer)
                .clipShape(RoundedRectangle(cornerRadius: 8))
                .overlay(RoundedRectangle(cornerRadius: 8).strokeBorder(p.border, lineWidth: p.borderWidth))
            }
            .buttonStyle(.plain)
        }

        if showClientFields {
            if builtIn {
                Text("留空就使用 Readify 內建的登入；填入自己的 Client ID 會改用你的用戶端，改完請重新登入。")
                    .font(.caption)
                    .foregroundStyle(p.textSecondary)
            }

            labeledTextField(
                label: "Google OAuth Client ID",
                placeholder: "xxxx.apps.googleusercontent.com",
                text: Binding(
                    get: { config.googleDrive.clientId },
                    set: { val in var c = config; c.googleDrive.clientId = val; updateConfig(c) }
                )
            )

            labeledSecureField(
                label: "Client Secret（Desktop 憑證必填）",
                placeholder: "GOCSPX-...",
                text: Binding(
                    get: { config.googleDrive.clientSecret },
                    set: { val in var c = config; c.googleDrive.clientSecret = val; updateConfig(c) }
                ),
                isRevealed: $showGoogleSecret
            )

            labeledTextField(
                label: "Redirect URI",
                placeholder: "http://127.0.0.1:48123/callback",
                text: Binding(
                    get: { config.googleDrive.redirectUri },
                    set: { val in var c = config; c.googleDrive.redirectUri = val; updateConfig(c) }
                ),
                keyboard: .URL
            )
        }

        HStack(spacing: 10) {
            Button {
                startGoogleOAuth()
            } label: {
                Label(
                    authorized ? "重新授權登入" : "瀏覽器授權登入 Google",
                    systemImage: "person.badge.key.fill"
                )
                .font(.subheadline.weight(.semibold))
                .frame(maxWidth: .infinity, minHeight: 38)
            }
            .buttonStyle(.borderedProminent)
            .tint(p.controlTint)
            .disabled(isBusy || config.googleDrive.resolveClient().clientId.isEmpty)

            if authorized {
                Button("登出") {
                    var c = config
                    c.googleDrive.accessToken = ""
                    c.googleDrive.refreshToken = ""
                    c.googleDrive.tokenExpiresAtMs = 0
                    updateConfig(c)
                    showAdvancedOAuth = !builtIn
                    statusIsError = false
                    statusMessage = "已清除 Google Drive 登入憑證"
                }
                .font(.subheadline.weight(.medium))
                .buttonStyle(.bordered)
                .disabled(isBusy)
            }
        }
    }

    @ViewBuilder
    private var oneDriveFields: some View {
        let p = palette
        let authorized = config.oneDrive.isAuthorized

        HStack {
            Text("Microsoft OneDrive 授權設定")
                .font(.subheadline.weight(.bold))
                .foregroundStyle(p.textPrimary)
            Spacer()
            Button(showGuide ? "收合申請說明" : "申請步驟說明") {
                showGuide.toggle()
            }
            .font(.caption.weight(.semibold))
            .buttonStyle(.bordered)
        }

        if showGuide {
            guideCallout(
                "1. 前往 Microsoft Entra 管理中心（Azure Portal → 應用程式註冊 → 新增註冊）。\n" +
                "2. 支援的帳戶類型請選「任何組織目錄中的帳戶和個人 Microsoft 帳戶」（Tenant 保持 common）。\n" +
                "3. 重新導向 URI 平台選「行動裝置和傳統型應用程式」，填入：\n" +
                "   com.inkflow.reader://oauth/onedrive\n" +
                "4. 在「API 權限」確認已加入 Microsoft Graph 委派權限：Files.ReadWrite 與 offline_access。\n" +
                "5. 將「應用程式 (用戶端) 識別碼 (Client ID)」貼到下方後點登入即可（免 Client Secret）。"
            )
        }

        labeledTextField(
            label: "OneDrive 同步資料夾名稱",
            placeholder: "Readify",
            text: Binding(
                get: { config.oneDrive.remoteFolder },
                set: { val in var c = config; c.oneDrive.remoteFolder = val; updateConfig(c) }
            )
        )

        if authorized {
            Button {
                showAdvancedOAuth.toggle()
            } label: {
                HStack {
                    Image(systemName: "key")
                        .font(.caption.weight(.semibold))
                    Text(showAdvancedOAuth ? "收合進階 OAuth 憑證設定" : "展開進階 OAuth 憑證設定（已儲存）")
                        .font(.caption.weight(.semibold))
                    Spacer()
                    Image(systemName: showAdvancedOAuth ? "chevron.up" : "chevron.down")
                        .font(.caption2.weight(.bold))
                }
                .foregroundStyle(p.textSecondary)
                .padding(.horizontal, 12)
                .padding(.vertical, 9)
                .background(p.surfaceContainer)
                .clipShape(RoundedRectangle(cornerRadius: 8))
                .overlay(RoundedRectangle(cornerRadius: 8).strokeBorder(p.border, lineWidth: p.borderWidth))
            }
            .buttonStyle(.plain)
        }

        if !authorized || showAdvancedOAuth {
            labeledTextField(
                label: "Azure 應用程式 (用戶端) 識別碼 Client ID",
                placeholder: "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx",
                text: Binding(
                    get: { config.oneDrive.clientId },
                    set: { val in var c = config; c.oneDrive.clientId = val; updateConfig(c) }
                )
            )

            labeledTextField(
                label: "Tenant（預設 common，僅個人帳號可填 consumers）",
                placeholder: "common",
                text: Binding(
                    get: { config.oneDrive.tenantId },
                    set: { val in var c = config; c.oneDrive.tenantId = val; updateConfig(c) }
                )
            )

            labeledTextField(
                label: "Redirect URI",
                placeholder: "com.inkflow.reader://oauth/onedrive",
                text: Binding(
                    get: { config.oneDrive.redirectUri },
                    set: { val in var c = config; c.oneDrive.redirectUri = val; updateConfig(c) }
                ),
                keyboard: .URL
            )
        }

        HStack(spacing: 10) {
            Button {
                startOneDriveOAuth()
            } label: {
                Label(
                    authorized ? "重新授權登入" : "瀏覽器授權登入 Microsoft",
                    systemImage: "person.badge.key.fill"
                )
                .font(.subheadline.weight(.semibold))
                .frame(maxWidth: .infinity, minHeight: 38)
            }
            .buttonStyle(.borderedProminent)
            .tint(p.controlTint)
            .disabled(isBusy || config.oneDrive.clientId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)

            if authorized {
                Button("登出") {
                    var c = config
                    c.oneDrive.accessToken = ""
                    c.oneDrive.refreshToken = ""
                    c.oneDrive.tokenExpiresAtMs = 0
                    updateConfig(c)
                    showAdvancedOAuth = true
                    statusIsError = false
                    statusMessage = "已清除 OneDrive 登入憑證"
                }
                .font(.subheadline.weight(.medium))
                .buttonStyle(.bordered)
                .disabled(isBusy)
            }
        }
    }

    private func guideCallout(_ text: String) -> some View {
        let p = palette
        return Text(text)
            .font(.caption)
            .foregroundStyle(p.textPrimary)
            .padding(12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(p.surfaceContainer)
            .clipShape(RoundedRectangle(cornerRadius: 10))
            .overlay(RoundedRectangle(cornerRadius: 10).strokeBorder(p.border, lineWidth: p.borderWidth))
    }

    // MARK: - Sync Scope Card

    private var syncScopeCard: some View {
        let p = palette
        return VStack(alignment: .leading, spacing: 12) {
            Text("自動與雙向同步範圍")
                .font(.subheadline.weight(.bold))
                .foregroundStyle(p.textPrimary)

            syncToggleRow(
                title: "新增書籍、開啟與離開書本時自動同步",
                subtitle: "匯入或新增書籍後、開書前與返回書架時自動於背景雙向同步（無須停留在同步頁）",
                isOn: Binding(
                    get: { config.autoSyncOnBookOpenClose },
                    set: { val in var c = config; c.autoSyncOnBookOpenClose = val; updateConfig(c) }
                )
            )

            Divider().overlay(p.border)

            syncToggleRow(
                title: "同步電子書／漫畫書檔本體",
                subtitle: "關閉時僅同步書架分組、閱讀進度與書籤（最省流量）",
                isOn: Binding(
                    get: { config.syncBookFiles },
                    set: { val in var c = config; c.syncBookFiles = val; updateConfig(c) }
                )
            )

            Divider().overlay(p.border)

            syncToggleRow(
                title: "依裝置獨立備份排版與閱讀設定",
                subtitle: "自動辨識不同裝置與平台並各自記憶專屬字級、邊界、主題與排版，變更設定後自動於背景同步",
                isOn: Binding(
                    get: { config.syncReaderSettings },
                    set: { val in var c = config; c.syncReaderSettings = val; updateConfig(c) }
                )
            )

            Divider().overlay(p.border)

            syncToggleRow(
                title: "同步儲存庫、擴充套件與來源瀏覽",
                subtitle: "同步儲存庫清單、已安裝擴充套件（含安裝包備份）、釘選來源與來源設定",
                isOn: Binding(
                    get: { config.syncExtensions },
                    set: { val in var c = config; c.syncExtensions = val; updateConfig(c) }
                )
            )
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(p.surface)
        .clipShape(RoundedRectangle(cornerRadius: 14))
        .overlay(
            RoundedRectangle(cornerRadius: 14)
                .strokeBorder(p.border, lineWidth: p.borderWidth)
        )
    }

    private func syncToggleRow(title: String, subtitle: String, isOn: Binding<Bool>) -> some View {
        let p = palette
        return Toggle(isOn: isOn) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(p.textPrimary)
                Text(subtitle)
                    .font(.caption2)
                    .foregroundStyle(p.textSecondary)
            }
        }
        .tint(p.controlTint)
    }

    // MARK: - Local ZIP Backup & Restore Card

    private var localBackupAndRestoreCard: some View {
        let p = palette
        return VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                Image(systemName: "archivebox.fill")
                    .foregroundStyle(p.isEInk ? p.textPrimary : p.primary)
                Text("本機檔案備份與還原 (.zip)")
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(p.textPrimary)
            }

            Text("一鍵匯出完整備份檔（可儲存至「檔案」或 iCloud Drive，並與 Android / 桌面版互通），包含書架書籍、資料夾結構、閱讀進度、書籤及擴充套件。")
                .font(.caption)
                .foregroundStyle(p.textSecondary)

            syncToggleRow(
                title: "包含本地電子書／漫畫書檔本體",
                subtitle: "關閉時僅打包進度、書架結構、儲存庫、擴充套件與來源設定",
                isOn: $localBackupIncludeBooks
            )

            HStack(spacing: 10) {
                Button {
                    runExportLocalBackup()
                } label: {
                    Label("匯出備份檔", systemImage: "square.and.arrow.up")
                        .font(.subheadline.weight(.semibold))
                        .frame(maxWidth: .infinity, minHeight: 38)
                }
                .buttonStyle(.borderedProminent)
                .tint(p.controlTint)
                .disabled(isBusy)

                Button {
                    showImportBackupPicker = true
                } label: {
                    Label("從備份還原", systemImage: "arrow.counterclockwise")
                        .font(.subheadline.weight(.medium))
                        .frame(maxWidth: .infinity, minHeight: 38)
                }
                .buttonStyle(.bordered)
                .disabled(isBusy)
            }
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(p.surface)
        .clipShape(RoundedRectangle(cornerRadius: 14))
        .overlay(
            RoundedRectangle(cornerRadius: 14)
                .strokeBorder(p.border, lineWidth: p.borderWidth)
        )
    }

    private func cloudFilesPreviewCard(_ files: [RemoteFileEntry]) -> some View {
        let p = palette
        return VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("雲端同步資料夾（共 \(files.count) 項）")
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(p.textPrimary)
                Spacer()
                Button("關閉") {
                    remoteFilesPreview = nil
                }
                .font(.caption.weight(.semibold))
                .buttonStyle(.plain)
                .foregroundStyle(p.textSecondary)
            }

            if files.isEmpty {
                Text("目前遠端資料夾是空的")
                    .font(.footnote)
                    .foregroundStyle(p.textSecondary)
            } else {
                ForEach(files.prefix(40)) { entry in
                    HStack(spacing: 8) {
                        Image(systemName: entry.isDirectory ? "folder.fill" : "doc")
                            .font(.caption)
                            .foregroundStyle(entry.isDirectory ? p.accentAmber : p.textSecondary)
                        Text(entry.name)
                            .font(.footnote)
                            .foregroundStyle(p.textPrimary)
                            .lineLimit(1)
                        Spacer()
                        Text(entry.isDirectory ? "資料夾" : formatBytes(entry.sizeBytes))
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(p.textSecondary)
                    }
                    .padding(.vertical, 2)
                }
                if files.count > 40 {
                    Text("…還有 \(files.count - 40) 個檔案")
                        .font(.caption2)
                        .foregroundStyle(p.textSecondary)
                }
            }
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(p.surface)
        .clipShape(RoundedRectangle(cornerRadius: 14))
        .overlay(
            RoundedRectangle(cornerRadius: 14)
                .strokeBorder(p.border, lineWidth: p.borderWidth)
        )
    }

    // MARK: - Field Helpers

    private func labeledTextField(
        label: String,
        placeholder: String,
        text: Binding<String>,
        keyboard: UIKeyboardType = .default
    ) -> some View {
        let p = palette
        return VStack(alignment: .leading, spacing: 4) {
            Text(label)
                .font(.caption.weight(.medium))
                .foregroundStyle(p.textSecondary)
            TextField(placeholder, text: text)
                .keyboardType(keyboard)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .font(.subheadline)
                .foregroundStyle(p.textPrimary)
                .padding(.horizontal, 12)
                .padding(.vertical, 10)
                .background(p.surfaceContainer)
                .clipShape(RoundedRectangle(cornerRadius: 9))
                .overlay(
                    RoundedRectangle(cornerRadius: 9)
                        .strokeBorder(p.border, lineWidth: p.borderWidth)
                )
        }
    }

    private func labeledSecureField(
        label: String,
        placeholder: String,
        text: Binding<String>,
        isRevealed: Binding<Bool>
    ) -> some View {
        let p = palette
        return VStack(alignment: .leading, spacing: 4) {
            Text(label)
                .font(.caption.weight(.medium))
                .foregroundStyle(p.textSecondary)
            HStack(spacing: 6) {
                Group {
                    if isRevealed.wrappedValue {
                        TextField(placeholder, text: text)
                    } else {
                        SecureField(placeholder, text: text)
                    }
                }
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .font(.subheadline)
                .foregroundStyle(p.textPrimary)

                Button {
                    isRevealed.wrappedValue.toggle()
                } label: {
                    Image(systemName: isRevealed.wrappedValue ? "eye.slash" : "eye")
                        .font(.subheadline)
                        .foregroundStyle(p.textSecondary)
                        .frame(width: 36, height: 34)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(isRevealed.wrappedValue ? "隱藏密碼" : "顯示密碼")
            }
            .padding(.leading, 12)
            .padding(.trailing, 6)
            .padding(.vertical, 3)
            .background(p.surfaceContainer)
            .clipShape(RoundedRectangle(cornerRadius: 9))
            .overlay(
                RoundedRectangle(cornerRadius: 9)
                    .strokeBorder(p.border, lineWidth: p.borderWidth)
            )
        }
    }

    // MARK: - Async Actions

    private func runExportLocalBackup() {
        let includeBooks = localBackupIncludeBooks
        let repo = repository
        Task {
            await MainActor.run {
                isBusy = true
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
                    isBusy = false
                    exportBackupItem = ExportBackupFileItem(fileURL: zipURL, summaryText: summary)
                }
            } catch {
                await MainActor.run {
                    statusIsError = true
                    statusMessage = "匯出備份失敗：\(error.localizedDescription)"
                    isBusy = false
                }
            }
        }
    }

    private func runImportLocalBackup(_ pickedURL: URL) {
        let repo = repository
        Task {
            await MainActor.run {
                isBusy = true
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
                    isBusy = false
                }
            } catch {
                await MainActor.run {
                    statusIsError = true
                    statusMessage = "還原備份失敗：\(error.localizedDescription)"
                    isBusy = false
                }
            }
        }
    }

    private func startGoogleOAuth() {
        Task { @MainActor in
            isBusy = true
            statusIsError = false
            statusMessage = "正在開啟授權視窗進行 Google 登入…"
            do {
                let token = try await OAuthPkceHelper.authorizeGoogle(config: config.googleDrive)
                var updated = config
                updated.googleDrive.accessToken = token.accessToken
                updated.googleDrive.refreshToken = token.refreshToken
                updated.googleDrive.tokenExpiresAtMs = token.expiresAtMs
                updateConfig(updated)
                showAdvancedOAuth = false
                statusIsError = false
                statusMessage = "Google Drive 授權成功！現在可以點上方「立即雙向同步」。"
            } catch {
                statusIsError = true
                statusMessage = "Google Drive 授權失敗：\(error.localizedDescription)"
            }
            isBusy = false
        }
    }

    private func startOneDriveOAuth() {
        Task { @MainActor in
            isBusy = true
            statusIsError = false
            statusMessage = "正在開啟授權視窗進行 Microsoft OneDrive 登入…"
            do {
                let token = try await OAuthPkceHelper.authorizeOneDrive(config: config.oneDrive)
                var updated = config
                updated.oneDrive.accessToken = token.accessToken
                updated.oneDrive.refreshToken = token.refreshToken
                updated.oneDrive.tokenExpiresAtMs = token.expiresAtMs
                updateConfig(updated)
                showAdvancedOAuth = false
                statusIsError = false
                statusMessage = "Microsoft OneDrive 授權成功！現在可以點上方「立即雙向同步」。"
            } catch {
                statusIsError = true
                statusMessage = "OneDrive 授權失敗：\(error.localizedDescription)"
            }
            isBusy = false
        }
    }

    private func runTestConnection() {
        let currentCfg = config
        let repo = repository
        Task {
            await MainActor.run {
                isBusy = true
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
                    isBusy = false
                }
            } catch {
                await MainActor.run {
                    statusIsError = true
                    statusMessage = "連線測試失敗：\(error.localizedDescription)"
                    isBusy = false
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
                isBusy = true
                statusIsError = false
                statusMessage = "正在讀取雲端同步資料夾清單…"
            }
            let manager = CloudSyncManager(repository: repo)
            do {
                let list = try await manager.listCloudFiles(config: currentCfg) { updated in
                    Task { @MainActor in config = updated }
                }
                await MainActor.run {
                    remoteFilesPreview = list
                    statusIsError = false
                    statusMessage = "雲端共偵測到 \(list.count) 個項目"
                    isBusy = false
                }
            } catch {
                await MainActor.run {
                    statusIsError = true
                    statusMessage = "讀取雲端清單失敗：\(error.localizedDescription)"
                    isBusy = false
                }
            }
        }
    }

    private func formatTimestamp(_ ms: Int64) -> String {
        let date = Date(timeIntervalSince1970: Double(ms) / 1000.0)
        let df = DateFormatter()
        df.dateFormat = "yyyy/MM/dd HH:mm:ss"
        return df.string(from: date)
    }

    private func formatBytes(_ bytes: Int64) -> String {
        if bytes <= 0 { return "0 B" }
        if bytes < 1024 { return "\(bytes) B" }
        let kb = Double(bytes) / 1024.0
        if kb < 1024.0 { return String(format: "%.1f KB", kb) }
        return String(format: "%.2f MB", kb / 1024.0)
    }
}

private struct BackupExportDocumentPicker: UIViewControllerRepresentable {
    let fileURL: URL
    let onComplete: (Bool) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(onComplete: onComplete)
    }

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let picker = UIDocumentPickerViewController(forExporting: [fileURL], asCopy: true)
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}

    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        let onComplete: (Bool) -> Void
        init(onComplete: @escaping (Bool) -> Void) { self.onComplete = onComplete }

        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            onComplete(!urls.isEmpty)
        }

        func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
            onComplete(false)
        }
    }
}

private struct BackupImportDocumentPicker: UIViewControllerRepresentable {
    let onComplete: (URL?) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(onComplete: onComplete)
    }

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.zip, .json, .data], asCopy: true)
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
