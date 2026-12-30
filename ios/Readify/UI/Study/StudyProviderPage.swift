import SwiftUI

/// Settings of one cloud service: which one syncs, and its connection form.
struct StudyProviderPage: View {
    let provider: CloudProviderType
    let config: CloudSyncConfig
    let isBusy: Bool
    let palette: ReadifyPalette
    let banner: StudyStatusBanner?
    /// Returns whether the configuration could be saved.
    let saveConfig: (CloudSyncConfig) -> Bool
    let onStatus: (String) -> Void
    let onSyncNow: () -> Void
    let onTestConnection: () -> Void
    /// Returns whether the user is signed in.
    let onSignIn: () async -> Bool

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var showWebDavPassword = false
    @State private var showGoogleSecret = false
    @State private var showGuide = false
    /// Credential fields start open until the provider is signed in; a built-in Google client needs none.
    @State private var showAdvancedOAuth: Bool

    init(
        provider: CloudProviderType,
        config: CloudSyncConfig,
        isBusy: Bool,
        palette: ReadifyPalette,
        banner: StudyStatusBanner?,
        saveConfig: @escaping (CloudSyncConfig) -> Bool,
        onStatus: @escaping (String) -> Void,
        onSyncNow: @escaping () -> Void,
        onTestConnection: @escaping () -> Void,
        onSignIn: @escaping () async -> Bool
    ) {
        self.provider = provider
        self.config = config
        self.isBusy = isBusy
        self.palette = palette
        self.banner = banner
        self.saveConfig = saveConfig
        self.onStatus = onStatus
        self.onSyncNow = onSyncNow
        self.onTestConnection = onTestConnection
        self.onSignIn = onSignIn
        let hasBuiltInClient = provider == .GOOGLE_DRIVE && BuiltInGoogleOAuth.isAvailable
        _showAdvancedOAuth = State(
            initialValue: !hasBuiltInClient && !StudyProviderSummary(provider, in: config).isConfigured
        )
    }

    @discardableResult
    private func updateConfig(_ updated: CloudSyncConfig) -> Bool { saveConfig(updated) }

    var body: some View {
        StudySubpage(title: provider.label, palette: palette) {
            if let banner { banner }

            serviceCard

            VStack(alignment: .leading, spacing: 12) {
                switch provider {
                case .WEBDAV:
                    webDavFields
                case .GOOGLE_DRIVE:
                    googleDriveFields
                case .ONEDRIVE:
                    oneDriveFields
                }
            }
            .studyCard(palette)
        }
    }

    private func signIn() {
        Task {
            if await onSignIn() { showAdvancedOAuth = false }
        }
    }

    private var serviceCard: some View {
        let p = palette
        let isActive = config.activeProvider == provider
        let summary = StudyProviderSummary(provider, in: config)
        return VStack(alignment: .leading, spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text(isActive ? "目前使用中的服務" : "未設為目前同步服務")
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(p.textPrimary)
                Text("\(summary.status) · 遠端目錄：/\(summary.remoteFolder)")
                    .font(.caption)
                    .foregroundStyle(p.textSecondary)
            }

            let actions = Group {
                Button {
                    if isActive {
                        onSyncNow()
                    } else {
                        updateConfig(config.using(provider))
                    }
                } label: {
                    Label(
                        isActive ? "立即雙向同步" : "設為目前服務",
                        systemImage: isActive ? "arrow.triangle.2.circlepath" : "checkmark.circle"
                    )
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(p.onControlTint)
                    .frame(maxWidth: .infinity, minHeight: 38)
                }
                .buttonStyle(.borderedProminent)
                .tint(p.controlTint)
                .disabled(isBusy)

                Button(action: onTestConnection) {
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

    // MARK: - Connection forms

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
                signIn()
            } label: {
                Label(
                    authorized ? "重新授權登入" : "瀏覽器授權登入 Google",
                    systemImage: "person.badge.key.fill"
                )
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(p.onControlTint)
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
                    let isSaved = updateConfig(c)
                    showAdvancedOAuth = !builtIn
                    if isSaved { onStatus("已清除 Google Drive 登入憑證") }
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
                signIn()
            } label: {
                Label(
                    authorized ? "重新授權登入" : "瀏覽器授權登入 Microsoft",
                    systemImage: "person.badge.key.fill"
                )
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(p.onControlTint)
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
                    let isSaved = updateConfig(c)
                    showAdvancedOAuth = true
                    if isSaved { onStatus("已清除 OneDrive 登入憑證") }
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
}
