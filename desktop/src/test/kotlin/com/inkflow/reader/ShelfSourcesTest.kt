package com.inkflow.reader

import com.inkflow.reader.desktop.ui.ShelfEntry
import com.inkflow.reader.desktop.ui.ShelfSource
import com.inkflow.reader.desktop.ui.ShelfSources
import com.inkflow.reader.desktop.ui.cloudLibraryIdentity
import com.inkflow.reader.desktop.ui.continueReadingPosition
import com.inkflow.reader.desktop.ui.sortDesktopShelfBooks
import com.inkflow.reader.model.BookContentType
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.model.ShelfSortField
import com.inkflow.reader.sync.CloudLibraryModel
import com.inkflow.reader.sync.CloudOnlyBook
import com.inkflow.reader.sync.CloudProviderType
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.GoogleDriveConfig
import com.inkflow.reader.sync.WebDavConfig
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.io.IOException

class ShelfSourcesTest {

    private fun local(id: String, title: String = id, author: String = "", folder: String = "", read: Boolean = false) = BookItem(
        id = id,
        title = title,
        author = author,
        format = BookFormat.TXT,
        localPath = "/$id.txt",
        folderPath = folder,
        isRead = read,
        lastReadTime = 0L,
        addedTime = 0L,
    )

    private fun cloud(id: String, title: String = id, author: String = "", fileInCloud: Boolean = true) =
        CloudOnlyBook(id, title, author, BookFormat.EPUB, "$id.epub", 1L, fileInCloud)

    private fun merged(
        source: ShelfSource,
        local: List<BookItem>,
        cloud: List<CloudOnlyBook>,
        field: ShelfSortField,
        ascending: Boolean = true,
        finishedLast: Boolean = true,
    ) = ShelfSources.merge(source, local, cloud, field, ascending, finishedLast).map {
        when (it) {
            is ShelfEntry.Local -> it.book.id
            is ShelfEntry.Cloud -> it.book.id
        }
    }

    private fun visible(
        source: ShelfSource,
        cloud: List<CloudOnlyBook>,
        localIds: Set<String> = emptySet(),
        hasTagFilter: Boolean = false,
        query: String = "",
    ) = ShelfSources.visibleCloudBooks(source, cloud, localIds, hasTagFilter, query).map { it.id }

    @Test
    fun `local source is the shelf as it was`() {
        val books = listOf(local("z"), local("a"), local("m", read = true))
        assertEquals(emptyList<String>(), visible(ShelfSource.LOCAL, listOf(cloud("c"))))
        for (field in ShelfSortField.entries) {
            assertEquals(listOf("z", "a", "m"), merged(ShelfSource.LOCAL, books, listOf(cloud("c")), field))
        }
    }

    @Test
    fun `cloud source has cloud books only`() {
        for (field in ShelfSortField.entries) {
            assertEquals(listOf("c1", "c2"), merged(ShelfSource.CLOUD, listOf(local("a")), listOf(cloud("c2"), cloud("c1")), field))
        }
    }

    @Test
    fun `title sorts both kinds together in natural order`() {
        val cloud = listOf(cloud("c10", "第10集"), cloud("c2", "第2集"))
        assertEquals(
            listOf("l1", "c2", "l3", "c10"),
            merged(ShelfSource.ALL, listOf(local("l1", "第1集"), local("l3", "第3集")), cloud, ShelfSortField.TITLE)
        )
        assertEquals(
            listOf("c10", "l3", "c2", "l1"),
            merged(ShelfSource.ALL, listOf(local("l3", "第3集"), local("l1", "第1集")), cloud, ShelfSortField.TITLE, ascending = false)
        )
    }

