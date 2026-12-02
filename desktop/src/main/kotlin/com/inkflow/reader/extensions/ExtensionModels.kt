package com.inkflow.reader.extensions

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.security.MessageDigest

object OnlineKeys {
    const val PREFIX = "/online/"

    fun workKey(sourceId: String, workUrl: String): String = "$PREFIX$sourceId:$workUrl"

    fun syncKey(sourceId: String, workUrl: String): String = "$sourceId:$workUrl"

    fun chapterKey(sourceId: String, chapterUrl: String): String = "$PREFIX$sourceId|$chapterUrl"

    fun bookIdFor(sourceId: String, workUrl: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$sourceId:$workUrl".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "online_${digest.take(20)}"
    }

    fun parseWorkKey(key: String): Pair<String, String>? {
        if (!key.startsWith(PREFIX)) return null
        val rest = key.removePrefix(PREFIX)
        val colon = rest.indexOf(':')
        if (colon <= 0) return null
        val sid = rest.substring(0, colon)
        if (sid.toLongOrNull() == null) return null
        return sid to rest.substring(colon + 1)
    }

    fun parseSyncKey(syncKey: String): Pair<String, String>? {
        val colon = syncKey.indexOf(':')
        if (colon <= 0) return null
        val sid = syncKey.substring(0, colon)
        val parsed = sid.toLongOrNull() ?: return null
        if (parsed == 0L) return null
        return sid to syncKey.substring(colon + 1)
    }
}

@Serializable
data class ExtensionRepoItem(
    val baseUrl: String,
    val indexUrl: String = "",
    val name: String,
    val shortName: String? = null,
    val website: String = "",
    val signingKeyFingerprint: String = "",
    val enabled: Boolean = true,
    val addedTimeMs: Long = System.currentTimeMillis(),
)

@Serializable
data class InstalledExtensionMetaRecord(
    val pkgName: String,
    val repoUrl: String = "",
    val updatedAtMs: Long = System.currentTimeMillis(),
)

@Serializable
data class ExtensionBackupMeta(
    val deletedRepos: Map<String, Long> = emptyMap(),
    val installedMeta: Map<String, InstalledExtensionMetaRecord> = emptyMap(),
    val uninstalledExtensions: Map<String, Long> = emptyMap(),
    val pinnedSources: Map<String, Long> = emptyMap(),
    val unpinnedSources: Map<String, Long> = emptyMap(),
    val sourcePrefTimestamps: Map<String, Long> = emptyMap(),
    val showNsfwUpdatedAtMs: Long = 0L,
    val customUserAgent: String = "",
    val customUserAgentUpdatedAtMs: Long = 0L,
    val cachedSourcePrefs: Map<String, List<SavedSourcePrefEntry>> = emptyMap(),
)

@Serializable
data class SavedSourcePrefEntry(
    val key: String,
    val type: String,
    val value: JsonElement,
)

@Serializable
data class AvailableExtensionSource(
    val name: String = "",
    val id: String = "0",
    val lang: String = "all",
    val baseUrl: String = "",
)

@Serializable
data class AvailableExtension(
    val name: String,
    val pkgName: String,
    val versionName: String,
    val versionCode: Long,
    val libVersion: String,
    val lang: String,
    val isNsfw: Boolean,
    val apkUrl: String,
    val iconUrl: String,
    val repoUrl: String,
    val sources: List<AvailableExtensionSource> = emptyList(),
)

data class DesktopCatalogueSource(
    val id: String,
    val name: String,
    val lang: String,
    val pkgName: String,
    val baseUrl: String?,
    val supportsLatest: Boolean,
    val isConfigurable: Boolean,
    val isNsfw: Boolean,
    val iconPath: String? = null,
)

data class InstalledExtension(
    val name: String,
    val pkgName: String,
    val versionName: String,
    val versionCode: Long,
    val libVersion: String,
    val lang: String,
    val isNsfw: Boolean,
    val isTrusted: Boolean,
    val signatureHash: String,
    val repoIndexUrl: String?,
    val iconPath: String?,
    val sources: List<DesktopCatalogueSource>,
    val hasUpdate: Boolean = false,
    val isObsolete: Boolean = false,
)

