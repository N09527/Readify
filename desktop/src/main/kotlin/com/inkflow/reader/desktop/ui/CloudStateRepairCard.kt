package com.inkflow.reader.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.inkflow.reader.sync.CloudProviderType

/** Offers to rebuild a corrupt cloud sync state. [onRebuild] runs only after a second, explicit confirmation. */
@Composable
fun CloudStateRepairCard(provider: CloudProviderType, enabled: Boolean, onRebuild: () -> Unit) {
    var confirming by remember(provider) { mutableStateOf(false) }
    val eInk = LocalEInkMode.current
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(if (eInk) 6.dp else 8.dp),
        color = if (eInk) Color.White else colors.surface,
        contentColor = if (eInk) Color.Black else colors.onSurface,
        border = BorderStroke(2.dp, if (eInk) Color.Black else colors.error),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "${provider.label} 的雲端同步狀態已損壞",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                "同步已暫停，雲端與本機都沒有被改動。可以先重新同步一次；若持續失敗，再以這台裝置的書架重建。",
                style = MaterialTheme.typography.bodyMedium
            )
            OutlinedButton(
                enabled = enabled,
                border = BorderStroke(if (eInk) 1.25.dp else 1.dp, if (eInk) Color.Black else colors.outline),
                onClick = { confirming = true }
            ) { Text("重建雲端狀態…") }
        }
    }
    if (confirming) {
        TrackDesktopModalOpen()
        AlertDialog(
            onDismissRequest = { confirming = false },
            containerColor = if (eInk) Color.White else colors.surface,
            tonalElevation = 0.dp,
            title = { Text("以這台裝置重建雲端狀態？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("雲端同步狀態已損壞。若繼續，將以這台裝置目前的書架重建雲端狀態；其他裝置尚未同步到這台的變更可能遺失。")
                    Text("不在這台書架上的雲端書檔會保留，之後可在「雲端書庫」取回或刪除。如果別台裝置的書比較齊全，請改在那台裝置重建。")
                    Text("損壞的舊紀錄會改名保留在雲端，不會刪除。")
                }
            },
            confirmButton = {
                Button(
                    enabled = enabled,
                    border = if (eInk) BorderStroke(1.25.dp, Color.Black) else null,
                    colors = if (eInk) {
                        ButtonDefaults.buttonColors(
                            containerColor = Color.Black,
                            contentColor = Color.White,
                            disabledContainerColor = Color(0xFFEDEDED),
                            disabledContentColor = Color(0xFF444444),
                        )
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                    onClick = {
                        confirming = false
                        onRebuild()
                    }
                ) { Text("確認重建") }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("取消") } }
        )
    }
}
