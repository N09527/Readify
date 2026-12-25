package com.inkflow.reader.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Sections of the text reader's full settings layer. */
internal enum class ReaderSettingsTab(val label: String) {
    THEME_AND_TURN("主題與翻頁"),
    LAYOUT("版面"),
    TYPOGRAPHY("字體與字級"),
}

/**
 * Every setting of the text reader panel, in display order. [tab] is null for the quick layer.
 * The panel renders from this list, so each setting has exactly one place.
 */
internal enum class TextPanelItem(val tab: ReaderSettingsTab?) {
    FONT_SIZE(null),
    DIMMING(null),
    FONT(null),
    THEME_SWATCHES(null),

    PAGE_TURN_ANIMATION(ReaderSettingsTab.THEME_AND_TURN),
    SPINE_SHADOW(ReaderSettingsTab.THEME_AND_TURN),
    TAP_ZONES(ReaderSettingsTab.THEME_AND_TURN),

    WRITING_MODE(ReaderSettingsTab.LAYOUT),
    VERTICAL_NATURAL_SWIPE(ReaderSettingsTab.LAYOUT),
    PAGE_MODE(ReaderSettingsTab.LAYOUT),
    CHINESE_CONVERSION(ReaderSettingsTab.LAYOUT),
    MARGIN_HORIZONTAL(ReaderSettingsTab.LAYOUT),
    MARGIN_VERTICAL(ReaderSettingsTab.LAYOUT),

    FONT_BOLD(ReaderSettingsTab.TYPOGRAPHY),
    LINE_SPACING(ReaderSettingsTab.TYPOGRAPHY),
    LETTER_SPACING(ReaderSettingsTab.TYPOGRAPHY),
    PARAGRAPH_SPACING(ReaderSettingsTab.TYPOGRAPHY),
    PARAGRAPH_INDENT(ReaderSettingsTab.TYPOGRAPHY),
    RESET_TYPOGRAPHY(ReaderSettingsTab.TYPOGRAPHY),
    ;

    companion object {
        /** Items shown in [tab], or in the quick layer when it is null. */
        fun visible(tab: ReaderSettingsTab?, eInk: Boolean, vertical: Boolean): List<TextPanelItem> =
            entries.filter {
                it.tab == tab && when (it) {
                    DIMMING -> !eInk
                    VERTICAL_NATURAL_SWIPE -> vertical
                    else -> true
                }
            }
    }
}

/** Every setting of the comic/PDF panel (also used by the online reader), in display order. */
internal enum class ComicPanelItem(val quick: Boolean) {
    DIMMING(true),
    THEME_SWATCHES(true),

    ZOOM(false),
    PAGE_MODE_AND_STRIP(false),
    COMIC_DIRECTION(false),
    PAGE_TURN_AND_SPINE(false),
    PDF_ENHANCEMENTS(false),
    RESET(false),
    ;

    companion object {
        fun visible(quick: Boolean, eInk: Boolean, isPdf: Boolean, isStripMode: Boolean): List<ComicPanelItem> =
            entries.filter {
                it.quick == quick && when (it) {
                    DIMMING -> !eInk
                    COMIC_DIRECTION -> !isPdf && !isStripMode
                    PDF_ENHANCEMENTS -> isPdf
                    else -> true
                }
            }
    }
}

/** Collapsed on every opening of the reader menu; expanding scrolls the full layer into view. */
internal class ReaderSettingsLayersState {
    /** Compared by identity, so every toggle scrolls. */
    class ScrollRequest(val toFullLayer: Boolean)

    var expanded by mutableStateOf(false)
        private set
    var scrollRequest by mutableStateOf<ScrollRequest?>(null)
        private set

    internal var content: LayoutCoordinates? = null
    internal var fullLayer: LayoutCoordinates? = null

    fun toggle() {
        expanded = !expanded
        scrollRequest = ScrollRequest(toFullLayer = expanded)
    }

    internal fun offsetOf(request: ScrollRequest): Int {
        if (!request.toFullLayer) return 0
        val root = content?.takeIf { it.isAttached } ?: return 0
        val target = fullLayer?.takeIf { it.isAttached } ?: return 0
        return root.localPositionOf(target, Offset.Zero).y.roundToInt()
    }
}