    @Test
    fun `author sorts by author, then title, with the title standing in for a missing author`() {
        val cloud = listOf(cloud("noAuthor", title = "c"), cloud("d", title = "1", author = "D"), cloud("b2", title = "2", author = "B"))
        val local = listOf(local("b1", "1", "b"), local("b3", "3", "b"), local("e", "0", "e"))
        assertEquals(
            listOf("b1", "b2", "b3", "noAuthor", "d", "e"),
            merged(ShelfSource.ALL, local, cloud, ShelfSortField.AUTHOR)
        )
        assertEquals(
            listOf("e", "d", "noAuthor", "b3", "b2", "b1"),
            merged(ShelfSource.ALL, local.reversed(), cloud, ShelfSortField.AUTHOR, ascending = false)
        )
    }

    @Test
    fun `added time puts cloud books after every local one, by title in both directions`() {
        val local = listOf(local("z"), local("y", read = true))
        val cloud = listOf(cloud("c10", "a10"), cloud("c2", "a2"))
        for (ascending in listOf(true, false)) {
            assertEquals(
                listOf("z", "y", "c2", "c10"),
                merged(ShelfSource.ALL, local, cloud, ShelfSortField.ADDED_TIME, ascending)
            )
        }
    }

    @Test
    fun `finished local books stay last unless a status filter is on`() {
        val local = listOf(local("b"), local("a", read = true))
        assertEquals(listOf("b", "c", "a"), merged(ShelfSource.ALL, local, listOf(cloud("c")), ShelfSortField.TITLE))
        assertEquals(
            listOf("a", "c"),
            merged(ShelfSource.ALL, listOf(local("a", read = true)), listOf(cloud("c")), ShelfSortField.TITLE, finishedLast = false)
        )
    }

    @Test
    fun `a tag filter hides cloud books from all, not from cloud`() {
        val cloud = listOf(cloud("c"))
        assertEquals(listOf("c"), visible(ShelfSource.ALL, cloud))
        assertEquals(emptyList<String>(), visible(ShelfSource.ALL, cloud, hasTagFilter = true))
        assertEquals(listOf("c"), visible(ShelfSource.CLOUD, cloud, hasTagFilter = true))
    }

    /** The shelf applies both filters to the local books before merging. Whatever they leave, the cloud books stay. */
    @Test
    fun `folder and status filters do not apply to cloud books`() {
        val books = listOf(local("inFolder", folder = "漫畫"), local("root"), local("read", read = true))
        val cloud = listOf(cloud("x"))
        val filters = listOf<(BookItem) -> Boolean>(
            { it.folderPath == "漫畫" },
            { it.folderPath == "空的" },
            { it.isUnread },
            { it.isInProgress },
            { it.isMarkedOrFinishedRead },
        )
        for (filter in filters) for (field in ShelfSortField.entries) {
            val left = books.filter(filter)
            val result = merged(ShelfSource.ALL, left, cloud, field, finishedLast = false)
            assertEquals(left.map { it.id }.toSet() + "x", result.toSet())
        }
    }

    @Test
    fun `search matches title and author of cloud books`() {
        val cloud = listOf(cloud("a", "三體", "劉慈欣"), cloud("b", "Dune", "Herbert"))
        assertEquals(listOf("a"), visible(ShelfSource.ALL, cloud, query = "三"))
        assertEquals(listOf("b"), visible(ShelfSource.CLOUD, cloud, query = " herb "))
    }

    @Test
    fun `a retrieved book moves from the cloud books to the local ones`() = runBlocking {
        val a = cloud("a")
        val b = cloud("b")
        val shelf = mutableListOf<BookItem>()
        val model = CloudLibraryModel(
            list = { Result.success(listOf(a, b)) },
            retrieve = { book -> Result.success(local(book.id).also { shelf += it }) },
            delete = { error("unused") },
        )
        fun shown(source: ShelfSource) = merged(
            source,
            shelf,
            ShelfSources.visibleCloudBooks(source, model.state.value.books.orEmpty(), shelf.map { it.id }.toSet(), false, ""),
            ShelfSortField.TITLE,
        )
        model.refresh(quiet = true)
        assertEquals(listOf("a", "b"), shown(ShelfSource.CLOUD))

        model.retrieve(a)
        assertEquals(listOf("b"), model.state.value.books?.map { it.id })
        assertEquals(listOf("b"), shown(ShelfSource.CLOUD))
        assertEquals(listOf("a"), shown(ShelfSource.LOCAL))
        assertEquals(listOf("a", "b"), shown(ShelfSource.ALL))
    }

