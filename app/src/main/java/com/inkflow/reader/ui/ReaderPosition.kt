package com.inkflow.reader.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.inkflow.reader.engine.PageContent
import com.inkflow.reader.engine.ReadingAnchor
import com.inkflow.reader.engine.SearchHitLocator
import com.inkflow.reader.model.SearchHit

/** Where the reader is: the page on screen, and the offset to reopen once the chapter is paginated. */
class ReaderPosition {
    var chapterIndex by mutableIntStateOf(0)
    var pageIndex by mutableIntStateOf(0)
    var targetCharOffset by mutableIntStateOf(0)

    /** A search hit whose page is not known yet; [targetCharOffset] takes over once it is. */
    private var pendingSearchHit: SearchHit? = null

    /** Opens the page of [chapterPages], the current chapter, holding the pending search hit or else [targetCharOffset]. */
    fun showTarget(chapterPages: List<PageContent>, dual: Boolean) {
        pendingSearchHit?.let { hit ->
            if (hit.chapterIndex == chapterIndex) {
                targetCharOffset = SearchHitLocator.anchorFor(chapterPages, hit.charOffset)
            }
            pendingSearchHit = null
        }
        pageIndex = ReadingAnchor.pageIndexFor(chapterPages, targetCharOffset, dual)
    }

    /** Keeps the target on screen in [chapterPages] of an outdated layout until [showTarget] gets the new ones. */
    fun previewTarget(chapterPages: List<PageContent>, dual: Boolean) {
        pageIndex = ReadingAnchor.pageIndexFor(chapterPages, targetCharOffset, dual)
    }

    /** Remembers the page of [chapterPages] on screen as the target, unless the target is on it already. */
    fun keepTarget(chapterPages: List<PageContent>, dual: Boolean) {
        targetCharOffset = ReadingAnchor.retain(
            anchor = targetCharOffset,
            first = chapterPages[pageIndex],
            second = if (dual) chapterPages.getOrNull(pageIndex + 1) else null,
            following = chapterPages.getOrNull(pageIndex + if (dual) 2 else 1),
        )
    }

    /**
     * Bookmark and search jumps. [currentPages] are the pages of the chapter being left. Staying in that chapter
     * restarts no pagination effect, so the page is set here.
     */
    fun jumpTo(chapter: Int, charOffset: Int, currentPages: List<PageContent>, dual: Boolean, searchHit: SearchHit? = null) {
        val sameChapter = chapter == chapterIndex
        chapterIndex = chapter
        targetCharOffset = charOffset
        pendingSearchHit = searchHit
        if (sameChapter && currentPages.isNotEmpty()) showTarget(currentPages, dual)
    }
}
