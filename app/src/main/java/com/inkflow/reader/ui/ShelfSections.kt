package com.inkflow.reader.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.model.ShelfCoverSize
import com.inkflow.reader.sync.CloudLibraryModel
import com.inkflow.reader.sync.CloudOnlyBook
import com.inkflow.reader.ui.theme.ReadifyBookCoverFallback
import com.inkflow.reader.ui.theme.ReadifyLinearProgress

/** The book the "閱讀" tab would open, one tap away. */
@Composable
internal fun ContinueReadingCard(
    book: BookItem,
    position: String,
    eInkMode: Boolean,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(if (eInkMode) 8.dp else 14.dp)
    Surface(
        color = if (eInkMode) Color.White else scheme.surfaceContainerLow,
        contentColor = if (eInkMode) Color.Black else scheme.onSurface,
        shape = shape,
        border = if (eInkMode) BorderStroke(1.5.dp, Color.Black) else BorderStroke(0.75.dp, scheme.outlineVariant),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(if (eInkMode) 1.25.dp else 0.75.dp, if (eInkMode) Color.Black else scheme.outlineVariant),
                modifier = Modifier.width(44.dp).height(62.dp),
            ) {
                BookCoverVisual(book = book, eInkMode = eInkMode, compact = true)
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = book.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = position,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (eInkMode) Color(0xFF222222) else scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                ReadifyLinearProgress(
                    progress = book.readingProgress.coerceIn(0.02f, 0.99f),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.width(12.dp))
            Button(
                onClick = onContinue,
                shape = if (eInkMode) RoundedCornerShape(6.dp) else ButtonDefaults.shape,
                colors = if (eInkMode) {
                    ButtonDefaults.buttonColors(containerColor = Color.Black, contentColor = Color.White)
                } else {
                    ButtonDefaults.buttonColors()
                },
            ) {
                Text("繼續")
            }
        }
    }
}

/** 全部／本機／雲端. Static, so there is nothing to switch off in E-Ink mode. */
@Composable
internal fun ShelfSourceTabs(
    selectedSource: ShelfSource,
    eInkMode: Boolean,
    onSelect: (ShelfSource) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(6.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (eInkMode) Modifier.clip(shape).border(1.5.dp, Color.Black, shape) else Modifier),
    ) {
        ShelfSource.entries.forEach { source ->
            val isSelected = source == selectedSource
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .background(if (eInkMode && isSelected) Color.Black else Color.Transparent)
                    .semantics { selected = isSelected }
                    .clickable(role = Role.Tab) { onSelect(source) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = source.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = when {
                        eInkMode -> if (isSelected) Color.White else Color.Black
                        isSelected -> scheme.primary
                        else -> scheme.onSurfaceVariant
                    },
                )
                if (!eInkMode) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(if (isSelected) 2.5.dp else 0.75.dp)
                            .background(if (isSelected) scheme.primary else scheme.outlineVariant)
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
    eInkMode: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val text = state.busy ?: state.message ?: return
    val scheme = MaterialTheme.colorScheme
    val isError = state.busy == null && state.isError
    Surface(
        color = if (eInkMode) Color.White else if (isError) scheme.errorContainer else scheme.surfaceContainerLow,
        contentColor = if (eInkMode) Color.Black else if (isError) scheme.onErrorContainer else scheme.onSurface,
        border = if (eInkMode) BorderStroke(if (isError) 2.dp else 1.25.dp, Color.Black) else null,
        shape = RoundedCornerShape(if (eInkMode) 6.dp else 10.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (isError && eInkMode) FontWeight.Bold else null,
                modifier = Modifier.weight(1f).padding(vertical = 6.dp),
            )
            if (isError) {
                OutlinedButton(
                    onClick = onRetry,
                    border = BorderStroke(if (eInkMode) 1.25.dp else 1.dp, if (eInkMode) Color.Black else scheme.onErrorContainer),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = if (eInkMode) Color.Black else scheme.onErrorContainer
                    ),
                ) {
                    Text("重試")
                }
            }
        }
    }
}