    @Test
    fun `a book that a sync has put on the shelf is not listed twice while the cloud list is out of date`() {
        val cloud = listOf(cloud("a"), cloud("b"))
        assertEquals(listOf("b"), visible(ShelfSource.ALL, cloud, localIds = setOf("a")))
        assertEquals(listOf("b"), visible(ShelfSource.CLOUD, cloud, localIds = setOf("a")))
    }

    @Test
    fun `a cloud library that cannot be read leaves the local books alone`() = runBlocking {
        val model = CloudLibraryModel(
            list = { Result.failure(IOException("offline")) },
            retrieve = { error("unused") },
            delete = { error("unused") },
        )
        model.refresh(quiet = true)
        assertNull(model.state.value.books)
        val cloud = ShelfSources.visibleCloudBooks(ShelfSource.ALL, model.state.value.books.orEmpty(), setOf("a"), false, "")
        assertEquals(listOf("a"), merged(ShelfSource.ALL, listOf(local("a")), cloud, ShelfSortField.TITLE))
    }

    @Test
    fun `grid keys are unique`() {
        val sameIdOtherFile = cloud("a").copy(fileName = "a.txt")
        val cloud = ShelfSources.visibleCloudBooks(ShelfSource.ALL, listOf(cloud("a"), cloud("a"), sameIdOtherFile), emptySet(), false, "")
        val keys = ShelfSources.merge(ShelfSource.ALL, listOf(local("a")), cloud, ShelfSortField.TITLE, true, true).map { it.key }
        assertEquals(3, keys.size)
        assertEquals(keys.distinct(), keys)
    }

    @Test
    fun `another account is another cloud library, a renewed token is not`() {
        val dav = CloudSyncConfig(webDav = WebDavConfig(serverUrl = "https://a.example", username = "u"))
        assertEquals(cloudLibraryIdentity(dav), cloudLibraryIdentity(dav.copy(lastSyncTimeMs = 5L)))
        assertNotEquals(cloudLibraryIdentity(dav), cloudLibraryIdentity(dav.copy(webDav = dav.webDav.copy(username = "v"))))
        assertNotEquals(cloudLibraryIdentity(dav), cloudLibraryIdentity(CloudSyncConfig()))

        val drive = CloudSyncConfig(
            activeProvider = CloudProviderType.GOOGLE_DRIVE,
            googleDrive = GoogleDriveConfig(accessToken = "1", refreshToken = "r"),
        )
        val renewed = drive.copy(googleDrive = drive.googleDrive.copy(accessToken = "2", tokenExpiresAtMs = 9L))
        assertEquals(cloudLibraryIdentity(drive), cloudLibraryIdentity(renewed))
        assertNotEquals(cloudLibraryIdentity(drive), cloudLibraryIdentity(dav))
    }

    @Test
    fun `continue reading position depends on the kind of book`() {
        val book = local("a").copy(lastChapterIndex = 2, lastPageIndex = 9, readingProgress = 0.425f)
        assertEquals("第 3 章 · 42%", continueReadingPosition(book, pdfReflowMode = false, onlineChapterName = null))
        val comic = book.copy(contentType = BookContentType.COMIC)
        assertEquals("第 10 頁 · 42%", continueReadingPosition(comic, pdfReflowMode = false, onlineChapterName = null))
        val pdf = book.copy(contentType = BookContentType.PDF)
        assertEquals("第 10 頁 · 42%", continueReadingPosition(pdf, pdfReflowMode = false, onlineChapterName = null))
        assertEquals("第 3 章 · 42%", continueReadingPosition(pdf, pdfReflowMode = true, onlineChapterName = null))
        val online = comic.copy(format = BookFormat.ONLINE)
        assertEquals("第 7 話 · 42%", continueReadingPosition(online, pdfReflowMode = false, onlineChapterName = "第 7 話"))
        assertEquals("42%", continueReadingPosition(online, pdfReflowMode = false, onlineChapterName = null))
    }

