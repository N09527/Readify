package com.inkflow.reader.sync

import android.net.Uri
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.model.*
import com.inkflow.reader.parser.BookParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class CloudSyncManager(private val repository: AppRepository) {

    companion object {
        private const val STATE_FILE = "sync_state.json"
        private const val BACKUP_STATE_FILE = "backup_state.json"
        private const val BOOKS_SUBFOLDER = "books"
        private const val EXT_APK_CLOUD_PREFIX = "_ext_"
        private val syncMutex = Mutex()
    }

    fun createClient(
        config: CloudSyncConfig,
        onConfigUpdated: (CloudSyncConfig) -> Unit
    ): CloudStorageClient {
        return when (config.activeProvider) {
            CloudProviderType.WEBDAV -> WebDavClient(config.webDav)
            CloudProviderType.GOOGLE_DRIVE -> GoogleDriveClient(config.googleDrive) { updatedGDrive ->
                val newCfg = repository.loadCloudSyncConfig().copy(googleDrive = updatedGDrive)
                repository.saveCloudSyncConfig(newCfg)
                onConfigUpdated(newCfg)
            }
            CloudProviderType.ONEDRIVE -> OneDriveClient(config.oneDrive) { updatedOneDrive ->
                val newCfg = repository.loadCloudSyncConfig().copy(oneDrive = updatedOneDrive)
                repository.saveCloudSyncConfig(newCfg)
                onConfigUpdated(newCfg)
            }
        }
    }

    suspend fun testConnection(
        config: CloudSyncConfig,
        onConfigUpdated: (CloudSyncConfig) -> Unit
    ): Result<String> {
        val client = createClient(config, onConfigUpdated)
        return client.testConnection()
    }

    suspend fun listCloudFiles(
        config: CloudSyncConfig,
        onConfigUpdated: (CloudSyncConfig) -> Unit
    ): Result<List<RemoteFileEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            val client = createClient(config, onConfigUpdated)
            client.ensureRootFolder().getOrThrow()
            val rootEntries = client.listFiles("").getOrThrow()
            val bookEntries = client.listFiles(BOOKS_SUBFOLDER).getOrDefault(emptyList())
                .map { it.copy(name = "$BOOKS_SUBFOLDER/${it.name}") }
            (rootEntries.filterNot { it.isDirectory && it.name.equals(BOOKS_SUBFOLDER, ignoreCase = true) } + bookEntries)
                .sortedBy { it.name.lowercase() }
        }
    }

    /**
     * Performs full two-way sync across WebDAV / Google Drive / Microsoft OneDrive:
     *  1. Ensures remote root & books directories exist.
     *  2. Downloads remote sync_state.json (if present).
     *  3. Matches local & remote books by id, fast contentHash, or (sourceFileName + size).
     *  4. Merges reading progress (latest lastReadTime wins) & multi-tags.
     *  5. If effectiveSyncBookFiles is enabled, uploads missing local books & downloads missing remote books.
     *  6. Merges bookmarks (union minus merged deletedBookmarkIds tombstones).
     *  7. Optionally merges ReaderSettings (latest settingsUpdatedAtMs wins, preserving local font paths).
     *  8. Saves merged state locally and uploads updated sync_state.json to cloud.
     */
    suspend fun syncNow(
        config: CloudSyncConfig,
        syncBookFilesOverride: Boolean? = null,
        onConfigUpdated: (CloudSyncConfig) -> Unit,
        onProgress: suspend (String) -> Unit
    ): Result<SyncReport> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            runCatching {
                val effectiveSyncBookFiles = syncBookFilesOverride ?: config.syncBookFiles
                val client = createClient(config, onConfigUpdated)
                val errors = mutableListOf<String>()
                var uploadedBooks = 0
                var downloadedBooks = 0

                onProgress("正在連線 ${config.activeProvider.label} 並檢查同步目錄…")
                client.ensureRootFolder().getOrThrow()

                // Ensure all local file books have a contentHash computed before matching (ONLINE books sync via onlineWorks)
                onProgress("正在掃描本機書架與計算書籍指紋…")
                val localBooks = repository.loadBooks()
                    .filter { it.format != BookFormat.ONLINE }
                    .map { book ->
                        val f = File(book.localPath)
                        if (book.contentHash.isBlank() && f.exists()) {
                            book.copy(
                                contentHash = repository.computeFastFingerprint(f),
                                fileSizeBytes = if (book.fileSizeBytes > 0L) book.fileSizeBytes else f.length()
                            )
                        } else book
                    }.toMutableList()

                val onlineRepo = com.inkflow.reader.extensions.OnlineLibraryRepository.getInstance(repository.getContext())
                val extManager = com.inkflow.reader.extensions.ExtensionManager.getInstance(repository.getContext())
                val localOnlineWorks = onlineRepo.getAllWorks()
                val localDeletedOnlineKeys = onlineRepo.getDeletedWorkKeys()

                val localBookmarks = repository.loadAllBookmarksPublic()
                val localDeletedBookmarks = repository.loadDeletedBookmarkIds()
                val localSavedFolders = repository.loadSavedFolderTimestamps()
                val localDeletedFolders = repository.loadDeletedFolderTimestamps()
                val localSettings = repository.loadSettings()
                val localSettingsUpdatedAt = repository.loadSettingsUpdatedAtMs()

                onProgress("正在下載雲端同步紀錄 ($STATE_FILE)…")
                val remoteStateBytes = client.downloadBytes(STATE_FILE).getOrThrow()
                val remoteJson = remoteStateBytes?.let { bytes ->
                    runCatching { JSONObject(String(bytes, Charsets.UTF_8)) }.getOrNull()
                }

                val remoteSupportsFolders = remoteJson?.let {
                    it.has("folderTimestamps") || it.has("deletedFolderTimestamps")
                } ?: false
                val remoteBooks = parseRemoteBooks(remoteJson).filter { it.format != BookFormat.ONLINE }
                val remoteBookmarks = parseRemoteBookmarks(remoteJson)
                val remoteDeletedBookmarks = parseRemoteStringSet(remoteJson, "deletedBookmarkIds")
                val remoteOnlineWorks = parseRemoteOnlineWorks(remoteJson)
                val remoteDeletedOnlineKeys = parseRemoteStringSet(remoteJson, "deletedOnlineWorkKeys")
                val remoteSavedFolders = parseRemoteFolderTimestamps(remoteJson, "folderTimestamps")
                val remoteDeletedFolders = parseRemoteFolderTimestamps(remoteJson, "deletedFolderTimestamps")
                val remoteSettingsUpdatedAt = remoteJson?.optLong("settingsUpdatedAtMs", 0L) ?: 0L
                val remoteSettingsObj = remoteJson?.optJSONObject("settings")

                // Query existing files in remote books/ folder to avoid redundant uploads
                val existingRemoteBookFiles: Set<String> = if (effectiveSyncBookFiles) {
                    onProgress("正在比對雲端書檔清單…")
                    client.listFiles(BOOKS_SUBFOLDER).getOrDefault(emptyList())
                        .filterNot { it.isDirectory }
                        .map { it.name }
                        .toSet()
                } else emptySet()

                // Map old local book ID -> canonical synced book ID (for remapping bookmarks if two devices imported same file separately)
                val bookIdRemap = mutableMapOf<String, String>()
                val mergedBooks = mutableListOf<BookItem>()
                val matchedRemoteIds = mutableSetOf<String>()
                val pendingBookUploads = mutableListOf<Triple<BookItem, File, String>>()

                // Step A: Reconcile all local books against remote records
                for (local in localBooks) {
                    val remoteMatch = findMatchingRemoteBook(local, remoteBooks, matchedRemoteIds)
                    if (remoteMatch != null) {
                        matchedRemoteIds.add(remoteMatch.id)
                        val canonicalId = remoteMatch.id
                        if (local.id != canonicalId) {
                            bookIdRemap[local.id] = canonicalId
                        }
                        val merged = if (remoteMatch.lastReadTime > local.lastReadTime) {
                            local.copy(
                                id = canonicalId,
                                tags = if (remoteMatch.tags.isNotEmpty() || remoteSupportsFolders) remoteMatch.tags else local.tags,
                                folderPath = if (remoteMatch.hasFolderPathKey) remoteMatch.folderPath else local.folderPath,
                                lastChapterIndex = remoteMatch.lastChapterIndex,
                                lastCharOffset = remoteMatch.lastCharOffset,
                                lastPageIndex = remoteMatch.lastPageIndex,
                                lastReadTime = remoteMatch.lastReadTime,
                                contentType = remoteMatch.contentType,
                                readingProgress = remoteMatch.readingProgress,
                                isRead = remoteMatch.isRead,
                                hasStartedReading = remoteMatch.hasStartedReading
                            )
                        } else {
                            local.copy(id = canonicalId)
                        }
                        mergedBooks.add(merged)

                        if (effectiveSyncBookFiles) {
                            val remoteFileName = buildRemoteBookFileName(merged)
                            if (remoteFileName !in existingRemoteBookFiles) {
                                val localFile = File(merged.localPath)
                                if (localFile.exists()) {
                                    pendingBookUploads.add(Triple(merged, localFile, remoteFileName))
                                }
                            }
                        }
                    } else {
                        // Local-only book -> keep locally & upload to cloud if enabled
                        mergedBooks.add(local)
                        if (effectiveSyncBookFiles) {
                            val remoteFileName = buildRemoteBookFileName(local)
                            if (remoteFileName !in existingRemoteBookFiles) {
                                val localFile = File(local.localPath)
                                if (localFile.exists()) {
                                    pendingBookUploads.add(Triple(local, localFile, remoteFileName))
                                }
                            }
                        }
                    }
                }

                val totalUploads = pendingBookUploads.size
                pendingBookUploads.forEachIndexed { idx, (bookItem, localFile, remoteFileName) ->
                    onProgress("正在上傳書檔 (${idx + 1} / $totalUploads)：${bookItem.title}…")
                    client.uploadFile("$BOOKS_SUBFOLDER/$remoteFileName", localFile)
                        .onSuccess { uploadedBooks++ }
                        .onFailure { errors.add("上傳「${bookItem.title}」失敗：${it.message}") }
                }

                // Step B: Download remote-only books (if effectiveSyncBookFiles is enabled)
                val unmatchedRemoteBooks = remoteBooks.filter { it.id !in matchedRemoteIds }
                val preservedRemoteOnlyRecords = mutableListOf<RemoteBookRecord>()
                val totalDownloads = unmatchedRemoteBooks.size

                unmatchedRemoteBooks.forEachIndexed { dlIdx, remote ->
                    if (effectiveSyncBookFiles) {
                    val remoteFileName = remote.remoteFileName.ifBlank {
                        "${remote.id}.${remote.ext.ifBlank { remote.format.name.lowercase() }}"
                    }
                    val destFile = File(repository.getBooksDir(), "${remote.id}.${remote.ext.ifBlank { remote.format.name.lowercase() }}")
                    onProgress("正在從雲端下載 (${dlIdx + 1} / $totalDownloads)：${remote.title}…")
                    val dlRes = client.downloadFile("$BOOKS_SUBFOLDER/$remoteFileName", destFile)
                    val downloaded = dlRes.getOrDefault(false)
                    if (dlRes.isFailure) {
                        errors.add("下載「${remote.title}」失敗：${dlRes.exceptionOrNull()?.message}")
                        preservedRemoteOnlyRecords.add(remote)
                    } else if (downloaded && destFile.exists() && destFile.length() > 0L) {
                        val parsed = runCatching {
                            BookParser.parseMetadataAndCover(destFile, remote.format, remote.title)
                        }.getOrNull()

                        var coverPath: String? = null
                        val coverBytes = parsed?.coverBytes
                        if (coverBytes != null && coverBytes.isNotEmpty()) {
                            val coverFile = File(repository.getCoversDir(), "${remote.id}.img")
                            coverFile.writeBytes(coverBytes)
                            coverPath = coverFile.absolutePath
                        }

                        val newLocal = BookItem(
                            id = remote.id,
                            title = remote.title.ifBlank { parsed?.title ?: remote.sourceFileName },
                            author = remote.author.ifBlank { parsed?.author ?: "未知作者" },
                            format = remote.format,
                            contentType = remote.contentType,
                            localPath = destFile.absolutePath,
                            coverPath = coverPath,
                            tags = remote.tags,
                            folderPath = remote.folderPath,
                            lastChapterIndex = remote.lastChapterIndex,
                            lastCharOffset = remote.lastCharOffset,
                            lastPageIndex = remote.lastPageIndex,
                            lastReadTime = remote.lastReadTime,
                            addedTime = remote.addedTime,
                            sourceFileName = remote.sourceFileName,
                            fileSizeBytes = destFile.length(),
                            contentHash = remote.contentHash.ifBlank { repository.computeFastFingerprint(destFile) },
                            readingProgress = remote.readingProgress,
                            isRead = remote.isRead,
                            hasStartedReading = remote.hasStartedReading
                        )
                        mergedBooks.add(newLocal)
                        downloadedBooks++
                    } else {
                        // Book file wasn't on cloud (e.g. other device disabled syncBookFiles) -> keep its metadata in remote state
                        preservedRemoteOnlyRecords.add(remote)
                    }
                } else {
                    preservedRemoteOnlyRecords.add(remote)
                }
            }

            // Step C: Merge Bookmarks (union minus deleted tombstones)
            onProgress("正在合併書籤資料…")
            val mergedDeletedBookmarks = localDeletedBookmarks + remoteDeletedBookmarks
            val bookmarkMap = LinkedHashMap<String, BookmarkItem>()
            for (bm in remoteBookmarks) {
                if (bm.id !in mergedDeletedBookmarks) {
                    bookmarkMap[bm.id] = bm
                }
            }
            for (bm in localBookmarks) {
                if (bm.id !in mergedDeletedBookmarks) {
                    val mappedBookId = bookIdRemap[bm.bookId] ?: bm.bookId
                    bookmarkMap[bm.id] = bm.copy(bookId = mappedBookId)
                }
            }
            val mergedBookmarks = bookmarkMap.values.sortedByDescending { it.createdAt }

            // Step D: Per-device / per-platform ReaderSettings sync (auto-identifies this device without sharing settings across distinct devices)
            val deviceSettingsMerge = repository.resolveAndMergeDeviceSettingsProfiles(
                remoteRootJson = remoteJson,
                syncEnabled = config.syncReaderSettings,
                allowLegacyFallback = false,
            )
            val effectiveSettingsUpdatedAt = deviceSettingsMerge.effectiveUpdatedAtMs
            val settingsSynced = deviceSettingsMerge.appliedFromRemote

            // Step E: Merge Online Extension Works & Per-Chapter Progress
            val (mergedOnlineWorks, mergedDeletedOnlineKeys) = mergeOnlineWorks(
                localWorks = localOnlineWorks,
                remoteWorks = remoteOnlineWorks,
                localDeleted = localDeletedOnlineKeys,
                remoteDeleted = remoteDeletedOnlineKeys,
                remoteSupportsFolders = remoteSupportsFolders
            )
            for (ow in mergedOnlineWorks) {
                if (ow.inShelf && !ow.thumbnailUrl.isNullOrBlank()) {
                    val coverFile = File(repository.getCoversDir(), "${ow.bookId}.img")
                    if (!coverFile.exists() || coverFile.length() == 0L) {
                        val bytes = extManager.fetchImageBytesForUrl(ow.sourceId, ow.thumbnailUrl)
                        if (bytes != null && bytes.isNotEmpty()) {
                            runCatching { coverFile.writeBytes(bytes) }
                        }
                    }
                }
            }

            // Step E2: Merge Multi-Level Bookshelf Folders (Last-Write-Wins + Live Book Folder Preservation)
            val liveBookFolders = (
                mergedBooks.map { it.folderPath } +
                    preservedRemoteOnlyRecords.map { it.folderPath } +
                    mergedOnlineWorks.filter { it.inShelf }.map { it.folderPath }
                ).flatMap { FolderPaths.ancestorsAndSelf(it) }.toSet()
            val (mergedSavedFolders, mergedDeletedFolders) = mergeFolderTimestamps(
                localSaved = localSavedFolders,
                remoteSaved = remoteSavedFolders,
                localDeleted = localDeletedFolders,
                remoteDeleted = remoteDeletedFolders,
                liveBookFolders = liveBookFolders
            )

            // Step E3: Merge Extension Repositories, Installed Extensions & Source Browse Settings
            var mergedExtensionsObj: JSONObject? = remoteJson?.optJSONObject("extensionsBackup")
            if (config.syncExtensions) {
                val remoteExtObj = remoteJson?.optJSONObject("extensionsBackup")
                val allowAutoInstall = syncBookFilesOverride != false
                val (mergedExt, extWarnings) = extManager.mergeAndApplySyncedExtensionsJson(
                    remoteObj = remoteExtObj,
                    allowAutoInstallPackages = allowAutoInstall,
                    downloadFallbackApk = { pkgName ->
                        val tmpApk = File(repository.getContext().cacheDir, "sync_ext_$pkgName.apk")
                        val remoteApkName = "$EXT_APK_CLOUD_PREFIX$pkgName.apk"
                        val dlOk = client.downloadFile("$BOOKS_SUBFOLDER/$remoteApkName", tmpApk).getOrDefault(false)
                        if (dlOk && tmpApk.exists() && tmpApk.length() > 0L) tmpApk else {
                            tmpApk.delete()
                            null
                        }
                    },
                    onProgress = onProgress,
                )
                mergedExtensionsObj = mergedExt
                errors.addAll(extWarnings)

                if (effectiveSyncBookFiles) {
                    val localApkMap = extManager.getLocalExtensionApkFiles()
                    for ((pkg, apkFile) in localApkMap) {
                        val remoteApkName = "$EXT_APK_CLOUD_PREFIX$pkg.apk"
                        if (remoteApkName !in existingRemoteBookFiles && apkFile.exists()) {
                            onProgress("正在備份擴充套件檔案：$pkg…")
                            client.uploadFile("$BOOKS_SUBFOLDER/$remoteApkName", apkFile)
                                .onFailure { errors.add("上傳擴充套件「$pkg」失敗：${it.message}") }
                        }
                    }
                }
            }

            // Re-try fetching covers for synced online works now that any newly synced extensions are active
            if (config.syncExtensions) {
                for (ow in mergedOnlineWorks) {
                    if (ow.inShelf && !ow.thumbnailUrl.isNullOrBlank()) {
                        val coverFile = File(repository.getCoversDir(), "${ow.bookId}.img")
                        if (!coverFile.exists() || coverFile.length() == 0L) {
                            val bytes = extManager.fetchImageBytesForUrl(ow.sourceId, ow.thumbnailUrl)
                            if (bytes != null && bytes.isNotEmpty()) {
                                runCatching { coverFile.writeBytes(bytes) }
                            }
                        }
                    }
                }
            }

            // Step F: Persist merged state locally
            repository.saveSavedFolderTimestamps(mergedSavedFolders)
            repository.saveDeletedFolderTimestamps(mergedDeletedFolders)
            repository.saveBooks(mergedBooks)
            onlineRepo.replaceSyncedState(mergedOnlineWorks, mergedDeletedOnlineKeys, repository)
            repository.saveAllBookmarksPublic(mergedBookmarks)
            repository.saveDeletedBookmarkIds(mergedDeletedBookmarks)

            // Step G: Upload merged sync_state.json to cloud
            onProgress("正在上傳合併後的雲端同步紀錄…")
            val allRemoteRecords = mergedBooks.map { toRemoteBookRecord(it) } + preservedRemoteOnlyRecords
            val statePayload = buildSyncStateJson(
                books = allRemoteRecords,
                bookmarks = mergedBookmarks,
                deletedBookmarkIds = mergedDeletedBookmarks,
                onlineWorks = mergedOnlineWorks,
                deletedOnlineWorkKeys = mergedDeletedOnlineKeys,
                folderTimestamps = mergedSavedFolders,
                deletedFolderTimestamps = mergedDeletedFolders,
                deviceSettingsProfiles = deviceSettingsMerge.mergedProfilesJson,
                settingsUpdatedAtMs = effectiveSettingsUpdatedAt,
                extensionsBackup = mergedExtensionsObj
            )
            client.uploadBytes(
                remotePath = STATE_FILE,
                data = statePayload.toString(2).toByteArray(Charsets.UTF_8),
                contentType = "application/json; charset=utf-8"
            ).getOrThrow()

            val report = SyncReport(
                provider = config.activeProvider,
                uploadedBooks = uploadedBooks,
                downloadedBooks = downloadedBooks,
                mergedBooksCount = mergedBooks.size + mergedOnlineWorks.count { it.inShelf },
                mergedBookmarksCount = mergedBookmarks.size,
                settingsSynced = settingsSynced || config.syncReaderSettings,
                extensionsSynced = config.syncExtensions,
                errors = errors
            )

            val refreshedCfg = repository.loadCloudSyncConfig().copy(
                lastSyncTimeMs = System.currentTimeMillis(),
                lastSyncSummary = report.toDisplaySummary()
            )
            repository.saveCloudSyncConfig(refreshedCfg)
            onConfigUpdated(refreshedCfg)

            report
            }
        }
    }

    // ---------------- Internal Serialization & Matching ----------------

    private data class RemoteBookRecord(
        val id: String,
        val title: String,
        val author: String,
        val format: BookFormat,
        val contentType: BookContentType,
        val ext: String,
        val remoteFileName: String,
        val tags: List<String>,
        val folderPath: String,
        val hasFolderPathKey: Boolean,
        val lastChapterIndex: Int,
        val lastCharOffset: Int,
        val lastPageIndex: Int,
        val lastReadTime: Long,
        val addedTime: Long,
        val sourceFileName: String,
        val fileSizeBytes: Long,
        val contentHash: String,
        val readingProgress: Float,
        val isRead: Boolean,
        val hasStartedReading: Boolean
    )

    private fun buildRemoteBookFileName(book: BookItem): String {
        val ext = File(book.localPath).extension.lowercase().ifBlank { book.format.name.lowercase() }
        return "${book.id}.$ext"
    }

    private fun toRemoteBookRecord(book: BookItem): RemoteBookRecord {
        val ext = File(book.localPath).extension.lowercase().ifBlank { book.format.name.lowercase() }
        return RemoteBookRecord(
            id = book.id,
            title = book.title,
            author = book.author,
            format = book.format,
            contentType = book.contentType,
            ext = ext,
            remoteFileName = "${book.id}.$ext",
            tags = repository.sanitizeTags(book.tags),
            folderPath = FolderPaths.normalize(book.folderPath),
            hasFolderPathKey = true,
            lastChapterIndex = book.lastChapterIndex,
            lastCharOffset = book.lastCharOffset,
            lastPageIndex = book.lastPageIndex,
            lastReadTime = book.lastReadTime,
            addedTime = book.addedTime,
            sourceFileName = book.sourceFileName,
            fileSizeBytes = book.fileSizeBytes,
            contentHash = book.contentHash,
            readingProgress = book.readingProgress,
            isRead = book.isRead,
            hasStartedReading = book.hasStartedReading
        )
    }

    private fun findMatchingRemoteBook(
        local: BookItem,
        remoteBooks: List<RemoteBookRecord>,
        alreadyMatchedIds: Set<String>
    ): RemoteBookRecord? {
        val candidates = remoteBooks.filter { it.id !in alreadyMatchedIds }
        // 1. Exact book ID match
        candidates.find { it.id == local.id }?.let { return it }
        // 2. Fast content hash match (same book imported separately on 2 devices)
        if (local.contentHash.isNotBlank()) {
            candidates.find { it.contentHash.isNotBlank() && it.contentHash == local.contentHash }?.let { return it }
        }
        // 3. Fallback: same source filename & file size
        if (local.sourceFileName.isNotBlank() && local.fileSizeBytes > 0L) {
            candidates.find {
                it.sourceFileName.equals(local.sourceFileName, ignoreCase = true) && it.fileSizeBytes == local.fileSizeBytes
            }?.let { return it }
        }
        return null
    }

    private fun parseRemoteBooks(root: JSONObject?): List<RemoteBookRecord> {
        val arr = root?.optJSONArray("books") ?: return emptyList()
        val list = mutableListOf<RemoteBookRecord>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val fmt = runCatching { BookFormat.valueOf(obj.optString("format", "TXT")) }.getOrDefault(BookFormat.TXT)
            val ct = runCatching { BookContentType.valueOf(obj.optString("contentType", "TEXT")) }.getOrDefault(BookContentType.TEXT)
            val id = obj.optString("id").trim()
            if (id.isBlank()) continue
            val hasFolderKey = obj.has("folderPath")
            list.add(
                RemoteBookRecord(
                    id = id,
                    title = obj.optString("title", "未命名"),
                    author = obj.optString("author", "未知作者"),
                    format = fmt,
                    contentType = ct,
                    ext = obj.optString("ext", fmt.name.lowercase()),
                    remoteFileName = obj.optString("remoteFileName", "$id.${fmt.name.lowercase()}"),
                    tags = run {
                        val tArr = obj.optJSONArray("tags")
                        if (tArr != null) {
                            repository.sanitizeTags((0 until tArr.length()).map { idx -> tArr.optString(idx) })
                        } else {
                            val legacy = obj.optString("groupName", "").trim()
                            if (legacy.isNotBlank() && legacy != "未分類") listOf(legacy) else emptyList()
                        }
                    },
                    folderPath = FolderPaths.normalize(obj.optString("folderPath", "")),
                    hasFolderPathKey = hasFolderKey,
                    lastChapterIndex = obj.optInt("lastChapterIndex", 0).coerceAtLeast(0),
                    lastCharOffset = obj.optInt("lastCharOffset", 0).coerceAtLeast(0),
                    lastPageIndex = obj.optInt("lastPageIndex", 0).coerceAtLeast(0),
                    lastReadTime = obj.optLong("lastReadTime", 0L),
                    addedTime = obj.optLong("addedTime", System.currentTimeMillis()),
                    sourceFileName = obj.optString("sourceFileName", ""),
                    fileSizeBytes = obj.optLong("fileSizeBytes", 0L),
                    contentHash = obj.optString("contentHash", ""),
                    readingProgress = obj.optDouble("readingProgress", 0.0).toFloat().coerceIn(0f, 1f),
                    isRead = obj.optBoolean("isRead", false),
                    hasStartedReading = obj.optBoolean("hasStartedReading", false)
                )
            )
        }
        return list
    }

    private fun parseRemoteBookmarks(root: JSONObject?): List<BookmarkItem> {
        val arr = root?.optJSONArray("bookmarks") ?: return emptyList()
        val list = mutableListOf<BookmarkItem>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            val bookId = obj.optString("bookId").trim()
            if (id.isBlank() || bookId.isBlank()) continue
            list.add(
                BookmarkItem(
                    id = id,
                    bookId = bookId,
                    chapterIndex = obj.optInt("chapterIndex", 0),
                    chapterTitle = obj.optString("chapterTitle", ""),
                    charOffset = obj.optInt("charOffset", 0),
                    preview = obj.optString("preview", ""),
                    createdAt = obj.optLong("createdAt", System.currentTimeMillis())
                )
            )
        }
        return list
    }

    private fun parseRemoteStringSet(root: JSONObject?, key: String): Set<String> {
        val arr = root?.optJSONArray(key) ?: return emptySet()
        val set = mutableSetOf<String>()
        for (i in 0 until arr.length()) {
            val v = arr.optString(i).trim()
            if (v.isNotBlank()) set.add(v)
        }
        return set
    }

    private fun parseRemoteFolderTimestamps(root: JSONObject?, key: String): Map<String, Long> {
        val obj = root?.optJSONObject(key) ?: return emptyMap()
        val out = LinkedHashMap<String, Long>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val raw = keys.next()
            val norm = FolderPaths.normalize(raw)
            if (norm.isNotEmpty()) {
                out[norm] = maxOf(out[norm] ?: 0L, obj.optLong(raw, 1L).coerceAtLeast(1L))
            }
        }
        return out
    }

    private fun mergeFolderTimestamps(
        localSaved: Map<String, Long>,
        remoteSaved: Map<String, Long>,
        localDeleted: Map<String, Long>,
        remoteDeleted: Map<String, Long>,
        liveBookFolders: Set<String>
    ): Pair<Map<String, Long>, Map<String, Long>> {
        val expandedSaved = LinkedHashMap<String, Long>()
        for ((p, ts) in localSaved) {
            for (anc in FolderPaths.ancestorsAndSelf(p)) {
                expandedSaved[anc] = maxOf(expandedSaved[anc] ?: 0L, ts)
            }
        }
        for ((p, ts) in remoteSaved) {
            for (anc in FolderPaths.ancestorsAndSelf(p)) {
                expandedSaved[anc] = maxOf(expandedSaved[anc] ?: 0L, ts)
            }
        }
        val allPaths = (expandedSaved.keys + localDeleted.keys + remoteDeleted.keys + liveBookFolders)
            .map { FolderPaths.normalize(it) }
            .filter { it.isNotEmpty() }
            .toSortedSet()

        val outSaved = LinkedHashMap<String, Long>()
        val outDeleted = LinkedHashMap<String, Long>()
        for (p in allPaths) {
            val sTs = expandedSaved[p] ?: 0L
            val dTs = maxOf(localDeleted[p] ?: 0L, remoteDeleted[p] ?: 0L)
            when {
                p in liveBookFolders -> outSaved[p] = maxOf(sTs, dTs + 1L, 1L)
                sTs >= dTs && sTs > 0L -> outSaved[p] = sTs
                dTs > 0L -> outDeleted[p] = dTs
            }
        }
        return outSaved to outDeleted
    }

    private fun mergeOnlineWorks(
        localWorks: List<com.inkflow.reader.extensions.OnlineWorkRecord>,
        remoteWorks: List<com.inkflow.reader.extensions.OnlineWorkRecord>,
        localDeleted: Set<String>,
        remoteDeleted: Set<String>,
        remoteSupportsFolders: Boolean
    ): Pair<List<com.inkflow.reader.extensions.OnlineWorkRecord>, Set<String>> {
        val localByKey = localWorks.associateBy { it.syncKey }
        val remoteByKey = remoteWorks.associateBy { it.syncKey }
        val allKeys = (localByKey.keys + remoteByKey.keys).toSortedSet()
        val mergedDeleted = (localDeleted + remoteDeleted).toMutableSet()
        val mergedList = mutableListOf<com.inkflow.reader.extensions.OnlineWorkRecord>()

        for (key in allKeys) {
            val l = localByKey[key]
            val r = remoteByKey[key]
            val merged = when {
                l != null && r != null -> {
                    val preferRemoteMeta = r.lastUpdate > l.lastUpdate
                    val preferRemoteShelf = r.lastReadTime > l.lastReadTime
                    val allChUrls = (l.chapterProgress.keys + r.chapterProgress.keys)
                    val mergedProg = LinkedHashMap<String, com.inkflow.reader.extensions.OnlineChapterProgress>()
                    for (chUrl in allChUrls) {
                        val lp = l.chapterProgress[chUrl]
                        val rp = r.chapterProgress[chUrl]
                        mergedProg[chUrl] = when {
                            lp != null && rp != null -> {
                                if (rp.lastReadTime > lp.lastReadTime) rp
                                else if (lp.lastReadTime > rp.lastReadTime) lp
                                else lp.copy(
                                    read = lp.read || rp.read,
                                    lastPageRead = maxOf(lp.lastPageRead, rp.lastPageRead),
                                    pagesLeft = minOf(lp.pagesLeft, rp.pagesLeft)
                                )
                            }
                            lp != null -> lp
                            else -> rp!!
                        }
                    }
                    val chosenChapters = when {
                        preferRemoteMeta && r.chapters.isNotEmpty() -> r.chapters
                        l.chapters.isNotEmpty() -> l.chapters
                        else -> r.chapters
                    }
                    val inShelf = if (preferRemoteShelf) r.inShelf else l.inShelf
                    if (inShelf) mergedDeleted.remove(key)
                    val chosenFolder = when {
                        !inShelf -> ""
                        remoteSupportsFolders && preferRemoteShelf -> FolderPaths.normalize(r.folderPath)
                        !remoteSupportsFolders && l.folderPath.isNotBlank() -> FolderPaths.normalize(l.folderPath)
                        else -> FolderPaths.normalize(if (preferRemoteShelf) r.folderPath else l.folderPath)
                    }
                    com.inkflow.reader.extensions.OnlineWorkRecord(
                        sourceId = l.sourceId,
                        sourceName = (if (preferRemoteMeta) r.sourceName else l.sourceName).ifBlank { r.sourceName.ifBlank { l.sourceName } },
                        workUrl = l.workUrl,
                        title = (if (preferRemoteMeta) r.title else l.title).ifBlank { r.title.ifBlank { l.title } },
                        author = (if (preferRemoteMeta) r.author else l.author) ?: l.author ?: r.author,
                        artist = (if (preferRemoteMeta) r.artist else l.artist) ?: l.artist ?: r.artist,
                        description = (if (preferRemoteMeta) r.description else l.description) ?: l.description ?: r.description,
                        genre = (if (preferRemoteMeta) r.genre else l.genre) ?: l.genre ?: r.genre,
                        status = if (preferRemoteMeta && r.status != 0) r.status else if (l.status != 0) l.status else r.status,
                        thumbnailUrl = (if (preferRemoteMeta) r.thumbnailUrl else l.thumbnailUrl) ?: l.thumbnailUrl ?: r.thumbnailUrl,
                        initialized = l.initialized || r.initialized,
                        updateStrategy = if (preferRemoteMeta) r.updateStrategy else l.updateStrategy,
                        memoJson = if (preferRemoteMeta && r.memoJson != "{}") r.memoJson else l.memoJson,
                        inShelf = inShelf,
                        tags = repository.sanitizeTags(if (preferRemoteShelf) r.tags else l.tags),
                        folderPath = chosenFolder,
                        isMarkedRead = if (preferRemoteShelf) r.isMarkedRead else l.isMarkedRead,
                        addedTime = minOf(l.addedTime, r.addedTime),
                        lastReadTime = maxOf(l.lastReadTime, r.lastReadTime),
                        lastUpdate = maxOf(l.lastUpdate, r.lastUpdate),
                        chapters = chosenChapters,
                        chapterProgress = mergedProg
                    )
                }
                l != null -> {
                    val shelf = if (key in remoteDeleted && key !in localDeleted) false else l.inShelf
                    if (shelf) mergedDeleted.remove(key)
                    l.copy(inShelf = shelf, folderPath = if (shelf) FolderPaths.normalize(l.folderPath) else "")
                }
                else -> {
                    val rw = r!!
                    val shelf = if (key in localDeleted) false else rw.inShelf
                    if (shelf) mergedDeleted.remove(key)
                    rw.copy(inShelf = shelf, folderPath = if (shelf) FolderPaths.normalize(rw.folderPath) else "")
                }
            }
            mergedList.add(merged)
        }
        return mergedList to mergedDeleted
    }

    private fun parseRemoteOnlineWorks(root: JSONObject?): List<com.inkflow.reader.extensions.OnlineWorkRecord> {
        val arr = root?.optJSONArray("onlineWorks") ?: return emptyList()
        val list = mutableListOf<com.inkflow.reader.extensions.OnlineWorkRecord>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val sourceId = obj.optString("sourceId").trim()
            val workUrl = obj.optString("workUrl").trim()
            if (sourceId.isBlank() || workUrl.isBlank()) continue

            val chaptersArr = obj.optJSONArray("chapters")
            val chapters = if (chaptersArr != null) {
                (0 until chaptersArr.length()).mapNotNull { idx ->
                    val cObj = chaptersArr.optJSONObject(idx) ?: return@mapNotNull null
                    val cUrl = cObj.optString("url").trim()
                    if (cUrl.isBlank()) return@mapNotNull null
                    com.inkflow.reader.extensions.OnlineChapterRecord(
                        url = cUrl,
                        name = cObj.optString("name", cUrl),
                        dateUpload = cObj.optLong("dateUpload", 0L),
                        chapterNumber = cObj.optDouble("chapterNumber", -1.0).toFloat(),
                        scanlator = cObj.optString("scanlator").takeIf { it.isNotBlank() },
                        memoJson = cObj.optString("memoJson", "{}")
                    )
                }
            } else emptyList()

            val progArr = obj.optJSONArray("chapterProgress")
            val progMap = LinkedHashMap<String, com.inkflow.reader.extensions.OnlineChapterProgress>()
            if (progArr != null) {
                for (idx in 0 until progArr.length()) {
                    val pObj = progArr.optJSONObject(idx) ?: continue
                    val chUrl = pObj.optString("chapterUrl").trim()
                    if (chUrl.isBlank()) continue
                    progMap[chUrl] = com.inkflow.reader.extensions.OnlineChapterProgress(
                        chapterUrl = chUrl,
                        read = pObj.optBoolean("read", false),
                        lastPageRead = pObj.optInt("lastPageRead", 0).coerceAtLeast(0),
                        pagesLeft = pObj.optInt("pagesLeft", 0).coerceAtLeast(0),
                        lastReadTime = pObj.optLong("lastReadTime", 0L)
                    )
                }
            }

            val tagsArr = obj.optJSONArray("tags")
            val tags = if (tagsArr != null) {
                repository.sanitizeTags((0 until tagsArr.length()).map { tagsArr.optString(it) })
            } else emptyList()

            list.add(
                com.inkflow.reader.extensions.OnlineWorkRecord(
                    sourceId = sourceId,
                    sourceName = obj.optString("sourceName", sourceId),
                    workUrl = workUrl,
                    title = obj.optString("title", workUrl),
                    author = obj.optString("author").takeIf { it.isNotBlank() },
                    artist = obj.optString("artist").takeIf { it.isNotBlank() },
                    description = obj.optString("description").takeIf { it.isNotBlank() },
                    genre = obj.optString("genre").takeIf { it.isNotBlank() },
                    status = obj.optInt("status", 0),
                    thumbnailUrl = obj.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                    initialized = obj.optBoolean("initialized", false),
                    updateStrategy = obj.optString("updateStrategy", "ALWAYS_UPDATE"),
                    memoJson = obj.optString("memoJson", "{}"),
                    inShelf = obj.optBoolean("inShelf", false),
                    tags = tags,
                    folderPath = FolderPaths.normalize(obj.optString("folderPath", "")),
                    isMarkedRead = obj.optBoolean("isMarkedRead", false),
                    addedTime = obj.optLong("addedTime", System.currentTimeMillis()),
                    lastReadTime = obj.optLong("lastReadTime", 0L),
                    lastUpdate = obj.optLong("lastUpdate", 0L),
                    chapters = chapters,
                    chapterProgress = progMap
                )
            )
        }
        return list
    }

    private fun buildSyncStateJson(
        books: List<RemoteBookRecord>,
        bookmarks: List<BookmarkItem>,
        deletedBookmarkIds: Set<String>,
        onlineWorks: List<com.inkflow.reader.extensions.OnlineWorkRecord>,
        deletedOnlineWorkKeys: Set<String>,
        folderTimestamps: Map<String, Long>,
        deletedFolderTimestamps: Map<String, Long>,
        deviceSettingsProfiles: JSONObject? = null,
        settingsUpdatedAtMs: Long,
        extensionsBackup: JSONObject? = null
    ): JSONObject {
        val booksArr = JSONArray()
        books.forEach { b ->
            booksArr.put(JSONObject().apply {
                put("id", b.id)
                put("title", b.title)
                put("author", b.author)
                put("format", b.format.name)
                put("contentType", b.contentType.name)
                put("ext", b.ext)
                put("remoteFileName", b.remoteFileName)
                put("tags", JSONArray().apply { repository.sanitizeTags(b.tags).forEach { put(it) } })
                put("folderPath", FolderPaths.normalize(b.folderPath))
                put("lastChapterIndex", b.lastChapterIndex)
                put("lastCharOffset", b.lastCharOffset)
                put("lastPageIndex", b.lastPageIndex)
                put("lastReadTime", b.lastReadTime)
                put("addedTime", b.addedTime)
                put("sourceFileName", b.sourceFileName)
                put("fileSizeBytes", b.fileSizeBytes)
                put("contentHash", b.contentHash)
                put("readingProgress", b.readingProgress.toDouble())
                put("isRead", b.isRead)
                put("hasStartedReading", b.hasStartedReading)
            })
        }

        val bmArr = JSONArray()
        bookmarks.forEach { bm ->
            bmArr.put(JSONObject().apply {
                put("id", bm.id)
                put("bookId", bm.bookId)
                put("chapterIndex", bm.chapterIndex)
                put("chapterTitle", bm.chapterTitle)
                put("charOffset", bm.charOffset)
                put("preview", bm.preview)
                put("createdAt", bm.createdAt)
            })
        }

        val delArr = JSONArray()
        deletedBookmarkIds.forEach { delArr.put(it) }

        val onlineArr = JSONArray()
        onlineWorks.forEach { w ->
            onlineArr.put(JSONObject().apply {
                put("syncKey", w.syncKey)
                put("sourceId", w.sourceId)
                put("sourceName", w.sourceName)
                put("workUrl", w.workUrl)
                put("title", w.title)
                put("author", w.author ?: "")
                put("artist", w.artist ?: "")
                put("description", w.description ?: "")
                put("genre", w.genre ?: "")
                put("status", w.status)
                put("thumbnailUrl", w.thumbnailUrl ?: "")
                put("initialized", w.initialized)
                put("updateStrategy", w.updateStrategy)
                put("memoJson", w.memoJson)
                put("inShelf", w.inShelf)
                put("tags", JSONArray().apply { repository.sanitizeTags(w.tags).forEach { put(it) } })
                put("folderPath", FolderPaths.normalize(w.folderPath))
                put("isMarkedRead", w.isMarkedRead)
                put("addedTime", w.addedTime)
                put("lastReadTime", w.lastReadTime)
                put("lastUpdate", w.lastUpdate)
                put("chapters", JSONArray().apply {
                    w.chapters.forEach { ch ->
                        put(JSONObject().apply {
                            put("url", ch.url)
                            put("name", ch.name)
                            put("dateUpload", ch.dateUpload)
                            put("chapterNumber", ch.chapterNumber.toDouble())
                            put("scanlator", ch.scanlator ?: "")
                            put("memoJson", ch.memoJson)
                        })
                    }
                })
                put("chapterProgress", JSONArray().apply {
                    w.chapterProgress.values.forEach { p ->
                        put(JSONObject().apply {
                            put("chapterUrl", p.chapterUrl)
                            put("read", p.read)
                            put("lastPageRead", p.lastPageRead)
                            put("pagesLeft", p.pagesLeft)
                            put("lastReadTime", p.lastReadTime)
                        })
                    }
                })
            })
        }

        val delOnlineArr = JSONArray()
        deletedOnlineWorkKeys.forEach { delOnlineArr.put(it) }

        val folderTsObj = JSONObject()
        folderTimestamps.forEach { (p, ts) ->
            val norm = FolderPaths.normalize(p)
            if (norm.isNotEmpty() && ts > 0L) folderTsObj.put(norm, ts)
        }

        val delFolderTsObj = JSONObject()
        deletedFolderTimestamps.forEach { (p, ts) ->
            val norm = FolderPaths.normalize(p)
            if (norm.isNotEmpty() && ts > 0L) delFolderTsObj.put(norm, ts)
        }

        return JSONObject().apply {
            put("schemaVersion", 2)
            put("updatedAtMs", System.currentTimeMillis())
            put("books", booksArr)
            put("bookmarks", bmArr)
            put("deletedBookmarkIds", delArr)
            put("onlineWorks", onlineArr)
            put("deletedOnlineWorkKeys", delOnlineArr)
            put("folderTimestamps", folderTsObj)
            put("deletedFolderTimestamps", delFolderTsObj)
            put("settingsUpdatedAtMs", settingsUpdatedAtMs)
            if (deviceSettingsProfiles != null && deviceSettingsProfiles.length() > 0) {
                put("deviceSettingsProfiles", deviceSettingsProfiles)
            }
            if (extensionsBackup != null) {
                put("extensionsBackup", extensionsBackup)
            }
        }
    }

    // ---------------- Local ZIP Backup Export & Restore ----------------

    suspend fun exportLocalBackupZip(
        destUri: Uri,
        includeBookFiles: Boolean,
        onProgress: suspend (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            runCatching {
                onProgress("正在收集書架、設定、儲存庫與擴充套件資料…")
                val ctx = repository.getContext()
                val onlineRepo = com.inkflow.reader.extensions.OnlineLibraryRepository.getInstance(ctx)
                val extManager = com.inkflow.reader.extensions.ExtensionManager.getInstance(ctx)

                val localBooks = repository.loadBooks()
                    .filter { it.format != BookFormat.ONLINE }
                    .map { book ->
                        val f = File(book.localPath)
                        if (book.contentHash.isBlank() && f.exists()) {
                            book.copy(
                                contentHash = repository.computeFastFingerprint(f),
                                fileSizeBytes = if (book.fileSizeBytes > 0L) book.fileSizeBytes else f.length()
                            )
                        } else book
                    }

                val extJson = extManager.exportBackupJson()
                val stateJson = buildSyncStateJson(
                    books = localBooks.map { toRemoteBookRecord(it) },
                    bookmarks = repository.loadAllBookmarksPublic(),
                    deletedBookmarkIds = repository.loadDeletedBookmarkIds(),
                    onlineWorks = onlineRepo.getAllWorks(),
                    deletedOnlineWorkKeys = onlineRepo.getDeletedWorkKeys(),
                    folderTimestamps = repository.loadSavedFolderTimestamps(),
                    deletedFolderTimestamps = repository.loadDeletedFolderTimestamps(),
                    deviceSettingsProfiles = repository.buildLocalBackupDeviceProfilesJson(),
                    settingsUpdatedAtMs = repository.loadSettingsUpdatedAtMs().coerceAtLeast(System.currentTimeMillis()),
                    extensionsBackup = extJson
                )

                val outStream = ctx.contentResolver.openOutputStream(destUri)
                    ?: throw IllegalStateException("無法建立備份檔案輸出串流")

                var packedBooks = 0
                var packedExts = 0

                outStream.use { rawOut ->
                    ZipOutputStream(rawOut).use { zos ->
                        zos.putNextEntry(ZipEntry(BACKUP_STATE_FILE))
                        zos.write(stateJson.toString(2).toByteArray(Charsets.UTF_8))
                        zos.closeEntry()

                        val extApks = extManager.getLocalExtensionApkFiles()
                        for ((pkg, apkFile) in extApks) {
                            if (apkFile.exists() && apkFile.length() > 0L) {
                                onProgress("正在打包擴充套件：$pkg…")
                                zos.putNextEntry(ZipEntry("extensions/$pkg.apk"))
                                FileInputStream(apkFile).use { it.copyTo(zos, 32 * 1024) }
                                zos.closeEntry()
                                packedExts++
                            }
                        }

                        repository.getCoversDir().listFiles()?.forEach { coverFile ->
                            if (coverFile.isFile && coverFile.length() > 0L) {
                                zos.putNextEntry(ZipEntry("covers/${coverFile.name}"))
                                FileInputStream(coverFile).use { it.copyTo(zos, 32 * 1024) }
                                zos.closeEntry()
                            }
                        }

                        if (includeBookFiles) {
                            for (book in localBooks) {
                                val f = File(book.localPath)
                                if (f.exists() && f.length() > 0L) {
                                    onProgress("正在打包書檔：${book.title}…")
                                    zos.putNextEntry(ZipEntry("books/${buildRemoteBookFileName(book)}"))
                                    FileInputStream(f).use { it.copyTo(zos, 32 * 1024) }
                                    zos.closeEntry()
                                    packedBooks++
                                }
                            }
                        }
                    }
                }

                val reposCount = extJson.optJSONArray("repos")?.length() ?: 0
                val onlineCount = onlineRepo.getAllWorks().count { it.inShelf }
                "備份匯出完成：共包含 ${localBooks.size + onlineCount} 本書目" +
                    (if (includeBookFiles) "（含 $packedBooks 本書檔）" else "") +
                    "、$reposCount 個儲存庫、$packedExts 個擴充套件與來源瀏覽設定"
            }
        }
    }

    suspend fun importLocalBackupUri(
        srcUri: Uri,
        onProgress: suspend (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val ctx = repository.getContext()
            val tempDir = File(ctx.cacheDir, "restore_${System.currentTimeMillis()}").apply { mkdirs() }
            try {
                runCatching {
                    onProgress("正在讀取並解壓備份檔案…")
                    val rawBytes = ctx.contentResolver.openInputStream(srcUri)?.use { it.readBytes() }
                        ?: throw IllegalArgumentException("無法讀取所選的備份檔案")
                    if (rawBytes.isEmpty()) throw IllegalArgumentException("備份檔案是空的")

                    val isZip = rawBytes.size >= 4 &&
                        rawBytes[0] == 0x50.toByte() &&
                        rawBytes[1] == 0x4B.toByte()

                    val backupJson: JSONObject = if (isZip) {
                        var stateFile: File? = null
                        ZipInputStream(rawBytes.inputStream()).use { zis ->
                            var entry = zis.nextEntry
                            while (entry != null) {
                                if (!entry.isDirectory) {
                                    val cleanName = entry.name.replace('\\', '/').trimStart('/')
                                    if (!cleanName.contains("..")) {
                                        val outFile = File(tempDir, cleanName)
                                        outFile.parentFile?.mkdirs()
                                        FileOutputStream(outFile).use { out -> zis.copyTo(out, 32 * 1024) }
                                        if (cleanName == BACKUP_STATE_FILE || cleanName == STATE_FILE) {
                                            stateFile = outFile
                                        }
                                    }
                                }
                                zis.closeEntry()
                                entry = zis.nextEntry
                            }
                        }
                        val targetJsonFile = stateFile ?: throw IllegalArgumentException("備份檔內找不到 $BACKUP_STATE_FILE")
                        JSONObject(targetJsonFile.readText(Charsets.UTF_8))
                    } else {
                        JSONObject(String(rawBytes, Charsets.UTF_8))
                    }

                    val onlineRepo = com.inkflow.reader.extensions.OnlineLibraryRepository.getInstance(ctx)
                    val extManager = com.inkflow.reader.extensions.ExtensionManager.getInstance(ctx)

                    // Restore covers first
                    File(tempDir, "covers").listFiles()?.forEach { cf ->
                        if (cf.isFile && cf.length() > 0L) {
                            val dst = File(repository.getCoversDir(), cf.name)
                            if (!dst.exists() || dst.length() == 0L) {
                                runCatching { cf.copyTo(dst, overwrite = false) }
                            }
                        }
                    }

                    // Merge local & backup books
                    val localBooks = repository.loadBooks().filter { it.format != BookFormat.ONLINE }
                    val remoteBooks = parseRemoteBooks(backupJson).filter { it.format != BookFormat.ONLINE }
                    val remoteSupportsFolders = backupJson.has("folderTimestamps") || backupJson.has("deletedFolderTimestamps")
                    val matchedRemoteIds = mutableSetOf<String>()
                    val bookIdRemap = mutableMapOf<String, String>()
                    val mergedBooks = mutableListOf<BookItem>()

                    for (local in localBooks) {
                        val match = findMatchingRemoteBook(local, remoteBooks, matchedRemoteIds)
                        if (match != null) {
                            matchedRemoteIds.add(match.id)
                            if (local.id != match.id) bookIdRemap[local.id] = match.id
                            val merged = if (match.lastReadTime >= local.lastReadTime) {
                                local.copy(
                                    id = match.id,
                                    tags = if (match.tags.isNotEmpty() || remoteSupportsFolders) match.tags else local.tags,
                                    folderPath = if (match.hasFolderPathKey) match.folderPath else local.folderPath,
                                    lastChapterIndex = match.lastChapterIndex,
                                    lastCharOffset = match.lastCharOffset,
                                    lastPageIndex = match.lastPageIndex,
                                    lastReadTime = match.lastReadTime,
                                    readingProgress = match.readingProgress,
                                    isRead = match.isRead,
                                    hasStartedReading = match.hasStartedReading
                                )
                            } else local.copy(id = match.id)
                            mergedBooks.add(merged)
                        } else {
                            mergedBooks.add(local)
                        }
                    }

                    var restoredBookFiles = 0
                    for (remote in remoteBooks.filter { it.id !in matchedRemoteIds }) {
                        val bundledBook = File(tempDir, "books/${remote.remoteFileName}")
                            .takeIf { it.exists() && it.length() > 0L }
                            ?: File(tempDir, "books/${remote.id}.${remote.ext}").takeIf { it.exists() && it.length() > 0L }
                        if (bundledBook != null) {
                            onProgress("正在還原書檔：${remote.title}…")
                            val destFile = File(repository.getBooksDir(), "${remote.id}.${remote.ext.ifBlank { remote.format.name.lowercase() }}")
                            bundledBook.copyTo(destFile, overwrite = true)
                            val coverCandidate = File(repository.getCoversDir(), "${remote.id}.img").takeIf { it.exists() }?.absolutePath
                            mergedBooks.add(
                                BookItem(
                                    id = remote.id,
                                    title = remote.title,
                                    author = remote.author,
                                    format = remote.format,
                                    contentType = remote.contentType,
                                    localPath = destFile.absolutePath,
                                    coverPath = coverCandidate,
                                    tags = remote.tags,
                                    folderPath = remote.folderPath,
                                    lastChapterIndex = remote.lastChapterIndex,
                                    lastCharOffset = remote.lastCharOffset,
                                    lastPageIndex = remote.lastPageIndex,
                                    lastReadTime = remote.lastReadTime,
                                    addedTime = remote.addedTime,
                                    sourceFileName = remote.sourceFileName,
                                    fileSizeBytes = destFile.length(),
                                    contentHash = remote.contentHash.ifBlank { repository.computeFastFingerprint(destFile) },
                                    readingProgress = remote.readingProgress,
                                    isRead = remote.isRead,
                                    hasStartedReading = remote.hasStartedReading
                                )
                            )
                            restoredBookFiles++
                        }
                    }

                    // Merge Bookmarks
                    val mergedDeletedBookmarks = repository.loadDeletedBookmarkIds() + parseRemoteStringSet(backupJson, "deletedBookmarkIds")
                    val bmMap = LinkedHashMap<String, BookmarkItem>()
                    for (bm in parseRemoteBookmarks(backupJson)) {
                        if (bm.id !in mergedDeletedBookmarks) bmMap[bm.id] = bm
                    }
                    for (bm in repository.loadAllBookmarksPublic()) {
                        if (bm.id !in mergedDeletedBookmarks) {
                            bmMap[bm.id] = bm.copy(bookId = bookIdRemap[bm.bookId] ?: bm.bookId)
                        }
                    }

                    // Merge Per-Device / Per-Platform Settings Profile (auto-matches this device; falls back to legacy backup settings only when no device profiles exist)
                    repository.resolveAndMergeDeviceSettingsProfiles(
                        remoteRootJson = backupJson,
                        syncEnabled = true,
                        allowLegacyFallback = true,
                    )

                    // Merge Online Works & Folders
                    val (mergedOnline, mergedDeletedOnline) = mergeOnlineWorks(
                        localWorks = onlineRepo.getAllWorks(),
                        remoteWorks = parseRemoteOnlineWorks(backupJson),
                        localDeleted = onlineRepo.getDeletedWorkKeys(),
                        remoteDeleted = parseRemoteStringSet(backupJson, "deletedOnlineWorkKeys"),
                        remoteSupportsFolders = remoteSupportsFolders
                    )

                    val liveFolders = (mergedBooks.map { it.folderPath } + mergedOnline.filter { it.inShelf }.map { it.folderPath })
                        .flatMap { FolderPaths.ancestorsAndSelf(it) }.toSet()
                    val (mergedSavedFolders, mergedDeletedFolders) = mergeFolderTimestamps(
                        localSaved = repository.loadSavedFolderTimestamps(),
                        remoteSaved = parseRemoteFolderTimestamps(backupJson, "folderTimestamps"),
                        localDeleted = repository.loadDeletedFolderTimestamps(),
                        remoteDeleted = parseRemoteFolderTimestamps(backupJson, "deletedFolderTimestamps"),
                        liveBookFolders = liveFolders
                    )

                    // Merge Extensions, Repos & Source Browse
                    val (_, extWarnings) = extManager.mergeAndApplySyncedExtensionsJson(
                        remoteObj = backupJson.optJSONObject("extensionsBackup"),
                        allowAutoInstallPackages = true,
                        downloadFallbackApk = { pkgName ->
                            val bundled = File(tempDir, "extensions/$pkgName.apk")
                            if (bundled.exists() && bundled.length() > 0L) {
                                val copy = File(tempDir, "install_$pkgName.apk")
                                bundled.copyTo(copy, overwrite = true)
                                copy
                            } else null
                        },
                        onProgress = onProgress
                    )

                    for (ow in mergedOnline) {
                        if (ow.inShelf && !ow.thumbnailUrl.isNullOrBlank()) {
                            val coverFile = File(repository.getCoversDir(), "${ow.bookId}.img")
                            if (!coverFile.exists() || coverFile.length() == 0L) {
                                val bytes = extManager.fetchImageBytesForUrl(ow.sourceId, ow.thumbnailUrl)
                                if (bytes != null && bytes.isNotEmpty()) {
                                    runCatching { coverFile.writeBytes(bytes) }
                                }
                            }
                        }
                    }

                    repository.saveSavedFolderTimestamps(mergedSavedFolders)
                    repository.saveDeletedFolderTimestamps(mergedDeletedFolders)
                    repository.saveBooks(mergedBooks)
                    onlineRepo.replaceSyncedState(mergedOnline, mergedDeletedOnline, repository)
                    repository.saveAllBookmarksPublic(bmMap.values.sortedByDescending { it.createdAt })
                    repository.saveDeletedBookmarkIds(mergedDeletedBookmarks)

                    val warnSuffix = if (extWarnings.isNotEmpty()) "（提示：${extWarnings.joinToString("；")}）" else ""
                    "備份還原完成！已還原書架共 ${mergedBooks.size + mergedOnline.count { it.inShelf }} 本" +
                        (if (restoredBookFiles > 0) "（含 $restoredBookFiles 本書檔）" else "") +
                        "、儲存庫、擴充套件與來源瀏覽設定$warnSuffix"
                }
            } finally {
                tempDir.deleteRecursively()
            }
        }
    }
}
