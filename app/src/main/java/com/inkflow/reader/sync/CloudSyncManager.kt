package com.inkflow.reader.sync

import android.net.Uri
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.StateSaveException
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
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class CloudSyncManager(
    private val repository: AppRepository,
    /** Only tests replace it. */
    private val onlineCoverFetcher: (suspend (sourceId: String, url: String) -> ByteArray?)? = null,
    private val clientFactory: ((CloudSyncConfig, (CloudSyncConfig) -> Unit) -> CloudStorageClient)? = null,
) {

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
        clientFactory?.let { return it(config, onConfigUpdated) }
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
            val bookEntries = client.listFiles(BOOKS_SUBFOLDER).getOrThrow()
                .map { it.copy(name = "$BOOKS_SUBFOLDER/${it.name}") }
            (rootEntries.filterNot { it.isDirectory && it.name.equals(BOOKS_SUBFOLDER, ignoreCase = true) } + bookEntries)
                .sortedBy { it.name.lowercase() }
        }
    }

    /** Books in the cloud library that are not on this device's shelf. Changes nothing. */
    suspend fun listCloudOnlyBooks(
        config: CloudSyncConfig,
        onConfigUpdated: (CloudSyncConfig) -> Unit
    ): Result<List<CloudOnlyBook>> = withCloudLibrary(config, onConfigUpdated) { _, library ->
        library.cloudOnly.map { it.book }.sortedBy { it.title.lowercase() }
    }

    /** Downloads [book] and puts it on this device's shelf. The cloud is left as it is. */
    suspend fun retrieveCloudOnlyBook(
        config: CloudSyncConfig,
        book: CloudOnlyBook,
        onConfigUpdated: (CloudSyncConfig) -> Unit
    ): Result<BookItem> = withCloudLibrary(config, onConfigUpdated) { client, library ->
        val entry = library.require(book)
        val downloaded = if (entry.record != null) {
            downloadBook(client, entry.record).getOrThrow()?.book
        } else {
            downloadUnrecordedBook(client, entry.book)
        } ?: throw IllegalStateException("雲端沒有這本書的書檔")
        repository.addDownloadedBook(downloaded)
        downloaded
    }

    /**
     * Deletes [book] from the cloud library: first its record, then its file. Call only after the user has confirmed.
     * No deletion record is left, because that would delete the copies on other devices as well.
     */
    suspend fun deleteCloudOnlyBook(
        config: CloudSyncConfig,
        book: CloudOnlyBook,
        onConfigUpdated: (CloudSyncConfig) -> Unit
    ): Result<Unit> = withCloudLibrary(config, onConfigUpdated) { client, library ->
        val entry = library.require(book)
        val state = library.state
        if (entry.record != null && state != null) {
            val books = state.getJSONArray("books")
            state.put("books", JSONArray().apply {
                for (i in 0 until books.length()) {
                    if (books.optJSONObject(i)?.optString("id")?.trim() != entry.record.id) put(books.get(i))
                }
            })
            state.put("updatedAtMs", System.currentTimeMillis())
            client.uploadBytes(
                remotePath = STATE_FILE,
                data = state.toString(2).toByteArray(Charsets.UTF_8),
                contentType = "application/json; charset=utf-8"
            ).getOrThrow()
        }
        for (fileName in entry.files) {
            client.deleteFile("$BOOKS_SUBFOLDER/$fileName").getOrElse {
                throw IllegalStateException("書檔還在雲端，請重新整理後再刪除一次（${it.message}）", it)
            }
        }
    }

    private class CloudLibraryEntry(val book: CloudOnlyBook, val record: RemoteBookRecord?, val files: Set<String>)

    private class CloudLibrarySnapshot(val state: JSONObject?, val cloudOnly: List<CloudLibraryEntry>) {
        /** The list the user chose from may be out of date, so every action looks the book up again. */
        fun require(book: CloudOnlyBook): CloudLibraryEntry =
            cloudOnly.find { it.book.id == book.id && it.book.fileName == book.fileName }
                ?: throw IllegalStateException("這本書已不在雲端清單中，請重新整理")
    }

    private suspend fun <T> withCloudLibrary(
        config: CloudSyncConfig,
        onConfigUpdated: (CloudSyncConfig) -> Unit,
        action: suspend (CloudStorageClient, CloudLibrarySnapshot) -> T
    ): Result<T> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            runCatching {
                val client = createClient(config, onConfigUpdated)
                client.ensureRootFolder().getOrThrow()
                action(client, readCloudLibrary(client))
            }
        }
    }

    private suspend fun readCloudLibrary(client: CloudStorageClient): CloudLibrarySnapshot {
        val state = client.downloadBytes(STATE_FILE).getOrThrow()?.let { bytes ->
            runCatching { JSONObject(String(bytes, Charsets.UTF_8)) }.getOrElse { cause ->
                throw CorruptCloudStateException("雲端同步紀錄 ($STATE_FILE) 損壞或下載不完整，請先重新同步", cause)
            }
        }
        val files = client.listFiles(BOOKS_SUBFOLDER).getOrThrow().filterNot { it.isDirectory }.associateBy { it.name }
        // Throws if the shelf cannot be read; every cloud book would look like it is missing here.
        val localBooks = repository.loadBooks().filter { it.format != BookFormat.ONLINE }
        val localDeletedBooks = repository.loadDeletedBookTombstones()
        repository.checkStateReadable(com.inkflow.reader.extensions.OnlineLibraryRepository.getInstance(repository.getContext()))
        val shelf = localBooks.map { book ->
            if (book.contentHash.isBlank()) book.copy(contentHash = repository.computeFastFingerprint(File(book.localPath))) else book
        }
        val tombstones = mergeDeletedBookTombstones(localDeletedBooks, parseRemoteDeletedBooks(state))
        val allRecords = parseRemoteBooks(state).filter { it.format != BookFormat.ONLINE }
        val records = allRecords.filterNot { r ->
            isKilledByTombstone(
                r.addedTime,
                findMatchingTombstone(r.id, r.contentHash, r.sourceFileName, r.fileSizeBytes, tombstones)
            )
        }
        val onShelf = mutableSetOf<String>()
        for (local in shelf) findMatchingRemoteBook(local, records, onShelf)?.let { onShelf.add(it.id) }

        val shelfFiles = shelf.map { buildRemoteBookFileName(it) }.toSet()
        val recorded = records.filter { it.id !in onShelf }.map { r ->
            val othersFiles = records.filter { it.id != r.id }.flatMap { cloudFileNames(it) }.toSet()
            val own = cloudFileNames(r).filter { it in files && it !in othersFiles && it !in shelfFiles }
            // The same file a sync would download.
            val fileName = r.remoteFileName.ifBlank { cloudFileNames(r).first() }
            CloudLibraryEntry(
                book = CloudOnlyBook(
                    id = r.id,
                    title = r.title.ifBlank { r.sourceFileName.ifBlank { fileName } },
                    author = r.author,
                    format = r.format,
                    fileName = fileName,
                    sizeBytes = files[fileName]?.sizeBytes?.takeIf { it > 0L } ?: r.fileSizeBytes,
                    fileInCloud = fileName in files
                ),
                record = r,
                files = own.toSet()
            )
        }
        // Files of deleted books are left out: the next sync removes them.
        val known = shelfFiles + allRecords.flatMap { cloudFileNames(it) } + tombstones.map { it.remoteFileName }
        val shelfIds = shelf.map { it.id }.toSet()
        val unrecorded = CloudLibrary.unrecordedFiles(files.values, known, EXT_APK_CLOUD_PREFIX, repository::resolveSupportedFormat)
            .filter { it.id !in shelfIds }
            .map { CloudLibraryEntry(it, null, setOf(it.fileName)) }
        return CloudLibrarySnapshot(state, recorded + unrecorded)
    }

    /** Names the file of [record] can have in the cloud. */
    private fun cloudFileNames(record: RemoteBookRecord): List<String> = listOfNotNull(
        record.remoteFileName.takeIf { it.isNotBlank() },
        "${record.id}.${record.ext.ifBlank { record.format.name.lowercase() }}"
    )

    /** A file without a record is treated like a new import, except that it keeps the id its name carries. */
    private suspend fun downloadUnrecordedBook(client: CloudStorageClient, book: CloudOnlyBook): BookItem? {
        val record = RemoteBookRecord(
            id = book.id,
            title = "",
            author = "",
            format = book.format,
            contentType = BookContentType.TEXT,
            ext = book.fileName.substringAfterLast('.').lowercase(),
            remoteFileName = book.fileName,
            tags = emptyList(),
            folderPath = "",
            hasFolderPathKey = false,
            lastChapterIndex = 0,
            lastCharOffset = 0,
            lastPageIndex = 0,
            lastReadTime = 0L,
            addedTime = 0L,
            sourceFileName = book.fileName,
            fileSizeBytes = book.sizeBytes,
            contentHash = "",
            readingProgress = 0f,
            isRead = false,
            hasStartedReading = false
        )
        val downloaded = downloadBook(client, record, recorded = false).getOrThrow()?.book ?: return null
        val now = repository.resolveImportTimestampAndPruneTombstones(
            id = downloaded.id,
            contentHash = downloaded.contentHash,
            sourceFileName = downloaded.sourceFileName,
            fileSizeBytes = downloaded.fileSizeBytes
        )
        return downloaded.copy(addedTime = now, lastReadTime = now)
    }

    /** Always true without a recorded fingerprint, because there is nothing to compare with. */
    private fun hasFingerprint(file: File, recorded: String): Boolean =
        recorded.isBlank() || repository.computeFastFingerprint(file) == recorded

    /** @return false if another device has put a file that must not be overwritten there since [cloudSizes] was read */
    private suspend fun uploadBookFile(
        client: CloudStorageClient,
        name: String,
        file: File,
        cloudSizes: Map<String, Long?>
    ): Result<Boolean> = runCatching {
        if (name in cloudSizes) {
            // Earlier transfers may have taken hours, so look again before overwriting.
            val sizesNow = CloudLibrary.sizesByName(client.listFiles(BOOKS_SUBFOLDER).getOrThrow())
            if (!CloudLibrary.isMissingOrSmaller(name, sizesNow, file.length())) return@runCatching false
        }
        client.uploadFile("$BOOKS_SUBFOLDER/$name", file).getOrThrow()
        true
    }

    /** The book can be read without its cover, so a cover that cannot be written does not undo the download. */
    private class DownloadedBook(val book: BookItem, val coverError: Throwable?)

    /** Replaces the whole file or nothing. A cut off cover would look like a complete one and never be fetched again. */
    private fun saveCover(bookId: String, bytes: ByteArray): Result<File> = runCatching {
        val coverFile = File(repository.getCoversDir(), "$bookId.img")
        val tmpFile = File("${coverFile.path}.tmp")
        try {
            tmpFile.writeBytes(bytes)
            Files.move(tmpFile.toPath(), coverFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmpFile.delete()
        }
        coverFile
    }

    private fun coverErrorMessage(title: String, error: Throwable) = "無法寫入「$title」的封面圖：${error.message}"

    /**
     * Downloads the file of [remote] and builds the shelf entry. null if the file is not in the cloud.
     * @param recorded false if [remote] was made up from a file name, so that the book file knows better
     * @param existingFile incomplete file to replace, which stays as it is if the download fails
     */
    private suspend fun downloadBook(
        client: CloudStorageClient,
        remote: RemoteBookRecord,
        recorded: Boolean = true,
        existingFile: File? = null
    ): Result<DownloadedBook?> {
        val ext = remote.ext.ifBlank { remote.format.name.lowercase() }
        val remoteFileName = remote.remoteFileName.ifBlank { "${remote.id}.$ext" }
        val destFile = existingFile ?: File(repository.getBooksDir(), "${remote.id}.$ext")
        val tmpFile = File("${destFile.path}.download")
        try {
            val downloaded = client.downloadFile("$BOOKS_SUBFOLDER/$remoteFileName", tmpFile)
                .getOrElse { return Result.failure(it) }
            if (!downloaded || !tmpFile.exists()) return Result.success(null)
            if (!hasFingerprint(tmpFile, remote.contentHash)) {
                return Result.failure(
                    IllegalStateException("雲端書檔不完整或內容不符（${tmpFile.length()} 位元組），沒有放進書庫；雲端修正後會自動重新下載")
                )
            }
            if (tmpFile.length() <= 0L) return Result.success(null)
            runCatching { Files.move(tmpFile.toPath(), destFile.toPath(), StandardCopyOption.REPLACE_EXISTING) }
                .onFailure { return Result.failure(IllegalStateException("無法寫入書檔：${it.message}", it)) }
        } finally {
            tmpFile.delete()
        }

        val parsed = runCatching {
            BookParser.parseMetadataAndCover(destFile, remote.format, remote.title.ifBlank { remote.sourceFileName })
        }.getOrNull()

        val savedCover = parsed?.coverBytes?.takeIf { it.isNotEmpty() }?.let { saveCover(remote.id, it) }

        val book = BookItem(
            id = remote.id,
            title = remote.title.ifBlank { parsed?.title ?: remote.sourceFileName },
            author = remote.author.ifBlank { parsed?.author ?: "未知作者" },
            format = remote.format,
            contentType = if (recorded) remote.contentType else parsed?.contentType ?: remote.contentType,
            localPath = destFile.absolutePath,
            coverPath = savedCover?.getOrNull()?.absolutePath,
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
        return Result.success(DownloadedBook(book, savedCover?.exceptionOrNull()))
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
    ): Result<SyncReport> = runSync(config, syncBookFilesOverride, false, onConfigUpdated, onProgress)

    /**
     * Rebuilds a corrupt cloud sync state from this device, keeping the damaged file under a new name. Changes from
     * other devices that never reached this one can be lost, so call this only after the user has confirmed.
     * If the state turns out to be readable, this is an ordinary sync.
     */
    suspend fun rebuildCorruptCloudState(
        config: CloudSyncConfig,
        onConfigUpdated: (CloudSyncConfig) -> Unit,
        onProgress: suspend (String) -> Unit
    ): Result<SyncReport> = runSync(config, null, true, onConfigUpdated, onProgress)

    private suspend fun runSync(
        config: CloudSyncConfig,
        syncBookFilesOverride: Boolean?,
        rebuildCorruptState: Boolean,
        onConfigUpdated: (CloudSyncConfig) -> Unit,
        onProgress: suspend (String) -> Unit
    ): Result<SyncReport> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val errors = mutableListOf<String>()
            runCatching {
                val effectiveSyncBookFiles = syncBookFilesOverride ?: config.syncBookFiles
                val client = createClient(config, onConfigUpdated)
                var uploadedBooks = 0
                var downloadedBooks = 0
                var deletedCloudFiles = 0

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
                val fetchOnlineCover = onlineCoverFetcher ?: extManager::fetchImageBytesForUrl
                val localOnlineWorks = onlineRepo.getAllWorks()
                val localDeletedOnlineKeys = onlineRepo.getDeletedWorkKeys()

                val localBookmarks = repository.loadAllBookmarksPublic()
                val localDeletedBookmarks = repository.loadDeletedBookmarkIds()
                val localDeletedBooks = repository.loadDeletedBookTombstones()
                val localSavedFolders = repository.loadSavedFolderTimestamps()
                val localDeletedFolders = repository.loadDeletedFolderTimestamps()
                val localSettings = repository.loadSettings()
                val localSettingsUpdatedAt = repository.loadSettingsUpdatedAtMs()
                repository.checkStateReadable(onlineRepo)

                onProgress("正在下載雲端同步紀錄 ($STATE_FILE)…")
                val remoteStateBytes = client.downloadBytes(STATE_FILE).getOrThrow()
                // null means the file does not exist (first sync). A file that exists but cannot be parsed must
                // stop here: continuing would overwrite the cloud record with this device's data. Only when the user
                // asked for a rebuild is it backed up and then treated as missing.
                var damagedState: ByteArray? = null
                val remoteJson = remoteStateBytes?.let { bytes ->
                    runCatching { JSONObject(String(bytes, Charsets.UTF_8)) }.getOrElse { cause ->
                        if (!rebuildCorruptState) {
                            throw CorruptCloudStateException(
                                "雲端同步紀錄 ($STATE_FILE) 損壞或下載不完整，無法解析；已中止同步，未寫入本機與雲端。" +
                                    "請稍後再試；若持續發生，可在雲端同步畫面重建雲端狀態",
                                cause
                            )
                        }
                        damagedState = bytes
                        null
                    }
                }
                val corruptStateBackup = damagedState?.let { damaged ->
                    onProgress("正在備份損壞的雲端同步紀錄…")
                    CloudStateRepair.backUp(client, STATE_FILE, damaged)
                }

                val remoteSupportsFolders = remoteJson?.let {
                    it.has("folderTimestamps") || it.has("deletedFolderTimestamps")
                } ?: false
                val rawRemoteBooks = parseRemoteBooks(remoteJson).filter { it.format != BookFormat.ONLINE }
                val remoteDeletedBooks = parseRemoteDeletedBooks(remoteJson)
                val rawMergedDeletedBooks = mergeDeletedBookTombstones(localDeletedBooks, remoteDeletedBooks)
                val remoteBookmarks = parseRemoteBookmarks(remoteJson)
                val remoteDeletedBookmarks = parseRemoteStringSet(remoteJson, "deletedBookmarkIds")
                val remoteOnlineWorks = parseRemoteOnlineWorks(remoteJson)
                val remoteDeletedOnlineKeys = parseRemoteStringSet(remoteJson, "deletedOnlineWorkKeys")
                val remoteSavedFolders = parseRemoteFolderTimestamps(remoteJson, "folderTimestamps")
                val remoteDeletedFolders = parseRemoteFolderTimestamps(remoteJson, "deletedFolderTimestamps")
                val remoteSettingsUpdatedAt = remoteJson?.optLong("settingsUpdatedAtMs", 0L) ?: 0L
                val remoteSettingsObj = remoteJson?.optJSONObject("settings")

                // Query existing files in remote books/ folder to avoid redundant uploads & clean up deleted files
                var remoteListSucceeded = false
                val cloudBookSizes: Map<String, Long?> = if (effectiveSyncBookFiles) {
                    onProgress("正在比對雲端書檔清單…")
                    val listRes = client.listFiles(BOOKS_SUBFOLDER)
                    remoteListSucceeded = listRes.isSuccess
                    listRes.onFailure { errors.add("讀取雲端書檔清單失敗，這次沒有比對雲端書檔：${it.message}") }
                    CloudLibrary.sizesByName(listRes.getOrDefault(emptyList()))
                } else emptyMap()

                val killedRemoteBooks = mutableListOf<RemoteBookRecord>()
                val remoteBooks = mutableListOf<RemoteBookRecord>()
                for (rb in rawRemoteBooks) {
                    val tombstone = findMatchingTombstone(
                        id = rb.id,
                        contentHash = rb.contentHash,
                        sourceFileName = rb.sourceFileName,
                        fileSizeBytes = rb.fileSizeBytes,
                        tombstones = rawMergedDeletedBooks
                    )
                    if (isKilledByTombstone(rb.addedTime, tombstone)) {
                        killedRemoteBooks.add(rb)
                    } else {
                        remoteBooks.add(rb)
                    }
                }

                val explicitRemoteFilesToDelete = mutableSetOf<String>()
                for (killed in killedRemoteBooks) {
                    if (killed.remoteFileName.isNotBlank()) explicitRemoteFilesToDelete.add(killed.remoteFileName)
                    val fallbackExt = killed.ext.ifBlank { killed.format.name.lowercase() }
                    explicitRemoteFilesToDelete.add("${killed.id}.$fallbackExt")
                }

                // Map old local book ID -> canonical synced book ID (for remapping bookmarks if two devices imported same file separately)
                val bookIdRemap = mutableMapOf<String, String>()
                val mergedBooks = mutableListOf<BookItem>()
                val matchedRemoteIds = mutableSetOf<String>()
                val tombstonedLocalBookIds = mutableSetOf<String>()
                val pendingBookUploads = mutableListOf<Triple<BookItem, File, String>>()
                val pendingBookRepairs = mutableListOf<Pair<BookItem, File>>()

                fun planBookFile(book: BookItem) {
                    // Without the list, a larger file in the cloud could be overwritten.
                    if (!remoteListSucceeded) return
                    val localFile = File(book.localPath)
                    if (!localFile.exists()) return
                    val remoteFileName = buildRemoteBookFileName(book)
                    val action = CloudLibrary.bookFileAction(remoteFileName, cloudBookSizes, localFile.length()) {
                        hasFingerprint(localFile, book.contentHash)
                    }
                    when (action) {
                        CloudLibrary.BookFileAction.NONE -> Unit
                        CloudLibrary.BookFileAction.UPLOAD -> pendingBookUploads.add(Triple(book, localFile, remoteFileName))
                        CloudLibrary.BookFileAction.DOWNLOAD -> pendingBookRepairs.add(book to localFile)
                        CloudLibrary.BookFileAction.REPORT_DAMAGE ->
                            errors.add("「${book.title}」在這台裝置上的書檔不完整或內容不符，沒有上傳；雲端也沒有完整的書檔")
                    }
                }

                // Step A: Reconcile all local books against tombstones & remote records
                for (local in localBooks) {
                    val localTombstone = findMatchingTombstone(
                        id = local.id,
                        contentHash = local.contentHash,
                        sourceFileName = local.sourceFileName,
                        fileSizeBytes = local.fileSizeBytes,
                        tombstones = rawMergedDeletedBooks
                    )
                    if (isKilledByTombstone(local.addedTime, localTombstone)) {
                        tombstonedLocalBookIds.add(local.id)
                        explicitRemoteFilesToDelete.add(buildRemoteBookFileName(local))
                        runCatching { File(local.localPath).delete() }
                        local.coverPath?.let { runCatching { File(it).delete() } }
                        runCatching { File(repository.getContext().cacheDir, "cbr_cache/${local.id}").deleteRecursively() }
                        continue
                    }

                    val remoteMatch = findMatchingRemoteBook(local, remoteBooks, matchedRemoteIds)
                    if (remoteMatch != null) {
                        matchedRemoteIds.add(remoteMatch.id)
                        val canonicalId = remoteMatch.id
                        if (local.id != canonicalId) {
                            bookIdRemap[local.id] = canonicalId
                        }
                        val mergedAddedTime = maxOf(local.addedTime, remoteMatch.addedTime)
                        val merged = if (remoteMatch.lastReadTime > local.lastReadTime) {
                            local.copy(
                                id = canonicalId,
                                tags = if (remoteMatch.tags.isNotEmpty() || remoteSupportsFolders) remoteMatch.tags else local.tags,
                                folderPath = if (remoteMatch.hasFolderPathKey) remoteMatch.folderPath else local.folderPath,
                                lastChapterIndex = remoteMatch.lastChapterIndex,
                                lastCharOffset = remoteMatch.lastCharOffset,
                                lastPageIndex = remoteMatch.lastPageIndex,
                                lastReadTime = remoteMatch.lastReadTime,
                                addedTime = mergedAddedTime,
                                contentType = remoteMatch.contentType,
                                readingProgress = remoteMatch.readingProgress,
                                isRead = remoteMatch.isRead,
                                hasStartedReading = remoteMatch.hasStartedReading
                            )
                        } else {
                            local.copy(id = canonicalId, addedTime = mergedAddedTime)
                        }
                        mergedBooks.add(merged)
                        planBookFile(merged)
                    } else {
                        // Local-only book -> keep locally & upload to cloud if enabled
                        mergedBooks.add(local)
                        planBookFile(local)
                    }
                }

                val totalUploads = pendingBookUploads.size
                pendingBookUploads.forEachIndexed { idx, (bookItem, localFile, remoteFileName) ->
                    onProgress("正在上傳書檔 (${idx + 1} / $totalUploads)：${bookItem.title}…")
                    uploadBookFile(client, remoteFileName, localFile, cloudBookSizes)
                        .onSuccess { if (it) uploadedBooks++ }
                        .onFailure { errors.add("上傳「${bookItem.title}」失敗：${it.message}") }
                }

                for ((bookItem, localFile) in pendingBookRepairs) {
                    onProgress("正在重新下載不完整的書檔：${bookItem.title}…")
                    val repaired = downloadBook(client, toRemoteBookRecord(bookItem), existingFile = localFile)
                        .mapCatching { it ?: throw IllegalStateException("雲端沒有這本書的書檔") }
                        .onFailure { errors.add("重新下載「${bookItem.title}」失敗：${it.message}") }
                        .getOrNull() ?: continue
                    mergedBooks[mergedBooks.indexOfFirst { it.id == bookItem.id }] = bookItem.copy(
                        fileSizeBytes = repaired.book.fileSizeBytes,
                        coverPath = repaired.book.coverPath ?: bookItem.coverPath
                    )
                    repaired.coverError?.let { errors.add(coverErrorMessage(bookItem.title, it)) }
                    // Holds pages of the incomplete file.
                    runCatching { File(repository.getContext().cacheDir, "cbr_cache/${bookItem.id}").deleteRecursively() }
                    downloadedBooks++
                }

                // Step B: Download remote-only books (if effectiveSyncBookFiles is enabled)
                val unmatchedRemoteBooks = remoteBooks.filter { it.id !in matchedRemoteIds }
                val preservedRemoteOnlyRecords = mutableListOf<RemoteBookRecord>()
                val totalDownloads = unmatchedRemoteBooks.size

                unmatchedRemoteBooks.forEachIndexed { dlIdx, remote ->
                    if (!effectiveSyncBookFiles) {
                        preservedRemoteOnlyRecords.add(remote)
                        return@forEachIndexed
                    }
                    onProgress("正在從雲端下載 (${dlIdx + 1} / $totalDownloads)：${remote.title}…")
                    val dlRes = downloadBook(client, remote)
                    dlRes.onFailure { errors.add("下載「${remote.title}」失敗：${it.message}") }
                    val downloaded = dlRes.getOrNull()
                    if (downloaded != null) {
                        mergedBooks.add(downloaded.book)
                        downloadedBooks++
                        downloaded.coverError?.let { errors.add(coverErrorMessage(downloaded.book.title, it)) }
                    } else {
                        // Not in the cloud (e.g. the other device disabled syncBookFiles) or not downloaded: keep its record.
                        preservedRemoteOnlyRecords.add(remote)
                    }
                }

            // Prune any tombstones superseded by a newly re-imported live book (addedTime > deletedAtMs)
            val allLiveBookRecords = mergedBooks.map { toRemoteBookRecord(it) } + preservedRemoteOnlyRecords
            val finalMergedDeletedBooks = rawMergedDeletedBooks.filterNot { t ->
                allLiveBookRecords.any { live ->
                    live.addedTime > t.deletedAtMs && tombstoneMatchesBook(
                        tombstone = t,
                        id = live.id,
                        contentHash = live.contentHash,
                        sourceFileName = live.sourceFileName,
                        fileSizeBytes = live.fileSizeBytes
                    )
                }
            }
            for (t in finalMergedDeletedBooks) {
                if (t.remoteFileName.isNotBlank()) explicitRemoteFilesToDelete.add(t.remoteFileName)
            }
            val deletedBookIdSet = tombstonedLocalBookIds + finalMergedDeletedBooks.map { it.id }.toSet()

            // Step C: Merge Bookmarks (union minus deleted tombstones)
            onProgress("正在合併書籤資料…")
            val tombstonedBmIds = localBookmarks.filter { it.bookId in deletedBookIdSet }.map { it.id }.toSet()
            val mergedDeletedBookmarks = localDeletedBookmarks + remoteDeletedBookmarks + tombstonedBmIds
            val bookmarkMap = LinkedHashMap<String, BookmarkItem>()
            for (bm in remoteBookmarks) {
                if (bm.id !in mergedDeletedBookmarks && bm.bookId !in deletedBookIdSet) {
                    bookmarkMap[bm.id] = bm
                }
            }
            for (bm in localBookmarks) {
                val mappedBookId = bookIdRemap[bm.bookId] ?: bm.bookId
                if (bm.id !in mergedDeletedBookmarks && mappedBookId !in deletedBookIdSet) {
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
            deviceSettingsMerge.saveFailures.forEach { errors.add(it.message.orEmpty()) }

            // Step E: Merge Online Extension Works & Per-Chapter Progress
            val (mergedOnlineWorks, mergedDeletedOnlineKeys) = mergeOnlineWorks(
                localWorks = localOnlineWorks,
                remoteWorks = remoteOnlineWorks,
                localDeleted = localDeletedOnlineKeys,
                remoteDeleted = remoteDeletedOnlineKeys,
                remoteSupportsFolders = remoteSupportsFolders
            )
            // By book, because a cover may be tried twice.
            val onlineCoverErrors = mutableMapOf<String, String>()
            suspend fun fetchMissingOnlineCovers() {
                for (ow in mergedOnlineWorks) {
                    if (!ow.inShelf || ow.thumbnailUrl.isNullOrBlank()) continue
                    val coverFile = File(repository.getCoversDir(), "${ow.bookId}.img")
                    if (coverFile.exists() && coverFile.length() > 0L) continue
                    val bytes = fetchOnlineCover(ow.sourceId, ow.thumbnailUrl)
                    if (bytes == null || bytes.isEmpty()) continue
                    onlineCoverErrors.remove(ow.bookId)?.let { errors.remove(it) }
                    saveCover(ow.bookId, bytes).onFailure {
                        val message = coverErrorMessage(ow.title, it)
                        onlineCoverErrors[ow.bookId] = message
                        errors.add(message)
                    }
                }
            }
            fetchMissingOnlineCovers()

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

                if (remoteListSucceeded) {
                    val localApkMap = extManager.getLocalExtensionApkFiles()
                    for ((pkg, apkFile) in localApkMap) {
                        val remoteApkName = "$EXT_APK_CLOUD_PREFIX$pkg.apk"
                        // Versions differ in size, so a smaller file in the cloud is incomplete or another version. Either way
                        // a complete package may replace it. Never the other way round, so devices do not take turns.
                        if (!apkFile.exists() || !CloudLibrary.isMissingOrSmaller(remoteApkName, cloudBookSizes, apkFile.length())) continue
                        if (runCatching { ZipFile(apkFile).close() }.isFailure) {
                            errors.add("擴充套件「$pkg」在這台裝置上的安裝檔不完整，沒有上傳")
                            continue
                        }
                        onProgress("正在備份擴充套件檔案：$pkg…")
                        uploadBookFile(client, remoteApkName, apkFile, cloudBookSizes)
                            .onFailure { errors.add("上傳擴充套件「$pkg」失敗：${it.message}") }
                    }
                }
            }

            // Re-try fetching covers for synced online works now that any newly synced extensions are active
            if (config.syncExtensions) fetchMissingOnlineCovers()

            // Step F: Persist merged state locally
            repository.checkStateReadable(onlineRepo)
            repository.saveSavedFolderTimestamps(mergedSavedFolders)
            repository.saveDeletedFolderTimestamps(mergedDeletedFolders)
            repository.saveDeletedBookTombstones(finalMergedDeletedBooks)
            repository.saveBooks(mergedBooks)
            onlineRepo.replaceSyncedState(mergedOnlineWorks, mergedDeletedOnlineKeys, repository)
            repository.saveAllBookmarksPublic(mergedBookmarks)
            repository.saveDeletedBookmarkIds(mergedDeletedBookmarks)

            // Step G: Upload merged sync_state.json to cloud
            onProgress("正在上傳合併後的雲端同步紀錄…")
            val allRemoteRecords = mergedBooks.map { toRemoteBookRecord(it) } + preservedRemoteOnlyRecords
            val statePayload = buildSyncStateJson(
                books = allRemoteRecords,
                deletedBooks = finalMergedDeletedBooks,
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
            val stateBytes = statePayload.toString(2).toByteArray(Charsets.UTF_8)
            val damaged = damagedState
            if (damaged != null) {
                CloudStateRepair.replaceState(client, STATE_FILE, damaged, stateBytes)
            } else {
                client.uploadBytes(
                    remotePath = STATE_FILE,
                    data = stateBytes,
                    contentType = "application/json; charset=utf-8"
                ).getOrThrow()
            }

            // Step G2: Delete files of books the user deleted & uninstalled extension APKs from cloud storage
            if (effectiveSyncBookFiles) {
                val expectedLiveBookFiles = allRemoteRecords.flatMap { r ->
                    val fallbackExt = r.ext.ifBlank { r.format.name.lowercase() }
                    listOfNotNull(
                        r.remoteFileName.takeIf { it.isNotBlank() },
                        "${r.id}.$fallbackExt"
                    )
                }.toSet()

                val uninstalledExtApkFiles = if (config.syncExtensions && mergedExtensionsObj != null) {
                    extractUninstalledExtensionApkNames(mergedExtensionsObj)
                } else emptySet()

                val filesToDeleteFromCloud: List<String> = if (remoteListSucceeded) {
                    CloudLibrary.filesToDelete(explicitRemoteFilesToDelete, expectedLiveBookFiles, uninstalledExtApkFiles, cloudBookSizes.keys)
                } else {
                    val killedNames = killedRemoteBooks.flatMap { killed ->
                        val fallbackExt = killed.ext.ifBlank { killed.format.name.lowercase() }
                        listOfNotNull(
                            killed.remoteFileName.takeIf { it.isNotBlank() },
                            "${killed.id}.$fallbackExt"
                        )
                    }.toSet()
                    (killedNames - expectedLiveBookFiles).filter { it.isNotBlank() }.sorted()
                }

                val totalDeletes = filesToDeleteFromCloud.size
                filesToDeleteFromCloud.forEachIndexed { delIdx, fileName ->
                    onProgress("正在刪除雲端已移除檔案 (${delIdx + 1} / $totalDeletes)：$fileName…")
                    client.deleteFile("$BOOKS_SUBFOLDER/$fileName")
                        .onSuccess { deletedCloudFiles++ }
                        .onFailure { errors.add("刪除雲端檔案「$fileName」失敗：${it.message}") }
                }
            }

            val report = SyncReport(
                provider = config.activeProvider,
                uploadedBooks = uploadedBooks,
                downloadedBooks = downloadedBooks,
                deletedBooks = deletedCloudFiles,
                mergedBooksCount = mergedBooks.size + mergedOnlineWorks.count { it.inShelf },
                mergedBookmarksCount = mergedBookmarks.size,
                settingsSynced = settingsSynced || config.syncReaderSettings,
                extensionsSynced = config.syncExtensions,
                errors = errors,
                corruptStateBackup = corruptStateBackup
            )

            val refreshedCfg = repository.loadCloudSyncConfig().copy(
                lastSyncTimeMs = System.currentTimeMillis(),
                lastSyncSummary = report.toDisplaySummary()
            )
            repository.saveCloudSyncConfig(refreshedCfg)
            onConfigUpdated(refreshedCfg)

            report
            }.onFailure { if (it is StateSaveException) saveStoppedSyncResult(config, errors) }
        }
    }

    /**
     * Counts a sync that stopped because its result could not be saved together with the [errors] it already had, so that
     * it is still visible after the app is reopened, unless that cannot be saved either.
     */
    private fun saveStoppedSyncResult(config: CloudSyncConfig, errors: List<String>) {
        runCatching {
            val stored = repository.loadCloudSyncConfig()
            // An unreadable configuration loads as an empty one. Saving that would erase the sign-in.
            if (!stored.isActiveProviderConfigured) return
            repository.saveCloudSyncConfig(
                stored.copy(
                    lastSyncTimeMs = System.currentTimeMillis(),
                    lastSyncSummary = "[${config.activeProvider.label}] 無法寫入這台裝置的同步資料，同步已中止 · ${errors.size + 1} 項異常",
                )
            )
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
                    addedTime = obj.optLong("addedTime", 0L),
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

    private fun parseRemoteDeletedBooks(root: JSONObject?): List<DeletedBookTombstone> {
        val arr = root?.optJSONArray("deletedBooks") ?: return emptyList()
        val list = mutableListOf<DeletedBookTombstone>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            val deletedAt = obj.optLong("deletedAtMs", 0L)
            if (id.isBlank() || deletedAt <= 0L) continue
            list.add(
                DeletedBookTombstone(
                    id = id,
                    contentHash = obj.optString("contentHash", "").trim(),
                    remoteFileName = obj.optString("remoteFileName", "").trim(),
                    sourceFileName = obj.optString("sourceFileName", "").trim(),
                    fileSizeBytes = obj.optLong("fileSizeBytes", 0L).coerceAtLeast(0L),
                    deletedAtMs = deletedAt,
                )
            )
        }
        return list
    }

    private fun tombstoneMatchesBook(
        tombstone: DeletedBookTombstone,
        id: String,
        contentHash: String,
        sourceFileName: String,
        fileSizeBytes: Long,
    ): Boolean {
        if (tombstone.id == id) return true
        if (contentHash.isNotBlank() && tombstone.contentHash.isNotBlank() && tombstone.contentHash == contentHash) {
            return true
        }
        if (sourceFileName.isNotBlank() && fileSizeBytes > 0L &&
            tombstone.sourceFileName.isNotBlank() && tombstone.fileSizeBytes > 0L &&
            tombstone.sourceFileName.equals(sourceFileName, ignoreCase = true) &&
            tombstone.fileSizeBytes == fileSizeBytes
        ) {
            return true
        }
        return false
    }

    private fun findMatchingTombstone(
        id: String,
        contentHash: String,
        sourceFileName: String,
        fileSizeBytes: Long,
        tombstones: List<DeletedBookTombstone>,
    ): DeletedBookTombstone? {
        return tombstones
            .filter { tombstoneMatchesBook(it, id, contentHash, sourceFileName, fileSizeBytes) }
            .maxByOrNull { it.deletedAtMs }
    }

    private fun isKilledByTombstone(bookAddedTime: Long, tombstone: DeletedBookTombstone?): Boolean {
        return tombstone != null && bookAddedTime <= tombstone.deletedAtMs
    }

    private fun mergeDeletedBookTombstones(
        local: List<DeletedBookTombstone>,
        remote: List<DeletedBookTombstone>,
    ): List<DeletedBookTombstone> {
        val merged = mutableListOf<DeletedBookTombstone>()
        for (candidate in (local + remote)) {
            if (candidate.id.isBlank() || candidate.deletedAtMs <= 0L) continue
            val existingIdx = merged.indexOfFirst { cur ->
                cur.id == candidate.id ||
                    (candidate.contentHash.isNotBlank() && cur.contentHash.isNotBlank() && cur.contentHash == candidate.contentHash)
            }
            if (existingIdx < 0) {
                merged.add(candidate)
            } else {
                val prev = merged[existingIdx]
                val newer = if (candidate.deletedAtMs >= prev.deletedAtMs) candidate else prev
                val older = if (candidate.deletedAtMs >= prev.deletedAtMs) prev else candidate
                merged[existingIdx] = newer.copy(
                    contentHash = newer.contentHash.ifBlank { older.contentHash },
                    remoteFileName = newer.remoteFileName.ifBlank { older.remoteFileName },
                    sourceFileName = newer.sourceFileName.ifBlank { older.sourceFileName },
                    fileSizeBytes = if (newer.fileSizeBytes > 0L) newer.fileSizeBytes else older.fileSizeBytes,
                )
            }
        }
        return merged.sortedByDescending { it.deletedAtMs }.take(5000)
    }

    private fun extractUninstalledExtensionApkNames(extensionsObj: JSONObject): Set<String> {
        val installedPkgs = mutableSetOf<String>()
        extensionsObj.optJSONArray("installedExtensions")?.let { arr ->
            for (i in 0 until arr.length()) {
                val pkg = arr.optJSONObject(i)?.optString("pkgName")?.trim().orEmpty()
                if (pkg.isNotEmpty()) installedPkgs.add(pkg)
            }
        }
        val out = mutableSetOf<String>()
        extensionsObj.optJSONObject("uninstalledExtensions")?.let { uninstObj ->
            val keys = uninstObj.keys()
            while (keys.hasNext()) {
                val pkg = keys.next().trim()
                if (pkg.isNotEmpty() && pkg !in installedPkgs && uninstObj.optLong(pkg, 0L) > 0L) {
                    out.add("$EXT_APK_CLOUD_PREFIX$pkg.apk")
                }
            }
        }
        return out
    }

    private fun buildSyncStateJson(
        books: List<RemoteBookRecord>,
        deletedBooks: List<DeletedBookTombstone> = emptyList(),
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

        val delBooksArr = JSONArray()
        deletedBooks.forEach { t ->
            delBooksArr.put(JSONObject().apply {
                put("id", t.id)
                put("contentHash", t.contentHash)
                put("remoteFileName", t.remoteFileName)
                put("sourceFileName", t.sourceFileName)
                put("fileSizeBytes", t.fileSizeBytes)
                put("deletedAtMs", t.deletedAtMs)
            })
        }

        return JSONObject().apply {
            put("schemaVersion", 2)
            put("updatedAtMs", System.currentTimeMillis())
            put("books", booksArr)
            put("deletedBooks", delBooksArr)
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
                    deletedBooks = repository.loadDeletedBookTombstones(),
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
                            val actualSize = destFile.length()
                            val computedHash = remote.contentHash.ifBlank { repository.computeFastFingerprint(destFile) }
                            val existingTombstones = repository.loadDeletedBookTombstones()
                            var maxMatchedDeletedAt = 0L
                            val remainingTombstones = existingTombstones.filterNot { t ->
                                val matched = tombstoneMatchesBook(t, remote.id, computedHash, remote.sourceFileName, actualSize)
                                if (matched) maxMatchedDeletedAt = maxOf(maxMatchedDeletedAt, t.deletedAtMs)
                                matched
                            }
                            if (remainingTombstones.size != existingTombstones.size) {
                                repository.saveDeletedBookTombstones(remainingTombstones)
                            }
                            val effectiveAddedTime = if (maxMatchedDeletedAt > 0L) {
                                maxOf(remote.addedTime, maxMatchedDeletedAt + 1L)
                            } else {
                                remote.addedTime
                            }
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
                                    addedTime = effectiveAddedTime,
                                    sourceFileName = remote.sourceFileName,
                                    fileSizeBytes = actualSize,
                                    contentHash = computedHash,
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
