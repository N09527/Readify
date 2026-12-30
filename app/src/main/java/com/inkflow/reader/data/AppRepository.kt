package com.inkflow.reader.data

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.Settings
import com.inkflow.reader.extensions.OnlineLibraryRepository
import com.inkflow.reader.model.*
import com.inkflow.reader.parser.BookParser
import com.inkflow.reader.parser.NaturalSort
import com.inkflow.reader.sync.CloudProviderType
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.DeletedBookTombstone
import com.inkflow.reader.sync.GoogleDriveConfig
import com.inkflow.reader.sync.LocalSyncSnapshot
import com.inkflow.reader.sync.OneDriveConfig
import com.inkflow.reader.sync.SyncCommitAbortedException
import com.inkflow.reader.sync.WebDavConfig
import com.inkflow.reader.sync.mergeForCommit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID

class AppRepository(private val context: Context) {

    companion object {
        private val ioLock = Any()
    }

    /**
     * Holds both locks for a change that touches the shelf and the online library.
     * The order is always online library lock, then [ioLock]; the reverse can deadlock.
     */
    private fun <T> withShelfLock(block: () -> T): T =
        OnlineLibraryRepository.getInstance(context).withLibraryLock { synchronized(ioLock, block) }

    private val booksDir = File(context.filesDir, "books").apply { mkdirs() }
    private val coversDir = File(context.filesDir, "covers").apply { mkdirs() }

    private val booksJsonFile = File(context.filesDir, "bookshelf.json")
    private val bookmarksJsonFile = File(context.filesDir, "bookmarks.json")
    private val settingsJsonFile = File(context.filesDir, "reader_settings.json")
    private val cloudSyncConfigFile = File(context.filesDir, "cloud_sync_config.json")
    private val syncMetaFile = File(context.filesDir, "sync_meta.json")
    private val deviceIdentityFile = File(context.filesDir, "device_identity.json")
    private val deviceProfilesCacheFile = File(context.filesDir, "device_settings_profiles.json")

    data class DeviceSettingsIdentity(
        val deviceId: String,
        val platform: String,
        val formFactor: String,
        val deviceModel: String,
    )

    data class DeviceSettingsMergeResult(
        val effectiveSettings: ReaderSettings,
        val effectiveUpdatedAtMs: Long,
        val appliedFromRemote: Boolean,
        val mergedProfilesJson: JSONObject,
        /** Files of this device that could not be saved and that the sync works without. */
        val saveFailures: List<Throwable> = emptyList(),
    )

    private data class FolderFileCandidate(
        val uri: Uri,
        val displayName: String,
        val sizeBytes: Long,
        val relativePath: String
    )

    fun getContext(): Context = context
    fun getBooksDir(): File = booksDir
    fun getCoversDir(): File = coversDir