sealed interface SourcePreferenceItem {
    val index: Int
    val key: String
    val title: String
    val summary: String

    data class SwitchPref(
        override val index: Int,
        override val key: String,
        override val title: String,
        override val summary: String,
        val checked: Boolean,
        val isCheckBox: Boolean = false,
    ) : SourcePreferenceItem

    data class ListPref(
        override val index: Int,
        override val key: String,
        override val title: String,
        override val summary: String,
        val entries: List<String>,
        val entryValues: List<String>,
        val currentValue: String,
    ) : SourcePreferenceItem

    data class MultiSelectPref(
        override val index: Int,
        override val key: String,
        override val title: String,
        override val summary: String,
        val entries: List<String>,
        val entryValues: List<String>,
        val selectedValues: Set<String>,
    ) : SourcePreferenceItem

    data class EditTextPref(
        override val index: Int,
        override val key: String,
        override val title: String,
        override val summary: String,
        val dialogTitle: String,
        val currentText: String,
    ) : SourcePreferenceItem
}

@Serializable
data class OnlineChapterRecord(
    val url: String,
    val name: String,
    val dateUpload: Long = 0L,
    val chapterNumber: Float = -1f,
    val scanlator: String? = null,
    val memoJson: String = "{}",
)

@Serializable
data class OnlineChapterProgress(
    val chapterUrl: String,
    val read: Boolean = false,
    val lastPageRead: Int = 0,
    val pagesLeft: Int = 0,
    val lastReadTime: Long = 0L,
)

@Serializable
data class OnlineWorkRecord(
    val sourceId: String,
    val sourceName: String,
    val workUrl: String,
    val title: String,
    val author: String? = null,
    val artist: String? = null,
    val description: String? = null,
    val genre: String? = null,
    val status: Int = 0,
    val thumbnailUrl: String? = null,
    val initialized: Boolean = false,
    val updateStrategy: String = "ALWAYS_UPDATE",
    val memoJson: String = "{}",
    val inShelf: Boolean = false,
    val tags: List<String> = emptyList(),
    val folderPath: String = "",
    val isMarkedRead: Boolean = false,
    val addedTime: Long = System.currentTimeMillis(),
    val lastReadTime: Long = 0L,
    val lastUpdate: Long = 0L,
    val chapters: List<OnlineChapterRecord> = emptyList(),
    val chapterProgress: Map<String, OnlineChapterProgress> = emptyMap(),
) {
    val workKey: String
        get() = OnlineKeys.workKey(sourceId, workUrl)

    val syncKey: String
        get() = OnlineKeys.syncKey(sourceId, workUrl)

    val bookId: String
        get() = OnlineKeys.bookIdFor(sourceId, workUrl)

    val unreadChapterCount: Int
        get() = chapters.count { ch -> chapterProgress[ch.url]?.read != true }

    val computedReadingProgress: Float
        get() {
            if (isMarkedRead) return 1f
            if (chapters.isEmpty()) {
                return if (chapterProgress.values.any { it.read || it.lastPageRead > 0 }) 0.05f else 0f
            }
            val readCount = chapters.count { ch -> chapterProgress[ch.url]?.read == true }
            if (readCount >= chapters.size) return 1f
            val partial = chapters.any { ch ->
                val p = chapterProgress[ch.url]
                p != null && !p.read && p.lastPageRead > 0
            }
            val base = readCount.toFloat() / chapters.size.toFloat()
            return if (base == 0f && partial) 0.02f else base.coerceIn(0f, 1f)
        }

    fun nextChapterToRead(): OnlineChapterRecord? {
        if (chapters.isEmpty()) return null
        return chapters.lastOrNull { ch -> chapterProgress[ch.url]?.read != true } ?: chapters.first()
    }

    companion object {
        fun statusLabel(status: Int): String = when (status) {
            1 -> "連載中"
            2 -> "已完結"
            3 -> "已授權"
            4 -> "出版完畢"
            5 -> "已腰斬"
            6 -> "休刊中"
            else -> "狀態未知"
        }
    }
}

