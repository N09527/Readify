package com.inkflow.reader.ui

import com.inkflow.reader.engine.PageContent
import com.inkflow.reader.model.SearchHit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Jumps to another chapter while chapters are still being paginated. The test decides when each pagination finishes
 * and stands in for [ReaderScreen]'s effects, which run in the order they are declared: pagination, then saving.
 */
class ReaderChapterPagesTest {

    private data class Saved(val chapter: Int, val offset: Int)

    private class Screen(private val dual: Boolean) {
        val position = ReaderPosition()
        val loader = ReaderChapterPages(position)
        val saves = mutableListOf<Saved>()
        private val scope = CoroutineScope(Dispatchers.Unconfined)
        private val waiting = mutableListOf<Pair<Int, CompletableDeferred<Unit>>>()
        private var layout = 0
        private var paginatedFor: List<Any>? = null
        private var openedFor: Int? = null
        private var savedFor: List<Any>? = null
        private var relayout: Job? = null
        private var opening: Job? = null

        /** Every chapter has pages of its own length, and so has every layout. */
        fun pagesOf(chapter: Int, layout: Int = this.layout): List<PageContent> {
            val length = 100 + 7 * chapter + 13 * layout
            return (0 until 10).map { PageContent(it, it * length, (it + 1) * length, emptyList()) }
        }

        private suspend fun paginate(layout: Int, chapter: Int): PaginatedChapterData {
            CompletableDeferred<Unit>().also { waiting += chapter to it }.await()
            return PaginatedChapterData("$chapter", pagesOf(chapter, layout))
        }

        fun changeLayout() {
            layout++
            recompose()
        }

        fun recompose() {
            val current = layout
            if (paginatedFor != listOf<Any>(current)) {
                paginatedFor = listOf(current)
                relayout?.cancel()
                relayout = scope.launch { loader.relayout(CHAPTERS, dual) { paginate(current, it) } }
            }
            if (openedFor != position.chapterIndex) {
                openedFor = position.chapterIndex
                opening?.cancel()
                opening = scope.launch { loader.openChapter(CHAPTERS, dual) { paginate(current, it) } }
            }
            save()
        }

        private fun save() {
            val pages = loader.cache[position.chapterIndex]?.pages.orEmpty()
            val key = listOf(position.chapterIndex, position.pageIndex, pages)
            val page = pages.getOrNull(position.pageIndex)
            if (key == savedFor || page == null) return
            savedFor = key
            saves += Saved(position.chapterIndex, page.startOffset)
            position.keepTarget(pages, dual)
        }

        fun finish(chapter: Int) {
            waiting.filter { it.first == chapter }.forEach { waiting.remove(it); it.second.complete(Unit) }
            recompose()
        }

        fun finishAll(newestFirst: Boolean) {
            while (waiting.isNotEmpty()) {
                waiting.removeAt(if (newestFirst) waiting.lastIndex else 0).second.complete(Unit)
                recompose()
            }
        }

        fun jump(chapter: Int, offset: Int, hit: Boolean) {
            position.jumpTo(
                chapter, offset, loader.cache[position.chapterIndex]?.pages.orEmpty(), dual,
                searchHit = if (hit) SearchHit(chapter, "", offset, "") else null,
            )
        }
    }

    /** Runs [before] and a jump to [chapter] in every variation, then checks what was saved and what is shown. */
    private fun checkJump(chapter: Int, before: Screen.() -> Unit) {
        val target = 450
        for (dual in listOf(false, true)) for (hit in listOf(false, true)) {
            for (newestFirst in listOf(false, true)) for (finishedBeforeRecomposition in listOf(null, 0, 2)) {
                val label = "dual $dual, search $hit, newest first $newestFirst, late chapter $finishedBeforeRecomposition"
                val screen = Screen(dual)
                screen.position.chapterIndex = 1
                screen.recompose()
                screen.before()
                screen.saves.clear()

                screen.jump(chapter, target, hit)
                if (finishedBeforeRecomposition != null) screen.finish(finishedBeforeRecomposition) else screen.recompose()
                screen.finishAll(newestFirst)

                assertTrue(label, screen.saves.isNotEmpty())
                val span = if (dual) 2 else 1
                for (save in screen.saves) {
                    assertEquals(label, chapter, save.chapter)
                    // The pages of the old layout are on screen until the new ones are ready.
                    val shown = (0..1).map { screen.pagesOf(chapter, layout = it) }.any { pages ->
                        val index = pages.indexOfFirst { it.startOffset == save.offset }
                        index >= 0 && target in save.offset until pages[minOf(index + span, pages.size) - 1].endOffset
                    }
                    assertTrue("$label: saved ${save.offset}, which is not the page of chapter $chapter showing $target", shown)
                }
                assertEquals(label, screen.pagesOf(chapter), screen.loader.cache[chapter]?.pages)
                assertEquals(label, target, screen.position.targetCharOffset)
            }
        }
    }

    @Test
    fun `a jump right after opening the book, before its chapter is paginated`() = checkJump(4) {}

    @Test
    fun `a jump right after opening the book, while the neighbours are paginated`() = checkJump(4) { finish(1) }

    @Test
    fun `a jump to a neighbour that is still being paginated`() = checkJump(2) { finish(1) }

    @Test
    fun `a jump to a far chapter right after a layout change`() = checkJump(4) {
        finishAll(newestFirst = false)
        changeLayout()
        finish(1)
    }

    @Test
    fun `a jump to a neighbour with pages of the old layout`() = checkJump(2) {
        finishAll(newestFirst = false)
        changeLayout()
    }

    private companion object {
        val CHAPTERS = 0..6
    }
}
