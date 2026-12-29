package com.inkflow.reader.ui

import android.graphics.Paint
import com.inkflow.reader.engine.PageContent
import com.inkflow.reader.engine.TextPaginator
import com.inkflow.reader.model.WritingMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The first-line indent makes a page that ends with a paragraph end past the start of the next page. */
class ReaderTargetTest {

    @Test
    fun `turning back and changing the layout stays on the page turned to`() {
        for (dual in listOf(false, true)) {
            val step = if (dual) 2 else 1
            var overlaps = 0
            for (height in 400..700 step 20) {
                val pages = paginate(height)
                for (index in step until pages.size step step) {
                    if (pages[index - 1].endOffset > pages[index].startOffset) overlaps++
                    val position = ReaderPosition().apply {
                        targetCharOffset = pages[index].startOffset
                        showTarget(pages, dual)
                        keepTarget(pages, dual)
                    }
                    assertEquals(index, position.pageIndex)

                    position.pageIndex -= step
                    position.keepTarget(pages, dual)
                    // What a new layout does with the target, here with the same pages so that the result is known.
                    position.showTarget(pages, dual)

                    assertEquals("dual $dual, height $height, back from page $index", index - step, position.pageIndex)
                }
            }
            assertTrue("no page ends past the start of the next one", overlaps > 0)
        }
    }

    private fun paginate(height: Int): List<PageContent> = TextPaginator.paginate(
        chapterTitle = "第十二章　風起長林",
        chapterContent = (0 until 60).joinToString("\n") { "閱".repeat(12 + (it * 7) % 41) },
        writingMode = WritingMode.VERTICAL,
        contentWidthPx = 400f,
        contentHeightPx = height.toFloat(),
        textPaint = paint,
        lineSpacingMultiplier = 1.6f,
        letterSpacingEm = 0f,
        paragraphSpacingEm = 0.5f,
        paragraphIndentChars = 2,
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
