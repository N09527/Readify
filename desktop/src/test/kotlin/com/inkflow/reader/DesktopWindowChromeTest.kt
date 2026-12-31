package com.inkflow.reader

import com.inkflow.reader.desktop.ui.WindowBoundsRect
import com.inkflow.reader.desktop.ui.WindowResizeEdge
import com.inkflow.reader.desktop.ui.computeResizedWindowBounds
import com.inkflow.reader.desktop.ui.computeRestoredBoundsForDrag
import com.inkflow.reader.desktop.ui.computeUsableMaximizedBounds
import com.inkflow.reader.desktop.ui.resolveTitleBarLayout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Pure geometry and layout tests for the custom undecorated desktop window chrome. */
class DesktopWindowChromeTest {

    private val base = WindowBoundsRect(x = 100, y = 80, width = 1000, height = 700)

    @Test
    fun `resizing all 8 edges updates only intended sides`() {
        assertEquals(WindowBoundsRect(100, 80, 1050, 700), computeResizedWindowBounds(base, WindowResizeEdge.RIGHT, 50, 30))
        assertEquals(WindowBoundsRect(150, 80, 950, 700), computeResizedWindowBounds(base, WindowResizeEdge.LEFT, 50, 30))
        assertEquals(WindowBoundsRect(100, 120, 1000, 660), computeResizedWindowBounds(base, WindowResizeEdge.TOP, 50, 40))
        assertEquals(WindowBoundsRect(100, 80, 1000, 660), computeResizedWindowBounds(base, WindowResizeEdge.BOTTOM, 50, -40))
        assertEquals(WindowBoundsRect(130, 110, 970, 670), computeResizedWindowBounds(base, WindowResizeEdge.TOP_LEFT, 30, 30))
        assertEquals(WindowBoundsRect(100, 110, 1030, 670), computeResizedWindowBounds(base, WindowResizeEdge.TOP_RIGHT, 30, 30))
        assertEquals(WindowBoundsRect(130, 80, 970, 740), computeResizedWindowBounds(base, WindowResizeEdge.BOTTOM_LEFT, 30, 40))
        assertEquals(WindowBoundsRect(100, 80, 1030, 740), computeResizedWindowBounds(base, WindowResizeEdge.BOTTOM_RIGHT, 30, 40))
    }

    @Test
    fun `resizing left and top stops moving once minimum size is hit`() {
        val leftClamped = computeResizedWindowBounds(base, WindowResizeEdge.LEFT, deltaX = 950, deltaY = 0)
        assertEquals(280, leftClamped.width)
        assertEquals(base.x + base.width, leftClamped.x + leftClamped.width)

        val topClamped = computeResizedWindowBounds(base, WindowResizeEdge.TOP, deltaX = 0, deltaY = 600)
        assertEquals(320, topClamped.height)
        assertEquals(base.y + base.height, topClamped.y + topClamped.height)

        val rightClamped = computeResizedWindowBounds(base, WindowResizeEdge.RIGHT, deltaX = -950, deltaY = 0)
        assertEquals(280, rightClamped.width)
        assertEquals(base.x, rightClamped.x)

        val bottomClamped = computeResizedWindowBounds(base, WindowResizeEdge.BOTTOM, deltaX = 0, deltaY = -600)
        assertEquals(320, bottomClamped.height)
        assertEquals(base.y, bottomClamped.y)
    }

    @Test
    fun `drag restore from maximized anchors floating window under cursor`() {
        val restored = computeRestoredBoundsForDrag(
            cursorScreenX = 960,
            cursorScreenY = 24,
            floatingWidth = 1200,
            floatingHeight = 800,
            grabFractionX = 0.5f,
            grabOffsetY = 18,
        )
        assertEquals(360, restored.x)
        assertEquals(6, restored.y)
        assertEquals(1200, restored.width)
        assertEquals(800, restored.height)

        val tinyClamped = computeRestoredBoundsForDrag(
            cursorScreenX = 400,
            cursorScreenY = 20,
            floatingWidth = 100,
            floatingHeight = 100,
            grabFractionX = 0f,
        )
        assertEquals(280, tinyClamped.width)
        assertEquals(320, tinyClamped.height)
    }

    @Test
    fun `usable maximized bounds subtract taskbar insets on every side`() {
        val screen = WindowBoundsRect(x = 0, y = 0, width = 1920, height = 1080)
        val usable = computeUsableMaximizedBounds(screen, insetTop = 0, insetLeft = 0, insetBottom = 48, insetRight = 0)
        assertEquals(WindowBoundsRect(0, 0, 1920, 1032), usable)

        val secondary = WindowBoundsRect(x = 1920, y = 0, width = 2560, height = 1440)
        val usableSecondary = computeUsableMaximizedBounds(secondary, insetTop = 24, insetLeft = 0, insetBottom = 60, insetRight = 0)
        assertEquals(WindowBoundsRect(1920, 24, 2560, 1356), usableSecondary)
    }

    @Test
    fun `title bar layout adapts compactly down to 280dp minimum width`() {
        val ultra = resolveTitleBarLayout(280f)
        assertTrue(ultra.showIcon)
        assertFalse(ultra.showVersion)
        assertEquals(38, ultra.buttonWidthDp)

        val compact = resolveTitleBarLayout(360f)
        assertTrue(compact.showIcon)
        assertFalse(compact.showVersion)
        assertEquals(42, compact.buttonWidthDp)

        val wide = resolveTitleBarLayout(1280f)
        assertTrue(wide.showIcon)
        assertTrue(wide.showVersion)
        assertEquals(44, wide.buttonWidthDp)
    }
}