// ---------------- Oneechan Host JSON-RPC Protocol DTOs ----------------

@Serializable
data class RpcRequestDto(
    val id: String,
    val method: String,
    val params: JsonElement = JsonObject(emptyMap()),
)

@Serializable
data class RpcErrorPayload(
    val code: String = "INTERNAL",
    val message: String = "",
    val retryable: Boolean = false,
    val httpStatus: Int? = null,
    val url: String? = null,
)

@Serializable
data class RpcResponseDto(
    val id: String = "",
    val result: JsonElement? = null,
    val error: RpcErrorPayload? = null,
)

@Serializable
data class RpcEventDto(
    val event: String,
    val data: JsonElement,
)

@Serializable
data class HostInitParamsDto(
    val userAgent: String? = null,
    val replaceAndroidUserAgents: Boolean? = true,
    val bypassEnabled: Boolean? = true,
    val nativeNet: Boolean? = false,
    val webView: Boolean? = false,
)

@Serializable
data class HostRepoDto(
    val indexUrl: String,
    val name: String,
    val badgeLabel: String = "",
    val signingKeyFingerprint: String = "",
    val website: String = "",
    val discord: String? = null,
    val isLegacy: Boolean = false,
    val enabled: Boolean = true,
)

@Serializable
data class HostRepoRefreshResult(
    val repos: List<HostRepoDto> = emptyList(),
    val extensionCount: Int = 0,
    val failedRepos: List<String> = emptyList(),
)

@Serializable
data class HostAvailableSourceDto(
    val id: String = "0",
    val name: String = "",
    val lang: String = "all",
    val homeUrl: String = "",
)

@Serializable
data class HostAvailableExtensionDto(
    val pkgName: String,
    val name: String,
    val versionName: String,
    val versionCode: Long,
    val libVersion: String,
    val lang: String,
    val contentWarning: String = "SAFE",
    val repoIndexUrl: String = "",
    val apkUrl: String = "",
    val jarUrl: String? = null,
    val iconUrl: String = "",
    val sources: List<HostAvailableSourceDto> = emptyList(),
)

@Serializable
data class HostSourceDto(
    val id: String,
    val name: String,
    val lang: String,
    val pkgName: String,
    val baseUrl: String? = null,
    val supportsLatest: Boolean = false,
    val isConfigurable: Boolean = false,
    val contentWarning: String = "SAFE",
    val versionId: Int? = null,
)

@Serializable
data class HostInstalledExtensionDto(
    val pkgName: String,
    val name: String,
    val versionName: String,
    val versionCode: Long,
    val libVersion: String,
    val lang: String,
    val contentWarning: String = "SAFE",
    val repoIndexUrl: String? = null,
    val signatureHash: String? = null,
    val isTrusted: Boolean = false,
    val hasUpdate: Boolean = false,
    val isObsolete: Boolean = false,
    val iconPath: String? = null,
    val sources: List<HostSourceDto> = emptyList(),
)

@Serializable
data class HostJobDto(val jobId: String)

@Serializable
data class HostExtProgressEvent(
    val jobId: String,
    val pkgName: String? = null,
    val phase: String = "QUEUED",
    val fraction: Double? = null,
    val error: RpcErrorPayload? = null,
    val extension: HostInstalledExtensionDto? = null,
)

