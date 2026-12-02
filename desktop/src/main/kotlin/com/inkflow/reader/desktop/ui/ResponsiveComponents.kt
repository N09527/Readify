package com.inkflow.reader.desktop.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Adaptive dialog that scales down smoothly down to 260dp narrow windows without ever clipping
 * buttons or content outside the window bounds.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ResponsiveModalDialog(
    title: String,
    onDismissRequest: () -> Unit,
    maxWidth: Dp = 520.dp,
    scrollableBody: Boolean = true,
    buttons: @Composable FlowRowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            val targetMaxW = minOf(maxWidth, (this.maxWidth - 4.dp).coerceAtLeast(220.dp))
            val targetMaxH = (this.maxHeight * 0.90f).coerceAtLeast(220.dp)

            Surface(
                shape = RoundedCornerShape(16.dp),
                tonalElevation = 8.dp,
                shadowElevation = 12.dp,
                modifier = Modifier
                    .widthIn(max = targetMaxW)
                    .fillMaxWidth()
                    .heightIn(max = targetMaxH)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(10.dp))

                    val bodyModifier = if (scrollableBody) {
                        Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                    } else {
                        Modifier.weight(1f, fill = false)
                    }

                    Column(
                        modifier = bodyModifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        content = content
                    )

                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(8.dp))

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        content = buttons
                    )
                }
            }
        }
    }
}

/**
 * Labeled FlowRow group for layout / theme / animation chips that wraps cleanly at any window width.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingChipSection(
    label: String,
    modifier: Modifier = Modifier,
    content: @Composable FlowRowScope.() -> Unit
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth(),
            content = content
        )
    }
}
