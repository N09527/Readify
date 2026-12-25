package com.inkflow.reader.ui

import com.inkflow.reader.engine.PageContent
import com.inkflow.reader.model.SearchHit
import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderPositionTest {

    /** Ten pages of 100 characters. */
    private val pages = (0 until 10).map { PageContent(it, it * 100, it * 100 + 100, emptyList()) }

    private fun reading(chapter: Int, page: Int) = ReaderPosition().apply {
        chapterIndex = chapter
        targetCharOffset = page * 100
        showTarget(pages, dual = false)
        assertEquals(page, pageIndex)
    }

    private fun hit(chapter: Int, offset: Int) = SearchHit(chapter, "", offset, "")

    @Test
    fun `a bookmark in the chapter being read turns the page`() {
        val position = reading(chapter = 1, page = 2)
        position.jumpTo(1, 700, pages, dual = false)
        assertEquals(7, position.pageIndex)
        position.jumpTo(1, 0, pages, dual = false)
        assertEquals(0, position.pageIndex)
    }

    @Test
    fun `a search hit in the chapter being read turns the page`() {
        val position = reading(chapter = 1, page = 2)
        position.jumpTo(1, 750, pages, dual = false, searchHit = hit(1, 750))
        assertEquals(7, position.pageIndex)
        assertEquals(750, position.targetCharOffset)
        position.jumpTo(1, 3, pages, dual = false, searchHit = hit(1, 3))
        assertEquals(0, position.pageIndex)
    }

    @Test
    fun `a jump inside the chapter opens the spread holding the target`() {
        val position = reading(chapter = 1, page = 2)
        position.jumpTo(1, 700, pages, dual = true)
        assertEquals(6, position.pageIndex)
    }

    @Test
    fun `a jump to another chapter waits for that chapter's pages`() {
        val position = reading(chapter = 1, page = 2)
        position.jumpTo(3, 450, pages, dual = false, searchHit = hit(3, 450))
        assertEquals(3, position.chapterIndex)
        assertEquals(2, position.pageIndex)
        position.showTarget(pages, dual = false)
        assertEquals(4, position.pageIndex)
    }

    @Test
    fun `a jump before the chapter is paginated is kept until it is`() {
        val position = ReaderPosition()
        position.jumpTo(0, 450, emptyList(), dual = false, searchHit = hit(0, 450))
        assertEquals(0, position.pageIndex)
        position.showTarget(pages, dual = false)
        assertEquals(4, position.pageIndex)
    }
}
