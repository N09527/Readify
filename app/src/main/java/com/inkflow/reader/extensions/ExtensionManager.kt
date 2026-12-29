package com.inkflow.reader.extensions

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.view.ContextThemeWrapper
import androidx.core.content.pm.PackageInfoCompat
import androidx.preference.CheckBoxPreference
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceManager
import androidx.preference.SwitchPreferenceCompat
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.SafeJsonFile
import com.inkflow.reader.model.BookContentType
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceFactory
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.source.sourcePreferences
import eu.kanade.tachiyomi.util.system.ChildFirstPathClassLoader
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import okhttp3.Headers
import okio.BufferedSource
import okio.buffer
import okio.gzip
import org.json.JSONArray
import org.json.JSONObject
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@SuppressLint("PackageManagerGetSignatures", "QueryPermissionsNeeded")
class ExtensionManager private constructor(private val appContext: Context) {

    companion object {
        const val LIB_VERSION_MIN = 1.3
        const val LIB_VERSION_MAX = 1.6

        private const val EXTENSION_FEATURE = "tachiyomi.extension"
        private const val METADATA_SOURCE_CLASS = "tachiyomi.extension.class"
        private const val METADATA_NSFW = "tachiyomi.extension.nsfw"
        private const val METADATA_NAME = "tachiyomix.name"
        private const val METADATA_EXTENSION_LIB = "tachiyomix.extensionLib"
        private const val METADATA_CONTENT_WARNING = "tachiyomix.contentWarning"
        private const val PRIVATE_EXT_SUFFIX = "ext"

        private const val PREF_FILE = "readify_extensions_prefs"
        private const val KEY_SHOW_NSFW = "show_nsfw_sources"

        private val GITHUB_RAW_REGEX =
            Regex("""^https://github\.com/([^/]+)/([^/]+)/raw/([^/]+)/(.*)$""")

        @Suppress("DEPRECATION")
        private val PACKAGE_FLAGS = PackageManager.GET_CONFIGURATIONS or
            PackageManager.GET_META_DATA or
            PackageManager.GET_SIGNATURES or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else 0)

        @Volatile
        private var instance: ExtensionManager? = null

        fun getInstance(context: Context): ExtensionManager {
            return instance ?: synchronized(this) {
                instance ?: ExtensionManager(context.applicationContext).also { instance = it }
            }
        }

