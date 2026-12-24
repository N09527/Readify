package com.inkflow.reader.ui.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlin.math.abs

/**
 * Single source of truth for Readify motion timings and pure gating rules.
 * E-Ink mode and system reduced-motion bypass animated modifiers completely (direct jump-cut).
 */
object ReadifyMotionTokens {
    const val ScreenCrossfadeMs = 180
    const val FilterPillSlideMs = 160
    const val ListItemMoveMs = 180
    const val PanelToggleMs = 160
    const val ScrollbarHoverMs = 180

    const val PageTurnDesktopMs = 270
    const val PageTurnSlideTapMs = 460L
    const val PageTurnCurlTapMs = 540L
    const val PageTurnSlideDragMaxMs = 420L
    const val PageTurnSlideDragMinMs = 200L
    const val PageTurnCurlCommitMaxMs = 480L
    const val PageTurnCurlCommitMinMs = 260L
    const val PageTurnCurlCancelMs = 280L
    const val VisualPageTurnSlideTapMs = 440L
    const val VisualPageTurnCurlTapMs = 520L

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

fun isSystemAnimatorScaleZero(context: Context): Boolean {
    return runCatching {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }.getOrDefault(false)
}

@Composable
fun rememberSystemReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) { isSystemAnimatorScaleZero(context) }
}
