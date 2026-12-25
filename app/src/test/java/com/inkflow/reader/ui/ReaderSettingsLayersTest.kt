package com.inkflow.reader.ui

import com.inkflow.reader.engine.PageContent
import com.inkflow.reader.engine.ReadingAnchor
import com.inkflow.reader.model.LocalFontItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderSettingsLayersTest {

    private val fonts = (1..6).map { LocalFontItem("Font $it", "/Fonts/$it.ttf", "test") }

    /** Continuous text cut every [size] chars, as a paragraph spanning pages. */
    private fun pagesOf(size: Int, total: Int = 1000): List<PageContent> =
        (0 until total step size).mapIndexed { i, start ->
            PageContent(i, start, minOf(start + size, total), emptyList())
        }

    @Test
    fun `quick fonts are the first scanned fonts in order`() {
        assertEquals(fonts.take(4), quickFontChoices(fonts, null, 4))
        assertEquals(fonts.take(4), quickFontChoices(fonts, fonts[2].pathOrUri, 4))
        assertEquals(fonts.take(2), quickFontChoices(fonts.take(2), null, 4))
        assertEquals(emptyList<LocalFontItem>(), quickFontChoices(emptyList(), "/gone.ttf", 4))
    }

    @Test
    fun `selected font beyond the quick limit is shown first`() {
        assertEquals(listOf(fonts[5], fonts[0], fonts[1], fonts[2]), quickFontChoices(fonts, fonts[5].pathOrUri, 4))
        assertEquals(fonts.take(4), quickFontChoices(fonts, "/Fonts/removed.ttf", 4))
    }

    @Test
    fun `panel starts collapsed and repeated requests scroll again`() {
        val state = ReaderSettingsLayersState()
        assertFalse(state.expanded)
        state.expand(ReaderSettingsAnchor.FONT_LIST)
        val first = state.scrollRequest
        assertTrue(state.expanded)
        assertEquals(ReaderSettingsAnchor.FONT_LIST, first?.anchor)
        state.expand(ReaderSettingsAnchor.FONT_LIST)
        assertNotSame(first, state.scrollRequest)
        state.collapse()
        assertFalse(state.expanded)
    }

    @Test
    fun `offset at a page break belongs to the page it starts`() {
        val pages = pagesOf(100)
        pages.forEach { assertEquals(it.pageIndex, ReadingAnchor.pageIndexFor(pages, it.startOffset, dual = false)) }
        assertEquals(2, ReadingAnchor.pageIndexFor(pages, 300, dual = true))
        assertEquals(0, ReadingAnchor.pageIndexFor(pages, 0, dual = false))
        assertEquals(pages.lastIndex, ReadingAnchor.pageIndexFor(pages, Int.MAX_VALUE, dual = false))
        assertEquals(0, ReadingAnchor.pageIndexFor(emptyList(), 50, dual = false))
    }

    @Test
    fun `dragging the font size back and forth keeps the reading position`() {
        for (dual in listOf(false, true)) {
            var anchor = 500
            for (size in (100 downTo 40) + (40..100)) {
                val pages = pagesOf(size)
                val idx = ReadingAnchor.pageIndexFor(pages, anchor, dual)
                anchor = ReadingAnchor.retain(anchor, pages[idx], if (dual) pages.getOrNull(idx + 1) else null)
                assertEquals(500, anchor)
            }
        }
    }

    @Test
    fun `turning the page moves the anchor to the new page`() {
        val pages = pagesOf(100)
        assertEquals(600, ReadingAnchor.retain(550, pages[6], null))
        assertEquals(400, ReadingAnchor.retain(550, pages[4], null))
        assertEquals(550, ReadingAnchor.retain(550, pages[4], pages[5]))
        assertEquals(400, ReadingAnchor.retain(600, pages[4], pages[5]))
    }
}
