package com.inkflow.reader.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.inkflow.reader.engine.PageContent
import kotlin.math.abs

data class PaginatedChapterData(
    val title: String,
    val pages: List<PageContent>,
)

/** The paginated chapters around the one [position] is in. */
class ReaderChapterPages(private val position: ReaderPosition) {

    var cache by mutableStateOf<Map<Int, PaginatedChapterData>>(emptyMap())
        private set

    /** The layout [cache] was made for. */
    private var cachedLayout: Any? = null

    /**
     * Paginates the current chapter and its neighbours for [layout] and opens the target page. Runs again, cancelling
     * the previous run, for every new layout or chapter. A run can still go on for a moment after the chapter has
     * changed; it must then not publish anything, because the position already belongs to the other chapter.
     */
    suspend fun load(layout: Any, chapters: IntRange, dual: Boolean, paginate: suspend (Int) -> PaginatedChapterData?) {
        val chapter = position.chapterIndex
        var loaded = if (layout == cachedLayout) cache else emptyMap()

        if (chapter !in loaded) {
            // Pages of the previous layout stay on screen, and their page is saved, until the new ones are ready.
            cache[chapter]?.let { position.previewTarget(it.pages, dual) }
            val current = paginate(chapter) ?: return
            if (position.chapterIndex != chapter) return
            loaded = loaded + (chapter to current)
        }
        // Publish the page index together with the pages it refers to; pairing it with the previous layout's
        // pages would move targetCharOffset to an unrelated position.
        cache = loaded
        cachedLayout = layout
        val pages = loaded.getValue(chapter).pages
        if (pages.isNotEmpty()) position.showTarget(pages, dual)

        for (neighbour in listOf(chapter + 1, chapter - 1)) {
            if (neighbour !in chapters || neighbour in loaded) continue
            val data = paginate(neighbour)
            if (position.chapterIndex != chapter) return
            if (data != null) loaded = loaded + (neighbour to data)
        }
        cache = loaded.filterKeys { abs(it - chapter) <= 2 }
    }
}
