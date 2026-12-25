package com.inkflow.reader

import com.inkflow.reader.engine.PageContent
import com.inkflow.reader.engine.ReadingAnchor
import com.inkflow.reader.engine.SearchHitLocator
import com.inkflow.reader.engine.TextPaginator
import com.inkflow.reader.model.WritingMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SearchHitLocatorTest {

    private val title = "第十二章　風起長林"

    /** Every character of the chapter is searched for; all are unique, so the page showing each one is known. */
    @Test
    fun `every hit opens the page that shows it`() {
        for (mode in WritingMode.entries) for (indent in listOf(0, 2, 4)) for (rawIndent in listOf("", "　　")) {
            val content = chapter(rawIndent)
            val pages = paginate(content, mode, indent)
            assertTrue(pages.size > 5)
            content.forEachIndexed { index, char ->
                if (!char.isWhitespace()) {
                    val shown = pages.indexOfFirst { page -> page.lines.any { !it.isTitleLine && char in it.text } }
                    val offset = SearchHitLocator.paginatedOffset(title, content, index, indent)
                    val opened = ReadingAnchor.pageIndexFor(pages, SearchHitLocator.anchorFor(pages, offset), dual = false)
                    assertEquals(shown, opened, "$mode, indent $indent, raw indent ${rawIndent.length}, index $index")
                }
            }
        }
    }

    @Test
    fun `offset counts the title line and swaps raw indent for the layout indent`() {
        assertEquals(0, SearchHitLocator.paginatedOffset("", "甲乙", 0, 0))
        assertEquals(1, SearchHitLocator.paginatedOffset(" ", "甲乙", 1, 0))
        assertEquals(3 + 2 + 1, SearchHitLocator.paginatedOffset(" 序章 ", "甲乙", 1, 2))
        // "　　甲\n　乙丙": the second paragraph starts at 4, and 丙 is its second character
        assertEquals(3 + 4 + 2 + 1, SearchHitLocator.paginatedOffset("序章", "　　甲\n　乙丙", 6, 2))
    }

    private fun chapter(rawIndent: String): String {
        var next = 0x5400
        return (0 until 60).joinToString("\n") { paragraph ->
            rawIndent + buildString { repeat(12 + (paragraph * 7) % 41) { append((next++).toChar()) } }
        }
    }

    private fun paginate(content: String, mode: WritingMode, indent: Int): List<PageContent> = TextPaginator.paginate(
        chapterTitle = title,
        chapterContent = content,
        writingMode = mode,
        contentWidthPx = 400f,
        contentHeightPx = 600f,
        fontSizePx = 20f,
        fontBold = false,
        customFontPath = null,
        lineSpacingMultiplier = 1.6f,
        letterSpacingEm = 0f,
        paragraphSpacingEm = 0.5f,
        paragraphIndentChars = indent
    )
}
