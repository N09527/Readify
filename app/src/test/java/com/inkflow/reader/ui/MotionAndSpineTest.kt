package com.inkflow.reader.ui

import com.inkflow.reader.engine.SpineFlipGeometry
import com.inkflow.reader.ui.theme.ReadifyMotionTokens
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionAndSpineTest {

    @Test
    fun `motion gate disables animations in eInk or reduced motion`() {
        assertTrue(ReadifyMotionTokens.isMotionAllowed(eInkMode = false, reducedMotion = false))
        assertFalse(ReadifyMotionTokens.isMotionAllowed(eInkMode = true, reducedMotion = false))
        assertFalse(ReadifyMotionTokens.isMotionAllowed(eInkMode = false, reducedMotion = true))
        assertFalse(ReadifyMotionTokens.isMotionAllowed(eInkMode = true, reducedMotion = true))
    }

    @Test
    fun `small list delta allows single add or remove and rejects filter or sort`() {
        val base = listOf("a", "b", "c", "d", "e")
        assertTrue(ReadifyMotionTokens.isSmallListDelta(base, listOf("a", "b", "x", "c", "d", "e")))
        assertTrue(ReadifyMotionTokens.isSmallListDelta(base, listOf("a", "c", "d", "e")))
        assertFalse(ReadifyMotionTokens.isSmallListDelta(base, listOf("a", "b")))
        assertFalse(ReadifyMotionTokens.isSmallListDelta(base, listOf("e", "d", "c", "b", "a")))
        assertFalse(ReadifyMotionTokens.isSmallListDelta(base, base))
    }

    @Test
    fun `calm skeleton threshold enforces 200ms minimum`() {
        assertFalse(ReadifyMotionTokens.shouldShowCalmSkeleton(isLoading = true, elapsedMs = 0L))
        assertFalse(ReadifyMotionTokens.shouldShowCalmSkeleton(isLoading = true, elapsedMs = 199L))
        assertTrue(ReadifyMotionTokens.shouldShowCalmSkeleton(isLoading = true, elapsedMs = 200L))
        assertFalse(ReadifyMotionTokens.shouldShowCalmSkeleton(isLoading = false, elapsedMs = 500L))
    }

    @Test
    fun `spine flip stays anchored on asymmetric spineX and stays continuous across midpoint`() {
        val spineX = SpineFlipGeometry.computeGutterSpineX(leftRectRight = 400f, rightRectLeft = 440f)
        assertEquals(420f, spineX, 0.001f)

        val startRight = SpineFlipGeometry.computeFrame(0f, 1000f, 800f, spineX, fromLeft = false)
        assertEquals(1000f, startRight.outerX, 0.01f)
        assertFalse(startRight.showBackFace)

        val beforeMid = SpineFlipGeometry.computeFrame(0.499f, 1000f, 800f, spineX, fromLeft = false)
        val afterMid = SpineFlipGeometry.computeFrame(0.501f, 1000f, 800f, spineX, fromLeft = false)
        assertFalse(beforeMid.showBackFace)
        assertTrue(afterMid.showBackFace)
        assertTrue(abs(beforeMid.outerX - spineX) < 3f)
        assertTrue(abs(afterMid.outerX - spineX) < 3f)
        assertEquals(beforeMid.castShadowAlpha, afterMid.castShadowAlpha, 0.001f)
        assertEquals(beforeMid.castShadowWidthPx, afterMid.castShadowWidthPx, 0.1f)
        assertEquals(beforeMid.creaseAlpha, afterMid.creaseAlpha, 0.001f)

        val endRight = SpineFlipGeometry.computeFrame(1f, 1000f, 800f, spineX, fromLeft = false)
        assertEquals(0f, endRight.outerX, 0.01f)

        val startLeft = SpineFlipGeometry.computeFrame(0f, 1000f, 800f, spineX, fromLeft = true)
        val endLeft = SpineFlipGeometry.computeFrame(1f, 1000f, 800f, spineX, fromLeft = true)
        assertEquals(0f, startLeft.outerX, 0.01f)
        assertEquals(1000f, endLeft.outerX, 0.01f)
    }
}
