package com.inkflow.reader.engine

/**
 * Translates a search hit, found in the plain chapter text, into the offsets [TextPaginator] gives its pages.
 * Those count from the title line, and each paragraph has its leading whitespace replaced by the first-line indent.
 */
object SearchHitLocator {

    /** Page offset of the character at [contentIndex] in [chapterContent]. Pass the same text and indent as the paginator gets. */
    fun paginatedOffset(
        chapterTitle: String,
        chapterContent: String,
        contentIndex: Int,
        paragraphIndentChars: Int
    ): Int {
        val titleChars = if (chapterTitle.isNotBlank()) chapterTitle.trim().length + 1 else 0
        val paragraphStart = if (contentIndex <= 0) 0 else chapterContent.lastIndexOf('\n', contentIndex - 1) + 1
        var textStart = paragraphStart
        while (textStart < contentIndex && chapterContent[textStart].isWhitespace()) textStart++
        return titleChars + paragraphStart + paragraphIndentChars.coerceIn(0, 6) + (contentIndex - textStart)
    }

    /**
     * Anchor for a hit at [offset] that [ReadingAnchor.pageIndexFor] resolves to the page showing it.
     * The indent makes the end of a paragraph overlap the start of the next one, so at a page break between the
     * two the offset alone can point at the following page; the start of the right page is used then.
     */
    fun anchorFor(pages: List<PageContent>, offset: Int): Int {
        val page = pages.firstOrNull { offset < it.endOffset } ?: return offset
        return if (ReadingAnchor.pageIndexFor(pages, offset, dual = false) == page.pageIndex) offset else page.startOffset
    }
}
