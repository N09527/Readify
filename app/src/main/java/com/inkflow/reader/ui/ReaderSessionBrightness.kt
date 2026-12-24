package com.inkflow.reader.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}

/**
 * Applies session-scoped screen brightness override to the host Activity window while reading,
 * automatically restoring the original window brightness on exit / dispose.
 */
@Composable
internal fun ApplySessionBrightnessEffect(
    brightness: Float?,
    eInkMode: Boolean,
) {
    val context = LocalContext.current
    DisposableEffect(context, eInkMode) {
        val window = context.findHostActivity()?.window
        val initialBrightness = window?.attributes?.screenBrightness
            ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        onDispose {
            if (window != null) {
                val attrs = window.attributes
                attrs.screenBrightness = initialBrightness
                window.attributes = attrs
            }
        }
    }
    DisposableEffect(context, brightness, eInkMode) {
        val window = context.findHostActivity()?.window
        if (window != null) {
            val attrs = window.attributes
            attrs.screenBrightness = if (!eInkMode && brightness != null) {
                brightness.coerceIn(0.05f, 1.0f)
            } else {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
            window.attributes = attrs
        }
        onDispose {}
    }
}

@Composable
internal fun SessionBrightnessControlRow(
    brightness: Float?,
    onBrightnessChange: (Float?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val displayPct = if (brightness == null) "系統" else "${(brightness * 100f).roundToInt()}%"
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "會話亮度（離開還原）：$displayPct",
                style = MaterialTheme.typography.labelLarge,
            )
            if (brightness != null) {
                TextButton(onClick = { onBrightnessChange(null) }) {
                    Text("跟隨系統")
                }
            }
        }
        Slider(
            value = brightness ?: 0.5f,
            onValueChange = { onBrightnessChange(it.coerceIn(0.05f, 1.0f)) },
            valueRange = 0.05f..1.0f,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
