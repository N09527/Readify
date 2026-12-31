package com.inkflow.reader.data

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
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID

class AppRepository(
    private val dataRootDir: File = DesktopPaths.appDataDir,
    private val cacheRootDir: File = DesktopPaths.cacheDir,
    private val deviceIdentityOverride: DeviceSettingsIdentity? = null,
) {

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

    companion object {
        private val ioLock = Any()
    }

    /**
     * Holds both locks for a change that touches the shelf and the online library.
     * The order is always online library lock, then [ioLock]; the reverse can deadlock.
     */
    private fun <T> withShelfLock(block: () -> T): T =
        OnlineLibraryRepository.getInstance().withLibraryLock { synchronized(ioLock, block) }

    private val booksDir = File(dataRootDir, "books").apply { mkdirs() }
    private val coversDir = File(dataRootDir, "covers").apply { mkdirs() }

    private val booksJsonFile = File(dataRootDir, "bookshelf.json")
    private val bookmarksJsonFile = File(dataRootDir, "bookmarks.json")
    private val settingsJsonFile = File(dataRootDir, "reader_settings.json")
    private val cloudSyncConfigFile = File(dataRootDir, "cloud_sync_config.json")
    private val syncMetaFile = File(dataRootDir, "sync_meta.json")
    private val deviceIdentityFile = File(dataRootDir, "device_identity.json")
    private val deviceProfilesCacheFile = File(dataRootDir, "device_settings_profiles.json")

    fun getBooksDir(): File = booksDir
    fun getCoversDir(): File = coversDir
    fun getCacheDir(): File = cacheRootDir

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
        val paused = listOf(booksJsonFile, bookmarksJsonFile, syncMetaFile, settingsJsonFile).any(SafeJsonFile::isPaused)
        if (paused || onlineRepo.isWritePaused) throw StoragePausedException()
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

    fun resolveSupportedFormat(fileName: String): BookFormat? {
        val ext = fileName.substringAfterLast('.', "").lowercase()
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

    fun importSingleLocalFile(
        sourceFile: File,
        folderPath: String = "",
        tags: List<String> = emptyList(),
        customTitle: String? = null,
        customAuthor: String? = null
    ): BookItem {
        val displayName = sourceFile.name
        val format = resolveSupportedFormat(displayName)
            ?: throw IllegalArgumentException("不支援的書籍格式：$displayName")
        val ext = displayName.substringAfterLast('.', format.name.lowercase()).lowercase()
        val id = UUID.randomUUID().toString()
        val destFile = File(booksDir, "$id.$ext")
        sourceFile.copyTo(destFile, overwrite = true)

        val actualSize = destFile.length()
        val hash = computeFastFingerprint(destFile)
        val fallbackTitle = customTitle?.takeIf { it.isNotBlank() }
            ?: displayName.substringBeforeLast('.').ifBlank { displayName }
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
            title = customTitle?.takeIf { it.isNotBlank() } ?: parsed.title.ifBlank { fallbackTitle },
            author = customAuthor?.takeIf { it.isNotBlank() } ?: parsed.author.ifBlank { "未知作者" },
            format = format,
            contentType = parsed.contentType,
            localPath = destFile.absolutePath,
            coverPath = coverPath,
            tags = sanitizeTags(tags),
            folderPath = FolderPaths.normalize(folderPath),
            lastReadTime = now,
            addedTime = now,
            sourceFileName = displayName,
            fileSizeBytes = actualSize,
            contentHash = hash
        )
    }

    suspend fun importBooksFromFiles(
        files: List<File>,
        targetFolderPath: String = "",
        onProgress: suspend (current: Int, total: Int, fileName: String) -> Unit
    ): BatchImportResult = withContext(Dispatchers.IO) {
        if (files.isEmpty()) return@withContext BatchImportResult(0, 0, 0, 0)

        // Support mixed files and directories (e.g. from Drag & Drop)
        data class Entry(val file: File, val folder: String)
        val expanded = mutableListOf<Entry>()
        val touchedFolders = mutableSetOf<String>()
        val normTarget = FolderPaths.normalize(targetFolderPath)
        if (normTarget.isNotEmpty()) touchedFolders.add(normTarget)

        for (item in files) {
            if (item.isDirectory) {
                val rootFolder = FolderPaths.joinSegment(normTarget, item.name)
                if (rootFolder.isNotEmpty()) touchedFolders.add(rootFolder)
                item.walkTopDown()
                    .onEnter { dir -> !dir.name.startsWith(".") && !dir.name.equals("__MACOSX", ignoreCase = true) }
                    .maxDepth(7)
                    .filter { it.isFile && !it.name.startsWith(".") && resolveSupportedFormat(it.name) != null }
                    .sortedWith(compareBy(NaturalSort.COMPARATOR) { it.relativeTo(item).invariantSeparatorsPath })
                    .forEach { childFile ->
                        val relParent = childFile.parentFile?.takeIf { it != item }
                            ?.relativeTo(item)?.invariantSeparatorsPath.orEmpty()
                        val subFolder = FolderPaths.join(rootFolder, relParent)
                        if (subFolder.isNotEmpty()) touchedFolders.add(subFolder)
                        expanded.add(Entry(childFile, subFolder))
                    }
            } else if (item.isFile) {
                expanded.add(Entry(item, normTarget))
            }
        }

        if (expanded.isEmpty()) return@withContext BatchImportResult(0, 0, 0, 0)

        val currentBooks = loadBooks().toMutableList()
        // Importing copies files for minutes; saving that list later would drop the unread shelf.
        if (SafeJsonFile.isPaused(booksJsonFile)) return@withContext BatchImportResult(0, 0, 0, expanded.size)
        var imported = 0
        var skippedDup = 0
        var unsupported = 0
        var failed = 0
        var lastTitle: String? = null

        expanded.forEachIndexed { idx, entry ->
            val f = entry.file
            onProgress(idx + 1, expanded.size, f.name)
            if (resolveSupportedFormat(f.name) == null) {
                unsupported++
                return@forEachIndexed
            }
            val size = f.length()
            if (isDuplicateBook(currentBooks, f.name, size)) {
                val dupIdx = currentBooks.indexOfFirst {
                    it.sourceFileName.equals(f.name, ignoreCase = true) &&
                        (size <= 0L || it.fileSizeBytes <= 0L || it.fileSizeBytes == size)
                }
                if (dupIdx >= 0 && currentBooks[dupIdx].folderPath.isBlank() && entry.folder.isNotEmpty()) {
                    currentBooks[dupIdx] = currentBooks[dupIdx].copy(
                        folderPath = entry.folder,
                        lastReadTime = System.currentTimeMillis()
                    )
                    saveBooks(currentBooks)
                }
                skippedDup++
                return@forEachIndexed
            }

            runCatching {
                importSingleLocalFile(f, folderPath = entry.folder)
            }.onSuccess { bookItem ->
                currentBooks.add(0, bookItem)
                imported++
                lastTitle = bookItem.title
                if (imported % 3 == 0) saveBooks(currentBooks)
            }.onFailure {
                failed++
            }
        }

        if (imported > 0) saveBooks(currentBooks)
        if (touchedFolders.isNotEmpty() && (imported > 0 || skippedDup > 0)) {
            registerFolders(touchedFolders)
        }
        BatchImportResult(imported, skippedDup, unsupported, failed, lastTitle)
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
            OnlineLibraryRepository.getInstance()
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
        File(cacheRootDir, "cbr_cache/${book.id}").deleteRecursively()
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
            OnlineLibraryRepository.getInstance().handleShelfBookReadStatusUpdated(bookIds, isRead)
        }
    }

    fun updateBookTags(bookId: String, newTags: List<String>) {
        val clean = sanitizeTags(newTags)
        val now = System.currentTimeMillis()
        withShelfLock {
            val updated = loadBooks().map { book ->
                if (book.id == bookId) book.copy(tags = clean, lastReadTime = now) else book
            }
            saveBooks(updated)
            OnlineLibraryRepository.getInstance().handleShelfBookTagsUpdated(setOf(bookId), this)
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
            OnlineLibraryRepository.getInstance().handleShelfBookTagsUpdated(bookIds, this)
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
            OnlineLibraryRepository.getInstance().handleShelfBookTagsUpdated(bookIds, this)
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

    // ---------------- Multi-Level Bookshelf Folders ----------------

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
        out
    }

    fun saveSavedFolderTimestamps(map: Map<String, Long>) = synchronized(ioLock) {
        val meta = loadSyncMetaJson()
        val obj = JSONObject()
        map.forEach { (path, ts) ->
            val norm = FolderPaths.normalize(path)
            if (norm.isNotEmpty() && ts > 0L) obj.put(norm, ts)
        }
        meta.put("savedFolderTimestamps", obj)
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
            if (norm.isNotEmpty() && ts > 0L) obj.put(norm, ts)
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
        if (normTarget.isNotEmpty()) registerFolders(listOf(normTarget))
        val now = System.currentTimeMillis()
        withShelfLock {
            val updated = loadBooks().map { book ->
                if (book.id in bookIds) book.copy(folderPath = normTarget, lastReadTime = now) else book
            }
            saveBooks(updated)
            OnlineLibraryRepository.getInstance().handleShelfBookFoldersUpdated(bookIds, this)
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
        if (parentNorm == oldNorm || FolderPaths.isStrictDescendant(parentNorm, oldNorm)) return oldNorm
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
                } else book
            }
            if (affectedBookIds.isNotEmpty()) {
                saveBooks(updatedBooks)
                OnlineLibraryRepository.getInstance().handleShelfBookFoldersUpdated(affectedBookIds, this)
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

    fun loadBookmarksForBook(bookId: String): List<BookmarkItem> =
        loadAllBookmarksPublic().filter { it.bookId == bookId }.sortedByDescending { it.createdAt }

    fun addBookmark(bookmark: BookmarkItem) {
        synchronized(ioLock) {
            val list = loadAllBookmarksPublic().toMutableList()
            list.add(0, bookmark)
            saveAllBookmarksPublic(list)
        }
    }

    fun deleteBookmark(bookmarkId: String) {
        synchronized(ioLock) {
            saveDeletedBookmarkIds(loadDeletedBookmarkIds() + bookmarkId)
            saveAllBookmarksPublic(loadAllBookmarksPublic().filterNot { it.id == bookmarkId })
        }
    }

    // ---------------- Sync Meta ----------------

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
        out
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
            loadSettings()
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
        listOf(booksJsonFile, bookmarksJsonFile, syncMetaFile, settingsJsonFile).sumOf(SafeJsonFile::replacementCount) +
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
            val obj = JSONObject(cloudSyncConfigFile.readText(Charsets.UTF_8))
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
                    redirectUri = od?.optString("redirectUri", "http://localhost:48123/callback") ?: "http://localhost:48123/callback",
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

    private inline fun <reified E : Enum<E>> parseOptionalEnum(obj: JSONObject, key: String, fallback: E): E {
        val raw = obj.optString(key, "").trim()
        if (raw.isEmpty()) return fallback
        return runCatching { enumValueOf<E>(raw) }.getOrDefault(fallback)
    }

    private fun parseOptionalFloat(obj: JSONObject, key: String, fallback: Float): Float {
        if (!obj.has(key) || obj.isNull(key)) return fallback
        return runCatching { obj.optDouble(key, fallback.toDouble()) }
            .getOrNull()
            ?.takeIf { it.isFinite() }
            ?.toFloat()
            ?: fallback
    }

    private fun parseOptionalInt(obj: JSONObject, key: String, fallback: Int): Int {
        if (!obj.has(key) || obj.isNull(key)) return fallback
        val parsed = runCatching { obj.optDouble(key, Double.NaN) }.getOrNull()
        if (parsed == null || !parsed.isFinite()) return fallback
        return parsed.toInt()
    }

    private fun parseTapZones(obj: JSONObject, fallback: List<TapAction>): List<TapAction> {
        val tapArr = obj.optJSONArray("tapZones") ?: return fallback
        if (tapArr.length() != 9) return fallback
        return (0 until 9).map { idx ->
            val raw = tapArr.optString(idx, "").trim()
            if (raw.isEmpty()) fallback[idx]
            else runCatching { TapAction.valueOf(raw) }.getOrDefault(fallback[idx])
        }
    }

    fun isSettingsWritePaused(): Boolean = synchronized(ioLock) {
        SafeJsonFile.isPaused(settingsJsonFile)
    }

    fun hasSettingsFile(): Boolean = synchronized(ioLock) {
        settingsJsonFile.isFile
    }

    fun loadSettings(): ReaderSettings = synchronized(ioLock) {
        SafeJsonFile.read(settingsJsonFile, ReaderSettings(), StorageHealth.reporter("閱讀設定"), { text ->
            val obj = JSONObject(text.removePrefix("\uFEFF"))
            val savedFontPath = obj.optString("customFontPath").takeIf { path ->
                path.isNotBlank() && File(path).exists()
            }
            val parsed = ReaderSettings(
                writingMode = parseOptionalEnum(obj, "writingMode", WritingMode.VERTICAL),
                verticalNaturalSwipe = obj.optBoolean("verticalNaturalSwipe", true),
                dualPageMode = parseOptionalEnum(obj, "dualPageMode", DualPageMode.AUTO),
                showSpineShadow = obj.optBoolean("showSpineShadow", true),
                pageTurnAnimation = parseOptionalEnum(obj, "pageTurnAnimation", PageTurnAnimation.SIMULATION),
                eInkMode = obj.optBoolean("eInkMode", false),
                appThemeMode = parseOptionalEnum(obj, "appThemeMode", AppThemeMode.SYSTEM),
                theme = parseOptionalEnum(obj, "theme", ReaderTheme.SYSTEM),
                fontSizeSp = parseOptionalFloat(obj, "fontSizeSp", 20f),
                fontBold = obj.optBoolean("fontBold", false),
                letterSpacingEm = parseOptionalFloat(obj, "letterSpacingEm", 0.04f),
                lineSpacingMultiplier = parseOptionalFloat(obj, "lineSpacingMultiplier", 1.65f),
                paragraphSpacingEm = parseOptionalFloat(obj, "paragraphSpacingEm", 0.45f),
                paragraphIndentChars = parseOptionalInt(obj, "paragraphIndentChars", 2).coerceIn(0, 6),
                marginHorizontalDp = parseOptionalFloat(obj, "marginHorizontalDp", 24f),
                marginVerticalDp = parseOptionalFloat(obj, "marginVerticalDp", 24f),
                customFontPath = savedFontPath,
                customFontName = obj.optString("customFontName").takeIf { it.isNotBlank() && savedFontPath != null },
                customFontFolderUri = obj.optString("customFontFolderUri").takeIf { it.isNotBlank() },
                chineseConvertMode = parseOptionalEnum(obj, "chineseConvertMode", ChineseConvertMode.ORIGINAL),
                volumeKeyPageTurn = obj.optBoolean("volumeKeyPageTurn", true),
                comicRtl = obj.optBoolean("comicRtl", true),
                pdfAutoCrop = obj.optBoolean("pdfAutoCrop", false),
                pdfReflowMode = obj.optBoolean("pdfReflowMode", false),
                pdfNightInvert = obj.optBoolean("pdfNightInvert", false),
                shelfSortField = parseOptionalEnum(obj, "shelfSortField", ShelfSortField.ADDED_TIME),
                shelfSortAscending = obj.optBoolean("shelfSortAscending", false),
                shelfCoverSize = parseOptionalEnum(obj, "shelfCoverSize", ShelfCoverSize.STANDARD),
                tapZones = parseTapZones(obj, ReaderSettings.defaultVerticalTapZones())
            )
            SafeJsonFile.Parsed(parsed)
        })
    }

    fun saveSettings(settings: ReaderSettings) {
        saveSettingsWithTimestamp(settings, System.currentTimeMillis())
    }

    fun saveSettingsWithTimestamp(settings: ReaderSettings, timestampMs: Long) = synchronized(ioLock) {
        if (SafeJsonFile.isPaused(settingsJsonFile)) return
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

    fun applySyncedSettingsJson(local: ReaderSettings, obj: JSONObject): ReaderSettings {
        return runCatching {
            local.copy(
                writingMode = parseOptionalEnum(obj, "writingMode", local.writingMode),
                verticalNaturalSwipe = obj.optBoolean("verticalNaturalSwipe", local.verticalNaturalSwipe),
                dualPageMode = parseOptionalEnum(obj, "dualPageMode", local.dualPageMode),
                showSpineShadow = obj.optBoolean("showSpineShadow", local.showSpineShadow),
                pageTurnAnimation = parseOptionalEnum(obj, "pageTurnAnimation", local.pageTurnAnimation),
                eInkMode = obj.optBoolean("eInkMode", local.eInkMode),
                appThemeMode = parseOptionalEnum(obj, "appThemeMode", local.appThemeMode),
                theme = parseOptionalEnum(obj, "theme", local.theme),
                fontSizeSp = parseOptionalFloat(obj, "fontSizeSp", local.fontSizeSp),
                fontBold = obj.optBoolean("fontBold", local.fontBold),
                letterSpacingEm = parseOptionalFloat(obj, "letterSpacingEm", local.letterSpacingEm),
                lineSpacingMultiplier = parseOptionalFloat(obj, "lineSpacingMultiplier", local.lineSpacingMultiplier),
                paragraphSpacingEm = parseOptionalFloat(obj, "paragraphSpacingEm", local.paragraphSpacingEm),
                paragraphIndentChars = parseOptionalInt(obj, "paragraphIndentChars", local.paragraphIndentChars).coerceIn(0, 6),
                marginHorizontalDp = parseOptionalFloat(obj, "marginHorizontalDp", local.marginHorizontalDp),
                marginVerticalDp = parseOptionalFloat(obj, "marginVerticalDp", local.marginVerticalDp),
                chineseConvertMode = parseOptionalEnum(obj, "chineseConvertMode", local.chineseConvertMode),
                volumeKeyPageTurn = obj.optBoolean("volumeKeyPageTurn", local.volumeKeyPageTurn),
                comicRtl = obj.optBoolean("comicRtl", local.comicRtl),
                pdfAutoCrop = obj.optBoolean("pdfAutoCrop", local.pdfAutoCrop),
                pdfReflowMode = obj.optBoolean("pdfReflowMode", local.pdfReflowMode),
                pdfNightInvert = obj.optBoolean("pdfNightInvert", local.pdfNightInvert),
                shelfSortField = parseOptionalEnum(obj, "shelfSortField", local.shelfSortField),
                shelfSortAscending = obj.optBoolean("shelfSortAscending", local.shelfSortAscending),
                shelfCoverSize = parseOptionalEnum(obj, "shelfCoverSize", local.shelfCoverSize),
                tapZones = parseTapZones(obj, local.tapZones)
            )
        }.getOrDefault(local)
    }

    /** Why the id [getDeviceSettingsIdentity] last had to make up is not on disk, if it is not. */
    private var identitySaveFailure: Throwable? = null

    fun getDeviceSettingsIdentity(): DeviceSettingsIdentity = synchronized(ioLock) {
        identitySaveFailure = null
        deviceIdentityOverride?.let { return it }

        val osName = System.getProperty("os.name")?.trim().orEmpty()
        val osLower = osName.lowercase()
        val platform = when {
            osLower.contains("win") -> "windows"
            osLower.contains("mac") -> "macos"
            else -> "desktop"
        }
        val hostname = System.getenv("COMPUTERNAME")?.trim()?.takeIf { it.isNotBlank() }
            ?: System.getenv("HOSTNAME")?.trim()?.takeIf { it.isNotBlank() }
            ?: runCatching { java.net.InetAddress.getLocalHost().hostName?.trim().orEmpty() }.getOrDefault("")
        val userName = System.getProperty("user.name")?.trim().orEmpty()

        val persistedRawId = if (deviceIdentityFile.exists()) {
            runCatching { JSONObject(deviceIdentityFile.readText(Charsets.UTF_8)).optString("rawId").trim() }.getOrDefault("")
        } else ""

        val rawId = persistedRawId.ifBlank {
            val seed = if (hostname.isNotBlank() || userName.isNotBlank()) {
                val md = MessageDigest.getInstance("SHA-256")
                md.digest("$platform|${hostname.lowercase()}|${userName.lowercase()}".toByteArray(Charsets.UTF_8))
                    .joinToString("") { "%02x".format(it) }
                    .take(20)
            } else {
                UUID.randomUUID().toString().lowercase()
            }
            identitySaveFailure = runCatching {
                SafeJsonFile.write(deviceIdentityFile, JSONObject().put("rawId", seed).toString(2))
            }.exceptionOrNull()
            seed
        }

        val deviceModel = when {
            osName.isNotBlank() && hostname.isNotBlank() -> "$osName ($hostname)"
            osName.isNotBlank() -> osName
            else -> "Desktop PC"
        }

        DeviceSettingsIdentity(
            deviceId = "${platform}_$rawId",
            platform = platform,
            formFactor = "desktop",
            deviceModel = deviceModel,
        )
    }

    fun loadCachedDeviceSettingsProfilesJson(): JSONObject = synchronized(ioLock) {
        if (!deviceProfilesCacheFile.exists()) return JSONObject()
        return runCatching { JSONObject(deviceProfilesCacheFile.readText(Charsets.UTF_8)) }.getOrDefault(JSONObject())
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
        if (syncEnabled && SafeJsonFile.isPaused(settingsJsonFile)) throw StoragePausedException()
        val hasLocalSettingsFile = settingsJsonFile.isFile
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
            if (remoteTs > currentLocalUpdatedAt || !hasLocalSettingsFile) {
                effectiveSettings = applySyncedSettingsJson(currentLocalSettings, remoteSettingsObj)
                effectiveUpdatedAt = maxOf(remoteTs, currentLocalUpdatedAt).takeIf { it > 0L } ?: System.currentTimeMillis()
                saveSettingsWithTimestamp(effectiveSettings, effectiveUpdatedAt)
                appliedFromRemote = true
            } else if (effectiveUpdatedAt <= 0L) {
                effectiveUpdatedAt = maxOf(remoteTs, System.currentTimeMillis())
            }
        } else if (currentLocalUpdatedAt == 0L && !hasLocalSettingsFile) {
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
        } else if (currentLocalUpdatedAt == 0L) {
            // Preserve existing local reader_settings.json when only its timestamp metadata is missing.
            effectiveUpdatedAt = System.currentTimeMillis()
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
}
