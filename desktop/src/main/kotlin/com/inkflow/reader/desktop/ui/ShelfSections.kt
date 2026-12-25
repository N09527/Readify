package com.inkflow.reader.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkflow.reader.desktop.LocalFileAsyncImage
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.sync.CloudLibraryModel
import com.inkflow.reader.sync.CloudOnlyBook

/** The book the "閱讀" tab would open, one click away. */
@Composable
internal fun ContinueReadingCard(
    book: BookItem,
    position: String,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    Surface(
        color = if (eInk) Color.White else cs.surfaceContainerLow,
        contentColor = if (eInk) Color.Black else cs.onSurface,
        shape = RoundedCornerShape(if (eInk) 6.dp else 12.dp),
        border = if (eInk) BorderStroke(1.5.dp, Color.Black) else BorderStroke(1.dp, cs.outlineVariant),
        modifier = modifier.widthIn(max = 640.dp).fillMaxWidth(),
    ) {
        Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            LocalFileAsyncImage(
                filePath = book.coverPath,
                contentDescription = null,
                modifier = Modifier.width(40.dp).height(56.dp).clip(RoundedCornerShape(if (eInk) 3.dp else 6.dp)),
                fallback = {
                    ReadifyBookCoverFallback(
                        title = book.title,
                        badgeLabel = book.format.label,
                        compact = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                },
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = book.title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = position,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (eInk) Color(0xFF222222) else cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                LinearProgressIndicator(
                    progress = { book.readingProgress.coerceIn(0.02f, 0.99f) },
                    color = if (eInk) Color.Black else cs.tertiary,
                    trackColor = if (eInk) Color(0xFFE0E0E0) else cs.surfaceVariant,
                    modifier = Modifier.fillMaxWidth().height(4.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Button(
                onClick = onContinue,
                shape = RoundedCornerShape(if (eInk) 6.dp else 10.dp),
                colors = if (eInk) {
                    ButtonDefaults.buttonColors(containerColor = Color.Black, contentColor = Color.White)
                } else {
                    ButtonDefaults.buttonColors()
                },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) {
                Text("繼續", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** 全部／本機／雲端. Static, so there is nothing to switch off in E-Ink mode. */
@Composable
internal fun ShelfSourceTabs(
    selectedSource: ShelfSource,
    onSelect: (ShelfSource) -> Unit,
    modifier: Modifier = Modifier,
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(6.dp)
    Row(
        modifier = modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .then(if (eInk) Modifier.clip(shape).border(1.5.dp, Color.Black, shape) else Modifier),
    ) {
        ShelfSource.entries.forEach { source ->
            val isSelected = source == selectedSource
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .background(if (eInk && isSelected) Color.Black else Color.Transparent)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .semantics { selected = isSelected }
                    .clickable(role = Role.Tab) { onSelect(source) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = source.label,
                    fontSize = 13.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = when {
                        eInk -> if (isSelected) Color.White else Color.Black
                        isSelected -> cs.primary
                        else -> cs.onSurfaceVariant
                    },
                )
                if (!eInk) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(if (isSelected) 2.5.dp else 1.dp)
                            .background(if (isSelected) cs.primary else cs.outlineVariant)
                    )
                }
            }
        }
    }
}

/** What the cloud library is doing, or what went wrong. Shown under the cloud tab only. */
@Composable
internal fun CloudShelfStatusRow(
    state: CloudLibraryModel.State,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val text = state.busy ?: state.message ?: return
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    val isError = state.busy == null && state.isError
    Surface(
        color = if (eInk) Color.White else if (isError) cs.errorContainer else cs.surfaceContainerLow,
        contentColor = if (eInk) Color.Black else if (isError) cs.onErrorContainer else cs.onSurface,
        border = if (eInk) BorderStroke(if (isError) 2.dp else 1.25.dp, Color.Black) else null,
        shape = RoundedCornerShape(if (eInk) 6.dp else 10.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (isError && eInk) FontWeight.Bold else null,
                modifier = Modifier.weight(1f).padding(vertical = 6.dp),
            )
            if (isError) {
                OutlinedButton(
                    onClick = onRetry,
                    border = BorderStroke(if (eInk) 1.25.dp else 1.dp, if (eInk) Color.Black else cs.onErrorContainer),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = if (eInk) Color.Black else cs.onErrorContainer),
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Text("重試", fontSize = 12.sp)
                }
            }
        }
    }
}

/** Looks like the card of a local book. A click does nothing: there is no local copy to open. */
@Composable
internal fun CloudBookGridCard(
    book: CloudOnlyBook,
    enabled: Boolean,
    onRetrieve: () -> Unit,
    onDelete: () -> Unit,
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    CloudBookSurface(cornerRadius = 12, tonalElevation = 1.dp, enabled = enabled) { menuOpen, setMenuOpen ->
        Column {
            Box(modifier = Modifier.fillMaxWidth().aspectRatio(0.72f)) {
                ReadifyBookCoverFallback(
                    title = book.title,
                    author = book.author,
                    badgeLabel = book.format.label,
                    modifier = Modifier.fillMaxSize(),
                )
                Column(modifier = Modifier.align(Alignment.TopStart)) {
                    Surface(
                        color = if (eInk) Color.White else Color.Black.copy(alpha = 0.68f),
                        border = if (eInk) BorderStroke(1.25.dp, Color.Black) else null,
                        shape = RoundedCornerShape(bottomEnd = 8.dp),
                    ) {
                        Text(
                            text = book.format.label,
                            color = if (eInk) Color.Black else Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                    CloudBadge(book, Modifier.padding(start = 5.dp, top = 5.dp))
                }
                Box(modifier = Modifier.align(Alignment.TopEnd).padding(2.dp)) {
                    IconButton(
                        enabled = enabled,
                        onClick = { setMenuOpen(true) },
                        modifier = Modifier.size(30.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Surface(
                            color = if (eInk) Color.White else Color.Black.copy(alpha = 0.52f),
                            border = if (eInk) BorderStroke(1.25.dp, Color.Black) else null,
                            shape = CircleShape,
                        ) {
                            Icon(
                                Icons.Default.MoreVert,
                                contentDescription = "雲端書選單",
                                tint = if (eInk) Color.Black else Color.White,
                                modifier = Modifier.padding(3.dp).size(16.dp),
                            )
                        }
                    }
                    CloudBookDropdown(book, menuOpen, enabled, { setMenuOpen(false) }, onRetrieve, onDelete)
                }
                RetrieveStrip(
                    enabled = enabled && book.fileInCloud,
                    onClick = onRetrieve,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
            Column(
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = book.title,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 17.sp,
                )
                Text(
                    text = if (book.fileInCloud) book.author.ifBlank { "未知作者" } else CLOUD_FILE_MISSING,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = if (book.fileInCloud) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun CloudBookListRow(
    book: CloudOnlyBook,
    enabled: Boolean,
    onRetrieve: () -> Unit,
    onDelete: () -> Unit,
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    CloudBookSurface(cornerRadius = 10, tonalElevation = 0.dp, enabled = enabled) { menuOpen, setMenuOpen ->
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val thumbShape = RoundedCornerShape(if (eInk) 3.dp else 6.dp)
            ReadifyBookCoverFallback(
                title = book.title,
                badgeLabel = book.format.label,
                compact = true,
                modifier = Modifier
                    .width(45.dp)
                    .height(63.dp)
                    .clip(thumbShape)
                    .then(if (eInk) Modifier.border(1.25.dp, Color.Black, thumbShape) else Modifier),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = book.title,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CloudBadge(book)
                    Text(
                        text = cloudBookDetails(book),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            TextButton(
                enabled = enabled && book.fileInCloud,
                onClick = onRetrieve,
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) {
                Text("取回", fontWeight = FontWeight.Bold)
            }
            Box {
                IconButton(
                    enabled = enabled,
                    onClick = { setMenuOpen(true) },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(Icons.Default.MoreVert, contentDescription = "雲端書選單")
                }
                CloudBookDropdown(book, menuOpen, enabled, { setMenuOpen(false) }, onRetrieve, onDelete)
            }
        }
    }
}

/** Opens the menu the way local books do: right click or long press. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CloudBookSurface(
    cornerRadius: Int,
    tonalElevation: Dp,
    enabled: Boolean,
    content: @Composable (menuOpen: Boolean, setMenuOpen: (Boolean) -> Unit) -> Unit,
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    var menuOpen by remember { mutableStateOf(false) }
    var isHovered by remember { mutableStateOf(false) }
    val currentEnabled by rememberUpdatedState(enabled)
    val openMenu = remember { { if (currentEnabled) menuOpen = true } }
    val shape = RoundedCornerShape(if (eInk) 6.dp else cornerRadius.dp)
    Surface(
        shape = shape,
        color = if (eInk) Color.White else cs.surface,
        tonalElevation = if (eInk) 0.dp else tonalElevation,
        border = when {
            eInk -> BorderStroke(if (isHovered) 1.8.dp else 1.25.dp, Color.Black)
            isHovered -> BorderStroke(1.5.dp, cs.primary)
            else -> BorderStroke(1.dp, cs.outlineVariant)
        },
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .desktopCardMouseBehavior(onSecondaryClick = openMenu, onHoverChanged = { isHovered = it })
            .pointerHoverIcon(PointerIcon.Default)
            .combinedClickable(
                interactionSource = null,
                indication = null,
                onLongClickLabel = "雲端書選單",
                onLongClick = openMenu,
                onClick = {},
            ),
    ) {
        content(menuOpen) { menuOpen = it }
    }
}

@Composable
private fun CloudBookDropdown(
    book: CloudOnlyBook,
    expanded: Boolean,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onRetrieve: () -> Unit,
    onDelete: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            enabled = enabled && book.fileInCloud,
            leadingIcon = { Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(17.dp)) },
            text = { Text("取回") },
            onClick = { onDismiss(); onRetrieve() },
        )
        HorizontalDivider()
        DropdownMenuItem(
            enabled = enabled,
            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = cs.error, modifier = Modifier.size(17.dp)) },
            text = { Text("從雲端書庫刪除…", color = cs.error) },
            onClick = { onDismiss(); onDelete() },
        )
    }
}

@Composable
private fun CloudBadge(book: CloudOnlyBook, modifier: Modifier = Modifier) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    Surface(
        color = if (eInk) Color.White else cs.secondaryContainer,
        contentColor = if (eInk) Color.Black else cs.onSecondaryContainer,
        border = if (eInk) BorderStroke(1.25.dp, Color.Black) else null,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier,
    ) {
        Icon(
            imageVector = if (book.fileInCloud) Icons.Default.Cloud else Icons.Default.CloudOff,
            contentDescription = if (book.fileInCloud) "只存在雲端" else CLOUD_FILE_MISSING,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp).size(14.dp),
        )
    }
}

/** Lies over the bottom of the cover, so that a cloud card is as tall as a local one. */
@Composable
private fun RetrieveStrip(enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    val background = when {
        eInk -> if (enabled) Color.Black else Color.White
        enabled -> cs.primary
        else -> cs.surfaceContainerHighest
    }
    val foreground = when {
        eInk -> if (enabled) Color.White else Color(0xFF444444)
        enabled -> cs.onPrimary
        else -> cs.onSurfaceVariant
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(32.dp)
            .background(background)
            .then(if (eInk) Modifier.border(1.25.dp, Color.Black) else Modifier)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.CloudDownload, contentDescription = null, tint = foreground, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(5.dp))
        Text("取回", color = foreground, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun CloudShelfEmptyText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        textAlign = TextAlign.Center,
        modifier = modifier.padding(28.dp),
    )
}
