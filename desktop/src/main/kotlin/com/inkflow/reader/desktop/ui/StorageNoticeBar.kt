package com.inkflow.reader.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.inkflow.reader.data.StorageHealth

/** Says when local data was restored, lost or cannot be saved. Shown on every screen. */
@Composable
fun StorageNoticeBar(modifier: Modifier = Modifier) {
    val notices by StorageHealth.notices.collectAsState()
    if (notices.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = colors.surface,
        contentColor = colors.onSurface,
        border = BorderStroke(2.dp, colors.error),
        modifier = modifier.padding(12.dp).widthIn(max = 640.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 4.dp)) {
            Column(modifier = Modifier.weight(1f, fill = false).padding(vertical = 10.dp)) {
                notices.values.forEach { Text(it.message, style = MaterialTheme.typography.bodyMedium) }
            }
            if (notices.values.any { it.canDismiss }) {
                TextButton(onClick = StorageHealth::dismiss) { Text("知道了") }
            }
        }
    }
}
