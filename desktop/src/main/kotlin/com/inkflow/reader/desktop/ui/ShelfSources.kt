package com.inkflow.reader.desktop.ui

import com.inkflow.reader.model.BookContentType
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.model.ShelfSortField
import com.inkflow.reader.parser.NaturalSort
import com.inkflow.reader.sync.CloudOnlyBook
import com.inkflow.reader.sync.CloudProviderType
import com.inkflow.reader.sync.CloudSyncConfig

/** Where the books in the shelf grid come from. Independent of the folder, tag and reading status filters. */
enum class ShelfSource(val label: String) {
    ALL("全部"),
    LOCAL("本機"),
    CLOUD("雲端"),
}

/** One book in the shelf grid. */
sealed interface ShelfEntry {
    /** Unique in the grid, also when a cloud book has the id of a local one. */
    val key: String

    data class Local(val book: BookItem) : ShelfEntry {
        override val key: String get() = book.id
    }

    data class Cloud(val book: CloudOnlyBook) : ShelfEntry {
        override val key: String get() = "cloud_${book.id}/${book.fileName}"
    }
}

/** Filtering, merging and sorting behind the source tabs. The rules are those of the Android file of the same name. */
object ShelfSources {

    /**
     * The cloud books to list under [source].
     * The folder and reading status filters do not apply to them. A tag filter hides them from [ShelfSource.ALL];
     * under [ShelfSource.CLOUD] the filter row is hidden, so it has no effect there.
     *
     * @param localIds every book on this device: one that has just been retrieved or synced is no longer cloud-only,
     *   even if the cloud list has not been read again yet
     */
    fun visibleCloudBooks(
        source: ShelfSource,
        cloudBooks: List<CloudOnlyBook>,
        localIds: Set<String>,
        hasTagFilter: Boolean,
        query: String,
    ): List<CloudOnlyBook> {
        if (source == ShelfSource.LOCAL || (source == ShelfSource.ALL && hasTagFilter)) return emptyList()
        val q = query.trim()
        return cloudBooks
            .filter { it.id !in localIds }
            .filter { q.isEmpty() || it.title.contains(q, ignoreCase = true) || it.author.contains(q, ignoreCase = true) }
            .distinctBy { it.id to it.fileName }
    }

    /** Cloud books have no added time, so [ShelfSortField.ADDED_TIME] lists them by title, in either direction. */
    fun sortCloudBooks(
        books: List<CloudOnlyBook>,
        sortField: ShelfSortField,
        ascending: Boolean,
    ): List<CloudOnlyBook> {
        val byField = Comparator<CloudOnlyBook> { a, b ->
            when (sortField) {
                ShelfSortField.ADDED_TIME -> compareText(a.title, b.title)
                else -> {
                    val c = compareKeys(sortKey(a, sortField), sortKey(b, sortField))
                    if (ascending) c else -c
                }
            }
        }
        return books.sortedWith(byField.thenBy { it.id }.thenBy { it.fileName })
    }

    /**
     * The books of the grid, in order.
     *
     * @param localBooks already filtered and sorted by the shelf; their order is never changed
     * @param cloudBooks the result of [visibleCloudBooks]
     * @param finishedLast whether [localBooks] has the finished books at the end, as it does without a status filter.
     *   Cloud books then go before them, because nobody has finished them on this device.
     */
    fun merge(
        source: ShelfSource,
        localBooks: List<BookItem>,
        cloudBooks: List<CloudOnlyBook>,
        sortField: ShelfSortField,
        ascending: Boolean,
        finishedLast: Boolean,
    ): List<ShelfEntry> {
        val local = localBooks.map { ShelfEntry.Local(it) }
        val cloud = sortCloudBooks(cloudBooks, sortField, ascending).map { ShelfEntry.Cloud(it) }
        return when {
            source == ShelfSource.LOCAL -> local
            source == ShelfSource.CLOUD -> cloud
            sortField == ShelfSortField.ADDED_TIME -> local + cloud
            else -> buildList {
                var next = 0
                for (entry in local) {
                    while (next < cloud.size && goesBefore(cloud[next].book, entry.book, sortField, ascending, finishedLast)) {
                        add(cloud[next++])
                    }
                    add(entry)
                }
                addAll(cloud.subList(next, cloud.size))
            }
        }
    }

    private fun goesBefore(
        cloud: CloudOnlyBook,
        local: BookItem,
        sortField: ShelfSortField,
        ascending: Boolean,
        finishedLast: Boolean,
    ): Boolean {
        if (finishedLast && local.isMarkedOrFinishedRead) return true
        val localKey = if (sortField == ShelfSortField.AUTHOR) listOf(local.author, local.title) else listOf(local.title)
        val c = compareKeys(sortKey(cloud, sortField), localKey)
        return if (ascending) c < 0 else c > 0
    }

    private fun sortKey(book: CloudOnlyBook, sortField: ShelfSortField): List<String> =
        if (sortField == ShelfSortField.AUTHOR) listOf(book.author.ifBlank { book.title }, book.title) else listOf(book.title)

    private fun compareKeys(a: List<String>, b: List<String>): Int =
        a.zip(b).firstNotNullOfOrNull { (x, y) -> compareText(x, y).takeIf { it != 0 } } ?: 0

    private fun compareText(a: String, b: String): Int = NaturalSort.compareNatural(a.lowercase(), b.lowercase())
}

/**
 * Identifies the cloud library [config] points at. A list read from one library must not be shown for another.
 * Access tokens are left out: they are renewed all the time.
 */
fun cloudLibraryIdentity(config: CloudSyncConfig): List<Any> = listOf(
    config.activeProvider,
    config.isActiveProviderConfigured,
) + when (config.activeProvider) {
    CloudProviderType.WEBDAV -> with(config.webDav) { listOf(serverUrl, username, remoteFolder) }
    CloudProviderType.GOOGLE_DRIVE -> with(config.googleDrive) { listOf(clientId, remoteFolder) }
    CloudProviderType.ONEDRIVE -> with(config.oneDrive) { listOf(clientId, tenantId, remoteFolder) }
}

/**
 * Where the user left off in [book]: "第 3 章 · 42%".
 *
 * @param onlineChapterName the chapter an online work continues with, as its own page shows it. The stored chapter
 *   index says nothing here, because sources usually list the newest chapter first.
 */
fun continueReadingPosition(book: BookItem, pdfReflowMode: Boolean, onlineChapterName: String?): String {
    val place = when {
        book.format == BookFormat.ONLINE -> onlineChapterName?.takeIf { it.isNotBlank() }
        book.contentType == BookContentType.COMIC || (book.contentType == BookContentType.PDF && !pdfReflowMode) ->
            "第 ${book.lastPageIndex + 1} 頁"
        else -> "第 ${book.lastChapterIndex + 1} 章"
    }
    return listOfNotNull(place, "${book.displayProgressPercent}%").joinToString(" · ")
}
