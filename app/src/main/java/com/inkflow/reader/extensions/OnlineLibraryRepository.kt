package com.inkflow.reader.extensions

import android.content.Context
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.BooksNotDeletedException
import com.inkflow.reader.data.SafeJsonFile
import com.inkflow.reader.data.StorageHealth
import com.inkflow.reader.data.StoragePausedException
import com.inkflow.reader.model.BookContentType
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.model.FolderPaths
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Serializable
private data class OnlineLibraryDiskState(
    val works: List<OnlineWorkRecord> = emptyList(),
    val deletedWorkKeys: Set<String> = emptySet(),
)

class OnlineLibraryRepository private constructor(private val appContext: Context) {

    companion object {
        private val lock = Any()

        @Volatile
        private var instance: OnlineLibraryRepository? = null

        fun getInstance(context: Context): OnlineLibraryRepository {
            return instance ?: synchronized(this) {
                instance ?: OnlineLibraryRepository(context.applicationContext).also { instance = it }
            }
        }
    }

    private val json: Json by lazy { Injekt.get() }
    private val stateFile = File(appContext.filesDir, "online_library.json")

    private val _worksFlow = MutableStateFlow<Map<String, OnlineWorkRecord>>(emptyMap())
    val worksFlow: StateFlow<Map<String, OnlineWorkRecord>> = _worksFlow.asStateFlow()

    private var deletedWorkKeys: Set<String> = emptySet()

    init {
        loadFromDisk()
    }

    /** Writes are paused because the file could not be read; what is in memory is incomplete. */
    val isWritePaused: Boolean get() = SafeJsonFile.isPaused(stateFile)

    val replacementCount: Int get() = SafeJsonFile.replacementCount(stateFile)

    private fun loadFromDisk() {
        synchronized(lock) {
            val disk = SafeJsonFile.read(stateFile, OnlineLibraryDiskState(), StorageHealth.reporter("線上作品"), ::parse)
            // Memory is empty here, or holds what the user did while the file was unreadable.
            val merged = disk.works.associateBy { it.workKey }.toMutableMap()
            for ((key, work) in _worksFlow.value) {
                val progress = merged[key]?.chapterProgress.orEmpty() + work.chapterProgress
                merged[key] = work.copy(chapterProgress = progress)
            }
            val addedAgain = _worksFlow.value.values.filter { it.inShelf }.map { it.syncKey }.toSet()
            deletedWorkKeys = disk.deletedWorkKeys - addedAgain + deletedWorkKeys
            _worksFlow.value = merged
        }
    }

    /** One damaged work costs only itself. Throws if none is usable, so that the backup is used. */
    private fun parse(text: String): SafeJsonFile.Parsed<OnlineLibraryDiskState> {
        val root = json.parseToJsonElement(text).jsonObject
        val records = root["works"]?.jsonArray.orEmpty()
        val works = records.mapNotNull { runCatching { json.decodeFromJsonElement<OnlineWorkRecord>(it) }.getOrNull() }
        check(works.isNotEmpty() || records.isEmpty()) { "no usable record" }
        val deleted = root["deletedWorkKeys"]?.let { json.decodeFromJsonElement<Set<String>>(it) }.orEmpty()
        return SafeJsonFile.Parsed(OnlineLibraryDiskState(works, deleted), skippedRecords = works.size < records.size)
    }

    /** This file is only read once per start, so a paused one needs its own retry. */
    private fun retryIfPausedLocked() {
        if (!isWritePaused) return
        loadFromDisk()
        if (!isWritePaused) writeToDiskLocked()
    }

    /**
     * Only [replaceSyncedState] checks the result; a change made in the app stays in memory until the next save.
     * Deletions use [saveDeletionLocked] instead.
     */
    private fun saveToDiskLocked(): Result<Unit> {
        retryIfPausedLocked()
        return writeToDiskLocked()
    }

    private fun writeToDiskLocked(
        works: Map<String, OnlineWorkRecord> = _worksFlow.value,
        deletedKeys: Set<String> = deletedWorkKeys,
    ): Result<Unit> = runCatching {
        val payload = OnlineLibraryDiskState(
            works = works.values.sortedBy { it.workKey },
            deletedWorkKeys = deletedKeys,
        )
        SafeJsonFile.write(stateFile, json.encodeToString(payload))
    }