@Composable
internal fun CloudBookGridCard(
    book: CloudOnlyBook,
    coverSize: ShelfCoverSize,
    eInkMode: Boolean,
    enabled: Boolean,
    onRetrieve: () -> Unit,
    onDelete: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(shelfCoverCorner(coverSize))
    CloudBookLongPressMenu(enabled = enabled, onDelete = onDelete) { longPress ->
        Column(modifier = Modifier.fillMaxWidth().clip(shape).then(longPress)) {
            Surface(
                modifier = Modifier.fillMaxWidth().aspectRatio(0.70f),
                shape = shape,
                border = if (eInkMode) BorderStroke(1.25.dp, Color.Black) else BorderStroke(0.75.dp, scheme.outlineVariant),
                color = if (eInkMode) Color.White else scheme.surfaceContainer,
            ) {
                Box(Modifier.fillMaxSize()) {
                    ReadifyBookCoverFallback(
                        title = book.title,
                        author = book.author,
                        format = book.format,
                        eInkMode = eInkMode,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Surface(
                        color = if (eInkMode) Color.White else Color.Black.copy(alpha = 0.68f),
                        border = if (eInkMode) BorderStroke(1.dp, Color.Black) else null,
                        shape = RoundedCornerShape(bottomEnd = 7.dp),
                        modifier = Modifier.align(Alignment.TopStart),
                    ) {
                        Text(
                            text = book.format.label,
                            color = if (eInkMode) Color.Black else Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    CloudBadge(book, eInkMode, Modifier.align(Alignment.TopEnd).padding(5.dp))
                    RetrieveStrip(
                        enabled = enabled && book.fileInCloud,
                        eInkMode = eInkMode,
                        onClick = onRetrieve,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = book.title,
                style = shelfTitleStyle(coverSize),
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = if (eInkMode) Color.Black else scheme.onBackground,
            )
            Text(
                text = if (book.fileInCloud) book.author.ifBlank { "未知作者" } else CLOUD_FILE_MISSING,
                style = shelfAuthorStyle(coverSize),
                color = if (eInkMode) Color(0xFF222222) else scheme.onSurfaceVariant,
                maxLines = if (book.fileInCloud) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun CloudBookListRow(
    book: CloudOnlyBook,
    eInkMode: Boolean,
    enabled: Boolean,
    onRetrieve: () -> Unit,
    onDelete: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    CloudBookLongPressMenu(enabled = enabled, onDelete = onDelete) { longPress ->
        OutlinedCard(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).then(longPress),
            colors = CardDefaults.outlinedCardColors(containerColor = if (eInkMode) Color.White else scheme.surface),
            border = BorderStroke(if (eInkMode) 1.25.dp else 1.dp, if (eInkMode) Color.Black else scheme.outlineVariant),
        ) {
            Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    modifier = Modifier.width(48.dp).height(68.dp),
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(if (eInkMode) 1.25.dp else 0.75.dp, if (eInkMode) Color.Black else scheme.outlineVariant),
                ) {
                    ReadifyBookCoverFallback(
                        title = book.title,
                        author = book.author,
                        format = book.format,
                        eInkMode = eInkMode,
                        compact = true,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = book.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (eInkMode) Color.Black else scheme.onSurface,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = cloudBookDetails(book),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (eInkMode) Color(0xFF222222) else scheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                CloudBadge(book, eInkMode, Modifier.padding(start = 8.dp))
                TextButton(
                    enabled = enabled && book.fileInCloud,
                    onClick = onRetrieve,
                    colors = if (eInkMode) {
                        ButtonDefaults.textButtonColors(contentColor = Color.Black, disabledContentColor = Color(0xFF6B6B6B))
                    } else {
                        ButtonDefaults.textButtonColors()
                    },
                ) {
                    Text("取回", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/** A tap on a cloud book does nothing: there is no local copy to open. A long press offers to delete it. */
@Composable
private fun CloudBookLongPressMenu(
    enabled: Boolean,
    onDelete: () -> Unit,
    content: @Composable (longPress: Modifier) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    var expanded by remember { mutableStateOf(false) }
    val currentEnabled by rememberUpdatedState(enabled)
    val open = {
        if (currentEnabled) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            expanded = true
        }
    }
    Box {
        content(
            Modifier
                .pointerInput(Unit) { detectTapGestures(onLongPress = { open() }) }
                .semantics { onLongClick(label = "刪除") { open(); true } }
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                enabled = enabled,
                leadingIcon = {
                    Icon(Icons.Default.Delete, contentDescription = null, tint = scheme.error, modifier = Modifier.size(18.dp))
                },
                text = { Text("從雲端書庫刪除…", color = scheme.error) },
                onClick = {
                    expanded = false
                    onDelete()
                },
            )
        }
    }
}

@Composable
private fun CloudBadge(book: CloudOnlyBook, eInkMode: Boolean, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        color = if (eInkMode) Color.White else scheme.secondaryContainer,
        contentColor = if (eInkMode) Color.Black else scheme.onSecondaryContainer,
        border = if (eInkMode) BorderStroke(1.25.dp, Color.Black) else null,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier,
    ) {
        Icon(
            imageVector = if (book.fileInCloud) Icons.Default.Cloud else Icons.Default.CloudOff,
            contentDescription = if (book.fileInCloud) "只存在雲端" else CLOUD_FILE_MISSING,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 3.dp).size(15.dp),
        )
    }
}

/** Lies over the bottom of the cover, so that a cloud card is as tall as a local one. */
@Composable
private fun RetrieveStrip(enabled: Boolean, eInkMode: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val background = when {
        eInkMode -> if (enabled) Color.Black else Color.White
        enabled -> scheme.primary
        else -> scheme.surfaceContainerHighest
    }
    val foreground = when {
        eInkMode -> if (enabled) Color.White else Color(0xFF6B6B6B)
        enabled -> scheme.onPrimary
        else -> scheme.onSurfaceVariant
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
            .background(background)
            .then(if (eInkMode) Modifier.border(1.25.dp, Color.Black) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.CloudDownload, contentDescription = null, tint = foreground, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(5.dp))
        Text("取回", color = foreground, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun CloudShelfEmptyText(text: String, eInkMode: Boolean, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = if (eInkMode) Color.Black else MaterialTheme.colorScheme.onBackground,
        textAlign = TextAlign.Center,
        modifier = modifier.padding(28.dp),
    )
}
