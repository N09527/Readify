import Foundation

enum CloudProviderType: String, Codable, CaseIterable, Identifiable, Sendable {
    case WEBDAV
    case GOOGLE_DRIVE
    case ONEDRIVE

    var id: String { rawValue }

    var label: String {
        switch self {
        case .WEBDAV: return "WebDAV"
        case .GOOGLE_DRIVE: return "Google Drive"
        case .ONEDRIVE: return "OneDrive"
        }
    }
}

struct WebDavConfig: Equatable, Sendable {
    var serverUrl: String = ""
    var username: String = ""
    var password: String = ""
    var remoteFolder: String = "Readify"

    var isConfigured: Bool {
        !serverUrl.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }
}

struct GoogleDriveConfig: Equatable, Sendable {
    var clientId: String = ""
    var clientSecret: String = ""
    var redirectUri: String = "http://127.0.0.1:48123/callback"
    var accessToken: String = ""
    var refreshToken: String = ""
    var tokenExpiresAtMs: Int64 = 0
    var remoteFolder: String = "Readify"

    var isAuthorized: Bool {
        !accessToken.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ||
            !refreshToken.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    /// A Client ID the user typed in wins; otherwise the client built into this release is used.
    func resolveClient(builtIn: OAuthClientCredentials = BuiltInGoogleOAuth.credentials) -> OAuthClientCredentials {
        let ownId = clientId.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !ownId.isEmpty else { return builtIn }
        return OAuthClientCredentials(
            clientId: ownId,
            clientSecret: clientSecret.trimmingCharacters(in: .whitespacesAndNewlines)
        )
    }
}

struct OAuthClientCredentials: Equatable, Sendable {
    var clientId: String
    var clientSecret: String
}

/// Google OAuth client injected at build time through Info.plist (Config/OAuth.xcconfig); blank in builds made without it.
enum BuiltInGoogleOAuth {
    static let credentials = OAuthClientCredentials(
        clientId: infoValue("ReadifyGoogleClientID"),
        clientSecret: infoValue("ReadifyGoogleClientSecret")
    )

    static var isAvailable: Bool { !credentials.clientId.isEmpty }

    private static func infoValue(_ key: String) -> String {
        let value = Bundle.main.object(forInfoDictionaryKey: key) as? String ?? ""
        return value.trimmingCharacters(in: .whitespacesAndNewlines)
    }
}

struct OneDriveConfig: Equatable, Sendable {
    var clientId: String = ""
    var tenantId: String = "common"
    var redirectUri: String = "com.inkflow.reader://oauth/onedrive"
    var accessToken: String = ""
    var refreshToken: String = ""
    var tokenExpiresAtMs: Int64 = 0
    var remoteFolder: String = "Readify"

    var isAuthorized: Bool {
        !accessToken.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ||
            !refreshToken.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }
}

struct CloudSyncConfig: Equatable, Sendable {
    var activeProvider: CloudProviderType = .WEBDAV
    var autoSyncOnBookOpenClose: Bool = true
    var syncBookFiles: Bool = true
    var syncReaderSettings: Bool = true
    var syncExtensions: Bool = true
    var lastSyncTimeMs: Int64 = 0
    var lastSyncSummary: String = ""
    var webDav: WebDavConfig = WebDavConfig()
    var googleDrive: GoogleDriveConfig = GoogleDriveConfig()
    var oneDrive: OneDriveConfig = OneDriveConfig()

    var isActiveProviderConfigured: Bool {
        switch activeProvider {
        case .WEBDAV:
            return webDav.isConfigured
        case .GOOGLE_DRIVE:
            return googleDrive.isAuthorized
        case .ONEDRIVE:
            return oneDrive.isAuthorized
        }
    }

    /// Whether there is a cloud to sync with, even if it is not the one selected now.
    var hasAnyProviderConfigured: Bool {
        webDav.isConfigured || googleDrive.isAuthorized || oneDrive.isAuthorized
    }

    var shouldAutoSync: Bool {
        autoSyncOnBookOpenClose && isActiveProviderConfigured
    }

    /// How many errors the last completed sync had. The summary is all that is stored about it.
    var lastSyncErrorCount: Int { SyncReport.errorCount(in: lastSyncSummary) }
}

struct RemoteFileEntry: Identifiable, Equatable, Sendable {
    var id: String { remoteId.isEmpty ? name : "\(remoteId)-\(name)" }
    var name: String
    /// nil if the cloud did not tell.
    var sizeBytes: Int64?
    var modifiedMs: Int64 = 0
    var isDirectory: Bool = false
    var remoteId: String = ""
}

struct DeletedBookTombstone: Equatable, Sendable {
    var id: String
    var contentHash: String = ""
    var remoteFileName: String = ""
    var sourceFileName: String = ""
    var fileSizeBytes: Int64 = 0
    var deletedAtMs: Int64
}

struct SyncReport: Equatable, Sendable {
    var provider: CloudProviderType
    var uploadedBooks: Int
    var downloadedBooks: Int
    var deletedBooks: Int = 0
    var mergedBooksCount: Int
    var mergedBookmarksCount: Int
    var settingsSynced: Bool
    var extensionsSynced: Bool = false
    var errors: [String] = []

    func toDisplaySummary() -> String {
        var parts: [String] = []
        if uploadedBooks > 0 { parts.append("上傳書檔 \(uploadedBooks) 本") }
        if downloadedBooks > 0 { parts.append("下載書檔 \(downloadedBooks) 本") }
        if deletedBooks > 0 { parts.append("刪除雲端檔案 \(deletedBooks) 項") }
        parts.append("已同步 \(mergedBooksCount) 本進度")
        parts.append("\(mergedBookmarksCount) 筆書籤")
        if settingsSynced { parts.append("已同步閱讀設定") }
        if extensionsSynced { parts.append("已同步儲存庫與擴充來源") }
        if !errors.isEmpty { parts.append("\(errors.count) 項異常") }
        return "[\(provider.label)] " + parts.joined(separator: " · ")
    }

    /// The number of errors `toDisplaySummary` put at the end of `summary`.
    static func errorCount(in summary: String) -> Int {
        guard let suffix = summary.range(of: "[0-9]+ 項異常$", options: .regularExpression) else { return 0 }
        return Int(summary[suffix].prefix { $0 != " " }) ?? 0
    }
}

struct CloudSyncError: LocalizedError {
    let message: String
    var errorDescription: String? { message }

    init(_ message: String) {
        self.message = message
    }
}