        fun languageDisplayName(lang: String): String {
            val normalized = lang.trim()
            if (normalized.isEmpty() || normalized.equals("all", ignoreCase = true)) return "多語言 (All)"
            val locale = Locale.forLanguageTag(normalized)
            val display = locale.getDisplayName(Locale.TRADITIONAL_CHINESE)
            return if (display.isNotBlank() && !display.equals(normalized, ignoreCase = true)) {
                "$display (${normalized.uppercase()})"
            } else {
                normalized.uppercase()
            }
        }
    }

    private val network: NetworkHelper by lazy { Injekt.get() }
    private val json: Json by lazy { Injekt.get() }

    @OptIn(ExperimentalSerializationApi::class)
    private val protoBuf: ProtoBuf by lazy { Injekt.get() }

    private val prefs = appContext.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
    private val privateExtDir = File(appContext.filesDir, "exts").apply { mkdirs() }
    private val reposFile = File(appContext.filesDir, "extension_repos.json")
    private val trustedFile = File(appContext.filesDir, "trusted_extension_sigs.json")
    private val backupMetaFile = File(appContext.filesDir, "extension_backup_meta.json")
    private val coverDiskCacheDir = File(appContext.cacheDir, "ext_covers").apply { mkdirs() }

    private val mutex = Mutex()

    private val _reposFlow = MutableStateFlow<List<ExtensionRepoItem>>(loadReposFromDisk())
    val reposFlow: StateFlow<List<ExtensionRepoItem>> = _reposFlow.asStateFlow()

    private val _installedFlow = MutableStateFlow<List<InstalledExtension>>(emptyList())
    val installedFlow: StateFlow<List<InstalledExtension>> = _installedFlow.asStateFlow()

    private val _availableFlow = MutableStateFlow<List<AvailableExtension>>(emptyList())
    val availableFlow: StateFlow<List<AvailableExtension>> = _availableFlow.asStateFlow()

    private val _showNsfwFlow = MutableStateFlow(prefs.getBoolean(KEY_SHOW_NSFW, true))
    val showNsfwFlow: StateFlow<Boolean> = _showNsfwFlow.asStateFlow()

    private val _pinnedSourceIdsFlow = MutableStateFlow<Set<String>>(loadBackupMeta().pinnedSources.keys)
    val pinnedSourceIdsFlow: StateFlow<Set<String>> = _pinnedSourceIdsFlow.asStateFlow()

    private val bitmapMemCache = object : LruCache<String, Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    private fun loadBackupMeta(): ExtensionBackupMeta {
        if (!backupMetaFile.exists()) return ExtensionBackupMeta()
        return runCatching {
            json.decodeFromString<ExtensionBackupMeta>(backupMetaFile.readText())
        }.getOrDefault(ExtensionBackupMeta())
    }

    // Only mergeAndApplySyncedExtensionsJson checks the results of these saves.

    private fun saveBackupMeta(meta: ExtensionBackupMeta): Result<Unit> {
        val saved = runCatching {
            SafeJsonFile.write(backupMetaFile, json.encodeToString(meta))
        }
        _pinnedSourceIdsFlow.value = meta.pinnedSources.keys
        return saved
    }

    private fun updateBackupMeta(transform: (ExtensionBackupMeta) -> ExtensionBackupMeta) {
        synchronized(backupMetaFile) {
            saveBackupMeta(transform(loadBackupMeta()))
        }
    }

    fun togglePinSource(sourceId: String) {
        val clean = sourceId.trim()
        if (clean.isEmpty()) return
        val now = System.currentTimeMillis()
        updateBackupMeta { meta ->
            if (clean in meta.pinnedSources) {
                meta.copy(
                    pinnedSources = meta.pinnedSources - clean,
                    unpinnedSources = meta.unpinnedSources + (clean to now),
                )
            } else {
                meta.copy(
                    pinnedSources = meta.pinnedSources + (clean to now),
                    unpinnedSources = meta.unpinnedSources - clean,
                )
            }
        }
    }

    fun setShowNsfw(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_NSFW, enabled).apply()
        _showNsfwFlow.value = enabled
        updateBackupMeta { it.copy(showNsfwUpdatedAtMs = System.currentTimeMillis()) }
    }

    // ---------------- Repositories ----------------

    private fun loadReposFromDisk(): List<ExtensionRepoItem> {
        if (!reposFile.exists()) return emptyList()
        return runCatching {
            json.decodeFromString<List<ExtensionRepoItem>>(reposFile.readText())
        }.getOrDefault(emptyList())
    }

    private fun saveReposToDisk(repos: List<ExtensionRepoItem>): Result<Unit> {
        val saved = runCatching {
            SafeJsonFile.write(reposFile, json.encodeToString(repos))
        }
        _reposFlow.value = repos
        return saved
    }

    private fun loadTrustedSignatures(): Set<String> {
        if (!trustedFile.exists()) return emptySet()
        return runCatching {
            json.decodeFromString<Set<String>>(trustedFile.readText())
        }.getOrDefault(emptySet())
    }

    private fun saveTrustedSignatures(sigs: Set<String>): Result<Unit> = runCatching {
        SafeJsonFile.write(trustedFile, json.encodeToString(sigs))
    }

    fun normalizeRepoBaseUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
            .substringBefore('?')
            .substringBefore('#')
            .let { url ->
                val match = GITHUB_RAW_REGEX.matchEntire(url)
                if (match != null) {
                    val (owner, repo, ref, path) = match.destructured
                    "https://raw.githubusercontent.com/$owner/$repo/$ref/$path"
                } else {
                    url
                }
            }
            .trimEnd('/')

        if (!trimmed.startsWith("https://", ignoreCase = true) &&
            !trimmed.startsWith("http://", ignoreCase = true)
        ) {
            return null
        }

        val base = when {
            trimmed.endsWith("/index.min.json") -> trimmed.removeSuffix("/index.min.json")
            trimmed.endsWith("/index.json") -> trimmed.removeSuffix("/index.json")
            trimmed.endsWith("/index.pb") -> trimmed.removeSuffix("/index.pb")
            trimmed.endsWith("/repo.json") -> trimmed.removeSuffix("/repo.json")
            else -> trimmed
        }.trimEnd('/')

        return base.takeIf { u -> u.count { it == '/' } >= 2 }
    }

    @OptIn(ExperimentalSerializationApi::class)
    suspend fun addRepository(rawUrl: String): Result<ExtensionRepoItem> = withContext(Dispatchers.IO) {
        runCatching {
            val baseUrl = normalizeRepoBaseUrl(rawUrl)
                ?: throw IllegalArgumentException("無效的儲存庫網址，請輸入 https:// 開頭之儲存庫或 index.min.json / index.pb 網址")

            val existing = _reposFlow.value
            if (existing.any { it.baseUrl.equals(baseUrl, ignoreCase = true) }) {
                throw IllegalStateException("此擴充儲存庫已存在")
            }

            // 1. Try repo.json first
            val fromRepoJson = runCatching {
                val resp = network.client.newCall(GET("$baseUrl/repo.json")).awaitSuccess()
                val bodyStr = resp.body.use { it.string() }
                val meta = runCatching {
                    json.decodeFromString<ExtensionRepoMetaWrapperDto>(bodyStr).meta
                }.getOrElse {
                    json.decodeFromString<ExtensionRepoMetaBodyDto>(bodyStr)
                }
                ExtensionRepoItem(
                    baseUrl = baseUrl,
                    name = meta.name.ifBlank { URI(baseUrl).host ?: baseUrl },
                    shortName = meta.shortName,
                    website = meta.website.ifBlank { baseUrl },
                    signingKeyFingerprint = meta.signingKeyFingerprint.lowercase().replace(":", ""),
                )
            }.getOrNull()

            // 2. Fallback to index.pb header or index.min.json validation
            val repoItem = fromRepoJson ?: run {
                val pbIndex = fetchProtobufIndexRaw(baseUrl)
                if (pbIndex != null) {
                    ExtensionRepoItem(
                        baseUrl = baseUrl,
                        name = pbIndex.name.ifBlank { URI(baseUrl).host ?: baseUrl },
                        shortName = pbIndex.badgeLabel.takeIf { it.isNotBlank() },
                        website = pbIndex.contact?.website?.takeIf { it.isNotBlank() } ?: baseUrl,
                        signingKeyFingerprint = pbIndex.signingKey.lowercase().replace(":", ""),
                    )
                } else {
                    val jsonList = fetchJsonExtensions(baseUrl)
                    if (jsonList.isEmpty()) {
                        throw IllegalArgumentException("找不到有效的擴充套件索引（index.pb / index.min.json）")
                    }
                    ExtensionRepoItem(
                        baseUrl = baseUrl,
                        name = URI(baseUrl).host ?: baseUrl,
                        website = baseUrl,
                    )
                }
            }

            if (repoItem.signingKeyFingerprint.isNotBlank()) {
                saveTrustedSignatures(loadTrustedSignatures() + repoItem.signingKeyFingerprint)
            }

            val canonicalKey = baseUrl.lowercase()
            updateBackupMeta { it.copy(deletedRepos = it.deletedRepos - canonicalKey) }

            val updated = existing + repoItem
            saveReposToDisk(updated)
            refreshAvailableExtensions()
            repoItem
        }
    }

    suspend fun setRepositoryEnabled(baseUrl: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val updated = _reposFlow.value.map { repo ->
            if (repo.baseUrl.equals(baseUrl, ignoreCase = true)) {
                repo.copy(enabled = enabled, addedTimeMs = now)
            } else repo
        }
        saveReposToDisk(updated)
        refreshAvailableExtensions()
    }

    suspend fun removeRepository(baseUrl: String) = withContext(Dispatchers.IO) {
        val canonicalKey = (normalizeRepoBaseUrl(baseUrl) ?: baseUrl).lowercase()
        updateBackupMeta { it.copy(deletedRepos = it.deletedRepos + (canonicalKey to System.currentTimeMillis())) }
        val updated = _reposFlow.value.filterNot { it.baseUrl.equals(baseUrl, ignoreCase = true) }
        saveReposToDisk(updated)
        _availableFlow.value = _availableFlow.value.filterNot { it.repoUrl.equals(baseUrl, ignoreCase = true) }
        updateInstalledUpdateFlags()
        com.inkflow.reader.sync.CloudSyncCoordinator.getInstance(appContext)
            .enqueueAutoSyncIfConfigured(fullBookFiles = true)
    }

    suspend fun refreshAvailableExtensions(): Result<List<AvailableExtension>> = withContext(Dispatchers.IO) {
        runCatching {
            val repos = _reposFlow.value.filter { it.enabled }
            if (repos.isEmpty()) {
                _availableFlow.value = emptyList()
                updateInstalledUpdateFlags()
                return@runCatching emptyList()
            }
            val fetched = coroutineScope {
                repos.map { repo ->
                    async {
                        runCatching {
                            fetchProtobufExtensions(repo.baseUrl)?.takeIf { it.isNotEmpty() }
                                ?: fetchJsonExtensions(repo.baseUrl)
                        }.getOrDefault(emptyList())
                    }
                }.awaitAll().flatten()
            }
            val deduplicated = fetched
                .groupBy { it.pkgName }
                .mapNotNull { (_, group) -> group.maxByOrNull { it.versionCode } }
                .sortedBy { it.name.lowercase() }
            _availableFlow.value = deduplicated
            updateInstalledUpdateFlags()
            deduplicated
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun fetchProtobufIndexRaw(repoBaseUrl: String): ExtensionIndexDto? {
        return runCatching {
            val response = network.client.newCall(GET("$repoBaseUrl/index.pb")).awaitSuccess()
            response.body.source().decompressIfGzipped().use { src ->
                protoBuf.decodeFromByteArray<ExtensionIndexDto>(src.readByteArray())
            }
        }.getOrNull()
    }

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun fetchProtobufExtensions(repoBaseUrl: String): List<AvailableExtension>? {
        val dto = fetchProtobufIndexRaw(repoBaseUrl) ?: return null
        if (dto.signingKey.isNotBlank()) {
            saveTrustedSignatures(loadTrustedSignatures() + dto.signingKey.lowercase().replace(":", ""))
        }
        val list = dto.extensionList?.extensions ?: return null
        return list.mapNotNull { ext ->
            val libVer = ext.extensionLib.toDoubleOrNull()
                ?: ext.versionName.substringBeforeLast('.').toDoubleOrNull()
                ?: return@mapNotNull null
            if (libVer < LIB_VERSION_MIN || libVer > LIB_VERSION_MAX) return@mapNotNull null
            val res = ext.resources ?: return@mapNotNull null
            val rawApkUrl = res.apkUrl
            val apkName = rawApkUrl.substringAfterLast('/')
            if (apkName.isBlank()) return@mapNotNull null
            val resolvedApkUrl = when {
                rawApkUrl.startsWith("http://") || rawApkUrl.startsWith("https://") -> rawApkUrl
                else -> "$repoBaseUrl/${rawApkUrl.trimStart('/')}"
            }
            val rawIconUrl = res.iconUrl
            val resolvedIconUrl = when {
                rawIconUrl.startsWith("http://") || rawIconUrl.startsWith("https://") -> rawIconUrl
                rawIconUrl.isNotBlank() -> "$repoBaseUrl/${rawIconUrl.trimStart('/')}"
                else -> "$repoBaseUrl/icon/${ext.packageName}.png"
            }
            val langs = ext.sources.map { it.language }.filter { it.isNotBlank() }.toSet()
            AvailableExtension(
                name = ext.name.removePrefix("Tachiyomi: ").trim(),
                pkgName = ext.packageName,
                versionName = ext.versionName,
                versionCode = ext.versionCode,
                libVersion = libVer,
                lang = if (langs.size == 1) langs.first() else "all",
                isNsfw = ext.contentWarning >= ExtensionIndexDto.ContentWarning.MIXED,
                apkName = apkName,
                apkUrl = resolvedApkUrl,
                iconUrl = resolvedIconUrl,
                repoUrl = repoBaseUrl,
                sources = ext.sources.map { s ->
                    AvailableExtensionSource(
                        name = s.name,
                        id = s.id,
                        lang = s.language,
                        baseUrl = s.homeUrl,
                    )
                },
            )
        }
    }

    private suspend fun fetchJsonExtensions(repoBaseUrl: String): List<AvailableExtension> {
        val bodyStr = runCatching {
            network.client.newCall(GET("$repoBaseUrl/index.min.json")).awaitSuccess().body.use { it.string() }
        }.getOrElse {
            network.client.newCall(GET("$repoBaseUrl/index.json")).awaitSuccess().body.use { it.string() }
        }
        val items = json.decodeFromString<List<ExtensionJsonItemDto>>(bodyStr)
        return items.mapNotNull { item ->
            val libVer = item.version.substringBeforeLast('.').toDoubleOrNull() ?: return@mapNotNull null
            if (libVer < LIB_VERSION_MIN || libVer > LIB_VERSION_MAX) return@mapNotNull null
            if (item.pkg.isBlank() || item.apk.isBlank()) return@mapNotNull null
            AvailableExtension(
                name = item.name.removePrefix("Tachiyomi: ").trim(),
                pkgName = item.pkg,
                versionName = item.version,
                versionCode = item.code,
                libVersion = libVer,
                lang = item.lang.ifBlank { "all" },
                isNsfw = item.nsfw == 1,
                apkName = item.apk,
                apkUrl = "$repoBaseUrl/apk/${item.apk}",
                iconUrl = "$repoBaseUrl/icon/${item.pkg}.png",
                repoUrl = repoBaseUrl,
                sources = item.sources ?: emptyList(),
            )
        }
    }

    private fun BufferedSource.decompressIfGzipped(): BufferedSource {
        val isGzip = peek().use { peeked ->
            runCatching { (peeked.readShort().toInt() and 0xFFFF) == 0x1f8b }.getOrDefault(false)
        }
        return if (isGzip) gzip().buffer() else this
    }

    // ---------------- Installed Extensions ----------------

    suspend fun reloadInstalledExtensions(): List<InstalledExtension> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val loaded = scanAndLoadExtensionsInternal()
            _installedFlow.value = loaded
            loaded
        }
    }

    private fun updateInstalledUpdateFlags() {
        val availByPkg = _availableFlow.value.associateBy { it.pkgName }
        _installedFlow.value = _installedFlow.value.map { inst ->
            val avail = availByPkg[inst.pkgName]
            val hasUpdate = avail != null && (avail.versionCode > inst.versionCode || avail.libVersion > inst.libVersion)
            inst.copy(hasUpdate = hasUpdate)
        }
    }

    suspend fun installFromAvailable(ext: AvailableExtension): Result<InstalledExtension> = withContext(Dispatchers.IO) {
        runCatching {
            val tmpFile = File(appContext.cacheDir, "dl_${ext.pkgName}.apk")
            try {
                val resp = network.client.newCall(GET(ext.apkUrl)).awaitSuccess()
                resp.body.byteStream().use { input ->
                    FileOutputStream(tmpFile).use { output -> input.copyTo(output) }
                }
                // Auto-trust signature when installed from a user-configured repository
                val pkgInfo = appContext.packageManager.getPackageArchiveInfo(tmpFile.absolutePath, PACKAGE_FLAGS)
                    ?: throw IllegalArgumentException("下載的擴充套件 APK 無法解析")
                val sigs = getSignaturesSha256(pkgInfo)
                if (sigs.isNotEmpty()) {
                    saveTrustedSignatures(loadTrustedSignatures() + sigs)
                }
                installApkFileInternal(tmpFile)
            } finally {
                tmpFile.delete()
            }
            val now = System.currentTimeMillis()
            updateBackupMeta { meta ->
                meta.copy(
                    installedMeta = meta.installedMeta + (
                        ext.pkgName to InstalledExtensionMetaRecord(
                            pkgName = ext.pkgName,
                            repoUrl = ext.repoUrl,
                            updatedAtMs = now,
                        )
                        ),
                    uninstalledExtensions = meta.uninstalledExtensions - ext.pkgName,
                )
            }
            val reloaded = reloadInstalledExtensions()
            reloaded.firstOrNull { it.pkgName == ext.pkgName }
                ?: throw IllegalStateException("擴充套件安裝完成，但載入失敗")
        }
    }

    suspend fun installFromLocalUri(uri: Uri): Result<InstalledExtension> = withContext(Dispatchers.IO) {
        runCatching {
            val tmpFile = File(appContext.cacheDir, "local_import_${System.currentTimeMillis()}.apk")
            try {
                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tmpFile).use { output -> input.copyTo(output) }
                } ?: throw IllegalArgumentException("無法讀取所選的 APK 檔案")

                val pkgName = installApkFileInternal(tmpFile)
                val now = System.currentTimeMillis()
                updateBackupMeta { meta ->
                    meta.copy(
                        installedMeta = meta.installedMeta + (
                            pkgName to InstalledExtensionMetaRecord(
                                pkgName = pkgName,
                                repoUrl = "",
                                updatedAtMs = now,
                            )
                            ),
                        uninstalledExtensions = meta.uninstalledExtensions - pkgName,
                    )
                }
                val reloaded = reloadInstalledExtensions()
                reloaded.firstOrNull { it.pkgName == pkgName }
                    ?: throw IllegalStateException("已匯入 APK，但未偵測到有效的 Tachiyomi 擴充標記")
            } finally {
                tmpFile.delete()
            }
        }
    }

    suspend fun installSyncedApkFile(apkFile: File, repoUrl: String, trustSignature: Boolean, updatedAtMs: Long): Result<InstalledExtension> =
        withContext(Dispatchers.IO) {
            runCatching {
                val pkgInfo = appContext.packageManager.getPackageArchiveInfo(apkFile.absolutePath, PACKAGE_FLAGS)
                    ?.takeIf { isPackageAnExtension(it) }
                    ?: throw IllegalArgumentException("同步的擴充套件 APK 無法解析")
                val sigs = getSignaturesSha256(pkgInfo)
                if (trustSignature && sigs.isNotEmpty()) {
                    saveTrustedSignatures(loadTrustedSignatures() + sigs.map { it.lowercase() })
                }
                val pkgName = installApkFileInternal(apkFile)
                updateBackupMeta { meta ->
                    meta.copy(
                        installedMeta = meta.installedMeta + (
                            pkgName to InstalledExtensionMetaRecord(
                                pkgName = pkgName,
                                repoUrl = repoUrl,
                                updatedAtMs = updatedAtMs,
                            )
                            ),
                        uninstalledExtensions = meta.uninstalledExtensions - pkgName,
                    )
                }
                val reloaded = reloadInstalledExtensions()
                reloaded.firstOrNull { it.pkgName == pkgName }
                    ?: throw IllegalStateException("擴充套件還原完成，但載入失敗")
            }
        }

    private fun installApkFileInternal(apkFile: File): String {
        val pm = appContext.packageManager
        val pkgInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, PACKAGE_FLAGS)
            ?.takeIf { isPackageAnExtension(it) }
            ?: throw IllegalArgumentException("此檔案不是相容的 Tachiyomi / Mihon 擴充套件 APK")

        val sigs = getSignaturesSha256(pkgInfo)
        if (sigs.isEmpty()) {
            throw IllegalArgumentException("此擴充套件 APK 未簽署，無法載入")
        }

        val target = File(privateExtDir, "${pkgInfo.packageName}.$PRIVATE_EXT_SUFFIX")
        target.setWritable(true)
        apkFile.copyTo(target, overwrite = true)
        target.setReadOnly()
        return pkgInfo.packageName
    }

    suspend fun uninstallExtension(pkgName: String) = withContext(Dispatchers.IO) {
        val target = File(privateExtDir, "$pkgName.$PRIVATE_EXT_SUFFIX")
        if (target.exists()) {
            target.setWritable(true)
            target.delete()
        }
        val now = System.currentTimeMillis()
        updateBackupMeta { meta ->
            meta.copy(
                installedMeta = meta.installedMeta - pkgName,
                uninstalledExtensions = meta.uninstalledExtensions + (pkgName to now),
            )
        }
        reloadInstalledExtensions()
        com.inkflow.reader.sync.CloudSyncCoordinator.getInstance(appContext)
            .enqueueAutoSyncIfConfigured(fullBookFiles = true)
    }

    suspend fun trustExtensionSignature(signatureHash: String) = withContext(Dispatchers.IO) {
        if (signatureHash.isNotBlank()) {
            saveTrustedSignatures(loadTrustedSignatures() + signatureHash.lowercase())
            reloadInstalledExtensions()
        }
    }

    suspend fun revokeExtensionTrust(signatureHash: String) = withContext(Dispatchers.IO) {
        if (signatureHash.isNotBlank()) {
            saveTrustedSignatures(loadTrustedSignatures() - signatureHash.lowercase())
            reloadInstalledExtensions()
        }
    }

    fun findSourceById(sourceId: String): CatalogueSource? {
        val numericId = sourceId.toLongOrNull() ?: return null
        for (ext in _installedFlow.value) {
            if (!ext.isTrusted) continue
            for (src in ext.sources) {
                if (src.id == numericId && src is CatalogueSource) {
                    return src
                }
            }
        }
        return null
    }

    fun getAllTrustedCatalogueSources(): List<Pair<InstalledExtension, CatalogueSource>> {
        val showNsfw = _showNsfwFlow.value
        return _installedFlow.value
            .filter { it.isTrusted && (showNsfw || !it.isNsfw) }
            .flatMap { ext -> ext.catalogueSources.map { src -> ext to src } }
    }

    private suspend fun scanAndLoadExtensionsInternal(): List<InstalledExtension> = coroutineScope {
        val pm = appContext.packageManager
        val trusted = loadTrustedSignatures()
        val availByPkg = _availableFlow.value.associateBy { it.pkgName }

        val sharedCandidates = runCatching {
            val installedPkgs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(PACKAGE_FLAGS.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(PACKAGE_FLAGS)
            }
            installedPkgs.filter { isPackageAnExtension(it) }.map { it to true }
        }.getOrDefault(emptyList())

        val privateCandidates = privateExtDir.listFiles()
            ?.filter { it.isFile && it.extension == PRIVATE_EXT_SUFFIX }
            ?.mapNotNull { file ->
                file.setReadOnly()
                val path = file.absolutePath
                pm.getPackageArchiveInfo(path, PACKAGE_FLAGS)
                    ?.takeIf { isPackageAnExtension(it) }
                    ?.also { info -> info.applicationInfo?.fixBasePaths(path) }
                    ?.let { it to false }
            }
            .orEmpty()

        val mergedByPkg = LinkedHashMap<String, Pair<PackageInfo, Boolean>>()
        for (cand in (sharedCandidates + privateCandidates)) {
            val pkg = cand.first.packageName
            val prev = mergedByPkg[pkg]
            if (prev == null ||
                PackageInfoCompat.getLongVersionCode(cand.first) >= PackageInfoCompat.getLongVersionCode(prev.first)
            ) {
                mergedByPkg[pkg] = cand
            }
        }

        mergedByPkg.values.map { (pkgInfo, isShared) ->
            async {
                loadSingleExtensionPackage(pm, pkgInfo, isShared, trusted, availByPkg[pkgInfo.packageName])
            }
        }.awaitAll().filterNotNull().sortedBy { it.name.lowercase() }
    }

    private fun loadSingleExtensionPackage(
        pm: PackageManager,
        pkgInfo: PackageInfo,
        isShared: Boolean,
        trustedSigs: Set<String>,
        avail: AvailableExtension?,
    ): InstalledExtension? {
        val appInfo = pkgInfo.applicationInfo ?: return null
        val metaData = appInfo.metaData ?: return null
        val pkgName = pkgInfo.packageName
        val versionName = pkgInfo.versionName?.takeIf { it.isNotBlank() } ?: return null
        val versionCode = PackageInfoCompat.getLongVersionCode(pkgInfo)

        val libVersion = metaData.get(METADATA_EXTENSION_LIB)?.toString()?.toDoubleOrNull()
            ?: versionName.substringBeforeLast('.').toDoubleOrNull()
            ?: return null
        if (libVersion < LIB_VERSION_MIN || libVersion > LIB_VERSION_MAX) return null

        val extName = (metaData.getString(METADATA_NAME)
            ?: runCatching { pm.getApplicationLabel(appInfo).toString() }.getOrDefault(pkgName))
            .removePrefix("Tachiyomi: ")
            .trim()

        val sigs = getSignaturesSha256(pkgInfo)
        if (sigs.isEmpty()) return null
        val primarySig = sigs.last()
        val isTrusted = sigs.any { it.lowercase() in trustedSigs }

        val contentWarning = metaData.get(METADATA_CONTENT_WARNING)?.toString()?.toIntOrNull() ?: 0
        val isNsfw = contentWarning > 0 || metaData.getInt(METADATA_NSFW, 0) == 1
        val icon = runCatching { appInfo.loadIcon(pm) }.getOrNull()
        val hasUpdate = avail != null && (avail.versionCode > versionCode || avail.libVersion > libVersion)

        if (!isTrusted) {
            return InstalledExtension(
                name = extName,
                pkgName = pkgName,
                versionName = versionName,
                versionCode = versionCode,
                libVersion = libVersion,
                lang = avail?.lang ?: "all",
                isNsfw = isNsfw,
                isTrusted = false,
                signatureHash = primarySig,
                isSharedSystemApk = isShared,
                icon = icon,
                sources = emptyList(),
                hasUpdate = hasUpdate,
            )
        }

        val sourceClassSpec = metaData.getString(METADATA_SOURCE_CLASS)?.takeIf { it.isNotBlank() } ?: return null
        val sources = runCatching {
            val loader = ChildFirstPathClassLoader(
                appInfo.sourceDir,
                appInfo.nativeLibraryDir,
                appContext.classLoader,
            )
            sourceClassSpec.split(";")
                .map { raw ->
                    val trimmed = raw.trim()
                    if (trimmed.startsWith(".")) pkgName + trimmed else trimmed
                }
                .filter { it.isNotBlank() }
                .flatMap { fqcn ->
                    when (val instance = Class.forName(fqcn, false, loader).getDeclaredConstructor().newInstance()) {
                        is Source -> listOf(instance)
                        is SourceFactory -> instance.createSources()
                        else -> emptyList()
                    }
                }
        }.getOrElse { return null }

        val langs = sources.filterIsInstance<CatalogueSource>().map { it.lang }.filter { it.isNotBlank() }.toSet()
        val resolvedLang = when (langs.size) {
            0 -> "all"
            1 -> langs.first()
            else -> "all"
        }

        return InstalledExtension(
            name = extName,
            pkgName = pkgName,
            versionName = versionName,
            versionCode = versionCode,
            libVersion = libVersion,
            lang = resolvedLang,
            isNsfw = isNsfw,
            isTrusted = true,
            signatureHash = primarySig,
            isSharedSystemApk = isShared,
            icon = icon,
            sources = sources,
            hasUpdate = hasUpdate,
        )
    }

    private fun isPackageAnExtension(pkgInfo: PackageInfo): Boolean =
        pkgInfo.reqFeatures.orEmpty().any { it.name == EXTENSION_FEATURE }

    private fun getSignaturesSha256(pkgInfo: PackageInfo): List<String> {
        val rawSigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = pkgInfo.signingInfo ?: return emptyList()
            if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.signatures
        } ?: return emptyList()

        return rawSigs.map { sig ->
            MessageDigest.getInstance("SHA-256")
                .digest(sig.toByteArray())
                .joinToString("") { "%02x".format(it) }
        }
    }

    private fun ApplicationInfo.fixBasePaths(apkPath: String) {
        if (sourceDir == null) sourceDir = apkPath
        if (publicSourceDir == null) publicSourceDir = apkPath
    }

    // ---------------- Source Preferences ----------------

    @SuppressLint("RestrictedApi")
    fun loadSourcePreferenceItems(source: ConfigurableSource): List<SourcePreferenceItem> {
        return runCatching {
            val themedCtx = ContextThemeWrapper(
                appContext,
                androidx.appcompat.R.style.Theme_AppCompat_DayNight_NoActionBar
            ).apply {
                theme.applyStyle(androidx.preference.R.style.PreferenceThemeOverlay, true)
            }
            val manager = PreferenceManager(themedCtx)
            manager.sharedPreferencesName = "source_${source.id}"
            val screen = manager.createPreferenceScreen(themedCtx)
            source.setupPreferenceScreen(screen)
            val sp = source.sourcePreferences()
            val allMap = sp.all

            val result = mutableListOf<SourcePreferenceItem>()
            fun collectGroup(group: PreferenceGroup) {
                for (i in 0 until group.preferenceCount) {
                    val pref = group.getPreference(i)
                    if (pref is PreferenceGroup) {
                        collectGroup(pref)
                        continue
                    }
                    val key = pref.key?.takeIf { it.isNotBlank() } ?: continue
                    val title = pref.title?.toString().orEmpty().ifBlank { key }
                    val summary = pref.summary?.toString().orEmpty()
                    when (pref) {
                        is SwitchPreferenceCompat -> {
                            val current = (allMap[key] as? Boolean) ?: pref.isChecked
                            result.add(
                                SourcePreferenceItem.SwitchPref(
                                    key = key,
                                    title = title,
                                    summary = summary,
                                    checked = current,
                                    isCheckBox = false,
                                )
                            )
                        }
                        is CheckBoxPreference -> {
                            val current = (allMap[key] as? Boolean) ?: pref.isChecked
                            result.add(
                                SourcePreferenceItem.SwitchPref(
                                    key = key,
                                    title = title,
                                    summary = summary,
                                    checked = current,
                                    isCheckBox = true,
                                )
                            )
                        }
                        is ListPreference -> {
                            val entries = pref.entries?.map { it.toString() }.orEmpty()
                            val values = pref.entryValues?.map { it.toString() }.orEmpty()
                            val current = (allMap[key] as? String) ?: pref.value.orEmpty()
                            result.add(
                                SourcePreferenceItem.ListPref(
                                    key = key,
                                    title = title,
                                    summary = summary,
                                    entries = entries,
                                    entryValues = values,
                                    currentValue = current,
                                )
                            )
                        }
                        is MultiSelectListPreference -> {
                            val entries = pref.entries?.map { it.toString() }.orEmpty()
                            val values = pref.entryValues?.map { it.toString() }.orEmpty()
                            @Suppress("UNCHECKED_CAST")
                            val current = (allMap[key] as? Set<String>) ?: pref.values.orEmpty()
                            result.add(
                                SourcePreferenceItem.MultiSelectPref(
                                    key = key,
                                    title = title,
                                    summary = summary,
                                    entries = entries,
                                    entryValues = values,
                                    selectedValues = current,
                                )
                            )
                        }
                        is EditTextPreference -> {
                            val current = (allMap[key] as? String) ?: pref.text.orEmpty()
                            result.add(
                                SourcePreferenceItem.EditTextPref(
                                    key = key,
                                    title = title,
                                    summary = summary,
                                    dialogTitle = pref.dialogTitle?.toString().orEmpty().ifBlank { title },
                                    currentText = current,
                                )
                            )
                        }
                    }
                }
            }
            collectGroup(screen)
            result
        }.getOrDefault(emptyList())
    }

    suspend fun updateSourcePreference(source: ConfigurableSource, key: String, newValue: Any) {
        val sp = source.sourcePreferences()
        val editor = sp.edit()
        when (newValue) {
            is Boolean -> editor.putBoolean(key, newValue)
            is String -> editor.putString(key, newValue)
            is Set<*> -> {
                @Suppress("UNCHECKED_CAST")
                editor.putStringSet(key, newValue as Set<String>)
            }
        }
        editor.commit()
        val srcId = (source as? Source)?.id
        if (srcId != null) {
            val prefName = "source_$srcId"
            updateBackupMeta { meta ->
                meta.copy(sourcePrefTimestamps = meta.sourcePrefTimestamps + (prefName to System.currentTimeMillis()))
            }
        }
        // Reload extension instances so sources reading preferences in init/lazy pick up the new value
        reloadInstalledExtensions()
    }

    // ---------------- Cover & Page Image Loading + CBZ Chapter Download ----------------

    suspend fun fetchImageBytesForUrl(sourceId: String?, imageUrl: String): ByteArray? = withContext(Dispatchers.IO) {
        if (imageUrl.isBlank()) return@withContext null
        val cacheKey = MessageDigest.getInstance("SHA-256")
            .digest("${sourceId.orEmpty()}|$imageUrl".toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(32)
        val diskFile = File(coverDiskCacheDir, "$cacheKey.img")
        if (diskFile.exists() && diskFile.length() > 0L) {
            return@withContext runCatching { diskFile.readBytes() }.getOrNull()
        }

        val src = sourceId?.let { findSourceById(it) }
        val httpSrc = src as? HttpSource
        val client = httpSrc?.client ?: network.client
        val headers = httpSrc?.headers ?: Headers.Builder().build()

        runCatching {
            val resp = client.newCall(GET(imageUrl, headers)).awaitSuccess()
            val bytes = resp.body.use { it.bytes() }
            if (bytes.isNotEmpty()) {
                runCatching { diskFile.writeBytes(bytes) }
            }
            bytes
        }.getOrNull()
    }

    suspend fun fetchCoverBitmap(sourceId: String?, imageUrl: String?, maxDimensionPx: Int = 720): Bitmap? =
        withContext(Dispatchers.IO) {
            if (imageUrl.isNullOrBlank()) return@withContext null
            val memKey = "${sourceId.orEmpty()}|$imageUrl|$maxDimensionPx"
            bitmapMemCache.get(memKey)?.let { return@withContext it }

            val bytes = fetchImageBytesForUrl(sourceId, imageUrl) ?: return@withContext null
            decodeSampledBitmap(bytes, maxDimensionPx)?.also { bmp ->
                bitmapMemCache.put(memKey, bmp)
            }
        }

    suspend fun fetchPageBytes(source: CatalogueSource, page: Page): ByteArray = withContext(Dispatchers.IO) {
        val httpSource = source as? HttpSource
        if (page.imageUrl.isNullOrBlank() && httpSource != null) {
            page.imageUrl = httpSource.getImageUrl(page)
        }
        val imgUrl = page.imageUrl?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("無法取得第 ${page.number} 頁圖片網址")

        if (httpSource != null) {
            httpSource.getImage(page).body.use { it.bytes() }
        } else {
            network.client.newCall(GET(imgUrl)).awaitSuccess().body.use { it.bytes() }
        }
    }

    suspend fun fetchPageBitmap(source: CatalogueSource, page: Page, maxDimensionPx: Int = 2400): Bitmap? =
        withContext(Dispatchers.IO) {
            val memKey = "page|${source.id}|${page.index}|${page.url}|${page.imageUrl}"
            bitmapMemCache.get(memKey)?.let { return@withContext it }
            val bytes = fetchPageBytes(source, page)
            decodeSampledBitmap(bytes, maxDimensionPx)?.also { bmp ->
                bitmapMemCache.put(memKey, bmp)
            }
        }

    private fun decodeSampledBitmap(bytes: ByteArray, maxDimensionPx: Int): Bitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDimensionPx || bounds.outHeight / sample > maxDimensionPx) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    suspend fun downloadChapterAsLocalCbz(
        repository: AppRepository,
        work: OnlineWorkRecord,
        chapter: OnlineChapterRecord,
        onProgress: suspend (Int, Int) -> Unit,
    ): Result<BookItem> = withContext(Dispatchers.IO) {
        runCatching {
            val source = findSourceById(work.sourceId)
                ?: throw IllegalStateException("找不到來源「${work.sourceName}」，請先安裝並信任對應擴充套件")
            val pages = source.getPageList(chapter.toSChapter())
            if (pages.isEmpty()) throw IllegalStateException("此章節沒有可下載的頁面")

            val bookId = java.util.UUID.randomUUID().toString()
            val cbzFile = File(repository.getBooksDir(), "$bookId.cbz")
            var firstPageBytes: ByteArray? = null

            try {
                ZipOutputStream(FileOutputStream(cbzFile)).use { zos ->
                    pages.forEachIndexed { idx, page ->
                        onProgress(idx + 1, pages.size)
                        val bytes = fetchPageBytes(source, page)
                        if (idx == 0) firstPageBytes = bytes
                        val ext = guessImageExt(bytes)
                        val entryName = "%04d.%s".format(idx + 1, ext)
                        zos.putNextEntry(ZipEntry(entryName))
                        zos.write(bytes)
                        zos.closeEntry()
                    }
                }

                val coverBytes = work.thumbnailUrl?.let { fetchImageBytesForUrl(work.sourceId, it) } ?: firstPageBytes
                var coverPath: String? = null
                if (coverBytes != null && coverBytes.isNotEmpty()) {
                    val coverFile = File(repository.getCoversDir(), "$bookId.img")
                    coverFile.writeBytes(coverBytes)
                    coverPath = coverFile.absolutePath
                }

                val safeTitle = "${work.title} - ${chapter.name}"
                val newBook = BookItem(
                    id = bookId,
                    title = safeTitle,
                    author = work.author?.takeIf { it.isNotBlank() } ?: work.sourceName,
                    format = BookFormat.CBZ,
                    contentType = BookContentType.COMIC,
                    localPath = cbzFile.absolutePath,
                    coverPath = coverPath,
                    tags = repository.sanitizeTags(work.tags),
                    folderPath = com.inkflow.reader.model.FolderPaths.normalize(work.folderPath),
                    addedTime = System.currentTimeMillis(),
                    lastReadTime = System.currentTimeMillis(),
                    sourceFileName = "${safeTitle.replace(Regex("[\\\\/:*?\"<>|]"), "_")}.cbz",
                    fileSizeBytes = cbzFile.length(),
                    contentHash = repository.computeFastFingerprint(cbzFile),
                )
                val allBooks = repository.loadBooks().toMutableList()
                allBooks.add(0, newBook)
                repository.saveBooks(allBooks)
                newBook
            } catch (e: Throwable) {
                cbzFile.delete()
                throw e
            }
        }
    }

    private fun guessImageExt(bytes: ByteArray): String {
        if (bytes.size >= 12) {
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) return "jpg"
            if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte()) return "png"
            if (bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte()) return "gif"
            if (bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() &&
                bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte()
            ) return "webp"
        }
        return "jpg"
    }

    // ---------------- Extensions, Repositories & Source Browse Backup / Sync ----------------

    fun getLocalExtensionApkFiles(): Map<String, File> {
        return privateExtDir.listFiles()
            ?.filter { it.isFile && it.extension == PRIVATE_EXT_SUFFIX && it.length() > 0L }
            ?.associate { it.nameWithoutExtension to it }
            .orEmpty()
    }

    private fun collectAllSourcePreferencesJson(meta: ExtensionBackupMeta): JSONObject {
        val result = JSONObject()
        val sharedPrefsDir = File(appContext.applicationInfo.dataDir, "shared_prefs")
        val prefNames = sharedPrefsDir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("source_") && it.name.endsWith(".xml") }
            ?.map { it.name.removeSuffix(".xml") }
            .orEmpty()

        for (prefName in prefNames) {
            if (!prefName.removePrefix("source_").all { it.isDigit() }) continue
            val sp = appContext.getSharedPreferences(prefName, Context.MODE_PRIVATE)
            val all = sp.all
            if (all.isEmpty()) continue
            val entriesArr = JSONArray()
            for ((k, v) in all) {
                if (k.isNullOrBlank() || v == null) continue
                when (v) {
                    is Boolean -> entriesArr.put(JSONObject().put("key", k).put("type", "boolean").put("value", v))
                    is Int -> entriesArr.put(JSONObject().put("key", k).put("type", "int").put("value", v))
                    is Long -> entriesArr.put(JSONObject().put("key", k).put("type", "long").put("value", v))
                    is Float -> entriesArr.put(JSONObject().put("key", k).put("type", "float").put("value", v.toDouble()))
                    is String -> entriesArr.put(JSONObject().put("key", k).put("type", "string").put("value", v))
                    is Set<*> -> {
                        val arr = JSONArray()
                        v.filterIsInstance<String>().sorted().forEach { arr.put(it) }
                        entriesArr.put(JSONObject().put("key", k).put("type", "stringSet").put("value", arr))
                    }
                }
            }
            if (entriesArr.length() > 0) {
                val ts = meta.sourcePrefTimestamps[prefName]
                    ?: File(sharedPrefsDir, "$prefName.xml").lastModified().coerceAtLeast(1L)
                result.put(
                    prefName,
                    JSONObject()
                        .put("updatedAtMs", ts)
                        .put("entries", entriesArr)
                )
            }
        }
        return result
    }

    private fun applySourcePreferencesFromJson(prefName: String, entriesArr: JSONArray) {
        if (!prefName.startsWith("source_") || !prefName.removePrefix("source_").all { it.isDigit() }) return
        val editor = appContext.getSharedPreferences(prefName, Context.MODE_PRIVATE).edit()
        for (i in 0 until entriesArr.length()) {
            val item = entriesArr.optJSONObject(i) ?: continue
            val k = item.optString("key").trim()
            val type = item.optString("type").trim()
            if (k.isEmpty() || !item.has("value")) continue
            when (type) {
                "boolean" -> editor.putBoolean(k, item.optBoolean("value"))
                "int" -> editor.putInt(k, item.optInt("value"))
                "long" -> editor.putLong(k, item.optLong("value"))
                "float" -> editor.putFloat(k, item.optDouble("value", 0.0).toFloat())
                "string" -> editor.putString(k, item.optString("value"))
                "stringSet" -> {
                    val vArr = item.optJSONArray("value")
                    if (vArr != null) {
                        val set = (0 until vArr.length()).map { idx -> vArr.optString(idx) }.toSet()
                        editor.putStringSet(k, set)
                    }
                }
            }
        }
        editor.commit()
    }

    suspend fun exportBackupJson(): JSONObject = withContext(Dispatchers.IO) {
        val installed = _installedFlow.value.ifEmpty { reloadInstalledExtensions() }
        val repos = _reposFlow.value
        val trusted = loadTrustedSignatures()
        val meta = loadBackupMeta()
        val availByPkg = _availableFlow.value.associateBy { it.pkgName }

        val reposArr = JSONArray()
        for (r in repos) {
            reposArr.put(
                JSONObject()
                    .put("baseUrl", r.baseUrl)
                    .put("indexUrl", "${r.baseUrl}/index.min.json")
                    .put("name", r.name)
                    .put("website", r.website)
                    .put("signingKeyFingerprint", r.signingKeyFingerprint)
                    .put("enabled", r.enabled)
                    .put("updatedAtMs", r.addedTimeMs)
            )
        }

        val deletedReposObj = JSONObject()
        meta.deletedRepos.forEach { (k, v) -> deletedReposObj.put(k, v) }

        val installedArr = JSONArray()
        for (ext in installed) {
            val m = meta.installedMeta[ext.pkgName]
            val repoUrl = m?.repoUrl?.ifBlank { availByPkg[ext.pkgName]?.repoUrl.orEmpty() }
                ?: availByPkg[ext.pkgName]?.repoUrl.orEmpty()
            val ts = m?.updatedAtMs
                ?: File(privateExtDir, "${ext.pkgName}.$PRIVATE_EXT_SUFFIX").takeIf { it.exists() }?.lastModified()
                ?: 1L
            installedArr.put(
                JSONObject()
                    .put("pkgName", ext.pkgName)
                    .put("name", ext.name)
                    .put("versionName", ext.versionName)
                    .put("versionCode", ext.versionCode)
                    .put("repoUrl", repoUrl)
                    .put("signatureHash", ext.signatureHash)
                    .put("isTrusted", ext.isTrusted)
                    .put("updatedAtMs", ts)
            )
        }

        val uninstalledObj = JSONObject()
        meta.uninstalledExtensions.forEach { (k, v) -> uninstalledObj.put(k, v) }

        val trustedArr = JSONArray()
        trusted.sorted().forEach { trustedArr.put(it) }

        val pinnedObj = JSONObject()
        meta.pinnedSources.forEach { (k, v) -> pinnedObj.put(k, v) }
        val unpinnedObj = JSONObject()
        meta.unpinnedSources.forEach { (k, v) -> unpinnedObj.put(k, v) }

        val sourceBrowseObj = JSONObject()
            .put("showNsfw", _showNsfwFlow.value)
            .put("showNsfwUpdatedAtMs", meta.showNsfwUpdatedAtMs)
            .put("customUserAgent", network.customUserAgentOverride)
            .put("customUserAgentUpdatedAtMs", network.customUserAgentUpdatedAtMs)
            .put("pinnedSources", pinnedObj)
            .put("unpinnedSources", unpinnedObj)
            .put("sourcePreferences", collectAllSourcePreferencesJson(meta))

        JSONObject()
            .put("repos", reposArr)
            .put("deletedRepos", deletedReposObj)
            .put("installedExtensions", installedArr)
            .put("uninstalledExtensions", uninstalledObj)
            .put("trustedSignatures", trustedArr)
            .put("sourceBrowse", sourceBrowseObj)
    }

    /**
     * Returns what must go to the cloud, and warnings. That is built from the files of this device, so this throws
     * [com.inkflow.reader.data.StateSaveException] if one cannot be saved.
     */
    suspend fun mergeAndApplySyncedExtensionsJson(
        remoteObj: JSONObject?,
        allowAutoInstallPackages: Boolean,
        downloadFallbackApk: suspend (String) -> File?,
        onProgress: suspend (String) -> Unit,
    ): Pair<JSONObject, List<String>> = withContext(Dispatchers.IO) {
        if (remoteObj == null) {
            return@withContext exportBackupJson() to emptyList()
        }

        val warnings = mutableListOf<String>()
        var installed = _installedFlow.value.ifEmpty { reloadInstalledExtensions() }
        val localMeta = loadBackupMeta()

        // 1. Merge Trusted Signatures
        val remoteTrusted = mutableSetOf<String>()
        remoteObj.optJSONArray("trustedSignatures")?.let { arr ->
            for (i in 0 until arr.length()) {
                val sig = arr.optString(i).trim().lowercase()
                if (sig.isNotBlank()) remoteTrusted.add(sig)
            }
        }
        val mergedTrusted = loadTrustedSignatures().map { it.lowercase() }.toSet() + remoteTrusted
        if (mergedTrusted.isNotEmpty()) {
            saveTrustedSignatures(mergedTrusted).getOrThrow()
        }

        // 2. Merge Repositories (Last-Write-Wins by canonical normalized baseUrl)
        val mergedDeletedRepos = localMeta.deletedRepos.toMutableMap()
        remoteObj.optJSONObject("deletedRepos")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val rawK = keys.next()
                val k = (normalizeRepoBaseUrl(rawK) ?: rawK.trim()).lowercase()
                val ts = obj.optLong(rawK, 0L)
                if (k.isNotEmpty() && ts > (mergedDeletedRepos[k] ?: 0L)) {
                    mergedDeletedRepos[k] = ts
                }
            }
        }

        val repoMap = LinkedHashMap<String, ExtensionRepoItem>()
        for (r in _reposFlow.value) {
            val key = (normalizeRepoBaseUrl(r.baseUrl) ?: r.baseUrl).lowercase()
            repoMap[key] = r
        }
        var reposChanged = false
        remoteObj.optJSONArray("repos")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val rawUrl = item.optString("baseUrl").ifBlank { item.optString("indexUrl") }
                val baseUrl = normalizeRepoBaseUrl(rawUrl) ?: continue
                val key = baseUrl.lowercase()
                val remoteTs = item.optLong("updatedAtMs", 1L)
                val remoteItem = ExtensionRepoItem(
                    baseUrl = baseUrl,
                    name = item.optString("name").ifBlank { runCatching { URI(baseUrl).host }.getOrNull() ?: baseUrl },
                    website = item.optString("website").ifBlank { baseUrl },
                    signingKeyFingerprint = item.optString("signingKeyFingerprint").lowercase().replace(":", ""),
                    enabled = item.optBoolean("enabled", true),
                    addedTimeMs = remoteTs,
                )
                if (remoteItem.signingKeyFingerprint.isNotBlank()) {
                    saveTrustedSignatures(loadTrustedSignatures() + remoteItem.signingKeyFingerprint).getOrThrow()
                }
                val localItem = repoMap[key]
                if (localItem == null || remoteTs > localItem.addedTimeMs) {
                    repoMap[key] = remoteItem
                    reposChanged = true
                }
            }
        }

        val finalRepos = repoMap.entries
            .filter { (key, repo) ->
                val delTs = mergedDeletedRepos[key] ?: 0L
                val keep = repo.addedTimeMs >= delTs
                if (!keep) reposChanged = true
                keep
            }
            .map { (key, repo) ->
                mergedDeletedRepos.remove(key)
                repo
            }

        if (reposChanged || finalRepos.size != _reposFlow.value.size) {
            val reposBefore = _reposFlow.value
            saveReposToDisk(finalRepos).onFailure {
                // Otherwise the next sync finds nothing changed and never saves them.
                _reposFlow.value = reposBefore
                throw it
            }
        }

        // 3. Merge Installed vs Uninstalled Extensions
        val mergedUninstalled = localMeta.uninstalledExtensions.toMutableMap()
        remoteObj.optJSONObject("uninstalledExtensions")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val pkg = keys.next().trim()
                val ts = obj.optLong(pkg, 0L)
                if (pkg.isNotEmpty() && ts > (mergedUninstalled[pkg] ?: 0L)) {
                    mergedUninstalled[pkg] = ts
                }
            }
        }

        data class DesiredExt(
            val pkgName: String,
            val name: String,
            val repoUrl: String,
            val signatureHash: String,
            val isTrusted: Boolean,
            val updatedAtMs: Long,
        )

        val desiredMap = LinkedHashMap<String, DesiredExt>()
        val mergedInstalledMeta = localMeta.installedMeta.toMutableMap()
        for (ext in installed) {
            val m = localMeta.installedMeta[ext.pkgName]
            val localTs = m?.updatedAtMs
                ?: File(privateExtDir, "${ext.pkgName}.$PRIVATE_EXT_SUFFIX").takeIf { it.exists() }?.lastModified()
                ?: 1L
            desiredMap[ext.pkgName] = DesiredExt(
                pkgName = ext.pkgName,
                name = ext.name,
                repoUrl = m?.repoUrl.orEmpty(),
                signatureHash = ext.signatureHash,
                isTrusted = ext.isTrusted,
                updatedAtMs = localTs,
            )
        }

        remoteObj.optJSONArray("installedExtensions")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val pkg = item.optString("pkgName").trim()
                if (pkg.isEmpty()) continue
                val remoteTs = item.optLong("updatedAtMs", 1L)
                val sig = item.optString("signatureHash").trim().lowercase()
                val trusted = item.optBoolean("isTrusted", true)
                if (trusted && sig.isNotEmpty()) {
                    saveTrustedSignatures(loadTrustedSignatures() + sig).getOrThrow()
                }
                val prev = desiredMap[pkg]
                if (prev == null || remoteTs >= prev.updatedAtMs) {
                    desiredMap[pkg] = DesiredExt(
                        pkgName = pkg,
                        name = item.optString("name", pkg),
                        repoUrl = item.optString("repoUrl").let { normalizeRepoBaseUrl(it) ?: it },
                        signatureHash = sig,
                        isTrusted = trusted,
                        updatedAtMs = remoteTs,
                    )
                }
            }
        }

        // Remove locally installed private extensions that were uninstalled more recently
        var uninstalledAny = false
        for ((pkg, ext) in desiredMap.toMap()) {
            val uninstTs = mergedUninstalled[pkg] ?: 0L
            if (uninstTs > ext.updatedAtMs) {
                desiredMap.remove(pkg)
                mergedInstalledMeta.remove(pkg)
                val localFile = File(privateExtDir, "$pkg.$PRIVATE_EXT_SUFFIX")
                if (localFile.exists()) {
                    localFile.setWritable(true)
                    localFile.delete()
                    uninstalledAny = true
                }
            } else {
                mergedUninstalled.remove(pkg)
                mergedInstalledMeta[pkg] = InstalledExtensionMetaRecord(
                    pkgName = pkg,
                    repoUrl = ext.repoUrl,
                    updatedAtMs = ext.updatedAtMs,
                )
            }
        }
        if (uninstalledAny) {
            installed = reloadInstalledExtensions()
        }

        val installedPkgSet = installed.map { it.pkgName }.toSet()
        val missingExtensions = desiredMap.values.filter { it.pkgName !in installedPkgSet }
        if (reposChanged || (allowAutoInstallPackages && missingExtensions.isNotEmpty())) {
            onProgress("正在同步擴充儲存庫索引…")
            refreshAvailableExtensions()
        }

        if (allowAutoInstallPackages && missingExtensions.isNotEmpty()) {
            val availByPkg = _availableFlow.value.associateBy { it.pkgName }
            for (missing in missingExtensions) {
                onProgress("正在還原擴充套件：${missing.name}…")
                val avail = availByPkg[missing.pkgName]
                var restored = false
                if (avail != null) {
                    restored = installFromAvailable(avail).isSuccess
                }
                if (!restored) {
                    val fallbackFile = downloadFallbackApk(missing.pkgName)
                    if (fallbackFile != null && fallbackFile.exists()) {
                        restored = installSyncedApkFile(
                            apkFile = fallbackFile,
                            repoUrl = missing.repoUrl,
                            trustSignature = missing.isTrusted,
                            updatedAtMs = missing.updatedAtMs,
                        ).isSuccess
                        fallbackFile.delete()
                    }
                }
                if (!restored) {
                    warnings.add("擴充套件「${missing.name}」暫時無法自動下載安裝")
                }
            }
        }

        // 4. Merge Source Browse settings (NSFW, Custom UA, Pinned Sources, Per-Source Preferences)
        var mergedShowNsfwTs = localMeta.showNsfwUpdatedAtMs
        val mergedPinned = localMeta.pinnedSources.toMutableMap()
        val mergedUnpinned = localMeta.unpinnedSources.toMutableMap()
        val mergedPrefTimestamps = localMeta.sourcePrefTimestamps.toMutableMap()
        var prefsApplied = false

        remoteObj.optJSONObject("sourceBrowse")?.let { sb ->
            val remoteNsfwTs = sb.optLong("showNsfwUpdatedAtMs", 0L)
            if (remoteNsfwTs > mergedShowNsfwTs && sb.has("showNsfw")) {
                val enabled = sb.optBoolean("showNsfw", true)
                prefs.edit().putBoolean(KEY_SHOW_NSFW, enabled).apply()
                _showNsfwFlow.value = enabled
                mergedShowNsfwTs = remoteNsfwTs
            }

            val remoteUaTs = sb.optLong("customUserAgentUpdatedAtMs", 0L)
            if (remoteUaTs > network.customUserAgentUpdatedAtMs && sb.has("customUserAgent")) {
                network.applySyncedCustomUserAgent(sb.optString("customUserAgent", ""), remoteUaTs)
            }

            sb.optJSONObject("pinnedSources")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val sid = keys.next().trim()
                    val ts = obj.optLong(sid, 0L)
                    if (sid.isNotEmpty() && ts > (mergedPinned[sid] ?: 0L)) {
                        mergedPinned[sid] = ts
                    }
                }
            }
            sb.optJSONObject("unpinnedSources")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val sid = keys.next().trim()
                    val ts = obj.optLong(sid, 0L)
                    if (sid.isNotEmpty() && ts > (mergedUnpinned[sid] ?: 0L)) {
                        mergedUnpinned[sid] = ts
                    }
                }
            }
            val allPinKeys = (mergedPinned.keys + mergedUnpinned.keys).toSet()
            for (sid in allPinKeys) {
                val pTs = mergedPinned[sid] ?: 0L
                val uTs = mergedUnpinned[sid] ?: 0L
                if (pTs >= uTs && pTs > 0L) {
                    mergedUnpinned.remove(sid)
                } else {
                    mergedPinned.remove(sid)
                }
            }

            sb.optJSONObject("sourcePreferences")?.let { spRoot ->
                val prefKeys = spRoot.keys()
                while (prefKeys.hasNext()) {
                    val prefName = prefKeys.next()
                    val prefObj = spRoot.optJSONObject(prefName) ?: continue
                    val remoteTs = prefObj.optLong("updatedAtMs", 1L)
                    val localTs = mergedPrefTimestamps[prefName] ?: 0L
                    val entries = prefObj.optJSONArray("entries")
                    if (entries != null && remoteTs > localTs) {
                        applySourcePreferencesFromJson(prefName, entries)
                        mergedPrefTimestamps[prefName] = remoteTs
                        prefsApplied = true
                    }
                }
            }
        }

        saveBackupMeta(
            ExtensionBackupMeta(
                deletedRepos = mergedDeletedRepos,
                installedMeta = mergedInstalledMeta,
                uninstalledExtensions = mergedUninstalled,
                pinnedSources = mergedPinned,
                unpinnedSources = mergedUnpinned,
                sourcePrefTimestamps = mergedPrefTimestamps,
                showNsfwUpdatedAtMs = mergedShowNsfwTs,
            )
        ).getOrThrow()

        if (prefsApplied || mergedTrusted != remoteTrusted) {
            reloadInstalledExtensions()
        }

        exportBackupJson() to warnings
    }
}
