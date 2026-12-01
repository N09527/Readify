package com.inkflow.reader.extensions

import android.graphics.drawable.Drawable
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import eu.kanade.tachiyomi.source.model.decodeMemo
import eu.kanade.tachiyomi.source.model.encodeMemo
import eu.kanade.tachiyomi.source.model.safeMemo
import java.security.MessageDigest
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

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
)

@Serializable
data class AvailableExtensionSource(
    val name: String = "",
    val id: Long = 0L,
    val lang: String = "all",
    val baseUrl: String = "",
)

@Serializable
data class AvailableExtension(
    val name: String,
    val pkgName: String,
    val versionName: String,
    val versionCode: Long,
    val libVersion: Double,
    val lang: String,
    val isNsfw: Boolean,
    val apkName: String,
    val apkUrl: String,
    val iconUrl: String,
    val repoUrl: String,
    val sources: List<AvailableExtensionSource> = emptyList(),
)

data class InstalledExtension(
    val name: String,
    val pkgName: String,
    val versionName: String,
    val versionCode: Long,
    val libVersion: Double,
    val lang: String,
    val isNsfw: Boolean,
    val isTrusted: Boolean,
    val signatureHash: String,
    val isSharedSystemApk: Boolean,
    val icon: Drawable?,
    val sources: List<Source>,
    val hasUpdate: Boolean = false,
) {
    val catalogueSources: List<CatalogueSource>
        get() = sources.filterIsInstance<CatalogueSource>()
}

sealed interface SourcePreferenceItem {
    val key: String
    val title: String
    val summary: String

    data class SwitchPref(
        override val key: String,
        override val title: String,
        override val summary: String,
        val checked: Boolean,
        val isCheckBox: Boolean = false,
    ) : SourcePreferenceItem

    data class ListPref(
        override val key: String,
        override val title: String,
        override val summary: String,
        val entries: List<String>,
        val entryValues: List<String>,
        val currentValue: String,
    ) : SourcePreferenceItem

    data class MultiSelectPref(
        override val key: String,
        override val title: String,
        override val summary: String,
        val entries: List<String>,
        val entryValues: List<String>,
        val selectedValues: Set<String>,
    ) : SourcePreferenceItem

    data class EditTextPref(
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
) {
    fun toSChapter(): SChapter = SChapter.create().also { ch ->
        ch.url = url
        ch.name = name
        ch.date_upload = dateUpload
        ch.chapter_number = chapterNumber
        ch.scanlator = scanlator
        ch.memo = memoJson.decodeMemo()
    }

    companion object {
        fun fromSChapter(ch: SChapter): OnlineChapterRecord = OnlineChapterRecord(
            url = ch.url,
            name = ch.name,
            dateUpload = ch.date_upload,
            chapterNumber = ch.chapter_number,
            scanlator = ch.scanlator,
            memoJson = ch.safeMemo().encodeMemo(),
        )
    }
}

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
    val status: Int = SManga.UNKNOWN,
    val thumbnailUrl: String? = null,
    val initialized: Boolean = false,
    val updateStrategy: String = UpdateStrategy.ALWAYS_UPDATE.name,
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

    fun toSManga(): SManga = SManga.create().also { m ->
        m.url = workUrl
        m.title = title
        m.author = author
        m.artist = artist
        m.description = description
        m.genre = genre
        m.status = status
        m.thumbnail_url = thumbnailUrl
        m.initialized = initialized
        m.update_strategy = runCatching { UpdateStrategy.valueOf(updateStrategy) }
            .getOrDefault(UpdateStrategy.ALWAYS_UPDATE)
        m.memo = memoJson.decodeMemo()
    }

    fun mergedWithSManga(manga: SManga, newChapters: List<SChapter>? = null): OnlineWorkRecord {
        return copy(
            title = manga.title.ifBlank { title },
            author = manga.author?.takeIf { it.isNotBlank() } ?: author,
            artist = manga.artist?.takeIf { it.isNotBlank() } ?: artist,
            description = manga.description?.takeIf { it.isNotBlank() } ?: description,
            genre = manga.genre?.takeIf { it.isNotBlank() } ?: genre,
            status = if (manga.status != SManga.UNKNOWN) manga.status else status,
            thumbnailUrl = manga.thumbnail_url?.takeIf { it.isNotBlank() } ?: thumbnailUrl,
            initialized = manga.initialized || initialized,
            updateStrategy = manga.update_strategy.name,
            memoJson = manga.safeMemo().encodeMemo().let { if (it == "{}") memoJson else it },
            chapters = newChapters?.map { OnlineChapterRecord.fromSChapter(it) } ?: chapters,
            lastUpdate = if (newChapters != null) System.currentTimeMillis() else lastUpdate,
        )
    }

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
            SManga.ONGOING -> "連載中"
            SManga.COMPLETED -> "已完結"
            SManga.LICENSED -> "已授權"
            SManga.PUBLISHING_FINISHED -> "出版完畢"
            SManga.CANCELLED -> "已腰斬"
            SManga.ON_HIATUS -> "休刊中"
            else -> "狀態未知"
        }
    }
}

@Serializable
internal data class ExtensionRepoMetaWrapperDto(
    val meta: ExtensionRepoMetaBodyDto,
)

@Serializable
internal data class ExtensionRepoMetaBodyDto(
    val name: String,
    val shortName: String? = null,
    val website: String = "",
    val signingKeyFingerprint: String = "",
)

@Serializable
internal data class ExtensionJsonItemDto(
    val name: String = "",
    val pkg: String = "",
    val apk: String = "",
    val lang: String = "all",
    val code: Long = 0L,
    val version: String = "",
    val nsfw: Int = 0,
    val sources: List<AvailableExtensionSource>? = null,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
internal data class ExtensionIndexDto(
    @ProtoNumber(1) val name: String = "",
    @ProtoNumber(2) val badgeLabel: String = "",
    @ProtoNumber(3) val signingKey: String = "",
    @ProtoNumber(4) val contact: Contact? = null,
    @ProtoNumber(101) val extensionList: ExtensionList? = null,
    @ProtoNumber(102) val extensionListUrl: String? = null,
) {
    @Serializable
    data class Contact(
        @ProtoNumber(1) val website: String = "",
        @ProtoNumber(2) val discord: String? = null,
    )

    @Serializable
    data class ExtensionList(
        @ProtoNumber(1) val extensions: List<Extension> = emptyList(),
    )

    @Serializable
    data class Extension(
        @ProtoNumber(1) val name: String = "",
        @ProtoNumber(2) val packageName: String = "",
        @ProtoNumber(3) val resources: Resources? = null,
        @ProtoNumber(4) val extensionLib: String = "",
        @ProtoNumber(5) val versionCode: Long = 0,
        @ProtoNumber(6) val versionName: String = "",
        @ProtoNumber(7) val contentWarning: ContentWarning = ContentWarning.UNSPECIFIED,
        @ProtoNumber(8) val sources: List<Source> = emptyList(),
    )

    @Serializable
    data class Resources(
        @ProtoNumber(1) val apkUrl: String = "",
        @ProtoNumber(2) val iconUrl: String = "",
    )

    @Serializable
    data class Source(
        @ProtoNumber(1) val id: Long = 0,
        @ProtoNumber(2) val name: String = "",
        @ProtoNumber(3) val language: String = "",
        @ProtoNumber(4) val homeUrl: String = "",
    )

    @Serializable
    enum class ContentWarning {
        @ProtoNumber(0) UNSPECIFIED,
        @ProtoNumber(1) SAFE,
        @ProtoNumber(2) MIXED,
        @ProtoNumber(3) NSFW,
    }
}
