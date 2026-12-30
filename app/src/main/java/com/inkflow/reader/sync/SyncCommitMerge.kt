package com.inkflow.reader.sync

import com.inkflow.reader.extensions.OnlineChapterProgress
import com.inkflow.reader.extensions.OnlineWorkRecord
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.model.BookmarkItem
import com.inkflow.reader.model.FolderPaths

// Pure merge rules for the sync write-back: no files, no locks, no platform types.

/** Everything a sync reads from and writes back to local storage, except reader settings. */
data class LocalSyncSnapshot(
    /** Local book files only; online works live in [onlineWorks]. */
    val books: List<BookItem> = emptyList(),
    val deletedBooks: List<DeletedBookTombstone> = emptyList(),
    val bookmarks: List<BookmarkItem> = emptyList(),
    val deletedBookmarkIds: Set<String> = emptySet(),
    val savedFolders: Map<String, Long> = emptyMap(),
    val deletedFolders: Map<String, Long> = emptyMap(),
    val onlineWorks: List<OnlineWorkRecord> = emptyList(),
    val deletedOnlineKeys: Set<String> = emptySet(),
    /** Changes when a file was damaged and had to be restored, so its content may be older. */
    val replacementCount: Int = 0,
)

class SyncCommitAbortedException(message: String) : IllegalStateException(message)

/**
 * Three-way merge run right before a sync writes its result.
 *
 * @param base local data when the sync started
 * @param synced what the sync computed from [base] and the cloud
 * @param current local data now, including changes made while the sync was running
 * @param bookIdRemap local book id to cloud book id, for books whose id the sync replaced
 *
 * Whatever changed between [base] and [current] wins; everything else comes from [synced].
 * An item missing from [current] only counts as deleted when a deletion record says so, because
 * a failed read also returns an empty list.
 *
 * @throws SyncCommitAbortedException when the shelf reads back empty without deletion records
 */
internal fun mergeForCommit(
    base: LocalSyncSnapshot,
    synced: LocalSyncSnapshot,
    current: LocalSyncSnapshot,
    bookIdRemap: Map<String, String>,
): LocalSyncSnapshot {
    fun canonicalId(id: String) = bookIdRemap[id] ?: id

    val baseBooks = base.books.associateBy { canonicalId(it.id) }
    val currentBooks = current.books.associateBy { canonicalId(it.id) }
    val syncedBooks = synced.books.associateBy { it.id }

    val knownTombstones = base.deletedBooks.map { it.id to it.deletedAtMs }.toSet()
    val newTombstones = current.deletedBooks
        .filter { (it.id to it.deletedAtMs) !in knownTombstones }
        .map { t ->
            val id = canonicalId(t.id)
            // Never older than the book it deletes, whose added time may come from another device's clock.
            t.copy(
                id = id,
                remoteFileName = if (id == t.id) t.remoteFileName else t.remoteFileName.replaceFirst(t.id, id),
                deletedAtMs = maxOf(t.deletedAtMs, syncedBooks[id]?.addedTime ?: 0L),
            )
        }

    fun isDeletedDuringSync(book: BookItem) = isKilledByTombstone(
        book.addedTime,
        findMatchingTombstone(book.id, book.contentHash, book.sourceFileName, book.fileSizeBytes, newTombstones)
    )

    if (currentBooks.isEmpty()) {
        val vanished = synced.books.filter { it.id in baseBooks && !isDeletedDuringSync(it) }
        if (vanished.isNotEmpty()) {
            throw SyncCommitAbortedException(
                "本機書架讀取結果為空，但有 ${vanished.size} 本書沒有刪除紀錄；已中止同步，未寫入本機與雲端"
            )
        }
    }

    val keptBooks = synced.books.mapNotNull { s ->
        val c = currentBooks[s.id]
        val b = baseBooks[s.id]
        when {
            c == null -> s.takeUnless { isDeletedDuringSync(it) }
            b != null -> mergeBook(b, s, c)
            else -> if (c.lastReadTime > s.lastReadTime) c.copy(id = s.id) else s
        }
    }
    // In base but not in synced means the cloud deleted it, so only books added since base are new.
    val addedBooks = currentBooks.filterKeys { it !in baseBooks && it !in syncedBooks }.values.map { c ->
        // Same rule as importing over a local tombstone: a fresh import outlives an earlier deletion.
        val olderDeletion = findMatchingTombstone(c.id, c.contentHash, c.sourceFileName, c.fileSizeBytes, synced.deletedBooks)
        if (isKilledByTombstone(c.addedTime, olderDeletion)) c.copy(addedTime = olderDeletion!!.deletedAtMs + 1L) else c
    }
    val books = addedBooks + keptBooks
    val liveBookIds = books.map { it.id }.toSet()

    val deletedBooks = mergeDeletedBookTombstones(synced.deletedBooks, newTombstones).filterNot { t ->
        books.any { live ->
            live.addedTime > t.deletedAtMs &&
                tombstoneMatchesBook(t, live.id, live.contentHash, live.sourceFileName, live.fileSizeBytes)
        }
    }

    val goneBookIds = (deletedBooks.map { it.id } + newTombstones.map { it.id } + baseBooks.keys).toSet() - liveBookIds
    val currentBookmarks = current.bookmarks.map { it.copy(bookId = canonicalId(it.bookId)) }
    val deletedBookmarkIds = synced.deletedBookmarkIds + current.deletedBookmarkIds +
        (synced.bookmarks + currentBookmarks).filter { it.bookId in goneBookIds }.map { it.id }
    val bookmarks = (synced.bookmarks + currentBookmarks)
        .associateBy { it.id }.values
        .filter { it.id !in deletedBookmarkIds }
        .sortedByDescending { it.createdAt }

    val (onlineWorks, deletedOnlineKeys) = mergeOnlineWorksForCommit(base, synced, current)

    val liveFolders = (books.map { it.folderPath } + onlineWorks.filter { it.inShelf }.map { it.folderPath })
        .flatMap { FolderPaths.ancestorsAndSelf(it) }.toSet()
    val (savedFolders, deletedFolders) = mergeFolderTimestamps(
        localSaved = current.savedFolders,
        remoteSaved = synced.savedFolders,
        localDeleted = current.deletedFolders,
        remoteDeleted = synced.deletedFolders,
        liveBookFolders = liveFolders
    )

    return LocalSyncSnapshot(
        books = books,
        deletedBooks = deletedBooks,
        bookmarks = bookmarks,
        deletedBookmarkIds = deletedBookmarkIds,
        savedFolders = savedFolders,
        deletedFolders = deletedFolders,
        onlineWorks = onlineWorks,
        deletedOnlineKeys = deletedOnlineKeys,
    )
}

