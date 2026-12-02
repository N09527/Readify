package com.inkflow.reader.engine

import com.inkflow.reader.model.DualPageMode
import com.inkflow.reader.model.ReaderSettings

data class FloatRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
}

data class SpreadLayoutMetrics(
    val isDualPage: Boolean,
    val contentWidthPx: Float,
    val contentHeightPx: Float,
    val singleRect: FloatRect,
    val leftRect: FloatRect,
    val rightRect: FloatRect,
    val effectiveMarginH: Float,
    val effectiveMarginV: Float
)

object ReaderLayoutMetrics {

    fun computeDualPage(widthPx: Int, heightPx: Int, density: Float, mode: DualPageMode): Boolean {
        val widthDp = widthPx / density.coerceAtLeast(0.5f)
        return when (mode) {
            DualPageMode.SINGLE -> false
            // Guard against ultra-narrow windows (< 340dp) making dual-page unreadable
            DualPageMode.DUAL -> widthDp >= 340f
            DualPageMode.AUTO -> (widthPx > heightPx && widthDp >= 560f) || widthDp >= 780f
        }
    }

    fun compute(
        widthPx: Int,
        heightPx: Int,
        density: Float,
        settings: ReaderSettings
    ): SpreadLayoutMetrics {
        val isDual = computeDualPage(widthPx, heightPx, density, settings.dualPageMode)
        val widthDp = widthPx / density.coerceAtLeast(0.5f)
        val compactScale = if (widthDp < 420f) (widthDp / 420f).coerceIn(0.45f, 1f) else 1f

        val headerZone = 22f * density * compactScale.coerceAtLeast(0.75f)
        val footerZone = 20f * density * compactScale.coerceAtLeast(0.75f)

        val maxMarginV = ((heightPx - headerZone - footerZone) * 0.24f).coerceAtLeast(6f * density)
        val effMarginV = (settings.marginVerticalDp * density * compactScale).coerceIn(4f * density, maxMarginV)

        val contentTop = effMarginV + headerZone
        val contentBottom = (heightPx - effMarginV - footerZone).coerceAtLeast(contentTop + 60f)
        val contentHeight = (contentBottom - contentTop).coerceAtLeast(60f)

        val pageWidth = if (isDual) widthPx / 2f else widthPx.toFloat()
        val maxMarginH = (pageWidth * 0.22f).coerceAtLeast(6f * density)
        val effMarginH = (settings.marginHorizontalDp * density * compactScale).coerceIn(6f * density, maxMarginH)

        val contentWidth = (pageWidth - 2f * effMarginH).coerceAtLeast(44f)

        val singleRect = FloatRect(
            effMarginH,
            contentTop,
            (widthPx - effMarginH).coerceAtLeast(effMarginH + 44f),
            contentBottom
        )

        val centerX = widthPx / 2f
        val leftRect = FloatRect(
            effMarginH,
            contentTop,
            (centerX - effMarginH).coerceAtLeast(effMarginH + 40f),
            contentBottom
        )
        val rightRect = FloatRect(
            centerX + effMarginH,
            contentTop,
            (widthPx - effMarginH).coerceAtLeast(centerX + effMarginH + 40f),
            contentBottom
        )

        return SpreadLayoutMetrics(
            isDualPage = isDual,
            contentWidthPx = contentWidth,
            contentHeightPx = contentHeight,
            singleRect = singleRect,
            leftRect = leftRect,
            rightRect = rightRect,
            effectiveMarginH = effMarginH,
            effectiveMarginV = effMarginV
        )
    }
}