    /** Takes [removed] off the shelf only if that is saved, or they would be back after the next start. */
    private fun saveDeletionLocked(removed: List<OnlineWorkRecord>): Result<Unit> {
        if (isWritePaused) return Result.failure(StoragePausedException())
        val works = _worksFlow.value + removed.associateBy { it.workKey }
        val deletedKeys = deletedWorkKeys + removed.map { it.syncKey }
        return writeToDiskLocked(works, deletedKeys).onSuccess {
            _worksFlow.value = works
            deletedWorkKeys = deletedKeys
        }
    }

    /** Runs [block] under the library lock. Take this before AppRepository's file lock, never after. */
    fun <T> withLibraryLock(block: () -> T): T = synchronized(lock, block)

    fun getAllWorks(): List<OnlineWorkRecord> = synchronized(lock) {
        retryIfPausedLocked()
        _worksFlow.value.values.toList()
    }

    fun getDeletedWorkKeys(): Set<String> = synchronized(lock) {
        deletedWorkKeys
    }

    fun getWork(workKey: String): OnlineWorkRecord? = synchronized(lock) {
        _worksFlow.value[workKey]
    }

    fun getWorkByBookId(bookId: String): OnlineWorkRecord? = synchronized(lock) {
        _worksFlow.value.values.firstOrNull { it.bookId == bookId }
    }

    fun upsertWork(work: OnlineWorkRecord, appRepository: AppRepository? = null): OnlineWorkRecord = synchronized(lock) {
        val nextMap = _worksFlow.value.toMutableMap()
        nextMap[work.workKey] = work
        if (work.inShelf) {
            deletedWorkKeys = deletedWorkKeys - work.syncKey
        }
        _worksFlow.value = nextMap
        saveToDiskLocked()
        if (appRepository != null) {
            syncToBookshelf(work, appRepository)
        }
        work
    }

    /** Throws [BooksNotDeletedException] if the work stays on the shelf because its removal cannot be saved. */
    fun setInShelf(
        work: OnlineWorkRecord,
        inShelf: Boolean,
        tags: List<String> = work.tags,
        folderPath: String = work.folderPath,
        coverBytes: ByteArray? = null,
        appRepository: AppRepository,
    ): OnlineWorkRecord = synchronized(lock) {
        val now = System.currentTimeMillis()
        val updated = work.copy(
            inShelf = inShelf,
            tags = appRepository.sanitizeTags(tags),
            folderPath = if (inShelf) FolderPaths.normalize(folderPath) else "",
            addedTime = if (inShelf && !work.inShelf) now else work.addedTime,
            lastReadTime = maxOf(work.lastReadTime, now),
        )
        if (inShelf) {
            deletedWorkKeys = deletedWorkKeys - updated.syncKey
            _worksFlow.value = _worksFlow.value + (updated.workKey to updated)
            saveToDiskLocked()
        } else {
            retryIfPausedLocked()
            saveDeletionLocked(listOf(updated)).onFailure { throw BooksNotDeletedException(1, 0, it) }
        }

        if (inShelf && coverBytes != null && coverBytes.isNotEmpty()) {
            runCatching {
                File(appRepository.getCoversDir(), "${updated.bookId}.img").writeBytes(coverBytes)
            }
        }
        syncToBookshelf(updated, appRepository)
        if (inShelf != work.inShelf) {
            com.inkflow.reader.sync.CloudSyncCoordinator.getInstance(appRepository.getContext())
                .enqueueAutoSyncIfConfigured(fullBookFiles = true)
        }
        updated
    }

    fun saveChapterProgress(
        workKey: String,
        chapterUrl: String,
        pageIndex: Int,
        pageCount: Int,
        appRepository: AppRepository,
    ): OnlineWorkRecord? = synchronized(lock) {
        val existing = _worksFlow.value[workKey] ?: return null
        val now = System.currentTimeMillis()
        val prev = existing.chapterProgress[chapterUrl]
        val isCompleted = (prev?.read == true) || (pageCount > 0 && pageIndex >= pageCount - 1)
        val nextProgress = OnlineChapterProgress(
            chapterUrl = chapterUrl,
            read = isCompleted,
            lastPageRead = pageIndex.coerceAtLeast(0),
            pagesLeft = if (isCompleted) 0 else (pageCount - pageIndex - 1).coerceAtLeast(0),
            lastReadTime = now,
        )
        val newMap = existing.chapterProgress.toMutableMap()
        newMap[chapterUrl] = nextProgress
        val chapterIdx = existing.chapters.indexOfFirst { it.url == chapterUrl }.coerceAtLeast(0)
        val updated = existing.copy(
            chapterProgress = newMap,
            lastReadTime = now,
            isMarkedRead = existing.chapters.isNotEmpty() && existing.chapters.all { newMap[it.url]?.read == true },
        )
        val all = _worksFlow.value.toMutableMap()
        all[workKey] = updated
        _worksFlow.value = all
        saveToDiskLocked()
        syncToBookshelf(updated, appRepository, lastChapterIndexOverride = chapterIdx, lastPageOverride = pageIndex)
        updated
    }

