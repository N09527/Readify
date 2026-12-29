package com.inkflow.reader.sync

enum class CloudProviderType(val label: String) {
    WEBDAV("WebDAV"),
    GOOGLE_DRIVE("Google Drive"),
    ONEDRIVE("OneDrive")
}

data class WebDavConfig(
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
    val remoteFolder: String = "Readify"
) {
    val isConfigured: Boolean
        get() = serverUrl.trim().isNotBlank()
}

data class GoogleDriveConfig(
    val clientId: String = "",
    val clientSecret: String = "",
    val redirectUri: String = "http://127.0.0.1:48123/callback",
    val accessToken: String = "",
    val refreshToken: String = "",
    val tokenExpiresAtMs: Long = 0L,
    val remoteFolder: String = "Readify"
) {
    val isAuthorized: Boolean
        get() = accessToken.isNotBlank() || refreshToken.isNotBlank()

    /** A Client ID the user typed in wins; otherwise the client built into this release is used. */
    fun resolveClient(builtIn: OAuthClientCredentials = BuiltInGoogleOAuth.credentials): OAuthClientCredentials =
        if (clientId.isNotBlank()) OAuthClientCredentials(clientId.trim(), clientSecret.trim()) else builtIn
}

data class OAuthClientCredentials(
    val clientId: String,
    val clientSecret: String
)

/** Google OAuth client injected at build time (readify-oauth.properties); blank in builds made without it. */
object BuiltInGoogleOAuth {
    val credentials: OAuthClientCredentials by lazy {
        val props = java.util.Properties()
        BuiltInGoogleOAuth::class.java.getResourceAsStream("/readify-oauth.properties")?.use { props.load(it) }
        OAuthClientCredentials(
            clientId = props.getProperty("googleClientId").orEmpty().trim(),
            clientSecret = props.getProperty("googleClientSecret").orEmpty().trim()
        )
    }

    val isAvailable: Boolean
        get() = credentials.clientId.isNotBlank()
}

data class OneDriveConfig(
    val clientId: String = "",
    val tenantId: String = "common",
    val redirectUri: String = "http://localhost:48123/callback",
    val accessToken: String = "",
    val refreshToken: String = "",
    val tokenExpiresAtMs: Long = 0L,
    val remoteFolder: String = "Readify"
) {
    val isAuthorized: Boolean
        get() = accessToken.isNotBlank() || refreshToken.isNotBlank()
}

data class CloudSyncConfig(
    val activeProvider: CloudProviderType = CloudProviderType.WEBDAV,
    val autoSyncOnBookOpenClose: Boolean = true,
    val syncBookFiles: Boolean = true,
    val syncReaderSettings: Boolean = true,
    val syncExtensions: Boolean = true,
    val lastSyncTimeMs: Long = 0L,
    val lastSyncSummary: String = "",
    val webDav: WebDavConfig = WebDavConfig(),
    val googleDrive: GoogleDriveConfig = GoogleDriveConfig(),
    val oneDrive: OneDriveConfig = OneDriveConfig()
) {
    val isActiveProviderConfigured: Boolean
        get() = when (activeProvider) {
            CloudProviderType.WEBDAV -> webDav.isConfigured
            CloudProviderType.GOOGLE_DRIVE -> googleDrive.isAuthorized
            CloudProviderType.ONEDRIVE -> oneDrive.isAuthorized
        }

    val shouldAutoSync: Boolean
        get() = autoSyncOnBookOpenClose && isActiveProviderConfigured

    /** How many errors the last completed sync had. The summary is all that is stored about it. */
    val lastSyncErrorCount: Int
        get() = SyncReport.errorCountIn(lastSyncSummary)
}

data class RemoteFileEntry(
    val name: String,
    /** null if the cloud did not tell. */
    val sizeBytes: Long? = null,
    val modifiedMs: Long = 0L,
    val isDirectory: Boolean = false,
    val remoteId: String = ""
)

data class DeletedBookTombstone(
    val id: String,
    val contentHash: String = "",
    val remoteFileName: String = "",
    val sourceFileName: String = "",
    val fileSizeBytes: Long = 0L,
    val deletedAtMs: Long,
)

data class SyncReport(
    val provider: CloudProviderType,
    val uploadedBooks: Int,
    val downloadedBooks: Int,
    val deletedBooks: Int = 0,
    val mergedBooksCount: Int,
    val mergedBookmarksCount: Int,
    val settingsSynced: Boolean,
    val extensionsSynced: Boolean = false,
    val errors: List<String> = emptyList(),
    /** Set when the cloud state was corrupt and has been rebuilt: the name the damaged file was kept under. */
    val corruptStateBackup: String? = null
) {
    fun toDisplaySummary(): String {
        val parts = mutableListOf<String>()
        if (uploadedBooks > 0) parts.add("上傳書檔 $uploadedBooks 本")
        if (downloadedBooks > 0) parts.add("下載書檔 $downloadedBooks 本")
        if (deletedBooks > 0) parts.add("刪除雲端檔案 $deletedBooks 項")
        parts.add("已同步 $mergedBooksCount 本進度")
        parts.add("$mergedBookmarksCount 筆書籤")
        if (settingsSynced) parts.add("已同步閱讀設定")
        if (extensionsSynced) parts.add("已同步儲存庫與擴充來源")
        if (errors.isNotEmpty()) parts.add("${errors.size} 項異常")
        return "[${provider.label}] ${parts.joinToString(" · ")}"
    }

    companion object {
        private val ERROR_COUNT = Regex("""(\d+) 項異常$""")

        /** The number of errors [toDisplaySummary] put at the end of [summary]. */
        fun errorCountIn(summary: String): Int = ERROR_COUNT.find(summary)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }
}
