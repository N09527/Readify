package com.inkflow.reader.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import kotlin.math.abs

/**
 * Single source of truth for Desktop Readify motion timings and pure gating rules.
 * Mirrors Android `ReadifyMotion.kt` so both Compose platforms follow identical policy.
 */
object ReadifyMotionTokens {
    const val ScreenCrossfadeMs = 150
    const val FilterPillSlideMs = 160
    const val ListItemMoveMs = 180
    const val PanelToggleMs = 160
    const val ScrollbarHoverMs = 180
    const val PageTurnDesktopMs = 270
    const val SkeletonDelayMs = 200L

    const val SmallListDeltaMaxChanges = 2
    const val SmallListDeltaMaxDisplacement = 2

    fun isMotionAllowed(eInkMode: Boolean, reducedMotion: Boolean): Boolean {
        return !eInkMode && !reducedMotion
    }

    /**
     * Allows Lazy item placement animation only for small changes (e.g. single-book add/remove)
     * while preserving order for remaining items. Filter or sort switches always jump-cut.
     */
    fun isSmallListDelta(prevKeys: List<String>, nextKeys: List<String>): Boolean {
        if (prevKeys.isEmpty() || nextKeys.isEmpty()) return false
        if (prevKeys == nextKeys) return false
        if (abs(prevKeys.size - nextKeys.size) > SmallListDeltaMaxChanges) return false

        val prevSet = HashSet<String>(prevKeys.size * 2)
        prevSet.addAll(prevKeys)
        val nextSet = HashSet<String>(nextKeys.size * 2)
        nextSet.addAll(nextKeys)

        var added = 0
        for (k in nextKeys) if (k !in prevSet) added++
        var removed = 0
        for (k in prevKeys) if (k !in nextSet) removed++
        if (added + removed > SmallListDeltaMaxChanges) return false

        val nextPos = HashMap<String, Int>(nextKeys.size * 2)
        nextKeys.forEachIndexed { idx, k -> nextPos[k] = idx }

        var lastNextIdx = -1
        var inversions = 0
        var displaced = 0
        prevKeys.forEachIndexed { oldIdx, k ->
            val newIdx = nextPos[k] ?: return@forEachIndexed
            if (newIdx < lastNextIdx) inversions++
            lastNextIdx = maxOf(lastNextIdx, newIdx)
            if (abs(newIdx - oldIdx) > SmallListDeltaMaxChanges) displaced++
        }
        return inversions == 0 && displaced <= SmallListDeltaMaxDisplacement
    }

    fun shouldShowCalmSkeleton(
        isLoading: Boolean,
        elapsedMs: Long,
        thresholdMs: Long = SkeletonDelayMs,
    ): Boolean {
        return isLoading && elapsedMs >= thresholdMs
    }
}

val LocalReducedMotion = compositionLocalOf { false }
val LocalAnimationsEnabled = compositionLocalOf { true }

@Composable
fun rememberSystemReducedMotion(): Boolean {
    return remember {
        System.getProperty("readify.reducedMotion")?.equals("true", ignoreCase = true) == true
    }
}
