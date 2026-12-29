package com.inkflow.reader.engine

/**
 * Keeps the reading position fixed while layout settings re-paginate the chapter.
 * [PageContent.endOffset] is exclusive: a paragraph split across pages ends one page and starts the next
 * at the same offset.
 */
object ReadingAnchor {

    /** Index of the page (first page of the spread in [dual] mode) containing [offset]. */
    fun pageIndexFor(pages: List<PageContent>, offset: Int, dual: Boolean): Int {
        if (pages.isEmpty()) return 0
        val matched = when {
            offset == Int.MAX_VALUE -> pages.lastIndex
            offset <= 0 -> 0
            else -> pages.indexOfLast { it.startOffset <= offset }.coerceAtLeast(0)
        }
        return if (dual) (matched / 2) * 2 else matched
    }

    /**
     * Anchor to remember for the visible spread. An [anchor] still on screen is kept, so a run of
     * re-paginations (dragging the font size slider) does not walk back to an earlier page start each time.
     *
     * The first-line indent counts as text, so the visible pages can end past the start of [following], the page
     * after them; from there on the anchor is on that page.
     */
    fun retain(anchor: Int, first: PageContent, second: PageContent?, following: PageContent? = null): Int {
        val end = minOf((second ?: first).endOffset, following?.startOffset ?: Int.MAX_VALUE)
        return if (anchor >= first.startOffset && anchor < end) anchor else first.startOffset
    }
}
