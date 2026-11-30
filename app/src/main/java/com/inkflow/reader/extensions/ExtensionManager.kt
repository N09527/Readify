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

    private val bitmapMemCache = object : LruCache<String, Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    fun setShowNsfw(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_NSFW, enabled).apply()
        _showNsfwFlow.value = enabled
    }

    // ---------------- Repositories ----------------

    private fun loadReposFromDisk(): List<ExtensionRepoItem> {
        if (!reposFile.exists()) return emptyList()
        return runCatching {
            json.decodeFromString<List<ExtensionRepoItem>>(reposFile.readText())
        }.getOrDefault(emptyList())
    }

    private fun saveReposToDisk(repos: List<ExtensionRepoItem>) {
        runCatching {
            reposFile.writeText(json.encodeToString(repos))
        }
        _reposFlow.value = repos
    }

    private fun loadTrustedSignatures(): Set<String> {
        if (!trustedFile.exists()) return emptySet()
        return runCatching {
            json.decodeFromString<Set<String>>(trustedFile.readText())
        }.getOrDefault(emptySet())
    }

    private fun saveTrustedSignatures(sigs: Set<String>) {
        runCatching {
            trustedFile.writeText(json.encodeToString(sigs))
        }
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

            val updated = existing + repoItem
            saveReposToDisk(updated)
            refreshAvailableExtensions()
            repoItem
        }
    }

    suspend fun removeRepository(baseUrl: String) = withContext(Dispatchers.IO) {
        val updated = _reposFlow.value.filterNot { it.baseUrl == baseUrl }
        saveReposToDisk(updated)
        _availableFlow.value = _availableFlow.value.filterNot { it.repoUrl == baseUrl }
        updateInstalledUpdateFlags()
    }

    suspend fun refreshAvailableExtensions(): Result<List<AvailableExtension>> = withContext(Dispatchers.IO) {
        runCatching {
            val repos = _reposFlow.value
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
                val reloaded = reloadInstalledExtensions()
                reloaded.firstOrNull { it.pkgName == pkgName }
                    ?: throw IllegalStateException("已匯入 APK，但未偵測到有效的 Tachiyomi 擴充標記")
            } finally {
                tmpFile.delete()
            }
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
        reloadInstalledExtensions()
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
                    tags = repository.sanitizeTags(work.tags + listOf(work.sourceName)),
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
}
