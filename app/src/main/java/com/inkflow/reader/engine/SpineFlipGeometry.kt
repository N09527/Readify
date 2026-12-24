package com.inkflow.reader.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

data class SpineFlipFrame(
    val progress: Float,
    val spineX: Float,
    val outerX: Float,
    val outerTopY: Float,
    val outerBottomY: Float,
    val showBackFace: Boolean,
    val fromLeft: Boolean,
    val castShadowWidthPx: Float,
    val castShadowAlpha: Float,
    val leafShadeAlpha: Float,
    val creaseAlpha: Float,
) {
    val leafWidthPx: Float get() = abs(outerX - spineX)
    val isLeafOnRightSide: Boolean get() = outerX >= spineX
}

/**
 * Pure geometry for dual-page page turns pivoted strictly around the book spine axis [spineX].
 * Single-page mode without spine shadow does not use this geometry.
 */
object SpineFlipGeometry {

    fun computeGutterSpineX(leftRectRight: Float, rightRectLeft: Float): Float {
        return (leftRectRight + rightRectLeft) / 2f
    }

    fun computeFrame(
        progress: Float,
        width: Float,
        height: Float,
        spineX: Float,
        fromLeft: Boolean,
    ): SpineFlipFrame {
        val safeW = width.coerceAtLeast(2f)
        val safeH = height.coerceAtLeast(2f)
        val safeSpineX = spineX.coerceIn(1f, safeW - 1f)
        val p = progress.coerceIn(0f, 1f)
        val theta = PI * p.toDouble()
        val cosT = cos(theta).toFloat()
        val sinT = sin(theta).toFloat()
        val showBackFace = p >= 0.5f

        val leafSpan = if (fromLeft) safeSpineX else (safeW - safeSpineX)
        val landingSpan = if (fromLeft) (safeW - safeSpineX) else safeSpineX
        val activeSpan = if (!showBackFace) leafSpan else landingSpan
        val outerX = if (fromLeft) {
            safeSpineX - activeSpan * cosT
        } else {
            safeSpineX + activeSpan * cosT
        }

        val perspectiveLiftPx = minOf(safeH * 0.03f, 24f) * sinT
        val maxSpan = maxOf(leafSpan, landingSpan)
        return SpineFlipFrame(
            progress = p,
            spineX = safeSpineX,
            outerX = outerX.coerceIn(0f, safeW),
            outerTopY = -perspectiveLiftPx,
            outerBottomY = safeH + perspectiveLiftPx,
            showBackFace = showBackFace,
            fromLeft = fromLeft,
            castShadowWidthPx = (maxSpan * 0.28f * sinT).coerceAtLeast(1f),
            castShadowAlpha = 0.42f * sinT,
            leafShadeAlpha = 0.26f * sinT,
            creaseAlpha = 0.28f + 0.34f * sinT,
        )
    }
}
