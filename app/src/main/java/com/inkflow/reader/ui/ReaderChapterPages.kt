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

    /** Runs for every new layout. */
    suspend fun relayout(chapters: IntRange, dual: Boolean, paginate: suspend (Int) -> PaginatedChapterData?) {
        val curData = paginate(position.chapterIndex) ?: return
        // Publish the page index together with the pages it refers to; pairing it with the previous layout's
        // pages would move targetCharOffset to an unrelated position.
        cache = cache + (position.chapterIndex to curData)
        position.showTarget(curData.pages, dual)

        val nextData = if (position.chapterIndex + 1 in chapters) paginate(position.chapterIndex + 1) else null
        val prevData = if (position.chapterIndex - 1 in chapters) paginate(position.chapterIndex - 1) else null

        val newMap = mutableMapOf(position.chapterIndex to curData)
        if (nextData != null) newMap[position.chapterIndex + 1] = nextData
        if (prevData != null) newMap[position.chapterIndex - 1] = prevData
        cache = newMap
    }

    /** Runs for every new chapter. */
    suspend fun openChapter(chapters: IntRange, dual: Boolean, paginate: suspend (Int) -> PaginatedChapterData?) {
        val updated = cache.toMutableMap()
        if (!updated.containsKey(position.chapterIndex)) {
            paginate(position.chapterIndex)?.let { updated[position.chapterIndex] = it }
        }
        val curPages = updated[position.chapterIndex]?.pages.orEmpty()
        if (curPages.isNotEmpty()) {
            position.showTarget(curPages, dual)
        }
        if (position.chapterIndex + 1 in chapters && !updated.containsKey(position.chapterIndex + 1)) {
            paginate(position.chapterIndex + 1)?.let { updated[position.chapterIndex + 1] = it }
        }
        if (position.chapterIndex - 1 in chapters && !updated.containsKey(position.chapterIndex - 1)) {
            paginate(position.chapterIndex - 1)?.let { updated[position.chapterIndex - 1] = it }
        }
        cache = updated.filterKeys { abs(it - position.chapterIndex) <= 2 }
    }
}