/**
 * Two-layer body shared by the text and comic/PDF settings panels: the quick layer is always shown,
 * and "更多設定" (pinned below the scroll area) opens the full layer in place under it.
 * E-Ink and reduced motion jump-cut.
 */
@Composable
internal fun ReaderSettingsLayers(
    state: ReaderSettingsLayersState,
    modifier: Modifier = Modifier,
    quickLayer: @Composable ColumnScope.() -> Unit,
    fullLayer: @Composable ColumnScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val eInk = LocalEInkMode.current
    val animate = LocalAnimationsEnabled.current && !eInk
    val scrollState = rememberScrollState()
    val dividerThickness = if (eInk) 1.25.dp else 1.dp
    val dividerColor = if (eInk) Color.Black else scheme.outlineVariant
    val accent = if (eInk) Color.Black else scheme.primary

    LaunchedEffect(state.scrollRequest) {
        val request = state.scrollRequest ?: return@LaunchedEffect
        withFrameNanos { } // the newly shown layer has to be laid out first
        val target = state.offsetOf(request)
        if (animate) {
            scrollState.animateScrollTo(target, tween(ReadifyMotionTokens.PanelToggleMs))
        } else {
            scrollState.scrollTo(target)
        }
    }

    val fullLayerContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxWidth().onPlaced { state.fullLayer = it },
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            HorizontalDivider(thickness = dividerThickness, color = dividerColor)
            fullLayer()
        }
    }

    Column(modifier = modifier) {
        Box(modifier = Modifier.weight(1f, fill = false).fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .onPlaced { state.content = it }
                    .padding(start = 14.dp, end = 18.dp, top = 12.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    content = quickLayer,
                )
                if (animate) {
                    AnimatedVisibility(
                        visible = state.expanded,
                        enter = fadeIn(tween(ReadifyMotionTokens.PanelToggleMs)),
                        exit = fadeOut(tween(ReadifyMotionTokens.PanelToggleMs)),
                        modifier = Modifier.padding(bottom = if (state.expanded) 18.dp else 0.dp),
                    ) { fullLayerContent() }
                } else if (state.expanded) {
                    Box(Modifier.padding(bottom = 18.dp)) { fullLayerContent() }
                }
            }
            // matchParentSize keeps the scrollbar from stretching a panel shorter than its limit.
            Box(modifier = Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
                ReadifyVerticalScrollbar(
                    scrollState = scrollState,
                    modifier = Modifier.fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp),
                )
            }
        }

        HorizontalDivider(thickness = dividerThickness, color = dividerColor)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(role = Role.Button, onClick = state::toggle)
                .heightIn(min = 40.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = if (state.expanded) "收合更多設定" else "更多設定",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = accent,
            )
            Icon(
                imageVector = if (state.expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                tint = accent,
            )
        }
    }
}

/**
 * E-Ink-safe FilterChip wrapper for DP4 reader settings panels (mirrors Android WP5).
 * Uses solid black/white fill with 1.25–1.5dp borders in E-Ink mode and delegates
 * verbatim to Material3 [FilterChip] otherwise so non-E-Ink behavior is unchanged.
 */
@Composable
internal fun ReaderLayerFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    eInkMode: Boolean,
    modifier: Modifier = Modifier,
) {
    if (eInkMode) {
        FilterChip(
            selected = selected,
            onClick = onClick,
            label = label,
            modifier = modifier,
            border = BorderStroke(if (selected) 1.5.dp else 1.25.dp, Color.Black),
            colors = FilterChipDefaults.filterChipColors(
                containerColor = Color.White,
                labelColor = Color.Black,
                iconColor = Color.Black,
                selectedContainerColor = Color.Black,
                selectedLabelColor = Color.White,
                selectedLeadingIconColor = Color.White,
            ),
        )
    } else {
        FilterChip(
            selected = selected,
            onClick = onClick,
            label = label,
            modifier = modifier,
        )
    }
}