    @Test
    fun `all source handles empty local or empty cloud side cleanly`() {
        val localOnly = listOf(local("l2", "B"), local("l1", "A"))
        val cloudOnly = listOf(cloud("c2", "2"), cloud("c1", "1"))
        assertEquals(listOf("l2", "l1"), merged(ShelfSource.ALL, localOnly, emptyList(), ShelfSortField.TITLE))
        assertEquals(listOf("c1", "c2"), merged(ShelfSource.ALL, emptyList(), cloudOnly, ShelfSortField.TITLE))
        assertEquals(emptyList<String>(), merged(ShelfSource.ALL, emptyList(), emptyList(), ShelfSortField.ADDED_TIME))
    }

    @Test
    fun `sortCloudBooks breaks title ties deterministically by id then fileName`() {
        val b = cloud("b", title = "同名書").copy(fileName = "b.epub")
        val a2 = cloud("a", title = "同名書").copy(fileName = "z.epub")
        val a1 = cloud("a", title = "同名書").copy(fileName = "a.epub")
        val sorted = ShelfSources.sortCloudBooks(listOf(b, a2, a1), ShelfSortField.TITLE, ascending = true)
        assertEquals(listOf("a/a.epub", "a/z.epub", "b/b.epub"), sorted.map { "${it.id}/${it.fileName}" })
    }

    @Test
    fun `continueReadingPosition ignores blank online chapter and clamps edge progress`() {
        val online = local("o").copy(format = BookFormat.ONLINE, readingProgress = 0f)
        assertEquals("1%", continueReadingPosition(online, pdfReflowMode = false, onlineChapterName = "   "))
        val nearEnd = local("n").copy(lastChapterIndex = 4, readingProgress = 0.985f)
        assertEquals("第 5 章 · 98%", continueReadingPosition(nearEnd, pdfReflowMode = false, onlineChapterName = null))
    }

    /** The desktop shelf sorts its own books first. Cloud books must fit into that order, whatever it is. */
    @Test
    fun `cloud books fit into the order of the desktop shelf`() {
        val books = listOf(
            local("l1", "第1集", "丙"),
            local("l3", "第3集", "乙"),
            local("l12", "第12集", "甲"),
            local("read", "第2集", "乙", read = true),
        )
        val cloud = listOf(cloud("c2", "第2集", "乙"), cloud("c10", "第10集"))
        fun shown(field: ShelfSortField, ascending: Boolean): List<String> {
            val sorted = sortDesktopShelfBooks(books, field, ascending, isDefaultUnfiltered = true)
            val result = merged(ShelfSource.ALL, sorted, cloud, field, ascending)
            assertEquals(sorted.map { it.id }, result.filter { id -> books.any { it.id == id } })
            return result
        }
        assertEquals(listOf("l1", "c2", "l3", "c10", "l12", "read"), shown(ShelfSortField.TITLE, true))
        assertEquals(listOf("l12", "c10", "l3", "c2", "l1", "read"), shown(ShelfSortField.TITLE, false))
        assertEquals(listOf("c2", "c10"), shown(ShelfSortField.ADDED_TIME, true).takeLast(2))
        assertEquals(listOf("c2", "c10"), shown(ShelfSortField.ADDED_TIME, false).takeLast(2))
        for (ascending in listOf(true, false)) {
            val byAuthor = shown(ShelfSortField.AUTHOR, ascending)
            assertEquals("read", byAuthor.last())
            assertEquals(if (ascending) listOf("c2", "l3") else listOf("l3", "c2"), byAuthor.filter { it == "c2" || it == "l3" })
        }
    }
}