    fun setChapterReadStatus(
        workKey: String,
        chapterUrl: String,
        read: Boolean,
        appRepository: AppRepository,
    ): OnlineWorkRecord? = synchronized(lock) {
        val existing = _worksFlow.value[workKey] ?: return null
        val now = System.currentTimeMillis()
        val prev = existing.chapterProgress[chapterUrl]
        val nextProgress = OnlineChapterProgress(
            chapterUrl = chapterUrl,
            read = read,
            lastPageRead = if (read) (prev?.lastPageRead ?: 0) else 0,
            pagesLeft = 0,
            lastReadTime = now,
        )
        val newMap = existing.chapterProgress.toMutableMap()
        newMap[chapterUrl] = nextProgress
        val updated = existing.copy(
            chapterProgress = newMap,
            lastReadTime = now,
            isMarkedRead = read && existing.chapters.isNotEmpty() && existing.chapters.all { newMap[it.url]?.read == true },
        )
        val all = _worksFlow.value.toMutableMap()
        all[workKey] = updated
        _worksFlow.value = all
        saveToDiskLocked()
        syncToBookshelf(updated, appRepository)
        updated
    }

    /** Changes nothing if it fails. */
    fun handleShelfBooksDeleted(deletedBookIds: Set<String>): Result<Unit> = synchronized(lock) {
        if (deletedBookIds.isEmpty()) return Result.success(Unit)
        retryIfPausedLocked()
        val now = System.currentTimeMillis()
        val removed = _worksFlow.value.values
            .filter { it.bookId in deletedBookIds && it.inShelf }
            .map { it.copy(inShelf = false, folderPath = "", lastReadTime = now) }
        if (removed.isEmpty() && !isWritePaused) Result.success(Unit) else saveDeletionLocked(removed)
    }

    fun handleShelfBookTagsUpdated(bookIds: Set<String>, appRepository: AppRepository) = synchronized(lock) {
        if (bookIds.isEmpty()) return
        val shelfById = appRepository.loadBooks().associateBy { it.id }
        var changed = false
        val nextMap = _worksFlow.value.mapValues { (_, work) ->
            val shelfBook = shelfById[work.bookId]
            if (work.bookId in bookIds && shelfBook != null && shelfBook.tags != work.tags) {
                changed = true
                work.copy(tags = shelfBook.tags, lastReadTime = System.currentTimeMillis())
            } else {
                work
            }
        }
        if (changed) {
            _worksFlow.value = nextMap
            saveToDiskLocked()
        }
    }

    fun handleShelfBookFoldersUpdated(bookIds: Set<String>, appRepository: AppRepository) = synchronized(lock) {
        if (bookIds.isEmpty()) return
        val shelfById = appRepository.loadBooks().associateBy { it.id }
        val now = System.currentTimeMillis()
        var changed = false
        val nextMap = _worksFlow.value.mapValues { (_, work) ->
            val shelfBook = shelfById[work.bookId]
            val normFolder = shelfBook?.let { FolderPaths.normalize(it.folderPath) }
            if (work.bookId in bookIds && normFolder != null && normFolder != FolderPaths.normalize(work.folderPath)) {
                changed = true
                work.copy(folderPath = normFolder, lastReadTime = now)
            } else {
                work
            }
        }
        if (changed) {
            _worksFlow.value = nextMap
            saveToDiskLocked()
        }
    }

    fun handleShelfBookReadStatusUpdated(bookIds: Set<String>, isRead: Boolean) = synchronized(lock) {
        if (bookIds.isEmpty()) return
        val now = System.currentTimeMillis()
        var changed = false
        val nextMap = _worksFlow.value.mapValues { (_, work) ->
            if (work.bookId in bookIds) {
                changed = true
                val newProg = if (isRead) {
                    work.chapters.associate { ch ->
                        ch.url to OnlineChapterProgress(
                            chapterUrl = ch.url,
                            read = true,
                            lastPageRead = work.chapterProgress[ch.url]?.lastPageRead ?: 0,
                            pagesLeft = 0,
                            lastReadTime = now,
                        )
                    }
                } else {
                    emptyMap()
                }
                work.copy(
                    isMarkedRead = isRead,
                    chapterProgress = newProg,
                    lastReadTime = now,
                )
            } else {
                work
            }
        }
        if (changed) {
            _worksFlow.value = nextMap
            saveToDiskLocked()
        }
    }

