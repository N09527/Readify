package com.inkflow.reader.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.inkflow.reader.sync.CloudLibraryModel
import com.inkflow.reader.sync.CloudOnlyBook
import kotlinx.coroutines.launch

private const val PAGE_SIZE = 30

/** Lists the cloud books that are not on this shelf, to retrieve them or, after a confirmation, delete them. */
@Composable
fun CloudLibraryCard(model: CloudLibraryModel, enabled: Boolean) {
    val state by model.state.collectAsState()
    val scope = rememberCoroutineScope()
    var visible by remember(model) { mutableIntStateOf(PAGE_SIZE) }
    val eInk = LocalEInkMode.current
    val colors = MaterialTheme.colorScheme
    val canAct = enabled && state.busy == null
    Surface(
        shape = RoundedCornerShape(if (eInk) 6.dp else 8.dp),
        color = if (eInk) Color.White else colors.surface,
        contentColor = if (eInk) Color.Black else colors.onSurface,
        border = BorderStroke(if (eInk) 1.25.dp else 1.dp, if (eInk) Color.Black else colors.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("雲端書庫", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "這台裝置同步時不會自動刪除只存在雲端的書。你可以在這裡查看，並取回或刪除。",
                style = MaterialTheme.typography.bodyMedium
            )
            OutlinedButton(
                enabled = canAct,
                border = BorderStroke(if (eInk) 1.25.dp else 1.dp, if (eInk) Color.Black else colors.outline),
                onClick = { scope.launch { model.refresh() } }
            ) {
                Text(if (state.books == null) "檢視只存在雲端的書" else "重新整理")
            }
            (state.busy ?: state.message)?.let {
                val isErr = state.busy == null && state.isError
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (eInk && isErr) FontWeight.Bold else null,
                    color = if (eInk) Color.Black else if (isErr) colors.error else colors.onSurface
                )
            }
            state.books?.let { books ->
                if (books.isEmpty()) {
                    Text("目前沒有只存在雲端的書。", style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text("只存在雲端的書（${books.size} 本）", fontWeight = FontWeight.SemiBold)
                }
                books.take(visible).forEach { book ->
                    HorizontalDivider(color = if (eInk) Color.Black else colors.outlineVariant)
                    CloudBookRow(
                        book = book,
                        enabled = canAct,
                        onRetrieve = { scope.launch { model.retrieve(book) } },
                        onDelete = { model.askDelete(book) }
                    )
                }
                if (books.size > visible) {
                    TextButton(onClick = { visible += PAGE_SIZE }) { Text("顯示更多（還有 ${books.size - visible} 本）") }
                }
            }
        }
    }
    CloudDeleteConfirmDialog(model, enabled = canAct, onConfirm = { scope.launch { model.confirmDelete() } })
}

/** Second step of deleting a cloud book, shown while [CloudLibraryModel.State.pendingDelete] is set. */
@Composable
internal fun CloudDeleteConfirmDialog(model: CloudLibraryModel, enabled: Boolean, onConfirm: () -> Unit) {
    val state by model.state.collectAsState()
    val book = state.pendingDelete ?: return
    val eInk = LocalEInkMode.current
    val colors = MaterialTheme.colorScheme
    TrackDesktopModalOpen()
    AlertDialog(
        onDismissRequest = model::cancelDelete,
        containerColor = if (eInk) Color.White else colors.surface,
        tonalElevation = 0.dp,
        title = { Text("從雲端書庫刪除「${book.title}」？") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("這本書會從所有裝置的雲端書庫消失，無法復原。本機已下載的副本不受影響。")
                Text("如果其他裝置的書架上還有這本書，那台裝置之後同步時會再次上傳。")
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
                onClick = onConfirm
            ) { Text("確認刪除") }
        },
        dismissButton = { TextButton(onClick = model::cancelDelete) { Text("取消") } }
    )
}

internal const val CLOUD_FILE_MISSING = "雲端沒有書檔，無法取回"

internal fun cloudBookDetails(book: CloudOnlyBook): String = listOfNotNull(
    book.author.takeIf { it.isNotBlank() },
    book.format.label,
    book.sizeBytes.takeIf { it > 0L }?.let(::sizeLabel),
    CLOUD_FILE_MISSING.takeIf { !book.fileInCloud }
).joinToString(" · ")

@Composable
private fun CloudBookRow(book: CloudOnlyBook, enabled: Boolean, onRetrieve: () -> Unit, onDelete: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(book.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(cloudBookDetails(book), style = MaterialTheme.typography.bodySmall)
        }
        TextButton(enabled = enabled && book.fileInCloud, onClick = onRetrieve) { Text("取回") }
        TextButton(enabled = enabled, onClick = onDelete) { Text("刪除") }
    }
}

private fun sizeLabel(bytes: Long): String =
    if (bytes < 1024L * 1024L) "${(bytes / 1024L).coerceAtLeast(1L)} KB" else "%.1f MB".format(bytes / (1024.0 * 1024.0))
