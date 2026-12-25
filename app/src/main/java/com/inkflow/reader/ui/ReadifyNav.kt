package com.inkflow.reader.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.LibraryBooks
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inkflow.reader.model.BookItem

/**
 * Top-level tabs for Readify Plan A navigation skeleton (WP1).
 */
enum class TopTab(val label: String) {
    SHELF("書架"),
    READING("閱讀"),
    STUDY("書房"),
}

/**
 * Picks the most recently read, unfinished book that the user has actually started reading.
 * Returns null if none match (empty state should be shown without error).
 */
fun findLatestUnfinishedBook(books: List<BookItem>): BookItem? {
    return books
        .asSequence()
        .filter { it.hasStartedReading && !it.isMarkedOrFinishedRead }
        .maxWithOrNull(compareBy<BookItem>({ it.lastReadTime }, { it.addedTime }, { it.id }))
}

/**
 * Returns true when any full-screen overlay flag is active (hiding top-level tabs and bottom nav).
 */
fun hasActiveOverlay(
    showCloudSync: Boolean,
    hasActiveOnlineReader: Boolean,
    hasActiveOnlineWork: Boolean,
    hasActiveBrowseSource: Boolean,
    showExtensionsHub: Boolean,
    hasActiveBook: Boolean,
): Boolean {
    return showCloudSync ||
        hasActiveOnlineReader ||
        hasActiveOnlineWork ||
        hasActiveBrowseSource ||
        showExtensionsHub ||
        hasActiveBook
}

/**
 * Resolves the root route key matching MainActivity's existing flag precedence plus top-level tabs.
 */
fun resolveActiveRoute(
    showCloudSync: Boolean,
    hasActiveOnlineReader: Boolean,
    hasActiveOnlineWork: Boolean,
    hasActiveBrowseSource: Boolean,
    showExtensionsHub: Boolean,
    hasActiveBook: Boolean,
    topTab: TopTab,
): String {
    return when {
        showCloudSync -> "cloud_sync"
        hasActiveOnlineReader -> "online_reader"
        hasActiveOnlineWork -> "online_work"
        hasActiveBrowseSource -> "source_browse"
        showExtensionsHub -> "extensions_hub"
        hasActiveBook -> "local_reader"
        topTab == TopTab.STUDY -> "study"
        topTab == TopTab.READING -> "reading_empty"
        else -> "bookshelf"
    }
}

/**
 * Root back-press target when no overlay is active:
 * STUDY / READING -> SHELF; SHELF -> null (default system back behavior).
 */
fun resolveBackTargetOnRoot(topTab: TopTab): TopTab? {
    return when (topTab) {
        TopTab.SHELF -> null
        TopTab.READING, TopTab.STUDY -> TopTab.SHELF
    }
}

private fun TopTab.icon(): ImageVector = when (this) {
    TopTab.SHELF -> Icons.Default.LibraryBooks
    TopTab.READING -> Icons.AutoMirrored.Filled.MenuBook
    TopTab.STUDY -> Icons.Default.Tune
}

/**
 * Static, zero-animation three-item bottom navigation bar for Plan A skeleton.
 * Uses high-contrast black/white framing in E-Ink mode and solid surface colors otherwise.
 */
@Composable
fun ReadifyBottomNavBar(
    selectedTab: TopTab,
    eInkMode: Boolean,
    onSelectTab: (TopTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val barBg = if (eInkMode) Color.White else scheme.surfaceContainerLow
    val dividerColor = if (eInkMode) Color.Black else scheme.outlineVariant
    val dividerThickness = if (eInkMode) 1.5.dp else 0.75.dp

    Surface(
        color = barBg,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(thickness = dividerThickness, color = dividerColor)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TopTab.entries.forEach { tab ->
                    val isSelected = tab == selectedTab
                    val pillShape = RoundedCornerShape(if (eInkMode) 6.dp else 12.dp)
                    val itemBg = when {
                        eInkMode && isSelected -> Color.Black
                        eInkMode -> Color.White
                        isSelected -> scheme.primaryContainer
                        else -> Color.Transparent
                    }
                    val itemFg = when {
                        eInkMode && isSelected -> Color.White
                        eInkMode -> Color.Black
                        isSelected -> scheme.onPrimaryContainer
                        else -> scheme.onSurfaceVariant
                    }
                    val itemBorder = if (eInkMode && isSelected) {
                        BorderStroke(1.25.dp, Color.Black)
                    } else {
                        null
                    }
                    Surface(
                        color = itemBg,
                        shape = pillShape,
                        border = itemBorder,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp)
                            .clip(pillShape)
                            .semantics { selected = isSelected }
                            .clickable(role = Role.Tab) { onSelectTab(tab) },
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp, horizontal = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Icon(
                                imageVector = tab.icon(),
                                contentDescription = null,
                                tint = itemFg,
                                modifier = Modifier.size(22.dp),
                            )
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = itemFg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Clean empty state shown when the user selects the "閱讀" tab while no unfinished book exists.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadingEmptyTabScreen(
    eInkMode: Boolean,
    onGoToShelf: () -> Unit,
    syncStatusStrip: (@Composable () -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val bgColor = if (eInkMode) Color.White else scheme.background
    val fgColor = if (eInkMode) Color.Black else scheme.onBackground
    val subFgColor = if (eInkMode) Color(0xFF222222) else scheme.onSurfaceVariant

    Scaffold(
        containerColor = bgColor,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = bgColor,
                    titleContentColor = fgColor,
                ),
                title = {
                    Text(
                        text = "閱讀",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            syncStatusStrip?.invoke()
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    color = if (eInkMode) Color.White else scheme.surfaceContainerLow,
                    border = if (eInkMode) {
                        BorderStroke(1.5.dp, Color.Black)
                    } else {
                        BorderStroke(1.dp, scheme.outlineVariant)
                    },
                    shape = RoundedCornerShape(if (eInkMode) 8.dp else 16.dp),
                    modifier = Modifier
                        .widthIn(max = 420.dp)
                        .fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.MenuBook,
                            contentDescription = null,
                            tint = fgColor,
                            modifier = Modifier.size(40.dp),
                        )
                        Text(
                            text = "目前沒有正在閱讀的書籍",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = fgColor,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = "先到書架挑一本書開始閱讀，之後點按「閱讀」分頁即可直接回到最近一次閱讀的書籍。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = subFgColor,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(4.dp))
                        Button(
                            onClick = onGoToShelf,
                            colors = if (eInkMode) {
                                ButtonDefaults.buttonColors(
                                    containerColor = Color.Black,
                                    contentColor = Color.White,
                                )
                            } else {
                                ButtonDefaults.buttonColors()
                            },
                        ) {
                            Text("前往書架")
                        }
                    }
                }
            }
        }
    }
}
