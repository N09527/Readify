package com.inkflow.reader.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.inkflow.reader.model.LocalFontItem
import com.inkflow.reader.ui.theme.LocalAnimationsEnabled
import com.inkflow.reader.ui.theme.LocalEInkMode
import com.inkflow.reader.ui.theme.ReadifyMotionTokens
import kotlin.math.roundToInt

/** Sections of the text reader's full settings layer. */
internal enum class ReaderSettingsTab(val label: String) {
    THEME_AND_TURN("主題與翻頁"),
    LAYOUT("版面"),
    TYPOGRAPHY("字體與字級"),
}

internal const val QUICK_FONT_LIMIT = 4

/**
 * Fonts offered in the quick layer: the first [limit] scanned fonts. A selected font further down
 * the list takes the first slot, so the active choice is always visible.
 */
internal fun quickFontChoices(
    available: List<LocalFontItem>,
    selectedPath: String?,
    limit: Int = QUICK_FONT_LIMIT,
): List<LocalFontItem> {
    val head = available.take(limit)
    if (selectedPath == null || head.any { it.pathOrUri == selectedPath }) return head
    val selected = available.firstOrNull { it.pathOrUri == selectedPath } ?: return head
    return listOf(selected) + head.take(limit - 1)
}

internal enum class ReaderSettingsAnchor { FULL_LAYER, FONT_LIST }

/** Collapsed on every opening of the panel; expanding scrolls the requested section into view. */
internal class ReaderSettingsLayersState {
    /** Compared by identity, so asking for the same anchor twice scrolls twice. */
    class ScrollRequest(val anchor: ReaderSettingsAnchor?)

    var expanded by mutableStateOf(false)
        private set
    var scrollRequest by mutableStateOf<ScrollRequest?>(null)
        private set

    internal var content: LayoutCoordinates? = null
    internal val anchors = mutableMapOf<ReaderSettingsAnchor, LayoutCoordinates>()

    fun expand(anchor: ReaderSettingsAnchor = ReaderSettingsAnchor.FULL_LAYER) {
        expanded = true
        scrollRequest = ScrollRequest(anchor)
    }

    fun collapse() {
        expanded = false
        scrollRequest = ScrollRequest(null)
    }

    internal fun offsetOf(anchor: ReaderSettingsAnchor?): Int {
        val root = content?.takeIf { it.isAttached } ?: return 0
        val target = anchors[anchor]?.takeIf { it.isAttached } ?: return 0
        return root.localPositionOf(target, Offset.Zero).y.roundToInt()
    }
}

internal fun Modifier.settingsAnchor(
    state: ReaderSettingsLayersState,
    anchor: ReaderSettingsAnchor,
): Modifier = onPlaced { state.anchors[anchor] = it }

/**
 * Two-layer body shared by the text and comic/PDF settings panels: the quick layer is always shown,
 * and "更多設定" (pinned below the scroll area) opens the full layer in place under it.
 * E-Ink and reduced motion jump-cut.
 */
@Composable
internal fun ColumnScope.ReaderSettingsLayers(
    state: ReaderSettingsLayersState,
    quickLayer: @Composable ColumnScope.() -> Unit,
    fullLayer: @Composable ColumnScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val eInk = LocalEInkMode.current
    val animate = LocalAnimationsEnabled.current && !eInk
    val scrollState = rememberScrollState()

    LaunchedEffect(state.scrollRequest) {
        val request = state.scrollRequest ?: return@LaunchedEffect
        withFrameNanos { } // the newly shown layer has to be laid out first
        val target = state.offsetOf(request.anchor)
        if (animate) {
            scrollState.animateScrollTo(target, tween(ReadifyMotionTokens.PanelToggleMs))
        } else {
            scrollState.scrollTo(target)
        }
    }

    val fullLayerContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .settingsAnchor(state, ReaderSettingsAnchor.FULL_LAYER),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            HorizontalDivider(
                thickness = if (eInk) 1.5.dp else 1.dp,
                color = if (eInk) Color.Black else scheme.outlineVariant,
            )
            fullLayer()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f, fill = false)
            .verticalScroll(scrollState)
            .onPlaced { state.content = it }
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = quickLayer,
        )
        if (animate) {
            AnimatedVisibility(
                visible = state.expanded,
                enter = fadeIn(tween(ReadifyMotionTokens.PanelToggleMs)),
                exit = fadeOut(tween(ReadifyMotionTokens.PanelToggleMs)),
            ) { fullLayerContent() }
        } else if (state.expanded) {
            fullLayerContent()
        }
    }

    HorizontalDivider(
        thickness = if (eInk) 1.5.dp else 1.dp,
        color = if (eInk) Color.Black else scheme.outlineVariant,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button) { if (state.expanded) state.collapse() else state.expand() }
            .heightIn(min = 48.dp)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = if (state.expanded) "收合更多設定" else "更多設定",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = if (eInk) Color.Black else scheme.primary,
        )
        Icon(
            imageVector = if (state.expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            contentDescription = null,
            tint = if (eInk) Color.Black else scheme.primary,
        )
    }
}
