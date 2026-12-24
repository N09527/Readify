package com.inkflow.reader

import com.inkflow.reader.extensions.OnlineChapterProgress
import com.inkflow.reader.extensions.OnlineWorkRecord
import com.inkflow.reader.model.BookContentType
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.model.BookmarkItem
import com.inkflow.reader.sync.DeletedBookTombstone
import com.inkflow.reader.sync.LocalSyncSnapshot
import com.inkflow.reader.sync.SyncCommitAbortedException
import com.inkflow.reader.sync.mergeForCommit
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class SyncCommitMergeTests {

    private fun book(id: String, progress: Float = 0f, readAt: Long = 100L, addedAt: Long = 50L) = BookItem(
        id = id, title = id, format = BookFormat.TXT, localPath = "/books/$id.txt", lastReadTime = readAt,
        addedTime = addedAt, sourceFileName = "$id.txt", fileSizeBytes = 10L, contentHash = "hash-$id",
        readingProgress = progress, hasStartedReading = progress > 0f,
    )

    private fun tombstone(book: BookItem, at: Long) = DeletedBookTombstone(
        id = book.id, contentHash = book.contentHash, remoteFileName = "${book.id}.txt",
        sourceFileName = book.sourceFileName, fileSizeBytes = book.fileSizeBytes, deletedAtMs = at,
    )

    private fun shelf(vararg books: BookItem) = LocalSyncSnapshot(books = books.toList())

    private fun merge(
        base: LocalSyncSnapshot,
        synced: LocalSyncSnapshot,
        current: LocalSyncSnapshot,
        remap: Map<String, String> = emptyMap(),
    ) = mergeForCommit(base, synced, current, remap)

    @Test
    fun `cloud changes are kept when nothing changed locally`() {
        val base = shelf(book("a"))
        val synced = shelf(book("a", progress = 0.6f, readAt = 500L), book("downloaded"))
        assertEquals(synced, merge(base, synced, base))
    }

    @Test
    fun `a local change that does not touch lastReadTime is kept next to newer cloud progress`() {
        val base = shelf(book("a"))
        val synced = shelf(book("a", progress = 0.6f, readAt = 500L))
        val current = shelf(book("a").copy(contentType = BookContentType.COMIC))

        val merged = merge(base, synced, current).books.single()
        assertEquals(BookContentType.COMIC, merged.contentType)
        assertEquals(0.6f, merged.readingProgress)
        assertEquals(500L, merged.lastReadTime)
    }

    @Test
    fun `opening a book during a sync does not roll back newer cloud progress`() {
        val base = shelf(book("a", progress = 0.1f))
        val synced = shelf(book("a", progress = 0.8f, readAt = 500L))
        val merged = merge(base, synced, shelf(book("a", progress = 0.1f, readAt = 900L))).books.single()
        assertEquals(0.8f, merged.readingProgress)
        assertEquals(900L, merged.lastReadTime)
    }

    @Test
    fun `marking a book unread during a sync wins over cloud progress`() {
        val base = shelf(book("a", progress = 0.5f))
        val synced = shelf(book("a", progress = 0.8f, readAt = 500L))
        val merged = merge(base, synced, shelf(book("a", progress = 0f, readAt = 900L))).books.single()
        assertEquals(0f, merged.readingProgress)
        assertFalse(merged.hasStartedReading)
    }

    @Test
    fun `a book missing from the shelf without a tombstone is kept`() {
        val both = shelf(book("a"), book("b"))
        assertEquals(setOf("a", "b"), merge(both, both, shelf(book("a"))).books.map { it.id }.toSet())
    }

    @Test
    fun `an empty shelf without tombstones aborts`() {
        val base = shelf(book("a"), book("b"))
        assertThrows(SyncCommitAbortedException::class.java) { merge(base, base, LocalSyncSnapshot()) }
        // A tombstone for one book does not explain the other one.
        assertThrows(SyncCommitAbortedException::class.java) {
            merge(base, base, LocalSyncSnapshot(deletedBooks = listOf(tombstone(book("a"), 900L))))
        }
    }

    @Test
    fun `an empty shelf is fine when the cloud deleted the books`() {
        val base = shelf(book("a"))
        val synced = LocalSyncSnapshot(deletedBooks = listOf(tombstone(book("a"), 900L)))
        assertEquals(synced, merge(base, synced, LocalSyncSnapshot()))
    }

    @Test
    fun `a local deletion follows the cloud id and outlives a later added time from another clock`() {
        val local = book("local")
        val cloud = local.copy(id = "cloud", addedTime = 5_000L)
        val bookmark = BookmarkItem("bm", "cloud", 0, "", 0, "", 1L)
        val merged = merge(
            base = shelf(local),
            synced = LocalSyncSnapshot(books = listOf(cloud), bookmarks = listOf(bookmark)),
            current = LocalSyncSnapshot(deletedBooks = listOf(tombstone(local, 900L))),
            remap = mapOf("local" to "cloud"),
        )
        assertTrue(merged.books.isEmpty())
        assertTrue(merged.bookmarks.isEmpty())
        assertEquals(setOf("bm"), merged.deletedBookmarkIds)
        val deletion = merged.deletedBooks.single()
        assertEquals("cloud" to "cloud.txt", deletion.id to deletion.remoteFileName)
        assertEquals(5_000L, deletion.deletedAtMs)
    }

    @Test
    fun `re-importing a deleted book during a sync clears its tombstone`() {
        val old = LocalSyncSnapshot(deletedBooks = listOf(tombstone(book("a"), 900L)))
        val again = book("a2", addedAt = 901L).copy(contentHash = "hash-a")
        val merged = merge(old, old, shelf(again))
        assertEquals(listOf("a2"), merged.books.map { it.id })
        assertTrue(merged.deletedBooks.isEmpty())
    }

    @Test
    fun `a bookmark missing without a deletion record is kept`() {
        val bookmark = BookmarkItem("bm", "a", 0, "", 0, "", 1L)
        val state = shelf(book("a")).copy(bookmarks = listOf(bookmark))
        assertEquals(listOf(bookmark), merge(state, state, shelf(book("a"))).bookmarks)
    }

    @Test
    fun `folders created and deleted during a sync are kept that way`() {
        val base = LocalSyncSnapshot(savedFolders = mapOf("old" to 10L))
        val current = LocalSyncSnapshot(savedFolders = mapOf("new" to 90L), deletedFolders = mapOf("old" to 90L))
        val merged = merge(base, base, current)
        assertEquals(mapOf("new" to 90L), merged.savedFolders)
        assertEquals(mapOf("old" to 90L), merged.deletedFolders)
    }

    // ---------------- Online works ----------------

    private fun work(url: String = "/w", inShelf: Boolean = true, vararg progress: OnlineChapterProgress) =
        OnlineWorkRecord(
            sourceId = "1", sourceName = "S", workUrl = url, title = url, inShelf = inShelf, addedTime = 1L,
            lastReadTime = 100L, chapterProgress = progress.associateBy { it.chapterUrl },
        )

    private fun online(vararg works: OnlineWorkRecord, deleted: Set<String> = emptySet()) =
        LocalSyncSnapshot(onlineWorks = works.toList(), deletedOnlineKeys = deleted)

    @Test
    fun `chapter progress from both sides is kept`() {
        val local = OnlineChapterProgress("c1", read = true, lastReadTime = 200L)
        val remote = OnlineChapterProgress("c2", read = true, lastReadTime = 150L)
        val merged = merge(online(work()), online(work("/w", true, remote)), online(work("/w", true, local)))
        assertEquals(mapOf("c1" to local, "c2" to remote), merged.onlineWorks.single().chapterProgress)
    }

    @Test
    fun `an online work is only removed when its deletion key says so`() {
        val base = online(work())
        val key = work().syncKey

        assertTrue(merge(base, base, online(work(inShelf = false))).onlineWorks.single().inShelf)
        assertTrue(merge(base, base, online()).onlineWorks.single().inShelf)

        val removed = merge(base, base, online(work(inShelf = false), deleted = setOf(key)))
        assertFalse(removed.onlineWorks.single().inShelf)
        assertEquals(setOf(key), removed.deletedOnlineKeys)
    }

    @Test
    fun `an online work added back during a sync clears its deletion key`() {
        val key = work().syncKey
        val base = online(work(inShelf = false), deleted = setOf(key))
        val merged = merge(base, base, online(work()))
        assertTrue(merged.onlineWorks.single().inShelf)
        assertTrue(merged.deletedOnlineKeys.isEmpty())
    }
}
