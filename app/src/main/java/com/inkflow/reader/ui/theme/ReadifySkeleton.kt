package com.inkflow.reader.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Delays showing a Calm Skeleton / loading overlay until [isLoading] persists for [delayMs] (default 200ms).
 * Fast local loads (< 200ms) never flash a placeholder or trigger extra E-Ink refreshes.
 */
@Composable
fun rememberDelayedLoading(
    isLoading: Boolean,
    delayMs: Long = ReadifyMotionTokens.SkeletonDelayMs,
): Boolean {
    var elapsed by remember { mutableStateOf(false) }
    LaunchedEffect(isLoading, delayMs) {
        if (!isLoading) {
            elapsed = false
        } else {
            elapsed = false
            delay(delayMs)
            elapsed = true
        }
    }
    return isLoading && elapsed
}

/**
 * Static Calm Skeleton placeholder block (zero shimmer, zero infinite animation).
 */
@Composable
fun CalmSkeletonBox(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 4.dp,
    color: Color? = null,
) {
    val eInk = LocalEInkMode.current
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(if (eInk) 2.dp else cornerRadius)
    val fill = color ?: if (eInk) Color(0xFFEDEDED) else scheme.surfaceContainerHigh
    Box(
        modifier = modifier
            .clip(shape)
            .background(fill)
            .then(if (eInk) Modifier.border(1.dp, Color.Black, shape) else Modifier),
    )
}

/**
 * Static archival Calm Skeleton Grid for catalogue loading without any competing spinner or shimmer.
 */
@Composable
fun CalmBrowseSkeletonGrid(
    minColWidth: Dp,
    statusText: String = "正在載入作品清單…",
    modifier: Modifier = Modifier,
) {
    val eInk = LocalEInkMode.current
    val scheme = MaterialTheme.colorScheme
    val cardShape = RoundedCornerShape(if (eInk) 6.dp else 10.dp)
    Column(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodySmall,
                color = if (eInk) Color.Black else scheme.onSurfaceVariant,
            )
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = minColWidth),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            userScrollEnabled = false,
            modifier = Modifier.fillMaxSize(),
        ) {
            items(12) {
                Surface(
                    shape = cardShape,
                    color = if (eInk) Color.White else scheme.surface,
                    border = BorderStroke(
                        width = if (eInk) 1.dp else 0.75.dp,
                        color = if (eInk) Color.Black else scheme.outlineVariant,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        CalmSkeletonBox(
                            cornerRadius = 0.dp,
                            color = if (eInk) Color(0xFFF3F3F3) else scheme.surfaceContainerHigh,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(0.72f),
                        )
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            CalmSkeletonBox(
                                cornerRadius = 3.dp,
                                color = if (eInk) Color(0xFFE0E0E0) else scheme.surfaceContainerHighest,
                                modifier = Modifier
                                    .fillMaxWidth(0.82f)
                                    .height(11.dp),
                            )
                            CalmSkeletonBox(
                                cornerRadius = 3.dp,
                                color = if (eInk) Color(0xFFEAEAEA) else scheme.surfaceContainer,
                                modifier = Modifier
                                    .fillMaxWidth(0.52f)
                                    .height(9.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
