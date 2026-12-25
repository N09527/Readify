package com.inkflow.reader

import com.inkflow.reader.desktop.ui.ComicPanelItem
import com.inkflow.reader.desktop.ui.ReaderSettingsLayersState
import com.inkflow.reader.desktop.ui.ReaderSettingsTab
import com.inkflow.reader.desktop.ui.TextPanelItem
import com.inkflow.reader.engine.PageContent
import com.inkflow.reader.engine.ReadingAnchor
import com.inkflow.reader.engine.TextPaginator
import com.inkflow.reader.model.WritingMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderSettingsLayersTest {

    // ---------------- Layer placement ----------------

    private fun textPanel(eInk: Boolean, vertical: Boolean): List<TextPanelItem> =
        (listOf<ReaderSettingsTab?>(null) + ReaderSettingsTab.entries)
            .flatMap { TextPanelItem.visible(it, eInk, vertical) }

    private fun comicPanel(eInk: Boolean, isPdf: Boolean, isStripMode: Boolean): List<ComicPanelItem> =
        listOf(true, false).flatMap { ComicPanelItem.visible(it, eInk, isPdf, isStripMode) }

    @Test
    fun `every text setting appears exactly once`() {
        for (eInk in listOf(false, true)) for (vertical in listOf(false, true)) {
            val hidden = buildSet {
                if (eInk) add(TextPanelItem.DIMMING)
                if (!vertical) add(TextPanelItem.VERTICAL_NATURAL_SWIPE)
            }
            val shown = textPanel(eInk, vertical)
            assertEquals(shown.distinct(), shown)
            assertEquals(TextPanelItem.entries.toSet() - hidden, shown.toSet())
        }
    }

    @Test
    fun `text quick layer has size, dimming, font and paper`() {
        assertEquals(
            listOf(TextPanelItem.FONT_SIZE, TextPanelItem.DIMMING, TextPanelItem.FONT, TextPanelItem.THEME_SWATCHES),
            TextPanelItem.visible(null, eInk = false, vertical = true),
        )
        assertEquals(
            listOf(TextPanelItem.FONT_SIZE, TextPanelItem.FONT, TextPanelItem.THEME_SWATCHES),
            TextPanelItem.visible(null, eInk = true, vertical = true),
        )
    }

    @Test
    fun `full layer tabs hold the remaining text settings`() {
        fun tab(tab: ReaderSettingsTab) = TextPanelItem.visible(tab, eInk = false, vertical = true)
        assertEquals(
            listOf(TextPanelItem.PAGE_TURN_ANIMATION, TextPanelItem.SPINE_SHADOW, TextPanelItem.TAP_ZONES),
            tab(ReaderSettingsTab.THEME_AND_TURN),
        )
        assertEquals(
            listOf(
                TextPanelItem.WRITING_MODE, TextPanelItem.VERTICAL_NATURAL_SWIPE, TextPanelItem.PAGE_MODE,
                TextPanelItem.CHINESE_CONVERSION, TextPanelItem.MARGIN_HORIZONTAL, TextPanelItem.MARGIN_VERTICAL,
            ),
            tab(ReaderSettingsTab.LAYOUT),
        )
        assertEquals(
            listOf(
                TextPanelItem.FONT_BOLD, TextPanelItem.LINE_SPACING, TextPanelItem.LETTER_SPACING,
                TextPanelItem.PARAGRAPH_SPACING, TextPanelItem.PARAGRAPH_INDENT, TextPanelItem.RESET_TYPOGRAPHY,
            ),
            tab(ReaderSettingsTab.TYPOGRAPHY),
        )
    }

    @Test
    fun `every comic and pdf setting appears exactly once, only for its book type`() {
        for (eInk in listOf(false, true)) for (isPdf in listOf(false, true)) for (strip in listOf(false, true)) {
            val hidden = buildSet {
                if (eInk) add(ComicPanelItem.DIMMING)
                if (isPdf || strip) add(ComicPanelItem.COMIC_DIRECTION)
                if (!isPdf) add(ComicPanelItem.PDF_ENHANCEMENTS)
            }
            val shown = comicPanel(eInk, isPdf, strip)
            assertEquals(shown.distinct(), shown)
            assertEquals(ComicPanelItem.entries.toSet() - hidden, shown.toSet())
        }
        assertEquals(
            listOf(ComicPanelItem.DIMMING, ComicPanelItem.THEME_SWATCHES),
            ComicPanelItem.visible(quick = true, eInk = false, isPdf = false, isStripMode = false),
        )
    }

    @Test
    fun `panel starts collapsed and every toggle scrolls`() {
        val state = ReaderSettingsLayersState()
        assertFalse(state.expanded)
        state.toggle()
        val first = state.scrollRequest
        assertTrue(state.expanded)
        assertEquals(true, first?.toFullLayer)
        state.toggle()
        assertFalse(state.expanded)
        assertEquals(false, state.scrollRequest?.toFullLayer)
        state.toggle()
        assertNotSame(first, state.scrollRequest)
    }

    // ---------------- Reading position ----------------

    private val chapter = (1..12).joinToString("\n") { "第${it}段" + "閱讀位置不應該因為調整設定而改變，".repeat(30) }

    private data class Layout(
        val fontSize: Float = 20f,
        val bold: Boolean = false,
        val lineSpacing: Float = 1.65f,
        val letterSpacing: Float = 0.04f,
        val paragraphSpacing: Float = 0.45f,
        val width: Float = 420f,
    )

    private fun paginate(mode: WritingMode, layout: Layout): List<PageContent> = TextPaginator.paginate(
        chapterTitle = "第一章",
        chapterContent = chapter,
        writingMode = mode,
        contentWidthPx = layout.width,
        contentHeightPx = 560f,
        fontSizePx = layout.fontSize,
        fontBold = layout.bold,
        customFontPath = null,
        lineSpacingMultiplier = layout.lineSpacing,
        letterSpacingEm = layout.letterSpacing,
        paragraphSpacingEm = layout.paragraphSpacing,
        paragraphIndentChars = 2,
    )

    @Test
    fun `each page start resolves to its own page`() {
        for (mode in WritingMode.entries) {
            val pages = paginate(mode, Layout())
            assertTrue(pages.size > 6)
            assertTrue(pages.zipWithNext().any { (a, b) -> a.endOffset == b.startOffset }) // paragraphs span pages
            pages.forEach { assertEquals(it.pageIndex, ReadingAnchor.pageIndexFor(pages, it.startOffset, dual = false)) }
            assertEquals(pages.lastIndex, ReadingAnchor.pageIndexFor(pages, Int.MAX_VALUE / 2, dual = false))
        }
        assertEquals(0, ReadingAnchor.pageIndexFor(emptyList(), 50, dual = true))
    }

    @Test
    fun `changing layout settings keeps the reading position`() {
        val changes = (13..38).map { Layout(fontSize = it.toFloat()) } +
            (38 downTo 13).map { Layout(fontSize = it.toFloat(), bold = it % 2 == 0) } +
            listOf(
                Layout(lineSpacing = 2.6f), Layout(letterSpacing = 0.35f), Layout(paragraphSpacing = 1.5f),
                Layout(width = 300f), Layout(),
            )
        for (mode in WritingMode.entries) for (dual in listOf(false, true)) {
            val before = paginate(mode, Layout())
            val start = before[4]
            var anchor = start.startOffset
            for (layout in changes) {
                val pages = paginate(mode, layout)
                val idx = ReadingAnchor.pageIndexFor(pages, anchor, dual)
                anchor = ReadingAnchor.retain(anchor, pages[idx], if (dual) pages.getOrNull(idx + 1) else null)
                assertEquals(start.startOffset, anchor, "$mode dual=$dual $layout")
            }
            assertEquals(4, ReadingAnchor.pageIndexFor(before, anchor, dual))
        }
    }

    @Test
    fun `position entered from the next chapter becomes the page on screen`() {
        val pages = paginate(WritingMode.VERTICAL, Layout())
        assertEquals(pages.last().startOffset, ReadingAnchor.retain(Int.MAX_VALUE / 2, pages.last(), null))
    }
}