    /**
     * Throws [com.inkflow.reader.data.StateSaveException] if the works cannot be saved. The shelf gets its online books
     * back even then, because the caller has just saved it without them.
     */
    fun replaceSyncedState(
        mergedWorks: List<OnlineWorkRecord>,
        mergedDeletedSyncKeys: Set<String>,
        appRepository: AppRepository,
    ): Unit = synchronized(lock) {
        _worksFlow.value = mergedWorks.associateBy { it.workKey }
        deletedWorkKeys = mergedDeletedSyncKeys
        val saved = saveToDiskLocked()
        reconcileAllWithBookshelf(appRepository)
        saved.getOrThrow()
    }

    fun reconcileAllWithBookshelf(appRepository: AppRepository) = synchronized(lock) {
        retryIfPausedLocked()
        // Not knowing the works must not look like having none, or the shelf would lose them.
        if (isWritePaused) return
        val currentBooks = appRepository.loadBooks()
        val nonOnlineBooks = currentBooks.filter { it.format != BookFormat.ONLINE }
        val existingOnlineById = currentBooks.filter { it.format == BookFormat.ONLINE }.associateBy { it.id }

        val onlineShelfBooks = _worksFlow.value.values
            .filter { it.inShelf }
            .map { work -> buildBookItemForOnlineWork(work, existingOnlineById[work.bookId], appRepository) }

        appRepository.saveBooks(onlineShelfBooks + nonOnlineBooks)
    }

    private fun syncToBookshelf(
        work: OnlineWorkRecord,
        appRepository: AppRepository,
        lastChapterIndexOverride: Int? = null,
        lastPageOverride: Int? = null,
    ) {
        val current = appRepository.loadBooks().toMutableList()
        val idx = current.indexOfFirst { it.id == work.bookId }
        if (!work.inShelf) {
            if (idx >= 0) {
                current.removeAt(idx)
                appRepository.saveBooks(current)
            }
            return
        }
        val existing = current.getOrNull(idx)
        val built = buildBookItemForOnlineWork(work, existing, appRepository, lastChapterIndexOverride, lastPageOverride)
        if (idx >= 0) {
            current[idx] = built
        } else {
            current.add(0, built)
        }
        appRepository.saveBooks(current)
    }

    private fun buildBookItemForOnlineWork(
        work: OnlineWorkRecord,
        existing: BookItem?,
        appRepository: AppRepository,
        lastChapterIndexOverride: Int? = null,
        lastPageOverride: Int? = null,
    ): BookItem {
        val coverFile = File(appRepository.getCoversDir(), "${work.bookId}.img")
        val resolvedCover = when {
            coverFile.exists() && coverFile.length() > 0L -> coverFile.absolutePath
            !existing?.coverPath.isNullOrBlank() && File(existing!!.coverPath!!).exists() -> existing.coverPath
            else -> null
        }
        val prog = work.computedReadingProgress
        val anyStarted = prog > 0f || work.chapterProgress.values.any { it.read || it.lastPageRead > 0 }
        val authorText = work.author?.takeIf { it.isNotBlank() } ?: work.sourceName
        val resolvedFolder = FolderPaths.normalize(
            work.folderPath.ifBlank { existing?.folderPath.orEmpty() }
        )
        return BookItem(
            id = work.bookId,
            title = work.title,
            author = authorText,
            format = BookFormat.ONLINE,
            contentType = BookContentType.COMIC,
            localPath = work.workKey,
            coverPath = resolvedCover,
            tags = appRepository.sanitizeTags(work.tags),
            folderPath = resolvedFolder,
            lastChapterIndex = lastChapterIndexOverride ?: existing?.lastChapterIndex ?: 0,
            lastCharOffset = 0,
            lastPageIndex = lastPageOverride ?: existing?.lastPageIndex ?: 0,
            lastReadTime = if (work.lastReadTime > 0L) work.lastReadTime else (existing?.lastReadTime ?: work.addedTime),
            addedTime = work.addedTime,
            sourceFileName = work.syncKey,
            fileSizeBytes = 0L,
            contentHash = work.bookId,
            readingProgress = prog,
            isRead = work.isMarkedRead || prog >= 0.99f,
            hasStartedReading = anyStarted,
        )
    }
}