/** The current value if it changed since base, otherwise the synced one. */
private fun <T, V> pick(base: T, synced: T, current: T, field: (T) -> V): V =
    if (field(current) != field(base)) field(current) else field(synced)

private fun mergeBook(base: BookItem, synced: BookItem, current: BookItem): BookItem {
    // The position fields only make sense together, so they are taken from one side as a group.
    fun position(book: BookItem) =
        listOf(book.lastChapterIndex, book.lastCharOffset, book.lastPageIndex, book.readingProgress, book.isRead)
    val positionSource = if (position(current) != position(base)) current else synced
    return synced.copy(
        title = pick(base, synced, current) { it.title },
        author = pick(base, synced, current) { it.author },
        contentType = pick(base, synced, current) { it.contentType },
        coverPath = pick(base, synced, current) { it.coverPath },
        tags = pick(base, synced, current) { it.tags },
        folderPath = pick(base, synced, current) { it.folderPath },
        lastChapterIndex = positionSource.lastChapterIndex,
        lastCharOffset = positionSource.lastCharOffset,
        lastPageIndex = positionSource.lastPageIndex,
        readingProgress = positionSource.readingProgress,
        isRead = positionSource.isRead,
        hasStartedReading = pick(base, synced, current) { it.hasStartedReading },
        lastReadTime = maxOf(synced.lastReadTime, current.lastReadTime),
    )
}