    /**
     * Fast content fingerprint (file size + SHA-256 of first 64KB and last 64KB).
     * Runs in ~2ms even for 300MB PDF/CBR comics while uniquely matching identical book files across devices.
     */
    fun computeFastFingerprint(file: File): String {
        if (!file.exists()) return ""
        return runCatching {
            val md = MessageDigest.getInstance("SHA-256")
            val len = file.length()
            md.update(len.toString().toByteArray(Charsets.UTF_8))
            RandomAccessFile(file, "r").use { raf ->
                val chunk = 64 * 1024
                val buf = ByteArray(minOf(chunk.toLong(), len).toInt())
                if (buf.isNotEmpty()) {
                    raf.seek(0L)
                    val read1 = raf.read(buf)
                    if (read1 > 0) md.update(buf, 0, read1)
                }
                if (len > chunk) {
                    val tailLen = minOf(chunk.toLong(), len - chunk).toInt()
                    val tailBuf = ByteArray(tailLen)
                    raf.seek(len - tailLen)
                    val read2 = raf.read(tailBuf)
                    if (read2 > 0) md.update(tailBuf, 0, read2)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }.take(24)
        }.getOrDefault("")
    }

    fun sanitizeTags(rawTags: Collection<String>): List<String> {
        return rawTags
            .map { it.trim() }
            .filter { it.isNotBlank() && it != "未分類" }
            .distinct()
    }

    // ---------------- State Files ----------------

    /** One damaged record costs only itself. Throws if none is usable, so that the backup is used. */
    private fun <T> parseRecords(text: String, parse: (JSONObject) -> T): SafeJsonFile.Parsed<List<T>> {
        val arr = JSONArray(text)
        val records = (0 until arr.length()).mapNotNull { i -> runCatching { parse(arr.getJSONObject(i)) }.getOrNull() }
        check(records.isNotEmpty() || arr.length() == 0) { "no usable record" }
        return SafeJsonFile.Parsed(records, skippedRecords = records.size < arr.length())
    }

    /** Throws if any file a sync reads and writes is unreadable. Call right after reading them. */
    private fun requireStateReadable(onlineRepo: OnlineLibraryRepository) {
        val paused = listOf(booksJsonFile, bookmarksJsonFile, syncMetaFile).any(SafeJsonFile::isPaused)
        if (paused || onlineRepo.isWritePaused) throw StoragePausedException()
    }

    /** Reads every file a sync works on and throws if one of them is unreadable. */
    fun checkStateReadable(onlineRepo: OnlineLibraryRepository) {
        onlineRepo.getAllWorks()
        synchronized(ioLock) {
            loadBooks()
            loadAllBookmarksPublic()
            loadSyncMetaJson()
            requireStateReadable(onlineRepo)
        }
    }

    // ---------------- Bookshelf ----------------

    fun loadBooks(): List<BookItem> = synchronized(ioLock) {
        SafeJsonFile.read(booksJsonFile, emptyList(), StorageHealth.reporter("書架"), { text ->
            parseRecords(text) { obj ->
                val fmt = runCatching { BookFormat.valueOf(obj.optString("format", "TXT")) }
                    .getOrDefault(BookFormat.TXT)
                val defaultContentType = when (fmt) {
                    BookFormat.PDF -> BookContentType.PDF
                    BookFormat.CBZ, BookFormat.CBR, BookFormat.ZIP, BookFormat.ONLINE -> BookContentType.COMIC
                    else -> BookContentType.TEXT
                }
                val contentType = runCatching {
                    val raw = obj.optString("contentType", "")
                    if (raw.isBlank()) defaultContentType else BookContentType.valueOf(raw)
                }.getOrDefault(defaultContentType)

                val lastCh = obj.optInt("lastChapterIndex", 0).coerceAtLeast(0)
                val lastOff = obj.optInt("lastCharOffset", 0).coerceAtLeast(0)
                val lastPg = obj.optInt("lastPageIndex", 0).coerceAtLeast(0)
                val progress = obj.optDouble("readingProgress", 0.0).toFloat().coerceIn(0f, 1f)
                val isRead = obj.optBoolean("isRead", progress >= 0.99f)
                val hasStarted = obj.optBoolean(
                    "hasStartedReading",
                    isRead || progress > 0f || lastCh > 0 || lastOff > 0 || lastPg > 0
                )
                val tagsArr = obj.optJSONArray("tags")
                val parsedTags = if (tagsArr != null) {
                    sanitizeTags((0 until tagsArr.length()).map { idx -> tagsArr.optString(idx) })
                } else {
                    val legacyGroup = obj.optString("groupName", "").trim()
                    if (legacyGroup.isNotBlank() && legacyGroup != "未分類") listOf(legacyGroup) else emptyList()
                }
                val parsedFolderPath = FolderPaths.normalize(obj.optString("folderPath", ""))
                BookItem(
                    id = obj.getString("id"),
                    title = obj.getString("title"),
                    author = obj.optString("author", "未知作者"),
                    format = fmt,
                    contentType = contentType,
                    localPath = obj.getString("localPath"),
                    coverPath = obj.optString("coverPath").takeIf { it.isNotBlank() },
                    tags = parsedTags,
                    folderPath = parsedFolderPath,
                    lastChapterIndex = lastCh,
                    lastCharOffset = lastOff,
                    lastPageIndex = lastPg,
                    lastReadTime = obj.optLong("lastReadTime", System.currentTimeMillis()),
                    addedTime = obj.optLong("addedTime", System.currentTimeMillis()),
                    sourceFileName = obj.optString("sourceFileName", ""),
                    fileSizeBytes = obj.optLong("fileSizeBytes", 0L),
                    contentHash = obj.optString("contentHash", ""),
                    readingProgress = progress,
                    isRead = isRead,
                    hasStartedReading = hasStarted
                )
            }
        }).filter { it.format == BookFormat.ONLINE || File(it.localPath).exists() }
    }

    fun saveBooks(books: List<BookItem>) = synchronized(ioLock) {
        val arr = JSONArray()
        books.forEach { b ->
            arr.put(JSONObject().apply {
                put("id", b.id)
                put("title", b.title)
                put("author", b.author)
                put("format", b.format.name)
                put("contentType", b.contentType.name)
                put("localPath", b.localPath)
                put("coverPath", b.coverPath ?: "")
                put("tags", JSONArray().apply { sanitizeTags(b.tags).forEach { put(it) } })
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
        SafeJsonFile.write(booksJsonFile, arr.toString(2))
    }

    /** Puts a book downloaded from the cloud library on the shelf. */
    fun addDownloadedBook(book: BookItem) = synchronized(ioLock) {
        val current = loadBooks()
        if (SafeJsonFile.isPaused(booksJsonFile)) throw StoragePausedException()
        check(current.none { it.id == book.id }) { "這本書已在書架上" }
        saveBooks(listOf(book) + current)
    }

    fun resolveSupportedFormat(displayName: String): BookFormat? {
        val ext = displayName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "txt" -> BookFormat.TXT
            "epub" -> BookFormat.EPUB
            "pdf" -> BookFormat.PDF
            "cbz" -> BookFormat.CBZ
            "cbr" -> BookFormat.CBR
            "zip" -> BookFormat.ZIP
            "mobi", "prc" -> BookFormat.MOBI
            "azw3", "kf8" -> BookFormat.AZW3
            else -> null
        }
    }

    private fun isDuplicateBook(existing: List<BookItem>, displayName: String, sizeBytes: Long): Boolean {
        if (displayName.isBlank()) return false
        return existing.any { item ->
            item.sourceFileName.equals(displayName, ignoreCase = true) &&
                (sizeBytes <= 0L || item.fileSizeBytes <= 0L || item.fileSizeBytes == sizeBytes)
        }
    }

    private fun copyAndParseBook(
        uri: Uri,
        displayName: String,
        sizeBytes: Long,
        format: BookFormat,
        folderPath: String = ""
    ): BookItem {
        val ext = displayName.substringAfterLast('.', format.name.lowercase()).lowercase()
        val id = UUID.randomUUID().toString()
        val destFile = File(booksDir, "$id.$ext")

        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(destFile).use { output ->
                input.copyTo(output)
            }
        } ?: throw IllegalStateException("無法讀取檔案內容")

        val actualSize = if (sizeBytes > 0L) sizeBytes else destFile.length()
        val hash = computeFastFingerprint(destFile)
        val fallbackTitle = displayName.substringBeforeLast('.').ifBlank { displayName }
        val parsed = BookParser.parseMetadataAndCover(destFile, format, fallbackTitle)

        var coverPath: String? = null
        if (parsed.coverBytes != null && parsed.coverBytes.isNotEmpty()) {
            val coverFile = File(coversDir, "$id.img")
            coverFile.writeBytes(parsed.coverBytes)
            coverPath = coverFile.absolutePath
        }

        val now = resolveImportTimestampAndPruneTombstones(
            id = id,
            contentHash = hash,
            sourceFileName = displayName,
            fileSizeBytes = actualSize
        )
        return BookItem(
            id = id,
            title = parsed.title.ifBlank { fallbackTitle },
            author = parsed.author.ifBlank { "未知作者" },
            format = format,
            contentType = parsed.contentType,
            localPath = destFile.absolutePath,
            coverPath = coverPath,
            tags = emptyList(),
            folderPath = FolderPaths.normalize(folderPath),
            lastReadTime = now,
            addedTime = now,
            sourceFileName = displayName,
            fileSizeBytes = actualSize,
            contentHash = hash
        )
    }

    suspend fun importBooksFromUris(
        uris: List<Uri>,
        targetFolderPath: String = "",
        onProgress: suspend (current: Int, total: Int, fileName: String) -> Unit
    ): BatchImportResult = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext BatchImportResult(0, 0, 0, 0)

        val normTargetFolder = FolderPaths.normalize(targetFolderPath)
        val currentBooks = loadBooks().toMutableList()
        // Importing copies files for minutes; saving that list later would drop the unread shelf.
        if (SafeJsonFile.isPaused(booksJsonFile)) return@withContext BatchImportResult(0, 0, 0, uris.size)
        var imported = 0
        var skippedDup = 0
        var unsupported = 0
        var failed = 0
        var lastTitle: String? = null

        uris.forEachIndexed { idx, uri ->
            val (displayName, sizeBytes) = resolveDisplayNameAndSize(uri)
            val safeName = displayName ?: "未命名書籍"
            onProgress(idx + 1, uris.size, safeName)

            val format = resolveSupportedFormat(safeName)
            if (format == null) {
                unsupported++
                return@forEachIndexed
            }
            if (isDuplicateBook(currentBooks, safeName, sizeBytes)) {
                skippedDup++
                return@forEachIndexed
            }

            runCatching {
                copyAndParseBook(uri, safeName, sizeBytes, format, normTargetFolder)
            }.onSuccess { item ->
                currentBooks.add(0, item)
                imported++
                lastTitle = item.title
                if (imported % 3 == 0) saveBooks(currentBooks)
            }.onFailure {
                failed++
            }
        }

        if (imported > 0) {
            saveBooks(currentBooks)
            if (normTargetFolder.isNotEmpty()) {
                registerFolders(listOf(normTargetFolder))
            }
        }
        BatchImportResult(imported, skippedDup, unsupported, failed, lastTitle)
    }

    private fun resolveTreeRootFolderName(treeUri: Uri, rootDocId: String): String {
        val docUri = runCatching { DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId) }.getOrNull()
        if (docUri != null) {
            val queried = runCatching {
                context.contentResolver.query(
                    docUri,
                    arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx)?.trim() else null
                    } else null
                }
            }.getOrNull()
            if (!queried.isNullOrBlank()) {
                return FolderPaths.sanitizeSegmentName(queried)
            }
        }
        val fallback = rootDocId.substringAfterLast(':').substringAfterLast('/').trim()
        return FolderPaths.sanitizeSegmentName(fallback.ifBlank { "匯入資料夾" })
    }

    suspend fun importBooksFromFolderUri(
        treeUri: Uri,
        targetParentFolder: String = "",
        onProgress: suspend (current: Int, total: Int, fileName: String) -> Unit
    ): BatchImportResult = withContext(Dispatchers.IO) {
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return@withContext BatchImportResult(0, 0, 0, 1)

        val rootFolderName = resolveTreeRootFolderName(treeUri, rootDocId)
        val baseFolderPath = FolderPaths.joinSegment(targetParentFolder, rootFolderName)

        val candidates = mutableListOf<FolderFileCandidate>()
        collectFolderBooksRecursively(treeUri, rootDocId, "", 6, candidates)

        if (candidates.isEmpty()) return@withContext BatchImportResult(0, 0, 0, 0)
        candidates.sortWith(compareBy(NaturalSort.COMPARATOR) { it.relativePath })

        val currentBooks = loadBooks().toMutableList()
        // Importing copies files for minutes; saving that list later would drop the unread shelf.
        if (SafeJsonFile.isPaused(booksJsonFile)) return@withContext BatchImportResult(0, 0, 0, candidates.size)
        val touchedFolders = mutableSetOf<String>()
        if (baseFolderPath.isNotEmpty()) touchedFolders.add(baseFolderPath)
        var imported = 0
        var skippedDup = 0
        var failed = 0
        var lastTitle: String? = null

        candidates.forEachIndexed { idx, candidate ->
            onProgress(idx + 1, candidates.size, candidate.displayName)
            val format = resolveSupportedFormat(candidate.displayName) ?: return@forEachIndexed
            val relativeSubDir = if (candidate.relativePath.contains('/')) {
                candidate.relativePath.substringBeforeLast('/')
            } else {
                ""
            }
            val itemFolderPath = FolderPaths.join(baseFolderPath, relativeSubDir)
            if (itemFolderPath.isNotEmpty()) touchedFolders.add(itemFolderPath)

            if (isDuplicateBook(currentBooks, candidate.displayName, candidate.sizeBytes)) {
                val dupIdx = currentBooks.indexOfFirst { item ->
                    item.sourceFileName.equals(candidate.displayName, ignoreCase = true) &&
                        (candidate.sizeBytes <= 0L || item.fileSizeBytes <= 0L || item.fileSizeBytes == candidate.sizeBytes)
                }
                if (dupIdx >= 0 && currentBooks[dupIdx].folderPath.isBlank() && itemFolderPath.isNotEmpty()) {
                    currentBooks[dupIdx] = currentBooks[dupIdx].copy(
                        folderPath = itemFolderPath,
                        lastReadTime = System.currentTimeMillis()
                    )
                    saveBooks(currentBooks)
                }
                skippedDup++
                return@forEachIndexed
            }

            runCatching {
                copyAndParseBook(candidate.uri, candidate.displayName, candidate.sizeBytes, format, itemFolderPath)
            }.onSuccess { item ->
                currentBooks.add(0, item)
                imported++
                lastTitle = item.title
                if (imported % 3 == 0) saveBooks(currentBooks)
            }.onFailure {
                failed++
            }
        }

        if (imported > 0) saveBooks(currentBooks)
        if (touchedFolders.isNotEmpty() && (imported > 0 || skippedDup > 0)) {
            registerFolders(touchedFolders)
        }
        BatchImportResult(imported, skippedDup, 0, failed, lastTitle)
    }

    private fun collectFolderBooksRecursively(
        treeUri: Uri,
        parentDocId: String,
        relativePrefix: String,
        maxDepth: Int,
        out: MutableList<FolderFileCandidate>
    ) {
        if (maxDepth < 0) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE
        )

        runCatching {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)

                while (cursor.moveToNext()) {
                    val childId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim().orEmpty() else continue
                    if (name.isBlank() || name.startsWith(".")) continue

                    val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                    val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                    val relPath = if (relativePrefix.isEmpty()) name else "$relativePrefix/$name"

                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (!name.equals("Android", ignoreCase = true) && !name.equals("__MACOSX", ignoreCase = true)) {
                            collectFolderBooksRecursively(treeUri, childId, relPath, maxDepth - 1, out)
                        }
                    } else if (resolveSupportedFormat(name) != null) {
                        val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                        out.add(FolderFileCandidate(fileUri, name, size, relPath))
                    }
                }
            }
        }
    }

    suspend fun refreshContentTypeIfNeeded(book: BookItem): BookItem = withContext(Dispatchers.IO) {
        if (book.format == BookFormat.EPUB && book.contentType == BookContentType.TEXT) {
            val info = BookParser.inspectEpubComic(File(book.localPath), book.title)
            if (info.isComic) {
                val updatedBook = book.copy(contentType = BookContentType.COMIC)
                updateBookContentType(book.id, BookContentType.COMIC)
                return@withContext updatedBook
            }
        }
        book
    }

    fun buildCanonicalRemoteBookFileName(book: BookItem): String {
        val ext = File(book.localPath).extension.lowercase().ifBlank { book.format.name.lowercase() }
        return "${book.id}.$ext"
    }

    fun deleteBook(bookId: String) = deleteBooks(setOf(bookId))

    /**
     * Records the deletion first and deletes only what is recorded, or the next sync would bring it back.
     * Throws [BooksNotDeletedException] if books are kept because of that, and [StateSaveException] if they are
     * deleted but another file could not be saved, which the next sync makes up for.
     */
    fun deleteBooks(bookIds: Set<String>) {
        if (bookIds.isEmpty()) return
        withShelfLock { deleteBooks(bookIds, folder = null) }
    }

    /** [folder] is deleted together with [bookIds], which are the books inside it. */
    private fun deleteBooks(bookIds: Set<String>, folder: String?) {
        val current = loadBooks()
        if (SafeJsonFile.isPaused(booksJsonFile)) throw BooksNotDeletedException(bookIds.size, 0, StoragePausedException())
        val (onlineBooks, localBooks) = current.filter { it.id in bookIds }.partition { it.format == BookFormat.ONLINE }
        val onlineIds = onlineBooks.map { it.id }.toSet()
        val tombstones = localBooks.map(::tombstoneFor)
        val removedIds = mutableSetOf<String>()

        fun record() {
            com.inkflow.reader.extensions.OnlineLibraryRepository.getInstance(context)
                .handleShelfBooksDeleted(onlineIds).getOrThrow()
            removedIds += onlineIds
            recordDeletions(tombstones, bookIds - onlineIds, folder, current)
            removedIds += bookIds
        }

        var failure = runCatching { record() }.exceptionOrNull()
        if (failure is StateSaveException) {
            // The disk may be full. These pages can be extracted again.
            localBooks.forEach { deleteExtractedPages(it) }
            failure = runCatching { record() }.exceptionOrNull()
        }
        if (failure != null && localBooks.isNotEmpty() && !mayHaveCloud()) {
            // Nothing can bring these books back, and deleting them is how the user makes room.
            localBooks.forEach { deleteFilesOf(it) }
            removedIds += bookIds - onlineIds
            failure = runCatching { record() }.exceptionOrNull()
        }

        val removedBooks = (onlineBooks + localBooks).filter { it.id in removedIds }
        removedBooks.forEach { deleteFilesOf(it) }
        // Each on its own: the deletion is recorded, so one failure must not stop the rest.
        val saves = if (removedIds.isEmpty()) emptyList() else listOf(
            runCatching { saveBooks(current.filterNot { it.id in removedIds }) },
            runCatching {
                synchronized(ioLock) {
                    saveAllBookmarksPublic(loadAllBookmarksPublic().filterNot { it.bookId in removedIds })
                }
            },
        )

        val keptCount = onlineBooks.size + localBooks.size - removedBooks.size
        // A folder without books counts as not deleted, too.
        if (failure != null && (keptCount > 0 || removedBooks.isEmpty())) {
            throw BooksNotDeletedException(keptCount, removedBooks.size, failure)
        }
        if (failure != null && folder != null) throw failure
        saves.forEach { it.getOrThrow() }
    }

    private fun tombstoneFor(book: BookItem): DeletedBookTombstone {
        val localFile = File(book.localPath)
        return DeletedBookTombstone(
            id = book.id,
            contentHash = book.contentHash.ifBlank { computeFastFingerprint(localFile) },
            remoteFileName = buildCanonicalRemoteBookFileName(book),
            sourceFileName = book.sourceFileName,
            fileSizeBytes = if (book.fileSizeBytes > 0L) book.fileSizeBytes else localFile.length(),
            deletedAtMs = maxOf(System.currentTimeMillis(), book.addedTime),
        )
    }

    private fun deleteFilesOf(book: BookItem) {
        if (book.format != BookFormat.ONLINE) File(book.localPath).delete()
        book.coverPath?.let { File(it).delete() }
        deleteExtractedPages(book)
    }

    private fun deleteExtractedPages(book: BookItem) {
        File(context.cacheDir, "cbr_cache/${book.id}").deleteRecursively()
    }

    /**
     * Also true for a cloud that is set up but not selected, because the user may switch back to it,
     * and if the settings cannot be read.
     */
    private fun mayHaveCloud(): Boolean = synchronized(ioLock) {
        if (!cloudSyncConfigFile.exists()) return false
        if (runCatching { JSONObject(cloudSyncConfigFile.readText(Charsets.UTF_8)) }.isFailure) return true
        val config = loadCloudSyncConfig()
        config.webDav.isConfigured || config.googleDrive.isAuthorized || config.oneDrive.isAuthorized
    }

    fun updateBookProgress(
        bookId: String,
        chapterIndex: Int,
        charOffset: Int,
        progressFraction: Float
    ) = synchronized(ioLock) {
        val clamped = progressFraction.coerceIn(0f, 1f)
        val now = System.currentTimeMillis()
        val updated = loadBooks().map { book ->
            if (book.id == bookId) {
                val nowRead = book.isRead || clamped >= 0.99f
                val newProgress = if (nowRead && clamped < 0.99f) book.readingProgress.coerceAtLeast(clamped) else clamped
                val unchanged = book.hasStartedReading &&
                    book.lastChapterIndex == chapterIndex &&
                    book.lastCharOffset == charOffset &&
                    book.isRead == nowRead &&
                    kotlin.math.abs(book.readingProgress - newProgress) < 0.0005f
                book.copy(
                    lastChapterIndex = chapterIndex,
                    lastCharOffset = charOffset,
                    readingProgress = newProgress,
                    isRead = nowRead,
                    hasStartedReading = true,
                    lastReadTime = if (unchanged) book.lastReadTime else now
                )
            } else book
        }
        saveBooks(updated)
    }

    fun updateVisualBookProgress(
        bookId: String,
        pageIndex: Int,
        progressFraction: Float
    ) = synchronized(ioLock) {
        val clamped = progressFraction.coerceIn(0f, 1f)
        val now = System.currentTimeMillis()
        val updated = loadBooks().map { book ->
            if (book.id == bookId) {
                val nowRead = book.isRead || clamped >= 0.99f
                val newProgress = if (nowRead && clamped < 0.99f) book.readingProgress.coerceAtLeast(clamped) else clamped
                val unchanged = book.hasStartedReading &&
                    book.lastPageIndex == pageIndex &&
                    book.isRead == nowRead &&
                    kotlin.math.abs(book.readingProgress - newProgress) < 0.0005f
                book.copy(
                    lastPageIndex = pageIndex,
                    readingProgress = newProgress,
                    isRead = nowRead,
                    hasStartedReading = true,
                    lastReadTime = if (unchanged) book.lastReadTime else now
                )
            } else book
        }
        saveBooks(updated)
    }

    fun markBookOpened(bookId: String): BookItem? = synchronized(ioLock) {
        val now = System.currentTimeMillis()
        var openedBook: BookItem? = null
        var mutated = false
        val updated = loadBooks().map { book ->
            if (book.id == bookId) {
                val shouldUpdate = if (book.format == BookFormat.ONLINE) book.isInProgress else true
                if (shouldUpdate) {
                    val nextStarted = if (book.format == BookFormat.ONLINE || book.isMarkedOrFinishedRead) {
                        book.hasStartedReading
                    } else {
                        true
                    }
                    val next = book.copy(
                        hasStartedReading = nextStarted,
                        lastReadTime = now
                    )
                    openedBook = next
                    mutated = true
                    next
                } else {
                    openedBook = book
                    book
                }
            } else book
        }
        if (mutated) {
            saveBooks(updated)
        }
        openedBook
    }

    fun setBookReadStatus(bookId: String, isRead: Boolean) = setBooksReadStatus(setOf(bookId), isRead)

    fun setBooksReadStatus(bookIds: Set<String>, isRead: Boolean) {
        if (bookIds.isEmpty()) return
        withShelfLock {
            val now = System.currentTimeMillis()
            val updated = loadBooks().map { book ->
                if (book.id in bookIds) {
                    if (isRead) {
                        book.copy(
                            isRead = true,
                            hasStartedReading = true,
                            readingProgress = 1f,
                            lastReadTime = now
                        )
                    } else {
                        book.copy(
                            isRead = false,
                            hasStartedReading = false,
                            readingProgress = 0f,
                            lastChapterIndex = 0,
                            lastCharOffset = 0,
                            lastPageIndex = 0,
                            lastReadTime = now
                        )
                    }
                } else book
            }
            saveBooks(updated)
            com.inkflow.reader.extensions.OnlineLibraryRepository.getInstance(context)
                .handleShelfBookReadStatusUpdated(bookIds, isRead)
        }
    }

    /**
     * Automatically repairs covers (and author metadata) for previously imported MOBI / AZW3 books
     * whose cover was missing before v9's improved MOBI cover extractor.
     */
    suspend fun repairMissingMobiCovers(): Boolean = withContext(Dispatchers.IO) {
        val current = loadBooks()
        var anyChanged = false
        val updated = current.map { book ->
            val missingCover = book.coverPath.isNullOrBlank() || !File(book.coverPath).exists()
            if (book.format in setOf(BookFormat.MOBI, BookFormat.AZW3) && missingCover) {
                val file = File(book.localPath)
                if (file.exists()) {
                    val parsed = BookParser.parseMetadataAndCover(file, book.format, book.title)
                    var newCoverPath = book.coverPath
                    if (parsed.coverBytes != null && parsed.coverBytes.isNotEmpty()) {
                        val coverFile = File(coversDir, "${book.id}.img")
                        coverFile.writeBytes(parsed.coverBytes)
                        newCoverPath = coverFile.absolutePath
                        anyChanged = true
                    }
                    val newAuthor = if (book.author in setOf("未知作者", "Kindle 電子書") && parsed.author.isNotBlank() && parsed.author != "Kindle 電子書") {
                        anyChanged = true
                        parsed.author
                    } else book.author
                    book.copy(coverPath = newCoverPath, author = newAuthor)
                } else book
            } else book
        }
        if (anyChanged) {
            saveBooks(updated)
        }
        anyChanged
    }

    fun updateBookTags(bookId: String, newTags: List<String>) {
        val clean = sanitizeTags(newTags)
        val now = System.currentTimeMillis()
        withShelfLock {
            val updated = loadBooks().map { book ->
                if (book.id == bookId) book.copy(tags = clean, lastReadTime = now) else book
            }
            saveBooks(updated)
            com.inkflow.reader.extensions.OnlineLibraryRepository.getInstance(context)
                .handleShelfBookTagsUpdated(setOf(bookId), this)
        }
    }

    fun addTagsToBooks(bookIds: Set<String>, tagsToAdd: Collection<String>) {
        val clean = sanitizeTags(tagsToAdd)
        if (bookIds.isEmpty() || clean.isEmpty()) return
        val now = System.currentTimeMillis()
        withShelfLock {
            val updated = loadBooks().map { book ->
                if (book.id in bookIds) book.copy(tags = sanitizeTags(book.tags + clean), lastReadTime = now) else book
            }
            saveBooks(updated)
            com.inkflow.reader.extensions.OnlineLibraryRepository.getInstance(context)
                .handleShelfBookTagsUpdated(bookIds, this)
        }
    }

    fun removeTagsFromBooks(bookIds: Set<String>, tagsToRemove: Collection<String>) {
        val removeSet = sanitizeTags(tagsToRemove).toSet()
        if (bookIds.isEmpty() || removeSet.isEmpty()) return
        val now = System.currentTimeMillis()
        withShelfLock {
            val updated = loadBooks().map { book ->
                if (book.id in bookIds) book.copy(tags = book.tags.filterNot { it in removeSet }, lastReadTime = now) else book
            }
            saveBooks(updated)
            com.inkflow.reader.extensions.OnlineLibraryRepository.getInstance(context)
                .handleShelfBookTagsUpdated(bookIds, this)
        }
    }

    fun updateBookContentType(bookId: String, newType: BookContentType) {
        synchronized(ioLock) {
            val updated = loadBooks().map { book ->
                if (book.id == bookId) book.copy(contentType = newType) else book
            }
            saveBooks(updated)
        }
    }

    // ---------------- Bookshelf Multi-Level Folders ----------------

    fun loadSavedFolderTimestamps(): Map<String, Long> = synchronized(ioLock) {
        val meta = loadSyncMetaJson()
        val obj = meta.optJSONObject("savedFolderTimestamps")
        val out = LinkedHashMap<String, Long>()
        if (obj != null) {
            val keys = obj.keys()
            while (keys.hasNext()) {
                val raw = keys.next()
                val norm = FolderPaths.normalize(raw)
                if (norm.isNotEmpty()) {
                    out[norm] = maxOf(out[norm] ?: 0L, obj.optLong(raw, 1L).coerceAtLeast(1L))
                }
            }
        }
        val legacyArr = meta.optJSONArray("savedFolders")
        if (legacyArr != null) {
            for (i in 0 until legacyArr.length()) {
                val norm = FolderPaths.normalize(legacyArr.optString(i))
                if (norm.isNotEmpty() && norm !in out) {
                    out[norm] = 1L
                }
            }
        }
        out
    }

    fun saveSavedFolderTimestamps(map: Map<String, Long>) = synchronized(ioLock) {
        val meta = loadSyncMetaJson()
        val obj = JSONObject()
        map.forEach { (path, ts) ->
            val norm = FolderPaths.normalize(path)
            if (norm.isNotEmpty() && ts > 0L) {
                obj.put(norm, ts)
            }
        }
        meta.put("savedFolderTimestamps", obj)
        meta.remove("savedFolders")
        saveSyncMetaJson(meta)
    }

    fun loadDeletedFolderTimestamps(): Map<String, Long> = synchronized(ioLock) {
        val meta = loadSyncMetaJson()
        val obj = meta.optJSONObject("deletedFolderTimestamps") ?: return emptyMap()
        val out = LinkedHashMap<String, Long>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val raw = keys.next()
            val norm = FolderPaths.normalize(raw)
            if (norm.isNotEmpty()) {
                out[norm] = maxOf(out[norm] ?: 0L, obj.optLong(raw, 1L).coerceAtLeast(1L))
            }
        }
        out
    }

    fun saveDeletedFolderTimestamps(map: Map<String, Long>) = synchronized(ioLock) {
        val meta = loadSyncMetaJson()
        val obj = JSONObject()
        map.forEach { (path, ts) ->
            val norm = FolderPaths.normalize(path)
            if (norm.isNotEmpty() && ts > 0L) {
                obj.put(norm, ts)
            }
        }
        meta.put("deletedFolderTimestamps", obj)
        saveSyncMetaJson(meta)
    }

    fun loadSavedFolders(): Set<String> = loadSavedFolderTimestamps().keys

    fun registerFolders(paths: Collection<String>) = synchronized(ioLock) {
        val expanded = paths.flatMap { FolderPaths.ancestorsAndSelf(it) }.distinct()
        if (expanded.isEmpty()) return
        val now = System.currentTimeMillis()
        val saved = loadSavedFolderTimestamps().toMutableMap()
        val deleted = loadDeletedFolderTimestamps().toMutableMap()
        for (p in expanded) {
            saved[p] = now
            deleted.remove(p)
        }
        saveSavedFolderTimestamps(saved)
        saveDeletedFolderTimestamps(deleted)
    }

    fun createFolder(folderPath: String): String {
        val norm = FolderPaths.normalize(folderPath)
        if (norm.isEmpty()) return ""
        registerFolders(listOf(norm))
        return norm
    }

    fun moveBooksToFolder(bookIds: Set<String>, targetFolderPath: String) {
        if (bookIds.isEmpty()) return
        val normTarget = FolderPaths.normalize(targetFolderPath)
        if (normTarget.isNotEmpty()) {
            registerFolders(listOf(normTarget))
        }
        val now = System.currentTimeMillis()
        withShelfLock {
            val updated = loadBooks().map { book ->
                if (book.id in bookIds) {
                    book.copy(folderPath = normTarget, lastReadTime = now)
                } else {
                    book
                }
            }
            saveBooks(updated)
            com.inkflow.reader.extensions.OnlineLibraryRepository.getInstance(context)
                .handleShelfBookFoldersUpdated(bookIds, this)
        }
    }

    fun renameFolder(oldFolderPath: String, newSegmentName: String): String {
        val oldNorm = FolderPaths.normalize(oldFolderPath)
        val cleanSeg = FolderPaths.sanitizeSegmentName(newSegmentName)
        if (oldNorm.isEmpty() || cleanSeg.isEmpty()) return oldNorm
        val newNorm = FolderPaths.joinSegment(FolderPaths.parentOf(oldNorm), cleanSeg)
        if (newNorm == oldNorm) return oldNorm
        rewriteFolderPrefixInternal(oldNorm, newNorm)
        return newNorm
    }

    fun moveFolder(oldFolderPath: String, newParentFolderPath: String): String {
        val oldNorm = FolderPaths.normalize(oldFolderPath)
        val parentNorm = FolderPaths.normalize(newParentFolderPath)
        if (oldNorm.isEmpty()) return ""
        if (parentNorm == oldNorm || FolderPaths.isStrictDescendant(parentNorm, oldNorm)) {
            return oldNorm
        }
        val newNorm = FolderPaths.joinSegment(parentNorm, FolderPaths.nameOf(oldNorm))
        if (newNorm == oldNorm) return oldNorm
        rewriteFolderPrefixInternal(oldNorm, newNorm)
        return newNorm
    }

    fun deleteFolder(folderPath: String, deleteBooksInside: Boolean) {
        val oldNorm = FolderPaths.normalize(folderPath)
        if (oldNorm.isEmpty()) return
        if (!deleteBooksInside) {
            val parentNorm = FolderPaths.parentOf(oldNorm)
            rewriteFolderPrefixInternal(oldNorm, parentNorm)
            return
        }
        withShelfLock {
            val booksInside = loadBooks().filter { FolderPaths.isInsideOrEqual(it.folderPath, oldNorm) }
            deleteBooks(booksInside.map { it.id }.toSet(), folder = oldNorm)
        }
    }

    private fun rewriteFolderPrefixInternal(oldNorm: String, newNorm: String) {
        withShelfLock {
            val now = System.currentTimeMillis()
            val currentBooks = loadBooks()
            val affectedBookIds = mutableSetOf<String>()
            val updatedBooks = currentBooks.map { book ->
                if (FolderPaths.isInsideOrEqual(book.folderPath, oldNorm)) {
                    affectedBookIds.add(book.id)
                    book.copy(
                        folderPath = FolderPaths.rewritePrefix(book.folderPath, oldNorm, newNorm),
                        lastReadTime = now
                    )
                } else {
                    book
                }
            }
            if (affectedBookIds.isNotEmpty()) {
                saveBooks(updatedBooks)
                com.inkflow.reader.extensions.OnlineLibraryRepository.getInstance(context)
                    .handleShelfBookFoldersUpdated(affectedBookIds, this)
            }

            synchronized(ioLock) {
                val saved = loadSavedFolderTimestamps().toMutableMap()
                val deleted = loadDeletedFolderTimestamps().toMutableMap()
                val previousSubtree = (
                    saved.keys +
                        currentBooks.flatMap { FolderPaths.ancestorsAndSelf(it.folderPath) } +
                        listOf(oldNorm)
                    ).filter { FolderPaths.isInsideOrEqual(it, oldNorm) }.distinct()

                for (f in previousSubtree) {
                    saved.remove(f)
                    deleted[f] = now
                }
                for (f in previousSubtree) {
                    val rewritten = FolderPaths.rewritePrefix(f, oldNorm, newNorm)
                    for (anc in FolderPaths.ancestorsAndSelf(rewritten)) {
                        saved[anc] = now + 1L
                        deleted.remove(anc)
                    }
                }
                for (anc in FolderPaths.ancestorsAndSelf(newNorm)) {
                    saved[anc] = now + 1L
                    deleted.remove(anc)
                }
                saveSavedFolderTimestamps(saved)
                saveDeletedFolderTimestamps(deleted)
            }
        }
    }

    // ---------------- Local Fonts Discovery ----------------

    suspend fun scanLocalFonts(customFolderUri: String?): List<LocalFontItem> = withContext(Dispatchers.IO) {
        FontManager.scanAvailableFonts(context, customFolderUri)
    }

    // ---------------- Bookmarks ----------------

    fun loadAllBookmarksPublic(): List<BookmarkItem> = synchronized(ioLock) {
        SafeJsonFile.read(bookmarksJsonFile, emptyList(), StorageHealth.reporter("書籤"), { text ->
            parseRecords(text) { obj ->
                BookmarkItem(
                    id = obj.getString("id"),
                    bookId = obj.getString("bookId"),
                    chapterIndex = obj.getInt("chapterIndex"),
                    chapterTitle = obj.optString("chapterTitle", ""),
                    charOffset = obj.getInt("charOffset"),
                    preview = obj.optString("preview", ""),
                    createdAt = obj.optLong("createdAt", System.currentTimeMillis())
                )
            }
        })
    }

    fun saveAllBookmarksPublic(items: List<BookmarkItem>) = synchronized(ioLock) {
        val arr = JSONArray()
        items.forEach { bm ->
            arr.put(JSONObject().apply {
                put("id", bm.id)
                put("bookId", bm.bookId)
                put("chapterIndex", bm.chapterIndex)
                put("chapterTitle", bm.chapterTitle)
                put("charOffset", bm.charOffset)
                put("preview", bm.preview)
                put("createdAt", bm.createdAt)
            })
        }
        SafeJsonFile.write(bookmarksJsonFile, arr.toString(2))
    }

    fun loadBookmarksForBook(bookId: String): List<BookmarkItem> {
        return loadAllBookmarksPublic()
            .filter { it.bookId == bookId }
            .sortedByDescending { it.createdAt }
    }

    fun addBookmark(bookmark: BookmarkItem) = synchronized(ioLock) {
        val list = loadAllBookmarksPublic().toMutableList()
        list.add(0, bookmark)
        saveAllBookmarksPublic(list)
    }

    fun deleteBookmark(bookmarkId: String) = synchronized(ioLock) {
        saveDeletedBookmarkIds(loadDeletedBookmarkIds() + bookmarkId)
        saveAllBookmarksPublic(loadAllBookmarksPublic().filterNot { it.id == bookmarkId })
    }

    // ---------------- Sync Metadata (Tombstones & Settings Timestamp) ----------------

    /** Tests replace this to see what a full disk does. */
    internal var writeSyncMetaFile: (File, String) -> Unit = { file, text -> SafeJsonFile.write(file, text) }

    /** What [updateSyncMeta] is working on. Guarded by [ioLock]. */
    private var syncMetaInUpdate: JSONObject? = null

    private fun loadSyncMetaJson(): JSONObject =
        syncMetaInUpdate ?: SafeJsonFile.read(syncMetaFile, JSONObject(), StorageHealth.reporter("刪除紀錄與資料夾"), { text ->
            SafeJsonFile.Parsed(JSONObject(text))
        })

    private fun saveSyncMetaJson(obj: JSONObject) {
        if (syncMetaInUpdate == null) writeSyncMetaFile(syncMetaFile, obj.toString(2))
    }

    /** Saves everything [change] saves in this file in one write. Throws if the file cannot be read or written. */
    private fun updateSyncMeta(change: () -> Unit) = synchronized(ioLock) {
        val meta = loadSyncMetaJson()
        // A write would be dropped without an error.
        if (SafeJsonFile.isPaused(syncMetaFile)) throw StoragePausedException()
        syncMetaInUpdate = meta
        try {
            change()
        } finally {
            syncMetaInUpdate = null
        }
        saveSyncMetaJson(meta)
    }

    fun loadDeletedBookmarkIds(): Set<String> = synchronized(ioLock) {
        val arr = loadSyncMetaJson().optJSONArray("deletedBookmarkIds") ?: return emptySet()
        val out = mutableSetOf<String>()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i).trim()
            if (s.isNotBlank()) out.add(s)
        }
        return out
    }

    fun saveDeletedBookmarkIds(ids: Set<String>) = synchronized(ioLock) {
        val meta = loadSyncMetaJson()
        val arr = JSONArray()
        ids.forEach { arr.put(it) }
        meta.put("deletedBookmarkIds", arr)
        saveSyncMetaJson(meta)
    }

    fun loadDeletedBookTombstones(): List<DeletedBookTombstone> = synchronized(ioLock) {
        val arr = loadSyncMetaJson().optJSONArray("deletedBooks") ?: return emptyList()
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
        deduplicateDeletedBookTombstones(list)
    }

    fun saveDeletedBookTombstones(items: List<DeletedBookTombstone>) = synchronized(ioLock) {
        val deduped = deduplicateDeletedBookTombstones(items).take(5000)
        val meta = loadSyncMetaJson()
        val arr = JSONArray()
        deduped.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("contentHash", item.contentHash)
                    put("remoteFileName", item.remoteFileName)
                    put("sourceFileName", item.sourceFileName)
                    put("fileSizeBytes", item.fileSizeBytes)
                    put("deletedAtMs", item.deletedAtMs)
                }
            )
        }
        meta.put("deletedBooks", arr)
        saveSyncMetaJson(meta)
    }

    /** Records all of it or nothing. [books] is the shelf before the deletion. */
    private fun recordDeletions(
        tombstones: List<DeletedBookTombstone>,
        bookIds: Set<String>,
        folder: String?,
        books: List<BookItem>,
    ) = synchronized(ioLock) {
        val bookmarkIds = loadAllBookmarksPublic().filter { it.bookId in bookIds }.map { it.id }
        if (tombstones.isEmpty() && bookmarkIds.isEmpty() && folder == null) return
        updateSyncMeta {
            if (tombstones.isNotEmpty()) saveDeletedBookTombstones(loadDeletedBookTombstones() + tombstones)
            if (bookmarkIds.isNotEmpty()) saveDeletedBookmarkIds(loadDeletedBookmarkIds() + bookmarkIds)
            if (folder != null) recordDeletedFolder(folder, books)
        }
    }

    private fun recordDeletedFolder(folder: String, books: List<BookItem>) {
        val now = System.currentTimeMillis()
        val saved = loadSavedFolderTimestamps().toMutableMap()
        val deleted = loadDeletedFolderTimestamps().toMutableMap()
        val known = saved.keys + books.flatMap { FolderPaths.ancestorsAndSelf(it.folderPath) } + folder
        for (path in known.filter { FolderPaths.isInsideOrEqual(it, folder) }) {
            saved.remove(path)
            deleted[path] = now
        }
        saveSavedFolderTimestamps(saved)
        saveDeletedFolderTimestamps(deleted)
    }

    fun resolveImportTimestampAndPruneTombstones(
        id: String,
        contentHash: String,
        sourceFileName: String,
        fileSizeBytes: Long,
    ): Long = synchronized(ioLock) {
        val existing = loadDeletedBookTombstones()
        if (existing.isEmpty()) return System.currentTimeMillis()
        var maxMatchedTs = 0L
        val remaining = existing.filterNot { t ->
            val matched = t.id == id ||
                (contentHash.isNotBlank() && t.contentHash.isNotBlank() && t.contentHash == contentHash) ||
                (sourceFileName.isNotBlank() && fileSizeBytes > 0L &&
                    t.sourceFileName.isNotBlank() && t.fileSizeBytes > 0L &&
                    t.sourceFileName.equals(sourceFileName, ignoreCase = true) &&
                    t.fileSizeBytes == fileSizeBytes)
            if (matched) {
                maxMatchedTs = maxOf(maxMatchedTs, t.deletedAtMs)
            }
            matched
        }
        if (remaining.size != existing.size) {
            saveDeletedBookTombstones(remaining)
        }
        maxOf(System.currentTimeMillis(), if (maxMatchedTs > 0L) maxMatchedTs + 1L else 0L)
    }

    private fun deduplicateDeletedBookTombstones(items: List<DeletedBookTombstone>): List<DeletedBookTombstone> {
        if (items.isEmpty()) return emptyList()
        val byId = LinkedHashMap<String, DeletedBookTombstone>()
        for (item in items) {
            if (item.id.isBlank() || item.deletedAtMs <= 0L) continue
            val prev = byId[item.id]
            if (prev == null) {
                byId[item.id] = item
            } else {
                val newer = if (item.deletedAtMs >= prev.deletedAtMs) item else prev
                val older = if (item.deletedAtMs >= prev.deletedAtMs) prev else item
                byId[item.id] = newer.copy(
                    contentHash = newer.contentHash.ifBlank { older.contentHash },
                    remoteFileName = newer.remoteFileName.ifBlank { older.remoteFileName },
                    sourceFileName = newer.sourceFileName.ifBlank { older.sourceFileName },
                    fileSizeBytes = if (newer.fileSizeBytes > 0L) newer.fileSizeBytes else older.fileSizeBytes,
                )
            }
        }
        return byId.values.sortedByDescending { it.deletedAtMs }
    }

    fun loadSettingsUpdatedAtMs(): Long = synchronized(ioLock) {
        loadSyncMetaJson().optLong("settingsUpdatedAtMs", 0L)
    }

    private fun saveSettingsUpdatedAtMs(ts: Long) = synchronized(ioLock) {
        val meta = loadSyncMetaJson()
        meta.put("settingsUpdatedAtMs", ts)
        saveSyncMetaJson(meta)
    }

    // ---------------- Sync Snapshot & Commit ----------------

    /** Reads everything a sync works on in one consistent step. */
    fun readSyncSnapshot(onlineRepo: OnlineLibraryRepository): LocalSyncSnapshot = onlineRepo.withLibraryLock {
        synchronized(ioLock) {
            LocalSyncSnapshot(
                books = loadBooks().filter { it.format != BookFormat.ONLINE },
                deletedBooks = loadDeletedBookTombstones(),
                bookmarks = loadAllBookmarksPublic(),
                deletedBookmarkIds = loadDeletedBookmarkIds(),
                savedFolders = loadSavedFolderTimestamps(),
                deletedFolders = loadDeletedFolderTimestamps(),
                onlineWorks = onlineRepo.getAllWorks(),
                deletedOnlineKeys = onlineRepo.getDeletedWorkKeys(),
                replacementCount = replacementCount(onlineRepo),
            ).also { requireStateReadable(onlineRepo) }
        }
    }

    private fun replacementCount(onlineRepo: OnlineLibraryRepository): Int =
        listOf(booksJsonFile, bookmarksJsonFile, syncMetaFile).sumOf(SafeJsonFile::replacementCount) +
            onlineRepo.replacementCount

    /**
     * Writes a sync result without losing local changes made since [base] was read.
     * Returns what was written, which is also what must go to the cloud.
     */
    fun commitSyncResult(
        base: LocalSyncSnapshot,
        synced: LocalSyncSnapshot,
        bookIdRemap: Map<String, String>,
        onlineRepo: OnlineLibraryRepository,
    ): LocalSyncSnapshot = onlineRepo.withLibraryLock {
        synchronized(ioLock) {
            val current = readSyncSnapshot(onlineRepo)
            if (current.replacementCount != base.replacementCount) {
                // Older values from a backup would look like local changes and overwrite newer cloud data.
                throw SyncCommitAbortedException("同步期間本機資料檔損壞並已處理；已中止同步，請再同步一次")
            }
            val merged = mergeForCommit(base, synced, current, bookIdRemap)
            saveSavedFolderTimestamps(merged.savedFolders)
            saveDeletedFolderTimestamps(merged.deletedFolders)
            // Tombstones before the shelf: an interruption in between must not bring deleted books back.
            saveDeletedBookTombstones(merged.deletedBooks)
            // Keep the online entries so replaceSyncedState can carry over their last position.
            saveBooks(loadBooks().filter { it.format == BookFormat.ONLINE } + merged.books)
            onlineRepo.replaceSyncedState(merged.onlineWorks, merged.deletedOnlineKeys, this)
            saveAllBookmarksPublic(merged.bookmarks)
            saveDeletedBookmarkIds(merged.deletedBookmarkIds)
            merged
        }
    }

    // ---------------- Cloud Sync Config ----------------

    fun loadCloudSyncConfig(): CloudSyncConfig = synchronized(ioLock) {
        if (!cloudSyncConfigFile.exists()) return CloudSyncConfig()
        return runCatching {
            val obj = JSONObject(cloudSyncConfigFile.readText())
            val wd = obj.optJSONObject("webDav")
            val gd = obj.optJSONObject("googleDrive")
            val od = obj.optJSONObject("oneDrive")
            CloudSyncConfig(
                activeProvider = runCatching {
                    CloudProviderType.valueOf(obj.optString("activeProvider", CloudProviderType.WEBDAV.name))
                }.getOrDefault(CloudProviderType.WEBDAV),
                autoSyncOnBookOpenClose = obj.optBoolean("autoSyncOnBookOpenClose", true),
                syncBookFiles = obj.optBoolean("syncBookFiles", true),
                syncReaderSettings = obj.optBoolean("syncReaderSettings", true),
                syncExtensions = obj.optBoolean("syncExtensions", true),
                lastSyncTimeMs = obj.optLong("lastSyncTimeMs", 0L),
                lastSyncSummary = obj.optString("lastSyncSummary", ""),
                webDav = WebDavConfig(
                    serverUrl = wd?.optString("serverUrl", "") ?: "",
                    username = wd?.optString("username", "") ?: "",
                    password = wd?.optString("password", "") ?: "",
                    remoteFolder = wd?.optString("remoteFolder", "Readify") ?: "Readify"
                ),
                googleDrive = GoogleDriveConfig(
                    clientId = gd?.optString("clientId", "") ?: "",
                    clientSecret = gd?.optString("clientSecret", "") ?: "",
                    redirectUri = gd?.optString("redirectUri", "http://127.0.0.1:48123/callback") ?: "http://127.0.0.1:48123/callback",
                    accessToken = gd?.optString("accessToken", "") ?: "",
                    refreshToken = gd?.optString("refreshToken", "") ?: "",
                    tokenExpiresAtMs = gd?.optLong("tokenExpiresAtMs", 0L) ?: 0L,
                    remoteFolder = gd?.optString("remoteFolder", "Readify") ?: "Readify"
                ),
                oneDrive = OneDriveConfig(
                    clientId = od?.optString("clientId", "") ?: "",
                    tenantId = od?.optString("tenantId", "common") ?: "common",
                    redirectUri = od?.optString("redirectUri", "com.inkflow.reader://oauth/onedrive") ?: "com.inkflow.reader://oauth/onedrive",
                    accessToken = od?.optString("accessToken", "") ?: "",
                    refreshToken = od?.optString("refreshToken", "") ?: "",
                    tokenExpiresAtMs = od?.optLong("tokenExpiresAtMs", 0L) ?: 0L,
                    remoteFolder = od?.optString("remoteFolder", "Readify") ?: "Readify"
                )
            )
        }.getOrDefault(CloudSyncConfig())
    }

    fun saveCloudSyncConfig(config: CloudSyncConfig) = synchronized(ioLock) {
        val obj = JSONObject().apply {
            put("activeProvider", config.activeProvider.name)
            put("autoSyncOnBookOpenClose", config.autoSyncOnBookOpenClose)
            put("syncBookFiles", config.syncBookFiles)
            put("syncReaderSettings", config.syncReaderSettings)
            put("syncExtensions", config.syncExtensions)
            put("lastSyncTimeMs", config.lastSyncTimeMs)
            put("lastSyncSummary", config.lastSyncSummary)
            put("webDav", JSONObject().apply {
                put("serverUrl", config.webDav.serverUrl)
                put("username", config.webDav.username)
                put("password", config.webDav.password)
                put("remoteFolder", config.webDav.remoteFolder)
            })
            put("googleDrive", JSONObject().apply {
                put("clientId", config.googleDrive.clientId)
                put("clientSecret", config.googleDrive.clientSecret)
                put("redirectUri", config.googleDrive.redirectUri)
                put("accessToken", config.googleDrive.accessToken)
                put("refreshToken", config.googleDrive.refreshToken)
                put("tokenExpiresAtMs", config.googleDrive.tokenExpiresAtMs)
                put("remoteFolder", config.googleDrive.remoteFolder)
            })
            put("oneDrive", JSONObject().apply {
                put("clientId", config.oneDrive.clientId)
                put("tenantId", config.oneDrive.tenantId)
                put("redirectUri", config.oneDrive.redirectUri)
                put("accessToken", config.oneDrive.accessToken)
                put("refreshToken", config.oneDrive.refreshToken)
                put("tokenExpiresAtMs", config.oneDrive.tokenExpiresAtMs)
                put("remoteFolder", config.oneDrive.remoteFolder)
            })
        }
        SafeJsonFile.write(cloudSyncConfigFile, obj.toString(2))
    }

    // ---------------- Settings ----------------

    fun loadSettings(): ReaderSettings = synchronized(ioLock) {
        if (!settingsJsonFile.exists()) return ReaderSettings()
        return runCatching {
            val obj = JSONObject(settingsJsonFile.readText())
            val tapArr = obj.optJSONArray("tapZones")
            val tapZones = if (tapArr != null && tapArr.length() == 9) {
                (0 until 9).map { TapAction.valueOf(tapArr.getString(it)) }
            } else {
                ReaderSettings.defaultVerticalTapZones()
            }
            val savedFontPath = obj.optString("customFontPath").takeIf { path ->
                path.isNotBlank() && (path.startsWith("content://") || File(path).exists())
            }
            ReaderSettings(
                writingMode = WritingMode.valueOf(obj.optString("writingMode", WritingMode.VERTICAL.name)),
                verticalNaturalSwipe = obj.optBoolean("verticalNaturalSwipe", true),
                dualPageMode = DualPageMode.valueOf(obj.optString("dualPageMode", DualPageMode.AUTO.name)),
                showSpineShadow = obj.optBoolean("showSpineShadow", true),
                pageTurnAnimation = PageTurnAnimation.valueOf(obj.optString("pageTurnAnimation", PageTurnAnimation.SIMULATION.name)),
                eInkMode = obj.optBoolean("eInkMode", false),
                appThemeMode = runCatching {
                    AppThemeMode.valueOf(obj.optString("appThemeMode", AppThemeMode.SYSTEM.name))
                }.getOrDefault(AppThemeMode.SYSTEM),
                theme = runCatching {
                    ReaderTheme.valueOf(obj.optString("theme", ReaderTheme.SYSTEM.name))
                }.getOrDefault(ReaderTheme.SYSTEM),
                fontSizeSp = obj.optDouble("fontSizeSp", 20.0).toFloat(),
                fontBold = obj.optBoolean("fontBold", false),
                letterSpacingEm = obj.optDouble("letterSpacingEm", 0.04).toFloat(),
                lineSpacingMultiplier = obj.optDouble("lineSpacingMultiplier", 1.65).toFloat(),
                paragraphSpacingEm = obj.optDouble("paragraphSpacingEm", 0.45).toFloat(),
                paragraphIndentChars = obj.optInt("paragraphIndentChars", 2).coerceIn(0, 6),
                marginHorizontalDp = obj.optDouble("marginHorizontalDp", 20.0).toFloat(),
                marginVerticalDp = obj.optDouble("marginVerticalDp", 24.0).toFloat(),
                customFontPath = savedFontPath,
                customFontName = obj.optString("customFontName").takeIf { it.isNotBlank() && savedFontPath != null },
                customFontFolderUri = obj.optString("customFontFolderUri").takeIf { it.isNotBlank() },
                chineseConvertMode = ChineseConvertMode.valueOf(obj.optString("chineseConvertMode", ChineseConvertMode.ORIGINAL.name)),
                volumeKeyPageTurn = obj.optBoolean("volumeKeyPageTurn", true),
                comicRtl = obj.optBoolean("comicRtl", true),
                pdfAutoCrop = obj.optBoolean("pdfAutoCrop", false),
                pdfReflowMode = obj.optBoolean("pdfReflowMode", false),
                pdfNightInvert = obj.optBoolean("pdfNightInvert", false),
                shelfSortField = runCatching { ShelfSortField.valueOf(obj.optString("shelfSortField", ShelfSortField.ADDED_TIME.name)) }.getOrDefault(ShelfSortField.ADDED_TIME),
                shelfSortAscending = obj.optBoolean("shelfSortAscending", false),
                shelfCoverSize = runCatching { ShelfCoverSize.valueOf(obj.optString("shelfCoverSize", ShelfCoverSize.STANDARD.name)) }.getOrDefault(ShelfCoverSize.STANDARD),
                tapZones = tapZones
            )
        }.getOrDefault(ReaderSettings())
    }

    fun saveSettings(settings: ReaderSettings) {
        saveSettingsWithTimestamp(settings, System.currentTimeMillis())
    }

    fun saveSettingsWithTimestamp(settings: ReaderSettings, timestampMs: Long) = synchronized(ioLock) {
        val obj = serializePortableSettings(settings).apply {
            put("customFontPath", settings.customFontPath ?: "")
            put("customFontName", settings.customFontName ?: "")
            put("customFontFolderUri", settings.customFontFolderUri ?: "")
            put("shelfCoverSize", settings.shelfCoverSize.name)
        }
        SafeJsonFile.write(settingsJsonFile, obj.toString(2))
        saveSettingsUpdatedAtMs(timestampMs)
    }

    fun serializePortableSettings(settings: ReaderSettings): JSONObject {
        return JSONObject().apply {
            put("writingMode", settings.writingMode.name)
            put("verticalNaturalSwipe", settings.verticalNaturalSwipe)
            put("dualPageMode", settings.dualPageMode.name)
            put("showSpineShadow", settings.showSpineShadow)
            put("pageTurnAnimation", settings.pageTurnAnimation.name)
            put("eInkMode", settings.eInkMode)
            put("appThemeMode", settings.appThemeMode.name)
            put("theme", settings.theme.name)
            put("fontSizeSp", settings.fontSizeSp.toDouble())
            put("fontBold", settings.fontBold)
            put("letterSpacingEm", settings.letterSpacingEm.toDouble())
            put("lineSpacingMultiplier", settings.lineSpacingMultiplier.toDouble())
            put("paragraphSpacingEm", settings.paragraphSpacingEm.toDouble())
            put("paragraphIndentChars", settings.paragraphIndentChars)
            put("marginHorizontalDp", settings.marginHorizontalDp.toDouble())
            put("marginVerticalDp", settings.marginVerticalDp.toDouble())
            put("chineseConvertMode", settings.chineseConvertMode.name)
            put("volumeKeyPageTurn", settings.volumeKeyPageTurn)
            put("comicRtl", settings.comicRtl)
            put("pdfAutoCrop", settings.pdfAutoCrop)
            put("pdfReflowMode", settings.pdfReflowMode)
            put("pdfNightInvert", settings.pdfNightInvert)
            put("shelfSortField", settings.shelfSortField.name)
            put("shelfSortAscending", settings.shelfSortAscending)
            put("shelfCoverSize", settings.shelfCoverSize.name)
            put("tapZones", JSONArray().apply {
                settings.tapZones.forEach { put(it.name) }
            })
        }
    }

    /**
     * Applies remote synced ReaderSettings while preserving device-local customFontPath & customFontFolderUri.
     */
    fun applySyncedSettingsJson(local: ReaderSettings, obj: JSONObject): ReaderSettings {
        return runCatching {
            val tapArr = obj.optJSONArray("tapZones")
            val tapZones = if (tapArr != null && tapArr.length() == 9) {
                (0 until 9).map { TapAction.valueOf(tapArr.getString(it)) }
            } else local.tapZones

            local.copy(
                writingMode = runCatching { WritingMode.valueOf(obj.optString("writingMode")) }.getOrDefault(local.writingMode),
                verticalNaturalSwipe = obj.optBoolean("verticalNaturalSwipe", local.verticalNaturalSwipe),
                dualPageMode = runCatching { DualPageMode.valueOf(obj.optString("dualPageMode")) }.getOrDefault(local.dualPageMode),
                showSpineShadow = obj.optBoolean("showSpineShadow", local.showSpineShadow),
                pageTurnAnimation = runCatching { PageTurnAnimation.valueOf(obj.optString("pageTurnAnimation")) }.getOrDefault(local.pageTurnAnimation),
                eInkMode = obj.optBoolean("eInkMode", local.eInkMode),
                appThemeMode = runCatching { AppThemeMode.valueOf(obj.optString("appThemeMode")) }.getOrDefault(local.appThemeMode),
                theme = runCatching { ReaderTheme.valueOf(obj.optString("theme")) }.getOrDefault(local.theme),
                fontSizeSp = obj.optDouble("fontSizeSp", local.fontSizeSp.toDouble()).toFloat(),
                fontBold = obj.optBoolean("fontBold", local.fontBold),
                letterSpacingEm = obj.optDouble("letterSpacingEm", local.letterSpacingEm.toDouble()).toFloat(),
                lineSpacingMultiplier = obj.optDouble("lineSpacingMultiplier", local.lineSpacingMultiplier.toDouble()).toFloat(),
                paragraphSpacingEm = obj.optDouble("paragraphSpacingEm", local.paragraphSpacingEm.toDouble()).toFloat(),
                paragraphIndentChars = obj.optInt("paragraphIndentChars", local.paragraphIndentChars).coerceIn(0, 6),
                marginHorizontalDp = obj.optDouble("marginHorizontalDp", local.marginHorizontalDp.toDouble()).toFloat(),
                marginVerticalDp = obj.optDouble("marginVerticalDp", local.marginVerticalDp.toDouble()).toFloat(),
                chineseConvertMode = runCatching { ChineseConvertMode.valueOf(obj.optString("chineseConvertMode")) }.getOrDefault(local.chineseConvertMode),
                volumeKeyPageTurn = obj.optBoolean("volumeKeyPageTurn", local.volumeKeyPageTurn),
                comicRtl = obj.optBoolean("comicRtl", local.comicRtl),
                pdfAutoCrop = obj.optBoolean("pdfAutoCrop", local.pdfAutoCrop),
                pdfReflowMode = obj.optBoolean("pdfReflowMode", local.pdfReflowMode),
                pdfNightInvert = obj.optBoolean("pdfNightInvert", local.pdfNightInvert),
                shelfSortField = runCatching { ShelfSortField.valueOf(obj.optString("shelfSortField")) }.getOrDefault(local.shelfSortField),
                shelfSortAscending = obj.optBoolean("shelfSortAscending", local.shelfSortAscending),
                shelfCoverSize = runCatching { ShelfCoverSize.valueOf(obj.optString("shelfCoverSize")) }.getOrDefault(local.shelfCoverSize),
                tapZones = tapZones
            )
        }.getOrDefault(local)
    }

    /** Why the id [getDeviceSettingsIdentity] last had to make up is not on disk, if it is not. */
    private var identitySaveFailure: Throwable? = null

    fun getDeviceSettingsIdentity(): DeviceSettingsIdentity = synchronized(ioLock) {
        identitySaveFailure = null
        val secureAndroidId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
                ?.trim()
                ?.lowercase()
                ?.takeIf { it.isNotBlank() && it != "9774d56d682e549c" }
        }.getOrNull()

        val rawId = secureAndroidId ?: run {
            val existing = if (deviceIdentityFile.exists()) {
                runCatching {
                    JSONObject(deviceIdentityFile.readText()).optString("rawId").trim()
                }.getOrDefault("")
            } else ""
            existing.ifBlank {
                UUID.randomUUID().toString().lowercase().also { generated ->
                    identitySaveFailure = runCatching {
                        SafeJsonFile.write(deviceIdentityFile, JSONObject().put("rawId", generated).toString(2))
                    }.exceptionOrNull()
                }
            }
        }

        val smallestDp = context.resources.configuration.smallestScreenWidthDp
        val formFactor = if (smallestDp >= 600) "tablet" else "phone"
        val manufacturer = Build.MANUFACTURER?.trim().orEmpty()
        val model = Build.MODEL?.trim().orEmpty()
        val deviceModel = when {
            manufacturer.isBlank() && model.isBlank() -> "Android Device"
            model.startsWith(manufacturer, ignoreCase = true) -> model
            manufacturer.isBlank() -> model
            else -> "$manufacturer $model"
        }

        DeviceSettingsIdentity(
            deviceId = "android_$rawId",
            platform = "android",
            formFactor = formFactor,
            deviceModel = deviceModel,
        )
    }

    fun loadCachedDeviceSettingsProfilesJson(): JSONObject = synchronized(ioLock) {
        if (!deviceProfilesCacheFile.exists()) return JSONObject()
        return runCatching { JSONObject(deviceProfilesCacheFile.readText()) }.getOrDefault(JSONObject())
    }

    fun saveCachedDeviceSettingsProfilesJson(profilesObj: JSONObject): Result<Unit> = synchronized(ioLock) {
        runCatching { SafeJsonFile.write(deviceProfilesCacheFile, profilesObj.toString(2)) }
    }

    fun buildLocalBackupDeviceProfilesJson(): JSONObject = synchronized(ioLock) {
        val merged = JSONObject(loadCachedDeviceSettingsProfilesJson().toString())
        val me = getDeviceSettingsIdentity()
        val nowTs = loadSettingsUpdatedAtMs().takeIf { it > 0L } ?: System.currentTimeMillis()
        merged.put(
            me.deviceId,
            JSONObject().apply {
                put("deviceId", me.deviceId)
                put("platform", me.platform)
                put("formFactor", me.formFactor)
                put("deviceModel", me.deviceModel)
                put("updatedAtMs", nowTs)
                put("settings", serializePortableSettings(loadSettings()))
            }
        )
        saveCachedDeviceSettingsProfilesJson(merged)
        merged
    }

    /**
     * Merges per-device layout & reader settings profiles across devices/platforms and
     * automatically selects & applies ONLY the profile matching THIS physical device.
     */
    fun resolveAndMergeDeviceSettingsProfiles(
        remoteRootJson: JSONObject?,
        syncEnabled: Boolean,
        allowLegacyFallback: Boolean = false,
    ): DeviceSettingsMergeResult = synchronized(ioLock) {
        val localCached = loadCachedDeviceSettingsProfilesJson()
        val remoteProfiles = remoteRootJson?.optJSONObject("deviceSettingsProfiles") ?: JSONObject()

        val mergedMap = LinkedHashMap<String, JSONObject>()
        val allKeys = LinkedHashSet<String>().apply {
            localCached.keys().forEach { add(it) }
            remoteProfiles.keys().forEach { add(it) }
        }
        for (key in allKeys) {
            if (key.isBlank()) continue
            val lObj = localCached.optJSONObject(key)
            val rObj = remoteProfiles.optJSONObject(key)
            val chosen = when {
                lObj != null && rObj != null -> {
                    if (rObj.optLong("updatedAtMs", 0L) >= lObj.optLong("updatedAtMs", 0L)) rObj else lObj
                }
                rObj != null -> rObj
                else -> lObj
            }
            if (chosen != null && chosen.optJSONObject("settings") != null) {
                mergedMap[key] = JSONObject(chosen.toString())
            }
        }

        val currentLocalSettings = loadSettings()
        val currentLocalUpdatedAt = loadSettingsUpdatedAtMs()
        if (!syncEnabled) {
            val outObj = JSONObject().apply {
                mergedMap.forEach { (k, v) -> put(k, v) }
            }
            val cacheSaved = saveCachedDeviceSettingsProfilesJson(outObj)
            return DeviceSettingsMergeResult(
                effectiveSettings = currentLocalSettings,
                effectiveUpdatedAtMs = currentLocalUpdatedAt,
                appliedFromRemote = false,
                mergedProfilesJson = outObj,
                saveFailures = listOfNotNull(cacheSaved.exceptionOrNull()),
            )
        }

        val me = getDeviceSettingsIdentity()
        val exactRemote = remoteProfiles.optJSONObject(me.deviceId)
        var effectiveSettings = currentLocalSettings
        var effectiveUpdatedAt = currentLocalUpdatedAt
        var appliedFromRemote = false

        if (exactRemote != null && exactRemote.optJSONObject("settings") != null) {
            val remoteTs = exactRemote.optLong("updatedAtMs", 0L)
            val remoteSettingsObj = exactRemote.getJSONObject("settings")
            if (remoteTs > currentLocalUpdatedAt) {
                effectiveSettings = applySyncedSettingsJson(currentLocalSettings, remoteSettingsObj)
                effectiveUpdatedAt = remoteTs
                saveSettingsWithTimestamp(effectiveSettings, effectiveUpdatedAt)
                appliedFromRemote = true
            } else if (effectiveUpdatedAt <= 0L) {
                effectiveUpdatedAt = maxOf(remoteTs, System.currentTimeMillis())
            }
        } else if (currentLocalUpdatedAt == 0L) {
            // Fresh unconfigured install on this device: match compatible same-platform + same-formFactor profile
            val candidates = mutableListOf<JSONObject>()
            remoteProfiles.keys().forEach { k ->
                remoteProfiles.optJSONObject(k)?.let { obj ->
                    if (obj.optJSONObject("settings") != null &&
                        obj.optString("platform").equals(me.platform, ignoreCase = true) &&
                        obj.optString("formFactor").equals(me.formFactor, ignoreCase = true)
                    ) {
                        candidates.add(obj)
                    }
                }
            }
            val exactModelCandidate = candidates
                .filter { it.optString("deviceModel").equals(me.deviceModel, ignoreCase = true) }
                .maxByOrNull { it.optLong("updatedAtMs", 0L) }
            val fallbackCandidate = exactModelCandidate
                ?: candidates.maxByOrNull { it.optLong("updatedAtMs", 0L) }

            if (fallbackCandidate != null) {
                val remoteTs = fallbackCandidate.optLong("updatedAtMs", 0L).takeIf { it > 0L } ?: System.currentTimeMillis()
                effectiveSettings = applySyncedSettingsJson(currentLocalSettings, fallbackCandidate.getJSONObject("settings"))
                effectiveUpdatedAt = remoteTs
                saveSettingsWithTimestamp(effectiveSettings, effectiveUpdatedAt)
                appliedFromRemote = true
            } else if (allowLegacyFallback && remoteProfiles.length() == 0 && remoteRootJson?.optJSONObject("settings") != null) {
                val legacyObj = remoteRootJson.getJSONObject("settings")
                val legacyTs = remoteRootJson.optLong("settingsUpdatedAtMs", 0L).takeIf { it > 0L } ?: System.currentTimeMillis()
                effectiveSettings = applySyncedSettingsJson(currentLocalSettings, legacyObj)
                effectiveUpdatedAt = legacyTs
                saveSettingsWithTimestamp(effectiveSettings, effectiveUpdatedAt)
                appliedFromRemote = true
            } else {
                effectiveUpdatedAt = System.currentTimeMillis()
            }
        }

        val myTimestamp = if (effectiveUpdatedAt > 0L) effectiveUpdatedAt else System.currentTimeMillis()
        mergedMap[me.deviceId] = JSONObject().apply {
            put("deviceId", me.deviceId)
            put("platform", me.platform)
            put("formFactor", me.formFactor)
            put("deviceModel", me.deviceModel)
            put("updatedAtMs", myTimestamp)
            put("settings", serializePortableSettings(effectiveSettings))
        }

        val outObj = JSONObject().apply {
            mergedMap.forEach { (k, v) -> put(k, v) }
        }
        val cacheSaved = saveCachedDeviceSettingsProfilesJson(outObj)

        DeviceSettingsMergeResult(
            effectiveSettings = effectiveSettings,
            effectiveUpdatedAtMs = myTimestamp,
            appliedFromRemote = appliedFromRemote,
            mergedProfilesJson = outObj,
            saveFailures = listOfNotNull(identitySaveFailure, cacheSaved.exceptionOrNull()),
        )
    }

    private fun resolveDisplayNameAndSize(uri: Uri): Pair<String?, Long> {
        var name: String? = null
        var size = 0L
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0) name = cursor.getString(nameIdx)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
            }
        }
        if (name.isNullOrBlank()) {
            name = uri.lastPathSegment?.substringAfterLast('/')
        }
        return name to size
    }
}
