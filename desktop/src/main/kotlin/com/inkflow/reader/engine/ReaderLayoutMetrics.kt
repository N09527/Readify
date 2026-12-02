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
            DualPageMode.DUAL -> true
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
        val headerZone = 24f * density
        val footerZone = 22f * density

        val maxMarginV = ((heightPx - headerZone - footerZone) * 0.34f).coerceAtLeast(8f * density)
        val effMarginV = (settings.marginVerticalDp * density).coerceIn(4f * density, maxMarginV)

        val contentTop = effMarginV + headerZone
        val contentBottom = (heightPx - effMarginV - footerZone).coerceAtLeast(contentTop + 80f)
        val contentHeight = (contentBottom - contentTop).coerceAtLeast(80f)

        val pageWidth = if (isDual) widthPx / 2f else widthPx.toFloat()
        val maxMarginH = (pageWidth * 0.34f).coerceAtLeast(8f * density)
        val effMarginH = (settings.marginHorizontalDp * density).coerceIn(4f * density, maxMarginH)

        val contentWidth = (pageWidth - 2f * effMarginH).coerceAtLeast(60f)

        val singleRect = FloatRect(
            effMarginH,
            contentTop,
            widthPx - effMarginH,
            contentBottom
        )

        val centerX = widthPx / 2f
        val leftRect = FloatRect(
            effMarginH,
            contentTop,
            centerX - effMarginH,
            contentBottom
        )
        val rightRect = FloatRect(
            centerX + effMarginH,
            contentTop,
            widthPx - effMarginH,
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
