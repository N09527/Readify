package com.inkflow.reader

import com.inkflow.reader.engine.ReadingAnchor
import com.inkflow.reader.engine.TextPaginator
import com.inkflow.reader.model.WritingMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The first-line indent makes a page that ends with a paragraph end past the start of the next page, so
 * [ReadingAnchor.retain] on its own would keep an anchor of that next page. The desktop reader only calls it for the
 * page [ReadingAnchor.pageIndexFor] found for the same anchor, and for that every offset must stay on its page.
 */
class ReadingAnchorTest {

    @Test
    fun `the anchor kept by the reader stays on the page on screen`() {
        var overlaps = 0
        for (mode in WritingMode.entries) for (lineSpacing in listOf(1.2f, 1.65f, 2.1f, 2.6f)) {
            val pages = TextPaginator.paginate(
                chapterTitle = "第一章",
                chapterContent = (0 until 60).joinToString("\n") { "閱".repeat(12 + (it * 7) % 41) },
                writingMode = mode,
                contentWidthPx = 420f,
                contentHeightPx = 560f,
                fontSizePx = 20f,
                fontBold = false,
                customFontPath = null,
                lineSpacingMultiplier = lineSpacing,
                letterSpacingEm = 0.04f,
                paragraphSpacingEm = 0.45f,
                paragraphIndentChars = 2,
            )
            overlaps += pages.zipWithNext().count { (a, b) -> a.endOffset > b.startOffset }
            for (dual in listOf(false, true)) for (offset in 0..pages.last().endOffset + 10) {
                val index = ReadingAnchor.pageIndexFor(pages, offset, dual)
                val kept = ReadingAnchor.retain(offset, pages[index], if (dual) pages.getOrNull(index + 1) else null)
                assertEquals(index, ReadingAnchor.pageIndexFor(pages, kept, dual), "$mode $lineSpacing dual $dual, $offset")
            }
        }
        assertTrue(overlaps > 0)
    }
}
