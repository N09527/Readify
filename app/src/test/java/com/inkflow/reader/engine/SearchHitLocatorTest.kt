package com.inkflow.reader.engine

import android.graphics.Paint
import com.inkflow.reader.model.WritingMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchHitLocatorTest {

    private val title = "第十二章　風起長林"

    /** Every character of the chapter is searched for; all are unique, so the page showing each one is known. */
    @Test
    fun `every hit opens the page that shows it`() {
        for (indent in listOf(0, 2, 4)) for (rawIndent in listOf("", "　　")) {
            val content = chapter(rawIndent)
            val pages = paginate(content, indent)
            assertTrue(pages.size > 5)
            content.forEachIndexed { index, char ->
                if (!char.isWhitespace()) {
                    val shown = pages.indexOfFirst { page -> page.lines.any { !it.isTitleLine && char in it.text } }
                    val offset = SearchHitLocator.paginatedOffset(title, content, index, indent)
                    val opened = ReadingAnchor.pageIndexFor(pages, SearchHitLocator.anchorFor(pages, offset), dual = false)
                    assertEquals("indent $indent, raw indent ${rawIndent.length}, index $index", shown, opened)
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

    // Vertical layout only needs the text size, so it runs without a device; both layouts count offsets the same way.
    private fun paginate(content: String, indent: Int): List<PageContent> = TextPaginator.paginate(
        chapterTitle = title,
        chapterContent = content,
        writingMode = WritingMode.VERTICAL,
        contentWidthPx = 400f,
        contentHeightPx = 600f,
        textPaint = paint,
        lineSpacingMultiplier = 1.6f,
        letterSpacingEm = 0f,
        paragraphSpacingEm = 0.5f,
        paragraphIndentChars = indent,
    )

    private class FixedSizePaint : Paint() {
        override fun getTextSize(): Float = 20f
    }

    // The android.jar used by unit tests throws from every constructor, so the instance is made without calling one.
    private val paint: Paint = Class.forName("sun.misc.Unsafe").let { unsafe ->
        val instance = unsafe.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        unsafe.getMethod("allocateInstance", Class::class.java).invoke(instance, FixedSizePaint::class.java) as Paint
    }
}
