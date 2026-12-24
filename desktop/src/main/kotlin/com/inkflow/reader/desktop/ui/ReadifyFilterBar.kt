package com.inkflow.reader.desktop.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * Desktop filter pill strip with a sliding solid-color backing indicator.
 * When E-Ink or reduced-motion is active, renders the backing directly with zero animation modifiers.
 */
@Composable
fun <T> ReadifySlidingFilterBar(
    items: List<T>,
    selectedItem: T,
    itemLabel: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkMode.current
    val animationsEnabled = LocalAnimationsEnabled.current
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val pillBounds = remember { mutableStateMapOf<Int, Pair<Int, Int>>() }
    val selectedIndex = items.indexOf(selectedItem).coerceAtLeast(0)
    val trackShape = RoundedCornerShape(if (eInk) 6.dp else 10.dp)
    val pillShape = RoundedCornerShape(if (eInk) 4.dp else 8.dp)

    Box(
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .clip(trackShape)
            .background(if (eInk) Color.White else scheme.surfaceContainerLow)
            .border(
                width = if (eInk) 1.25.dp else 0.75.dp,
                color = if (eInk) Color.Black else scheme.outlineVariant,
                shape = trackShape
            )
            .padding(3.dp)
    ) {
        val target = pillBounds[selectedIndex]
        if (target != null && target.second > 0) {
            val targetOffsetDp = with(density) { target.first.toDp() }
            val targetWidthDp = with(density) { target.second.toDp() }
            val backingColor = if (eInk) Color.Black else scheme.primaryContainer
            val backingBorder = if (eInk) BorderStroke(1.dp, Color.Black) else null
            if (animationsEnabled) {
                AnimatedSlidingPillBacking(
                    targetOffset = targetOffsetDp,
                    targetWidth = targetWidthDp,
                    shape = pillShape,
                    color = backingColor
                )
            } else {
                StaticPillBacking(
                    offset = targetOffsetDp,
                    width = targetWidthDp,
                    shape = pillShape,
                    color = backingColor,
                    border = backingBorder
                )
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEachIndexed { idx, item ->
                val isSelected = idx == selectedIndex
                val fgColor = when {
                    eInk && isSelected -> Color.White
                    eInk -> Color.Black
                    isSelected -> scheme.onPrimaryContainer
                    else -> scheme.onSurfaceVariant
                }
                Box(
                    modifier = Modifier
                        .onGloballyPositioned { coords ->
                            val x = coords.positionInParent().x.roundToInt()
                            val w = coords.size.width
                            val prev = pillBounds[idx]
                            if (prev == null || prev.first != x || prev.second != w) {
                                pillBounds[idx] = x to w
                            }
                        }
                        .height(30.dp)
                        .clip(pillShape)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .semantics { selected = isSelected }
                        .clickable(role = Role.Tab) { onSelect(item) }
                        .padding(horizontal = 11.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = itemLabel(item),
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = fgColor,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun AnimatedSlidingPillBacking(
    targetOffset: Dp,
    targetWidth: Dp,
    shape: RoundedCornerShape,
    color: Color
) {
    val offsetX by animateDpAsState(
        targetValue = targetOffset,
        animationSpec = tween(
            durationMillis = ReadifyMotionTokens.FilterPillSlideMs,
            easing = FastOutSlowInEasing
        ),
        label = "desktop_filter_pill_offset"
    )
    val width by animateDpAsState(
        targetValue = targetWidth,
        animationSpec = tween(
            durationMillis = ReadifyMotionTokens.FilterPillSlideMs,
            easing = FastOutSlowInEasing
        ),
        label = "desktop_filter_pill_width"
    )
    Box(
        modifier = Modifier
            .offset(x = offsetX)
            .width(width)
            .height(30.dp)
            .clip(shape)
            .background(color)
    )
}

@Composable
private fun StaticPillBacking(
    offset: Dp,
    width: Dp,
    shape: RoundedCornerShape,
    color: Color,
    border: BorderStroke?
) {
    Box(
        modifier = Modifier
            .offset(x = offset)
            .width(width)
            .height(30.dp)
            .clip(shape)
            .background(color)
            .then(if (border != null) Modifier.border(border, shape) else Modifier)
    )
}