private fun mergeOnlineWorksForCommit(
    base: LocalSyncSnapshot,
    synced: LocalSyncSnapshot,
    current: LocalSyncSnapshot,
): Pair<List<OnlineWorkRecord>, Set<String>> {
    val baseWorks = base.onlineWorks.associateBy { it.syncKey }
    val currentWorks = current.onlineWorks.associateBy { it.syncKey }
    val syncedWorks = synced.onlineWorks.associateBy { it.syncKey }

    val newlyDeletedKeys = current.deletedOnlineKeys - base.deletedOnlineKeys

    val works = (syncedWorks.keys + currentWorks.keys).mapNotNull { key ->
        val b = baseWorks[key]
        val s = syncedWorks[key]
        val c = currentWorks[key]
        when {
            c == null -> if (key in newlyDeletedKeys) s?.copy(inShelf = false, folderPath = "") else s
            c == b -> s
            s == null -> c
            else -> {
                val removed = !c.inShelf && key in current.deletedOnlineKeys &&
                    (b?.inShelf == true || key in newlyDeletedKeys)
                val added = c.inShelf && b?.inShelf != true
                mergeOnlineWork(b, s, c, inShelf = added || (s.inShelf && !removed))
            }
        }
    }
    val shelfKeys = works.filter { it.inShelf }.map { it.syncKey }.toSet()
    return works to (synced.deletedOnlineKeys + newlyDeletedKeys - shelfKeys)
}

private fun mergeOnlineWork(
    base: OnlineWorkRecord?,
    synced: OnlineWorkRecord,
    current: OnlineWorkRecord,
    inShelf: Boolean,
): OnlineWorkRecord {
    // First seen on both sides during this sync: there is no base to compare with, so the newer side wins.
    val metaBase = base ?: if (current.lastUpdate >= synced.lastUpdate) null else current
    val shelfBase = base ?: if (current.lastReadTime >= synced.lastReadTime) null else current
    fun <V> meta(field: (OnlineWorkRecord) -> V): V =
        if (metaBase == null) field(current) else pick(metaBase, synced, current, field)
    fun <V> shelf(field: (OnlineWorkRecord) -> V): V =
        if (shelfBase == null) field(current) else pick(shelfBase, synced, current, field)

    val progress = LinkedHashMap<String, OnlineChapterProgress>()
    for (url in synced.chapterProgress.keys + current.chapterProgress.keys) {
        val b = base?.chapterProgress?.get(url)
        val s = synced.chapterProgress[url]
        val c = current.chapterProgress[url]
        val chosen = when {
            c == b -> s
            base == null && s != null && c != null -> if (s.lastReadTime > c.lastReadTime) s else c
            else -> c
        }
        if (chosen != null) progress[url] = chosen
    }
    return synced.copy(
        sourceName = meta { it.sourceName },
        title = meta { it.title },
        author = meta { it.author },
        artist = meta { it.artist },
        description = meta { it.description },
        genre = meta { it.genre },
        status = meta { it.status },
        thumbnailUrl = meta { it.thumbnailUrl },
        initialized = synced.initialized || current.initialized,
        updateStrategy = meta { it.updateStrategy },
        memoJson = meta { it.memoJson },
        chapters = meta { it.chapters }.ifEmpty { synced.chapters },
        inShelf = inShelf,
        tags = shelf { it.tags },
        folderPath = if (inShelf) shelf { it.folderPath } else "",
        isMarkedRead = shelf { it.isMarkedRead },
        addedTime = shelf { it.addedTime },
        lastReadTime = maxOf(synced.lastReadTime, current.lastReadTime),
        lastUpdate = maxOf(synced.lastUpdate, current.lastUpdate),
        chapterProgress = progress,
    )
}

// ---------------- Shared tombstone & folder rules ----------------

internal fun mergeFolderTimestamps(
    localSaved: Map<String, Long>,
    remoteSaved: Map<String, Long>,
    localDeleted: Map<String, Long>,
    remoteDeleted: Map<String, Long>,
    liveBookFolders: Set<String>
): Pair<Map<String, Long>, Map<String, Long>> {
    val expandedSaved = LinkedHashMap<String, Long>()
    for ((p, ts) in localSaved) {
        for (anc in FolderPaths.ancestorsAndSelf(p)) expandedSaved[anc] = maxOf(expandedSaved[anc] ?: 0L, ts)
    }
    for ((p, ts) in remoteSaved) {
        for (anc in FolderPaths.ancestorsAndSelf(p)) expandedSaved[anc] = maxOf(expandedSaved[anc] ?: 0L, ts)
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

internal fun tombstoneMatchesBook(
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

internal fun findMatchingTombstone(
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

internal fun isKilledByTombstone(bookAddedTime: Long, tombstone: DeletedBookTombstone?): Boolean {
    return tombstone != null && bookAddedTime <= tombstone.deletedAtMs
}

internal fun mergeDeletedBookTombstones(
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
