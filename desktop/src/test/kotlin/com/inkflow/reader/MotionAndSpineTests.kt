package com.inkflow.reader

import com.inkflow.reader.desktop.ui.ReadifyMotionTokens
import com.inkflow.reader.engine.SpineFlipGeometry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class MotionAndSpineTests {

    @Test
    fun motionGateDisablesAnimationsInEInkOrReducedMotion() {
        assertTrue(ReadifyMotionTokens.isMotionAllowed(eInkMode = false, reducedMotion = false))
        assertFalse(ReadifyMotionTokens.isMotionAllowed(eInkMode = true, reducedMotion = false))
        assertFalse(ReadifyMotionTokens.isMotionAllowed(eInkMode = false, reducedMotion = true))
        assertFalse(ReadifyMotionTokens.isMotionAllowed(eInkMode = true, reducedMotion = true))
    }

    @Test
    fun smallListDeltaAllowsSingleAddOrRemoveAndRejectsFilterOrSort() {
        val base = listOf("a", "b", "c", "d", "e")
        assertTrue(ReadifyMotionTokens.isSmallListDelta(base, listOf("a", "b", "x", "c", "d", "e")))
        assertTrue(ReadifyMotionTokens.isSmallListDelta(base, listOf("a", "c", "d", "e")))
        assertFalse(ReadifyMotionTokens.isSmallListDelta(base, listOf("a", "b")))
        assertFalse(ReadifyMotionTokens.isSmallListDelta(base, listOf("e", "d", "c", "b", "a")))
        assertFalse(ReadifyMotionTokens.isSmallListDelta(base, base))
    }

    @Test
    fun calmSkeletonThresholdEnforces200msMinimum() {
        assertFalse(ReadifyMotionTokens.shouldShowCalmSkeleton(isLoading = true, elapsedMs = 0L))
        assertFalse(ReadifyMotionTokens.shouldShowCalmSkeleton(isLoading = true, elapsedMs = 199L))
        assertTrue(ReadifyMotionTokens.shouldShowCalmSkeleton(isLoading = true, elapsedMs = 200L))
        assertFalse(ReadifyMotionTokens.shouldShowCalmSkeleton(isLoading = false, elapsedMs = 500L))
    }

    @Test
    fun spineFlipAnchorsOnAsymmetricSpineXAndIsContinuousAcrossMidpoint() {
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
