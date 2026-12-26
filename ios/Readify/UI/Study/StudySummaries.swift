import Foundation

/// The pages that open from the study tab.
enum StudyPage: Hashable {
    case cloudLibrary
    case provider(CloudProviderType)
    case readingPreferences
    case appearanceAndFont
}

/// The parts of the study tab, from top to bottom. Same order as Android's `StudyHomeSections`.
enum StudySection: String, CaseIterable, Identifiable {
    case overview = "同步總覽"
    case cloud = "雲端"
    case syncSettings = "同步設定"
    case backup = "備份與還原"
    case preferences = "偏好設定"
    case extensions = "擴充"

    var id: String { rawValue }
}

struct StudyProviderSummary: Equatable {
    let isConfigured: Bool
    let status: String
    let remoteFolder: String

    init(_ provider: CloudProviderType, in config: CloudSyncConfig) {
        let folder: String
        switch provider {
        case .WEBDAV:
            isConfigured = config.webDav.isConfigured
            status = isConfigured ? "已設定伺服器" : "尚未設定"
            folder = config.webDav.remoteFolder
        case .GOOGLE_DRIVE:
            isConfigured = config.googleDrive.isAuthorized
            status = isConfigured ? "已授權" : "尚未授權登入"
            folder = config.googleDrive.remoteFolder
        case .ONEDRIVE:
            isConfigured = config.oneDrive.isAuthorized
            status = isConfigured ? "已授權" : "尚未授權登入"
            folder = config.oneDrive.remoteFolder
        }
        let trimmed = folder.trimmingCharacters(in: .whitespacesAndNewlines)
        remoteFolder = trimmed.isEmpty ? "Readify" : trimmed
    }
}

extension CloudSyncConfig {
    /// This configuration with another service in use. Every other setting stays as it is.
    func using(_ provider: CloudProviderType) -> CloudSyncConfig {
        var copy = self
        copy.activeProvider = provider
        return copy
    }
}

enum StudySummaries {
    static func readingPreferences(_ settings: ReaderSettings) -> String {
        [
            settings.writingMode.label,
            settings.eInkMode ? "無動畫（電子紙）" : settings.pageTurnAnimation.label,
            "\(Int(settings.fontSizeSp.rounded())) pt",
            settings.volumeKeyPageTurn ? "音量鍵翻頁" : nil
        ].compactMap { $0 }.joined(separator: " · ")
    }

    static func appearance(_ settings: ReaderSettings) -> String {
        [
            settings.eInkMode ? "電子紙模式" : settings.appThemeMode.label,
            "\(settings.shelfCoverSize.label)書封",
            settings.customFontName ?? "系統預設明體"
        ].joined(separator: " · ")
    }

    static func extensions(sources: Int, repos: Int) -> String {
        repos > 0
            ? "已啟用來源：\(sources) 個 · \(repos) 個儲存庫"
            : "已啟用來源：\(sources) 個 · 管理儲存庫與擴充套件"
    }
}