@Serializable
data class HostMangaDto(
    val url: String,
    val title: String,
    val artist: String? = null,
    val author: String? = null,
    val description: String? = null,
    val genre: String? = null,
    val status: Int = 0,
    val thumbnailUrl: String? = null,
    val updateStrategy: String = "ALWAYS_UPDATE",
    val initialized: Boolean = false,
    val memo: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class HostChapterDto(
    val url: String,
    val name: String,
    val dateUpload: Long = 0,
    val chapterNumber: Float = -1f,
    val scanlator: String? = null,
    val memo: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class HostPageDto(
    val index: Int,
    val url: String = "",
    val imageUrl: String? = null,
)

@Serializable
data class HostMangasPageDto(
    val mangas: List<HostMangaDto> = emptyList(),
    val hasNextPage: Boolean = false,
)

@Serializable
data class HostMangaUpdateDto(
    val manga: HostMangaDto,
    val chapters: List<HostChapterDto> = emptyList(),
)

@Serializable
data class HostImageFileDto(
    val path: String,
    val mimeType: String? = null,
    val size: Long = 0L,
)

@Serializable
data class HostUrlDto(val url: String)

@Serializable
data class HostCookieDto(
    val name: String,
    val value: String,
    val domain: String,
    val path: String = "/",
    val expiresAt: Long? = null,
    val secure: Boolean = false,
    val httpOnly: Boolean = false,
    val hostOnly: Boolean = false,
)

@Serializable
sealed class HostFilterDto {
    abstract val name: String

    @Serializable
    @SerialName("header")
    data class Header(override val name: String) : HostFilterDto()

    @Serializable
    @SerialName("separator")
    data class Separator(override val name: String = "") : HostFilterDto()

    @Serializable
    @SerialName("select")
    data class Select(override val name: String, val values: List<String>, val state: Int) : HostFilterDto()

    @Serializable
    @SerialName("text")
    data class Text(override val name: String, val state: String) : HostFilterDto()

    @Serializable
    @SerialName("checkbox")
    data class CheckBox(override val name: String, val state: Boolean) : HostFilterDto()

    @Serializable
    @SerialName("tristate")
    data class TriState(override val name: String, val state: Int) : HostFilterDto()

    @Serializable
    @SerialName("group")
    data class Group(override val name: String, val state: List<HostFilterDto>) : HostFilterDto()

    @Serializable
    @SerialName("sort")
    data class Sort(override val name: String, val values: List<String>, val state: SortSelection? = null) : HostFilterDto()

    @Serializable
    data class SortSelection(val index: Int, val ascending: Boolean)
}

@Serializable
sealed class HostPreferenceDto {
    abstract val key: String?
    abstract val title: String?
    abstract val summary: String?
    abstract val visible: Boolean
    abstract val enabled: Boolean

    @Serializable
    @SerialName("editText")
    data class EditText(
        override val key: String? = null,
        override val title: String? = null,
        override val summary: String? = null,
        override val visible: Boolean = true,
        override val enabled: Boolean = true,
        val dialogTitle: String? = null,
        val text: String? = null,
        val default: String? = null,
        val value: String? = null,
    ) : HostPreferenceDto()

    @Serializable
    @SerialName("list")
    data class ListPref(
        override val key: String? = null,
        override val title: String? = null,
        override val summary: String? = null,
        override val visible: Boolean = true,
        override val enabled: Boolean = true,
        val entries: List<String> = emptyList(),
        val entryValues: List<String> = emptyList(),
        val default: String? = null,
        val value: String? = null,
    ) : HostPreferenceDto()

    @Serializable
    @SerialName("multiSelectList")
    data class MultiSelectList(
        override val key: String? = null,
        override val title: String? = null,
        override val summary: String? = null,
        override val visible: Boolean = true,
        override val enabled: Boolean = true,
        val dialogTitle: String? = null,
        val entries: List<String> = emptyList(),
        val entryValues: List<String> = emptyList(),
        val default: List<String>? = null,
        val value: List<String>? = null,
    ) : HostPreferenceDto()

    @Serializable
    @SerialName("switch")
    data class Switch(
        override val key: String? = null,
        override val title: String? = null,
        override val summary: String? = null,
        override val visible: Boolean = true,
        override val enabled: Boolean = true,
        val default: Boolean = false,
        val value: Boolean = false,
    ) : HostPreferenceDto()

    @Serializable
    @SerialName("checkBox")
    data class CheckBox(
        override val key: String? = null,
        override val title: String? = null,
        override val summary: String? = null,
        override val visible: Boolean = true,
        override val enabled: Boolean = true,
        val default: Boolean = false,
        val value: Boolean = false,
    ) : HostPreferenceDto()
}
