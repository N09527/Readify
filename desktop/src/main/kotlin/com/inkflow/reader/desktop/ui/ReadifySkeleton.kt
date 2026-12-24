package com.inkflow.reader.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
    delayMs: Long = ReadifyMotionTokens.SkeletonDelayMs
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
    color: Color? = null
) {
    val eInk = LocalEInkMode.current
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(if (eInk) 2.dp else cornerRadius)
    val fill = color ?: if (eInk) Color(0xFFEDEDED) else scheme.surfaceContainerHigh
    Box(
        modifier = modifier
            .clip(shape)
            .background(fill)
            .then(if (eInk) Modifier.border(1.dp, Color.Black, shape) else Modifier)
    )
}
