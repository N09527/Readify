package com.inkflow.reader.extensions

import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.DesktopPaths
import com.inkflow.reader.data.SafeJsonFile
import com.inkflow.reader.model.BookItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ExtensionManager private constructor(
    private val dataDir: File = DesktopPaths.appDataDir
) {
    companion object {
        @Volatile
        private var instance: ExtensionManager? = null

        fun getInstance(dataDir: File = DesktopPaths.appDataDir): ExtensionManager {
            return instance ?: synchronized(this) {
                instance ?: ExtensionManager(dataDir).also { instance = it }
            }
        }
    }

    private val metaFile = File(dataDir, "extension_backup_meta.json")
    private val settingsFile = File(dataDir, "extension_settings.json")
    private val apkBackupDir = DesktopPaths.extensionApksDir

    val rpcClient = OneechanRpcClient(onToast = { msg -> _toastFlow.value = msg })
    private val json: Json get() = rpcClient.json

    private val apkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val _reposFlow = MutableStateFlow<List<ExtensionRepoItem>>(emptyList())
    val reposFlow: StateFlow<List<ExtensionRepoItem>> = _reposFlow.asStateFlow()

    private val _availableFlow = MutableStateFlow<List<AvailableExtension>>(emptyList())
    val availableFlow: StateFlow<List<AvailableExtension>> = _availableFlow.asStateFlow()

    private val _installedFlow = MutableStateFlow<List<InstalledExtension>>(emptyList())
    val installedFlow: StateFlow<List<InstalledExtension>> = _installedFlow.asStateFlow()

    private val _showNsfwFlow = MutableStateFlow(loadShowNsfw())
    val showNsfwFlow: StateFlow<Boolean> = _showNsfwFlow.asStateFlow()

    private val _pinnedSourcesFlow = MutableStateFlow(loadPinnedSourceIds())
    val pinnedSourcesFlow: StateFlow<Set<String>> = _pinnedSourcesFlow.asStateFlow()

    private val _customUserAgentFlow = MutableStateFlow(loadBackupMeta().customUserAgent)
    val customUserAgentFlow: StateFlow<String> = _customUserAgentFlow.asStateFlow()

    private val _toastFlow = MutableStateFlow<String?>(null)
    val toastFlow: StateFlow<String?> = _toastFlow.asStateFlow()

    fun consumeToast() {
        _toastFlow.value = null
    }

    private fun loadShowNsfw(): Boolean {
        if (!settingsFile.exists()) return true
        return runCatching { JSONObject(settingsFile.readText(Charsets.UTF_8)).optBoolean("showNsfw", true) }.getOrDefault(true)
    }

    private fun saveShowNsfwDisk(show: Boolean) = synchronized(settingsFile) {
        val obj = if (settingsFile.exists()) {
            runCatching { JSONObject(settingsFile.readText(Charsets.UTF_8)) }.getOrDefault(JSONObject())
        } else JSONObject()
        obj.put("showNsfw", show)
        SafeJsonFile.write(settingsFile, obj.toString(2))
    }

    fun loadBackupMeta(): ExtensionBackupMeta {
        if (!metaFile.exists()) return ExtensionBackupMeta()
        return runCatching {
            json.decodeFromString(ExtensionBackupMeta.serializer(), metaFile.readText(Charsets.UTF_8))
        }.getOrDefault(ExtensionBackupMeta())
    }

    /** Only [mergeAndApplySyncedExtensionsJson] checks the result. */
    private fun saveBackupMeta(meta: ExtensionBackupMeta): Result<Unit> {
        val saved = runCatching {
            SafeJsonFile.write(metaFile, json.encodeToString(ExtensionBackupMeta.serializer(), meta))
        }
        _pinnedSourcesFlow.value = meta.pinnedSources.keys
        _customUserAgentFlow.value = meta.customUserAgent
        return saved
    }

    private inline fun updateBackupMeta(transform: (ExtensionBackupMeta) -> ExtensionBackupMeta) {
        synchronized(metaFile) {
            saveBackupMeta(transform(loadBackupMeta()))
        }
    }

    private fun loadPinnedSourceIds(): Set<String> = loadBackupMeta().pinnedSources.keys

    fun setShowNsfw(enabled: Boolean) {
        saveShowNsfwDisk(enabled)
        _showNsfwFlow.value = enabled
        updateBackupMeta { it.copy(showNsfwUpdatedAtMs = System.currentTimeMillis()) }
    }

    fun togglePinSource(sourceId: String) {
        val now = System.currentTimeMillis()
        updateBackupMeta { meta ->
            if (sourceId in meta.pinnedSources) {
                meta.copy(
                    pinnedSources = meta.pinnedSources - sourceId,
                    unpinnedSources = meta.unpinnedSources + (sourceId to now),
                )
            } else {
                meta.copy(
                    pinnedSources = meta.pinnedSources + (sourceId to now),
                    unpinnedSources = meta.unpinnedSources - sourceId,
                )
            }
        }
    }

    suspend fun setCustomUserAgent(ua: String) {
        val clean = ua.trim()
        val now = System.currentTimeMillis()
        updateBackupMeta { it.copy(customUserAgent = clean, customUserAgentUpdatedAtMs = now) }
        if (rpcClient.isHostJarAvailable) {
            runCatching {
                rpcClient.callRaw("host.setUserAgent", buildJsonObject { put("userAgent", clean) })
            }
        }
    }

    suspend fun importWebsiteCookies(siteUrl: String, cookieHeader: String): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val uri = URI(siteUrl.trim())
            val host = uri.host?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("無效的網站網址：$siteUrl")
            val pairs = cookieHeader.split(';')
                .map { it.trim() }
                .filter { it.contains('=') }
                .mapNotNull { seg ->
                    val k = seg.substringBefore('=').trim()
                    val v = seg.substringAfter('=').trim()
                    if (k.isNotEmpty()) HostCookieDto(name = k, value = v, domain = host, path = "/", secure = siteUrl.startsWith("https", true)) else null
                }
            if (pairs.isEmpty()) throw IllegalArgumentException("未解析到任何有效 Cookie（格式範例：cf_clearance=xxx; session=yyy）")
            rpcClient.callRaw(
                "net.storeCookies",
                buildJsonObject {
                    put("url", siteUrl.trim())
                    put("cookies", json.encodeToJsonElement(ListSerializer(HostCookieDto.serializer()), pairs))
                }
            )
            pairs.size
        }
    }

    suspend fun clearAllCookies() {
        runCatching { rpcClient.callRaw("net.clearCookies") }
    }

    fun normalizeRepoBaseUrl(rawUrl: String): String? {
        var s = rawUrl.trim()
        if (s.isEmpty()) return null
        if (s.startsWith("tachiyomi://add-repo", true) || s.startsWith("mihon://add-repo", true)) {
            val q = s.substringAfter('?', "")
            val uParam = q.split('&').firstOrNull { it.startsWith("url=") }?.substringAfter('=')
            if (!uParam.isNullOrBlank()) {
                s = java.net.URLDecoder.decode(uParam, Charsets.UTF_8)
            }
        }
        s = s.trimEnd('/')
        for (suffix in listOf("/index.min.json", "/index.json", "/index.pb", "/repo.json")) {
            if (s.endsWith(suffix, ignoreCase = true)) {
                s = s.dropLast(suffix.length)
                break
            }
        }
        return s.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
    }

    private fun toRepoIndexUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.endsWith(".json", true) || trimmed.endsWith(".pb", true)) return trimmed
        val base = normalizeRepoBaseUrl(trimmed) ?: trimmed.trimEnd('/')
        return "$base/index.min.json"
    }

    // ---------------- Host State Reload & Operations ----------------

    suspend fun reloadAllState(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (!rpcClient.isHostJarAvailable) return@runCatching
            val ua = loadBackupMeta().customUserAgent
            rpcClient.ensureStarted(ua)
            reloadReposInternal()
            reloadAvailableInternal()
            reloadInstalledExtensions()
            Unit
        }
    }

    private suspend fun reloadReposInternal(): List<ExtensionRepoItem> {
        val raw = rpcClient.callRaw("repo.list")
        val dtos = json.decodeFromJsonElement(ListSerializer(HostRepoDto.serializer()), raw)
        val meta = loadBackupMeta()
        val mapped = dtos.map { dto ->
            val base = normalizeRepoBaseUrl(dto.indexUrl) ?: dto.indexUrl
            ExtensionRepoItem(
                baseUrl = base,
                indexUrl = dto.indexUrl,
                name = dto.name.ifBlank { base },
                shortName = dto.badgeLabel.takeIf { it.isNotBlank() },
                website = dto.website,
                signingKeyFingerprint = dto.signingKeyFingerprint.lowercase().replace(":", ""),
                enabled = dto.enabled,
                addedTimeMs = 1L
            )
        }
        _reposFlow.value = mapped
        return mapped
    }

    private suspend fun reloadAvailableInternal(): List<AvailableExtension> {
        val raw = rpcClient.callRaw(
            "ext.listAvailable",
            buildJsonObject { put("includeNsfw", true) }
        )
        val dtos = json.decodeFromJsonElement(ListSerializer(HostAvailableExtensionDto.serializer()), raw)
        val mapped = dtos.map { dto ->
            AvailableExtension(
                name = dto.name.removePrefix("Tachiyomi: ").trim(),
                pkgName = dto.pkgName,
                versionName = dto.versionName,
                versionCode = dto.versionCode,
                libVersion = dto.libVersion,
                lang = dto.lang,
                isNsfw = dto.contentWarning != "SAFE",
                apkUrl = dto.apkUrl,
                iconUrl = dto.iconUrl,
                repoUrl = normalizeRepoBaseUrl(dto.repoIndexUrl) ?: dto.repoIndexUrl,
                sources = dto.sources.map { s ->
                    AvailableExtensionSource(name = s.name, id = s.id, lang = s.lang, baseUrl = s.homeUrl)
                }
            )
        }
        _availableFlow.value = mapped
        return mapped
    }

    suspend fun reloadInstalledExtensions(): List<InstalledExtension> = withContext(Dispatchers.IO) {
        if (!rpcClient.isHostJarAvailable) return@withContext emptyList()
        runCatching {
            val raw = rpcClient.callRaw("ext.listInstalled")
            val dtos = json.decodeFromJsonElement(ListSerializer(HostInstalledExtensionDto.serializer()), raw)
            val mapped = dtos.map { it.toModel() }.sortedBy { it.name.lowercase() }
            _installedFlow.value = mapped
            mapped
        }.getOrDefault(_installedFlow.value)
    }

    private fun HostInstalledExtensionDto.toModel(): InstalledExtension = InstalledExtension(
        name = name.removePrefix("Tachiyomi: ").trim(),
        pkgName = pkgName,
        versionName = versionName,
        versionCode = versionCode,
        libVersion = libVersion,
        lang = lang,
        isNsfw = contentWarning != "SAFE",
        isTrusted = isTrusted,
        signatureHash = signatureHash.orEmpty().lowercase(),
        repoIndexUrl = repoIndexUrl,
        iconPath = iconPath,
        sources = sources.map { s ->
            DesktopCatalogueSource(
                id = s.id,
                name = s.name,
                lang = s.lang,
                pkgName = s.pkgName,
                baseUrl = s.baseUrl,
                supportsLatest = s.supportsLatest,
                isConfigurable = s.isConfigurable,
                isNsfw = s.contentWarning != "SAFE",
                iconPath = iconPath,
            )
        },
        hasUpdate = hasUpdate,
        isObsolete = isObsolete,
    )

    fun getAllTrustedCatalogueSources(): List<Pair<InstalledExtension, DesktopCatalogueSource>> {
        val showNsfw = _showNsfwFlow.value
        val pinned = _pinnedSourcesFlow.value
        return _installedFlow.value
            .filter { it.isTrusted && (showNsfw || !it.isNsfw) }
            .flatMap { ext -> ext.sources.map { src -> ext to src } }
            .sortedWith(
                compareByDescending<Pair<InstalledExtension, DesktopCatalogueSource>> { it.second.id in pinned }
                    .thenBy { it.second.name.lowercase() }
            )
    }

    fun findSourceById(sourceId: String): DesktopCatalogueSource? {
        for (ext in _installedFlow.value) {
            if (!ext.isTrusted) continue
            ext.sources.firstOrNull { it.id == sourceId }?.let { return it }
        }
        return null
    }

    suspend fun addRepository(rawUrl: String): Result<ExtensionRepoItem> = withContext(Dispatchers.IO) {
        runCatching {
            val indexUrl = toRepoIndexUrl(rawUrl)
            val base = normalizeRepoBaseUrl(rawUrl) ?: rawUrl.trim()
            rpcClient.callRaw("repo.add", buildJsonObject { put("url", indexUrl) })
            updateBackupMeta { meta -> meta.copy(deletedRepos = meta.deletedRepos - base.lowercase()) }
            refreshAvailableExtensions().getOrThrow()
            _reposFlow.value.firstOrNull { it.baseUrl.equals(base, true) || it.indexUrl.equals(indexUrl, true) }
                ?: ExtensionRepoItem(baseUrl = base, indexUrl = indexUrl, name = base)
        }
    }

    suspend fun removeRepository(repo: ExtensionRepoItem): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val targetUrl = repo.indexUrl.ifBlank { toRepoIndexUrl(repo.baseUrl) }
            rpcClient.callRaw("repo.remove", buildJsonObject { put("url", targetUrl) })
            val key = (normalizeRepoBaseUrl(repo.baseUrl) ?: repo.baseUrl).lowercase()
            updateBackupMeta { meta -> meta.copy(deletedRepos = meta.deletedRepos + (key to System.currentTimeMillis())) }
            reloadReposInternal()
            reloadAvailableInternal()
            com.inkflow.reader.sync.CloudSyncCoordinator.getInstance()
                .enqueueAutoSyncIfConfigured(fullBookFiles = true)
            Unit
        }
    }

    suspend fun setRepositoryEnabled(repo: ExtensionRepoItem, enabled: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val targetUrl = repo.indexUrl.ifBlank { toRepoIndexUrl(repo.baseUrl) }
            rpcClient.callRaw(
                "repo.setEnabled",
                buildJsonObject {
                    put("url", targetUrl)
                    put("enabled", enabled)
                }
            )
            reloadReposInternal()
            reloadAvailableInternal()
            Unit
        }
    }

    suspend fun refreshAvailableExtensions(): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val resRaw = rpcClient.callRaw("repo.refresh")
            val res = json.decodeFromJsonElement(HostRepoRefreshResult.serializer(), resRaw)
            reloadReposInternal()
            val avail = reloadAvailableInternal()
            reloadInstalledExtensions()
            res.extensionCount.takeIf { it > 0 } ?: avail.size
        }
    }

    suspend fun installFromAvailable(avail: AvailableExtension): Result<InstalledExtension> = withContext(Dispatchers.IO) {
        runCatching {
            val dto = rpcClient.launchAndAwaitJob {
                val r = rpcClient.callRaw(
                    "ext.install",
                    buildJsonObject {
                        put("pkgName", avail.pkgName)
                        if (avail.repoUrl.isNotBlank()) put("repoIndexUrl", toRepoIndexUrl(avail.repoUrl))
                    }
                )
                json.decodeFromJsonElement(HostJobDto.serializer(), r)
            }
            // Cache APK copy for cross-device backup/sync if downloadable
            cacheApkForBackupQuietly(avail.pkgName, avail.apkUrl)

            val now = System.currentTimeMillis()
            updateBackupMeta { meta ->
                meta.copy(
                    installedMeta = meta.installedMeta + (
                        avail.pkgName to InstalledExtensionMetaRecord(
                            pkgName = avail.pkgName,
                            repoUrl = avail.repoUrl,
                            updatedAtMs = now
                        )
                    ),
                    uninstalledExtensions = meta.uninstalledExtensions - avail.pkgName,
                )
            }
            reloadInstalledExtensions()
            dto.toModel()
        }
    }

    suspend fun updateInstalledExtension(pkgName: String): Result<InstalledExtension> = withContext(Dispatchers.IO) {
        runCatching {
            val dto = rpcClient.launchAndAwaitJob {
                val r = rpcClient.callRaw("ext.update", buildJsonObject { put("pkgName", pkgName) })
                json.decodeFromJsonElement(HostJobDto.serializer(), r)
            }
            _availableFlow.value.firstOrNull { it.pkgName == pkgName }?.let { avail ->
                cacheApkForBackupQuietly(pkgName, avail.apkUrl)
            }
            reloadInstalledExtensions()
            dto.toModel()
        }
    }

    suspend fun installLocalApkFile(
        apkFile: File,
        repoUrl: String = "",
        autoTrust: Boolean = true,
        updatedAtMs: Long = System.currentTimeMillis()
    ): Result<InstalledExtension> = withContext(Dispatchers.IO) {
        runCatching {
            val dto = rpcClient.launchAndAwaitJob {
                val r = rpcClient.callRaw("ext.installFile", buildJsonObject { put("path", apkFile.absolutePath) })
                json.decodeFromJsonElement(HostJobDto.serializer(), r)
            }
            val backupTarget = File(apkBackupDir, "${dto.pkgName}.apk")
            if (apkFile.absolutePath != backupTarget.absolutePath) {
                runCatching { apkFile.copyTo(backupTarget, overwrite = true) }
            }
            if (autoTrust && !dto.isTrusted && !dto.signatureHash.isNullOrBlank()) {
                rpcClient.callRaw(
                    "ext.trust",
                    buildJsonObject {
                        put("pkgName", dto.pkgName)
                        put("versionCode", dto.versionCode)
                        put("signatureHash", dto.signatureHash)
                    }
                )
            }
            updateBackupMeta { meta ->
                meta.copy(
                    installedMeta = meta.installedMeta + (
                        dto.pkgName to InstalledExtensionMetaRecord(
                            pkgName = dto.pkgName,
                            repoUrl = repoUrl,
                            updatedAtMs = updatedAtMs
                        )
                    ),
                    uninstalledExtensions = meta.uninstalledExtensions - dto.pkgName,
                )
            }
            val reloaded = reloadInstalledExtensions()
            reloaded.firstOrNull { it.pkgName == dto.pkgName } ?: dto.toModel()
        }
    }

    suspend fun trustExtension(ext: InstalledExtension): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (ext.signatureHash.isNotBlank()) {
                rpcClient.callRaw(
                    "ext.trust",
                    buildJsonObject {
                        put("pkgName", ext.pkgName)
                        put("versionCode", ext.versionCode)
                        put("signatureHash", ext.signatureHash)
                    }
                )
                reloadInstalledExtensions()
            }
        }
    }

    suspend fun uninstallExtension(pkgName: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            rpcClient.callRaw("ext.uninstall", buildJsonObject { put("pkgName", pkgName) })
            File(apkBackupDir, "$pkgName.apk").delete()
            val now = System.currentTimeMillis()
            updateBackupMeta { meta ->
                meta.copy(
                    installedMeta = meta.installedMeta - pkgName,
                    uninstalledExtensions = meta.uninstalledExtensions + (pkgName to now),
                )
            }
            reloadInstalledExtensions()
            com.inkflow.reader.sync.CloudSyncCoordinator.getInstance()
                .enqueueAutoSyncIfConfigured(fullBookFiles = true)
            Unit
        }
    }

    private fun cacheApkForBackupQuietly(pkgName: String, apkUrl: String) {
        if (apkUrl.isBlank()) return
        runCatching {
            val target = File(apkBackupDir, "$pkgName.apk")
            val req = Request.Builder().url(apkUrl).get().build()
            apkHttpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val tmp = File(apkBackupDir, "$pkgName.apk.part")
                    resp.body?.byteStream()?.use { input ->
                        FileOutputStream(tmp).use { out -> input.copyTo(out) }
                    }
                    if (tmp.exists() && tmp.length() > 0L) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                }
            }
        }
    }

    fun getLocalExtensionApkFiles(): Map<String, File> {
        return apkBackupDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("apk", true) && it.length() > 0L }
            ?.associate { it.nameWithoutExtension to it }
            .orEmpty()
    }

    // ---------------- Source Browse, Manga Details, Chapter Pages & Preferences ----------------

    suspend fun fetchPopular(sourceId: String, page: Int): Result<HostMangasPageDto> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = rpcClient.callRaw("source.popular", buildJsonObject {
                put("sourceId", sourceId)
                put("page", page)
            })
            json.decodeFromJsonElement(HostMangasPageDto.serializer(), raw)
        }
    }

    suspend fun fetchLatest(sourceId: String, page: Int): Result<HostMangasPageDto> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = rpcClient.callRaw("source.latest", buildJsonObject {
                put("sourceId", sourceId)
                put("page", page)
            })
            json.decodeFromJsonElement(HostMangasPageDto.serializer(), raw)
        }
    }

    suspend fun fetchSearch(
        sourceId: String,
        page: Int,
        query: String,
        filters: List<HostFilterDto>? = null
    ): Result<HostMangasPageDto> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = rpcClient.callRaw("source.search", buildJsonObject {
                put("sourceId", sourceId)
                put("page", page)
                put("query", query)
                if (filters != null) {
                    put("filters", json.encodeToJsonElement(ListSerializer(HostFilterDto.serializer()), filters))
                }
            })
            json.decodeFromJsonElement(HostMangasPageDto.serializer(), raw)
        }
    }

    suspend fun fetchFilters(sourceId: String): List<HostFilterDto> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = rpcClient.callRaw("source.filters", buildJsonObject { put("sourceId", sourceId) })
            json.decodeFromJsonElement(ListSerializer(HostFilterDto.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    suspend fun fetchWorkDetailsAndChapters(work: OnlineWorkRecord): Result<OnlineWorkRecord> = withContext(Dispatchers.IO) {
        runCatching {
            val mangaDto = HostMangaDto(
                url = work.workUrl,
                title = work.title,
                author = work.author,
                artist = work.artist,
                description = work.description,
                genre = work.genre,
                status = work.status,
                thumbnailUrl = work.thumbnailUrl,
                updateStrategy = work.updateStrategy,
                initialized = work.initialized,
                memo = runCatching { json.parseToJsonElement(work.memoJson).jsonObject }.getOrDefault(JsonObject(emptyMap()))
            )
            val raw = rpcClient.callRaw(
                "source.mangaUpdate",
                buildJsonObject {
                    put("sourceId", work.sourceId)
                    put("manga", json.encodeToJsonElement(HostMangaDto.serializer(), mangaDto))
                    put("fetchDetails", true)
                    put("fetchChapters", true)
                }
            )
            val update = json.decodeFromJsonElement(HostMangaUpdateDto.serializer(), raw)
            val m = update.manga
            val chapters = update.chapters.map { ch ->
                OnlineChapterRecord(
                    url = ch.url,
                    name = ch.name,
                    dateUpload = ch.dateUpload,
                    chapterNumber = ch.chapterNumber,
                    scanlator = ch.scanlator,
                    memoJson = ch.memo.toString()
                )
            }
            work.copy(
                title = m.title.ifBlank { work.title },
                author = m.author?.takeIf { it.isNotBlank() } ?: work.author,
                artist = m.artist?.takeIf { it.isNotBlank() } ?: work.artist,
                description = m.description?.takeIf { it.isNotBlank() } ?: work.description,
                genre = m.genre?.takeIf { it.isNotBlank() } ?: work.genre,
                status = if (m.status != 0) m.status else work.status,
                thumbnailUrl = m.thumbnailUrl?.takeIf { it.isNotBlank() } ?: work.thumbnailUrl,
                initialized = true,
                updateStrategy = m.updateStrategy,
                memoJson = m.memo.toString(),
                chapters = chapters.ifEmpty { work.chapters },
                lastUpdate = System.currentTimeMillis()
            )
        }
    }

    suspend fun fetchChapterPages(sourceId: String, chapter: OnlineChapterRecord): Result<List<HostPageDto>> = withContext(Dispatchers.IO) {
        runCatching {
            val chDto = HostChapterDto(
                url = chapter.url,
                name = chapter.name,
                dateUpload = chapter.dateUpload,
                chapterNumber = chapter.chapterNumber,
                scanlator = chapter.scanlator,
                memo = runCatching { json.parseToJsonElement(chapter.memoJson).jsonObject }.getOrDefault(JsonObject(emptyMap()))
            )
            val raw = rpcClient.callRaw(
                "source.pages",
                buildJsonObject {
                    put("sourceId", sourceId)
                    put("chapter", json.encodeToJsonElement(HostChapterDto.serializer(), chDto))
                }
            )
            json.decodeFromJsonElement(ListSerializer(HostPageDto.serializer()), raw)
        }
    }

    suspend fun fetchPageImageBytes(sourceId: String, page: HostPageDto): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val raw = rpcClient.callRaw(
                "source.fetchImage",
                buildJsonObject {
                    put("sourceId", sourceId)
                    put("page", json.encodeToJsonElement(HostPageDto.serializer(), page))
                }
            )
            val imgDto = json.decodeFromJsonElement(HostImageFileDto.serializer(), raw)
            val file = File(imgDto.path)
            if (file.isFile && file.length() > 0L) {
                val bytes = file.readBytes()
                runCatching { file.delete() }
                bytes
            } else null
        }.getOrNull()
    }

    suspend fun fetchImageBytesForUrl(sourceId: String, url: String): ByteArray? = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext null
        runCatching {
            if (rpcClient.isHostJarAvailable) {
                val raw = rpcClient.callRaw(
                    "source.fetchCover",
                    buildJsonObject {
                        put("sourceId", sourceId)
                        put("url", url)
                    }
                )
                val imgDto = json.decodeFromJsonElement(HostImageFileDto.serializer(), raw)
                val file = File(imgDto.path)
                if (file.isFile && file.length() > 0L) {
                    val bytes = file.readBytes()
                    runCatching { file.delete() }
                    return@runCatching bytes
                }
            }
            val req = Request.Builder().url(url).get().build()
            apkHttpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.bytes() else null
            }
        }.getOrNull()
    }

    suspend fun resolveMangaWebUrl(work: OnlineWorkRecord): String? = withContext(Dispatchers.IO) {
        runCatching {
            val mangaDto = HostMangaDto(url = work.workUrl, title = work.title)
            val raw = rpcClient.callRaw(
                "source.mangaUrl",
                buildJsonObject {
                    put("sourceId", work.sourceId)
                    put("manga", json.encodeToJsonElement(HostMangaDto.serializer(), mangaDto))
                }
            )
            json.decodeFromJsonElement(HostUrlDto.serializer(), raw).url
        }.getOrNull() ?: work.workUrl.takeIf { it.startsWith("http") }
    }

    suspend fun loadSourcePreferenceItems(sourceId: String): List<SourcePreferenceItem> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = rpcClient.callRaw("source.preferences", buildJsonObject { put("sourceId", sourceId) })
            val dtos = json.decodeFromJsonElement(ListSerializer(HostPreferenceDto.serializer()), raw)
            dtos.mapIndexedNotNull { idx, dto ->
                if (!dto.visible) return@mapIndexedNotNull null
                val key = dto.key?.takeIf { it.isNotBlank() } ?: "pref_$idx"
                val title = dto.title?.takeIf { it.isNotBlank() } ?: key
                val summary = dto.summary.orEmpty()
                when (dto) {
                    is HostPreferenceDto.Switch -> SourcePreferenceItem.SwitchPref(
                        index = idx, key = key, title = title, summary = summary, checked = dto.value, isCheckBox = false
                    )
                    is HostPreferenceDto.CheckBox -> SourcePreferenceItem.SwitchPref(
                        index = idx, key = key, title = title, summary = summary, checked = dto.value, isCheckBox = true
                    )
                    is HostPreferenceDto.ListPref -> SourcePreferenceItem.ListPref(
                        index = idx, key = key, title = title, summary = summary,
                        entries = dto.entries, entryValues = dto.entryValues, currentValue = dto.value ?: dto.default.orEmpty()
                    )
                    is HostPreferenceDto.MultiSelectList -> SourcePreferenceItem.MultiSelectPref(
                        index = idx, key = key, title = title, summary = summary,
                        entries = dto.entries, entryValues = dto.entryValues, selectedValues = (dto.value ?: dto.default.orEmpty()).toSet()
                    )
                    is HostPreferenceDto.EditText -> SourcePreferenceItem.EditTextPref(
                        index = idx, key = key, title = title, summary = summary,
                        dialogTitle = dto.dialogTitle ?: title, currentText = dto.value ?: dto.text ?: dto.default.orEmpty()
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun updateSourcePreference(sourceId: String, item: SourcePreferenceItem, newValue: Any) = withContext(Dispatchers.IO) {
        val jsonVal: JsonElement = when (newValue) {
            is Boolean -> JsonPrimitive(newValue)
            is String -> JsonPrimitive(newValue)
            is Set<*> -> JsonArray(newValue.filterIsInstance<String>().map { JsonPrimitive(it) })
            else -> JsonPrimitive(newValue.toString())
        }
        val prefType = when (newValue) {
            is Boolean -> "boolean"
            is Set<*> -> "stringSet"
            else -> "string"
        }
        rpcClient.callRaw(
            "source.setPreference",
            buildJsonObject {
                put("sourceId", sourceId)
                put("index", item.index)
                put("key", item.key)
                put("value", jsonVal)
            }
        )
        val prefName = "source_$sourceId"
        val now = System.currentTimeMillis()
        updateBackupMeta { meta ->
            val prevList = meta.cachedSourcePrefs[prefName].orEmpty().filterNot { it.key == item.key }
            val nextList = prevList + SavedSourcePrefEntry(key = item.key, type = prefType, value = jsonVal)
            meta.copy(
                sourcePrefTimestamps = meta.sourcePrefTimestamps + (prefName to now),
                cachedSourcePrefs = meta.cachedSourcePrefs + (prefName to nextList)
            )
        }
        reloadInstalledExtensions()
    }

    suspend fun downloadChapterAsCbz(
        work: OnlineWorkRecord,
        chapter: OnlineChapterRecord,
        repository: AppRepository,
        targetFolderPath: String = work.folderPath,
        onProgress: suspend (Int, Int) -> Unit
    ): Result<BookItem> = withContext(Dispatchers.IO) {
        runCatching {
            val pages = fetchChapterPages(work.sourceId, chapter).getOrThrow()
            if (pages.isEmpty()) throw IllegalStateException("此章節未回傳任何圖片頁面")

            val safeTitle = "${work.title} - ${chapter.name}".replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
            val tempCbz = File(DesktopPaths.cacheDir, "dl_${System.currentTimeMillis()}.cbz")
            try {
                ZipOutputStream(FileOutputStream(tempCbz)).use { zos ->
                    pages.forEachIndexed { idx, p ->
                        onProgress(idx + 1, pages.size)
                        val bytes = fetchPageImageBytes(work.sourceId, p)
                            ?: throw IllegalStateException("第 ${idx + 1} 頁圖片下載失敗")
                        val ext = guessImageExtension(bytes)
                        zos.putNextEntry(ZipEntry("%04d.%s".format(idx + 1, ext)))
                        zos.write(bytes)
                        zos.closeEntry()
                    }
                }
                // Notice: tags = emptyList() (no default source tag added, matching v1.4.0 spec!)
                val imported = repository.importSingleLocalFile(
                    sourceFile = tempCbz,
                    folderPath = targetFolderPath,
                    tags = emptyList(),
                    customTitle = safeTitle,
                    customAuthor = work.author?.takeIf { it.isNotBlank() } ?: work.sourceName
                )
                val current = repository.loadBooks().toMutableList()
                current.add(0, imported)
                repository.saveBooks(current)
                imported
            } finally {
                tempCbz.delete()
            }
        }
    }

    private fun guessImageExtension(bytes: ByteArray): String {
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

    // ---------------- Cross-Platform Extensions, Repos & Source Browse Sync / Backup ----------------

    suspend fun exportBackupJson(): JSONObject = withContext(Dispatchers.IO) {
        if (rpcClient.isHostJarAvailable && _installedFlow.value.isEmpty() && _reposFlow.value.isEmpty()) {
            reloadAllState()
        }
        val installed = _installedFlow.value
        val repos = _reposFlow.value
        val meta = loadBackupMeta()
        val availByPkg = _availableFlow.value.associateBy { it.pkgName }

        val reposArr = JSONArray()
        for (r in repos) {
            reposArr.put(
                JSONObject()
                    .put("baseUrl", r.baseUrl)
                    .put("indexUrl", r.indexUrl.ifBlank { "${r.baseUrl}/index.min.json" })
                    .put("name", r.name)
                    .put("website", r.website)
                    .put("signingKeyFingerprint", r.signingKeyFingerprint)
                    .put("enabled", r.enabled)
                    .put("updatedAtMs", r.addedTimeMs)
            )
        }

        val deletedReposObj = JSONObject()
        meta.deletedRepos.forEach { (k, v) -> deletedReposObj.put(k, v) }

        val trustedSet = LinkedHashSet<String>()
        repos.map { it.signingKeyFingerprint }.filter { it.isNotBlank() }.forEach { trustedSet.add(it) }

        val installedArr = JSONArray()
        for (ext in installed) {
            if (ext.isTrusted && ext.signatureHash.isNotBlank()) trustedSet.add(ext.signatureHash)
            val m = meta.installedMeta[ext.pkgName]
            val repoUrl = m?.repoUrl?.ifBlank {
                ext.repoIndexUrl?.let { normalizeRepoBaseUrl(it) } ?: availByPkg[ext.pkgName]?.repoUrl.orEmpty()
            } ?: ext.repoIndexUrl?.let { normalizeRepoBaseUrl(it) } ?: availByPkg[ext.pkgName]?.repoUrl.orEmpty()
            val ts = m?.updatedAtMs ?: 1L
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
        trustedSet.sorted().forEach { trustedArr.put(it) }

        val pinnedObj = JSONObject()
        meta.pinnedSources.forEach { (k, v) -> pinnedObj.put(k, v) }
        val unpinnedObj = JSONObject()
        meta.unpinnedSources.forEach { (k, v) -> unpinnedObj.put(k, v) }

        val sourcePrefsObj = JSONObject()
        for ((prefName, entries) in meta.cachedSourcePrefs) {
            if (entries.isEmpty()) continue
            val arr = JSONArray()
            for (e in entries) {
                val itemObj = JSONObject().put("key", e.key).put("type", e.type)
                when (val v = e.value) {
                    is JsonPrimitive -> when (e.type) {
                        "boolean" -> itemObj.put("value", v.booleanOrNull ?: false)
                        "int" -> itemObj.put("value", v.intOrNull ?: 0)
                        "long" -> itemObj.put("value", v.longOrNull ?: 0L)
                        "float" -> itemObj.put("value", v.doubleOrNull ?: 0.0)
                        else -> itemObj.put("value", v.content)
                    }
                    is JsonArray -> {
                        val sArr = JSONArray()
                        v.forEach { sArr.put(it.jsonPrimitive.content) }
                        itemObj.put("value", sArr)
                    }
                    else -> continue
                }
                arr.put(itemObj)
            }
            if (arr.length() > 0) {
                sourcePrefsObj.put(
                    prefName,
                    JSONObject()
                        .put("updatedAtMs", meta.sourcePrefTimestamps[prefName] ?: 1L)
                        .put("entries", arr)
                )
            }
        }

        val sourceBrowseObj = JSONObject()
            .put("showNsfw", _showNsfwFlow.value)
            .put("showNsfwUpdatedAtMs", meta.showNsfwUpdatedAtMs)
            .put("customUserAgent", meta.customUserAgent)
            .put("customUserAgentUpdatedAtMs", meta.customUserAgentUpdatedAtMs)
            .put("pinnedSources", pinnedObj)
            .put("unpinnedSources", unpinnedObj)
            .put("sourcePreferences", sourcePrefsObj)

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
        val hostReady = rpcClient.isHostJarAvailable && runCatching { rpcClient.ensureStarted() }.isSuccess
        if (hostReady) {
            reloadReposInternal()
            reloadInstalledExtensions()
        }

        val localMeta = loadBackupMeta()
        val mergedDeletedRepos = localMeta.deletedRepos.toMutableMap()
        remoteObj.optJSONObject("deletedRepos")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val rawK = keys.next()
                val k = (normalizeRepoBaseUrl(rawK) ?: rawK.trim()).lowercase()
                val ts = obj.optLong(rawK, 0L)
                if (k.isNotEmpty() && ts > (mergedDeletedRepos[k] ?: 0L)) mergedDeletedRepos[k] = ts
            }
        }

        if (hostReady) {
            val currentReposByBase = _reposFlow.value.associateBy { (normalizeRepoBaseUrl(it.baseUrl) ?: it.baseUrl).lowercase() }.toMutableMap()
            var reposModified = false

            remoteObj.optJSONArray("repos")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val rawUrl = item.optString("indexUrl").ifBlank { item.optString("baseUrl") }
                    val base = normalizeRepoBaseUrl(rawUrl) ?: continue
                    val key = base.lowercase()
                    val remoteTs = item.optLong("updatedAtMs", 1L)
                    if (remoteTs < (mergedDeletedRepos[key] ?: 0L)) continue
                    val enabled = item.optBoolean("enabled", true)
                    val existing = currentReposByBase[key]
                    if (existing == null) {
                        onProgress("正在同步擴充儲存庫：${item.optString("name", base)}…")
                        runCatching {
                            rpcClient.callRaw("repo.add", buildJsonObject { put("url", toRepoIndexUrl(rawUrl)) })
                            if (!enabled) {
                                rpcClient.callRaw("repo.setEnabled", buildJsonObject {
                                    put("url", toRepoIndexUrl(rawUrl))
                                    put("enabled", false)
                                })
                            }
                            reposModified = true
                        }
                    } else if (existing.enabled != enabled) {
                        runCatching {
                            rpcClient.callRaw("repo.setEnabled", buildJsonObject {
                                put("url", existing.indexUrl.ifBlank { toRepoIndexUrl(existing.baseUrl) })
                                put("enabled", enabled)
                            })
                            reposModified = true
                        }
                    }
                }
            }

            // Remove repos deleted more recently
            for ((key, existing) in currentReposByBase) {
                if ((mergedDeletedRepos[key] ?: 0L) > existing.addedTimeMs) {
                    runCatching {
                        rpcClient.callRaw("repo.remove", buildJsonObject {
                            put("url", existing.indexUrl.ifBlank { toRepoIndexUrl(existing.baseUrl) })
                        })
                        reposModified = true
                    }
                }
            }

            if (reposModified) {
                reloadReposInternal()
            }
        }

        // Merge Installed vs Uninstalled
        val mergedUninstalled = localMeta.uninstalledExtensions.toMutableMap()
        remoteObj.optJSONObject("uninstalledExtensions")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val pkg = keys.next().trim()
                val ts = obj.optLong(pkg, 0L)
                if (pkg.isNotEmpty() && ts > (mergedUninstalled[pkg] ?: 0L)) mergedUninstalled[pkg] = ts
            }
        }

        data class DesiredExt(
            val pkgName: String,
            val name: String,
            val repoUrl: String,
            val isTrusted: Boolean,
            val updatedAtMs: Long,
        )

        val desiredMap = LinkedHashMap<String, DesiredExt>()
        val mergedInstalledMeta = localMeta.installedMeta.toMutableMap()
        for (ext in _installedFlow.value) {
            val m = localMeta.installedMeta[ext.pkgName]
            desiredMap[ext.pkgName] = DesiredExt(
                pkgName = ext.pkgName,
                name = ext.name,
                repoUrl = m?.repoUrl.orEmpty(),
                isTrusted = ext.isTrusted,
                updatedAtMs = m?.updatedAtMs ?: 1L
            )
        }
        remoteObj.optJSONArray("installedExtensions")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val pkg = item.optString("pkgName").trim()
                if (pkg.isEmpty()) continue
                val remoteTs = item.optLong("updatedAtMs", 1L)
                val prev = desiredMap[pkg]
                if (prev == null || remoteTs >= prev.updatedAtMs) {
                    desiredMap[pkg] = DesiredExt(
                        pkgName = pkg,
                        name = item.optString("name", pkg),
                        repoUrl = item.optString("repoUrl"),
                        isTrusted = item.optBoolean("isTrusted", true),
                        updatedAtMs = remoteTs
                    )
                }
            }
        }

        for ((pkg, ext) in desiredMap.toMap()) {
            val uninstTs = mergedUninstalled[pkg] ?: 0L
            if (uninstTs > ext.updatedAtMs) {
                desiredMap.remove(pkg)
                mergedInstalledMeta.remove(pkg)
                if (hostReady && _installedFlow.value.any { it.pkgName == pkg }) {
                    runCatching { rpcClient.callRaw("ext.uninstall", buildJsonObject { put("pkgName", pkg) }) }
                }
                File(apkBackupDir, "$pkg.apk").delete()
            } else {
                mergedUninstalled.remove(pkg)
                mergedInstalledMeta[pkg] = InstalledExtensionMetaRecord(pkg, ext.repoUrl, ext.updatedAtMs)
            }
        }

        if (hostReady) {
            val currentInstalled = reloadInstalledExtensions().map { it.pkgName }.toSet()
            val missing = desiredMap.values.filter { it.pkgName !in currentInstalled }
            if (allowAutoInstallPackages && missing.isNotEmpty()) {
                onProgress("正在重新整理儲存庫索引以還原擴充套件…")
                refreshAvailableExtensions()
                val availByPkg = _availableFlow.value.associateBy { it.pkgName }
                for (m in missing) {
                    onProgress("正在還原擴充套件：${m.name}…")
                    var ok = false
                    val avail = availByPkg[m.pkgName]
                    if (avail != null) {
                        ok = installFromAvailable(avail).isSuccess
                    }
                    if (!ok) {
                        val fallbackApk = downloadFallbackApk(m.pkgName)
                        if (fallbackApk != null && fallbackApk.exists()) {
                            ok = installLocalApkFile(fallbackApk, m.repoUrl, m.isTrusted, m.updatedAtMs).isSuccess
                            fallbackApk.delete()
                        }
                    }
                    if (!ok) {
                        warnings.add("擴充套件「${m.name}」暫時無法自動安裝")
                    }
                }
            }
        }

        // Merge Source Browse settings & Source Preferences
        var mergedShowNsfwTs = localMeta.showNsfwUpdatedAtMs
        var mergedCustomUa = localMeta.customUserAgent
        var mergedCustomUaTs = localMeta.customUserAgentUpdatedAtMs
        val mergedPinned = localMeta.pinnedSources.toMutableMap()
        val mergedUnpinned = localMeta.unpinnedSources.toMutableMap()
        val mergedPrefTs = localMeta.sourcePrefTimestamps.toMutableMap()
        val mergedCachedPrefs = localMeta.cachedSourcePrefs.toMutableMap()

        remoteObj.optJSONObject("sourceBrowse")?.let { sb ->
            val rNsfwTs = sb.optLong("showNsfwUpdatedAtMs", 0L)
            if (rNsfwTs > mergedShowNsfwTs && sb.has("showNsfw")) {
                val en = sb.optBoolean("showNsfw", true)
                saveShowNsfwDisk(en)
                _showNsfwFlow.value = en
                mergedShowNsfwTs = rNsfwTs
            }

            val rUaTs = sb.optLong("customUserAgentUpdatedAtMs", 0L)
            if (rUaTs > mergedCustomUaTs && sb.has("customUserAgent")) {
                mergedCustomUa = sb.optString("customUserAgent", "")
                mergedCustomUaTs = rUaTs
                if (hostReady) {
                    runCatching { rpcClient.callRaw("host.setUserAgent", buildJsonObject { put("userAgent", mergedCustomUa) }) }
                }
            }

            sb.optJSONObject("pinnedSources")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val sid = keys.next().trim()
                    val ts = obj.optLong(sid, 0L)
                    if (sid.isNotEmpty() && ts > (mergedPinned[sid] ?: 0L)) mergedPinned[sid] = ts
                }
            }
            sb.optJSONObject("unpinnedSources")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val sid = keys.next().trim()
                    val ts = obj.optLong(sid, 0L)
                    if (sid.isNotEmpty() && ts > (mergedUnpinned[sid] ?: 0L)) mergedUnpinned[sid] = ts
                }
            }
            for (sid in (mergedPinned.keys + mergedUnpinned.keys).toSet()) {
                if ((mergedPinned[sid] ?: 0L) >= (mergedUnpinned[sid] ?: 0L) && (mergedPinned[sid] ?: 0L) > 0L) {
                    mergedUnpinned.remove(sid)
                } else {
                    mergedPinned.remove(sid)
                }
            }

            sb.optJSONObject("sourcePreferences")?.let { spRoot ->
                val importSourcesJson = mutableListOf<JsonObject>()
                val prefKeys = spRoot.keys()
                while (prefKeys.hasNext()) {
                    val prefName = prefKeys.next()
                    val prefObj = spRoot.optJSONObject(prefName) ?: continue
                    val remoteTs = prefObj.optLong("updatedAtMs", 1L)
                    val localTs = mergedPrefTs[prefName] ?: 0L
                    val entries = prefObj.optJSONArray("entries")
                    if (entries != null && remoteTs > localTs) {
                        val parsedEntries = mutableListOf<SavedSourcePrefEntry>()
                        val rpcVals = mutableListOf<JsonObject>()
                        for (idx in 0 until entries.length()) {
                            val eObj = entries.optJSONObject(idx) ?: continue
                            val k = eObj.optString("key").trim()
                            val t = eObj.optString("type").trim()
                            if (k.isEmpty() || !eObj.has("value")) continue
                            val jv: JsonElement = when (t) {
                                "boolean" -> JsonPrimitive(eObj.optBoolean("value"))
                                "int" -> JsonPrimitive(eObj.optInt("value"))
                                "long" -> JsonPrimitive(eObj.optLong("value"))
                                "float" -> JsonPrimitive(eObj.optDouble("value", 0.0).toFloat())
                                "string" -> JsonPrimitive(eObj.optString("value"))
                                "stringSet" -> {
                                    val arr = eObj.optJSONArray("value")
                                    JsonArray((0 until (arr?.length() ?: 0)).map { JsonPrimitive(arr!!.optString(it)) })
                                }
                                else -> continue
                            }
                            parsedEntries.add(SavedSourcePrefEntry(k, t, jv))
                            rpcVals.add(buildJsonObject {
                                put("key", k)
                                put("type", t)
                                put("value", jv)
                            })
                        }
                        if (parsedEntries.isNotEmpty()) {
                            mergedPrefTs[prefName] = remoteTs
                            mergedCachedPrefs[prefName] = parsedEntries
                            importSourcesJson.add(buildJsonObject {
                                put("sourceKey", prefName)
                                put("values", JsonArray(rpcVals))
                            })
                        }
                    }
                }
                if (hostReady && importSourcesJson.isNotEmpty()) {
                    runCatching {
                        rpcClient.callRaw("prefs.importAll", buildJsonObject {
                            put("sources", JsonArray(importSourcesJson))
                        })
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
                sourcePrefTimestamps = mergedPrefTs,
                showNsfwUpdatedAtMs = mergedShowNsfwTs,
                customUserAgent = mergedCustomUa,
                customUserAgentUpdatedAtMs = mergedCustomUaTs,
                cachedSourcePrefs = mergedCachedPrefs,
            )
        ).getOrThrow()

        if (hostReady) {
            reloadInstalledExtensions()
        }

        exportBackupJson() to warnings
    }
}
