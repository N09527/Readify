package com.inkflow.reader.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.LibraryBooks
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkflow.reader.extensions.DesktopCatalogueSource
import com.inkflow.reader.extensions.OnlineChapterRecord
import com.inkflow.reader.extensions.OnlineWorkRecord
import com.inkflow.reader.model.BookContentType
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.model.ReaderSettings

/**
 * Top-level tabs for Readify Plan A Desktop navigation skeleton (DP1).
 */
enum class DesktopTopTab(val label: String) {
    SHELF("書架"),
    READING("閱讀"),
    STUDY("書房"),
}

/**
 * Unified desktop route hierarchy: fullscreen overlay routes plus the three top-level tabs.
 */
internal sealed interface DesktopTopRoute {
    // Fullscreen overlay routes (cover top-level tabs when active; exiting returns to previous tab).
    data class OnlineReader(
        val work: OnlineWorkRecord,
        val chapter: OnlineChapterRecord,
        val initialPage: Int,
    ) : DesktopTopRoute

    data class LocalVisualReader(val book: BookItem) : DesktopTopRoute
    data class LocalTextReader(val book: BookItem) : DesktopTopRoute
    data class OnlineWorkDetail(val work: OnlineWorkRecord) : DesktopTopRoute
    data class BrowseSource(val source: DesktopCatalogueSource) : DesktopTopRoute
    data object ExtensionsHub : DesktopTopRoute
    data object CloudSync : DesktopTopRoute

    // Three top-level tabs (Plan A DP1).
    data object Bookshelf : DesktopTopRoute
    data object ReadingEmpty : DesktopTopRoute
    data object Study : DesktopTopRoute
}

/**
 * Picks the most recently read, unfinished book that the user has actually started reading.
 * Returns null if none match (empty state should be shown without error or auto-import).
 * Mirrors Android WP1 `findLatestUnfinishedBook`.
 */
fun findLatestUnfinishedBook(books: List<BookItem>): BookItem? {
    return books
        .asSequence()
        .filter { it.hasStartedReading && !it.isMarkedOrFinishedRead }
        .maxWithOrNull(compareBy<BookItem>({ it.lastReadTime }, { it.addedTime }, { it.id }))
}

/**
 * Returns true when any fullscreen overlay flag is active (hiding the top-level tab navigation bar).
 */
fun hasActiveDesktopOverlay(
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
 * Resolves the active [DesktopTopRoute] with `showCloudSync` given highest precedence so opening
 * sync settings from inside any reader or overlay presents CloudSync cleanly and returns on exit.
 */
internal fun resolveDesktopRoute(
    showCloudSync: Boolean,
    activeOnlineReader: Triple<OnlineWorkRecord, OnlineChapterRecord, Int>?,
    activeBook: BookItem?,
    settings: ReaderSettings,
    activeOnlineWork: OnlineWorkRecord?,
    activeBrowseSource: DesktopCatalogueSource?,
    showExtensionsHub: Boolean,
    topTab: DesktopTopTab,
): DesktopTopRoute {
    return when {
        showCloudSync -> DesktopTopRoute.CloudSync
        activeOnlineReader != null -> DesktopTopRoute.OnlineReader(
            activeOnlineReader.first,
            activeOnlineReader.second,
            activeOnlineReader.third,
        )
        activeBook != null -> {
            val isVisualComicOrPdf = when (activeBook.format) {
                BookFormat.CBZ, BookFormat.CBR, BookFormat.ZIP -> true
                BookFormat.PDF -> !settings.pdfReflowMode
                BookFormat.EPUB, BookFormat.MOBI, BookFormat.AZW3 -> activeBook.contentType == BookContentType.COMIC
                else -> false
            }
            if (isVisualComicOrPdf) {
                DesktopTopRoute.LocalVisualReader(activeBook)
            } else {
                DesktopTopRoute.LocalTextReader(activeBook)
            }
        }
        activeOnlineWork != null -> DesktopTopRoute.OnlineWorkDetail(activeOnlineWork)
        activeBrowseSource != null -> DesktopTopRoute.BrowseSource(activeBrowseSource)
        showExtensionsHub -> DesktopTopRoute.ExtensionsHub
        topTab == DesktopTopTab.STUDY -> DesktopTopRoute.Study
        topTab == DesktopTopTab.READING -> DesktopTopRoute.ReadingEmpty
        else -> DesktopTopRoute.Bookshelf
    }
}

/**
 * True for immersive reader routes where window-level top chrome and SyncStatusStrip must be hidden.
 */
internal fun isDesktopReaderRoute(route: DesktopTopRoute): Boolean {
    return route is DesktopTopRoute.OnlineReader ||
        route is DesktopTopRoute.LocalVisualReader ||
        route is DesktopTopRoute.LocalTextReader
}

/**
 * True when the window-level top navigation bar should be visible (only on the three top-level tabs).
 */
internal fun isDesktopTopNavVisible(
    showCloudSync: Boolean,
    hasActiveOnlineReader: Boolean,
    hasActiveOnlineWork: Boolean,
    hasActiveBrowseSource: Boolean,
    showExtensionsHub: Boolean,
    hasActiveBook: Boolean,
): Boolean = !hasActiveDesktopOverlay(
    showCloudSync = showCloudSync,
    hasActiveOnlineReader = hasActiveOnlineReader,
    hasActiveOnlineWork = hasActiveOnlineWork,
    hasActiveBrowseSource = hasActiveBrowseSource,
    showExtensionsHub = showExtensionsHub,
    hasActiveBook = hasActiveBook,
)

/**
 * Back target on top-level tabs when no overlay is active:
 * STUDY / READING -> SHELF; SHELF -> null.
 */
fun resolveDesktopBackTargetOnRoot(topTab: DesktopTopTab): DesktopTopTab? {
    return when (topTab) {
        DesktopTopTab.SHELF -> null
        DesktopTopTab.READING, DesktopTopTab.STUDY -> DesktopTopTab.SHELF
    }
}

/**
 * Priority action for global desktop back navigation (Esc / Alt+Left).
 */
internal enum class DesktopBackAction {
    CLOSE_CLOUD_SYNC,
    CLOSE_ONLINE_READER,
    CLOSE_LOCAL_READER,
    CLOSE_ONLINE_WORK,
    CLOSE_BROWSE_SOURCE,
    CLOSE_EXTENSIONS_HUB,
    RETURN_TO_SHELF_TAB,
    NAVIGATE_FOLDER_UP,
    NONE,
}

internal fun resolveDesktopBackAction(
    showCloudSync: Boolean,
    hasActiveOnlineReader: Boolean,
    hasActiveBook: Boolean,
    hasActiveOnlineWork: Boolean,
    hasActiveBrowseSource: Boolean,
    showExtensionsHub: Boolean,
    topTab: DesktopTopTab,
    currentBookshelfFolder: String,
): DesktopBackAction {
    return when {
        showCloudSync -> DesktopBackAction.CLOSE_CLOUD_SYNC
        hasActiveOnlineReader -> DesktopBackAction.CLOSE_ONLINE_READER
        hasActiveBook -> DesktopBackAction.CLOSE_LOCAL_READER
        hasActiveOnlineWork -> DesktopBackAction.CLOSE_ONLINE_WORK
        hasActiveBrowseSource -> DesktopBackAction.CLOSE_BROWSE_SOURCE
        showExtensionsHub -> DesktopBackAction.CLOSE_EXTENSIONS_HUB
        topTab != DesktopTopTab.SHELF -> DesktopBackAction.RETURN_TO_SHELF_TAB
        currentBookshelfFolder.isNotEmpty() -> DesktopBackAction.NAVIGATE_FOLDER_UP
        else -> DesktopBackAction.NONE
    }
}

private fun DesktopTopTab.icon(): ImageVector = when (this) {
    DesktopTopTab.SHELF -> Icons.Default.LibraryBooks
    DesktopTopTab.READING -> Icons.AutoMirrored.Filled.MenuBook
    DesktopTopTab.STUDY -> Icons.Default.Tune
}

/**
 * Desktop top navigation bar for the three Plan A tabs (書架 / 閱讀 / 書房).
 * Intentionally avoids mobile bottom navigation and avoids stacking a second left rail beside
 * BookshelfScreen's existing 216dp desktop sidebar. Adapts down to 280dp narrow windows.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DesktopTopNavBar(
    selectedTab: DesktopTopTab,
    latestUnfinishedTitle: String?,
    onSelectTab: (DesktopTopTab) -> Unit,
    modifier: Modifier = Modifier,
    eInkMode: Boolean = LocalEInkMode.current,
) {
    val scheme = MaterialTheme.colorScheme
    val barBg = if (eInkMode) Color.White else scheme.surfaceContainerLow
    val dividerColor = if (eInkMode) Color.Black else scheme.outlineVariant
    val dividerThickness = if (eInkMode) 1.25.dp else 0.75.dp

    Surface(
        color = barBg,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val isWide = maxWidth >= 860.dp
            val isUltraNarrow = maxWidth < 380.dp

            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = when {
                                isUltraNarrow -> 6.dp
                                isWide -> 16.dp
                                else -> 10.dp
                            },
                            vertical = 6.dp,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = if (isWide) Arrangement.spacedBy(12.dp) else Arrangement.spacedBy(6.dp),
                ) {
                    if (isWide) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(end = 6.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(if (eInkMode) 4.dp else 7.dp),
                                color = if (eInkMode) Color.Black else scheme.primary,
                                modifier = Modifier.size(24.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.MenuBook,
                                        contentDescription = null,
                                        tint = if (eInkMode) Color.White else scheme.onPrimary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                            Text(
                                text = "Readify",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (eInkMode) Color.Black else scheme.onSurface,
                                maxLines = 1,
                            )
                        }
                    }

                    DesktopTopTab.entries.forEach { tab ->
                        val isSelected = tab == selectedTab
                        val pillShape = RoundedCornerShape(if (eInkMode) 5.dp else 9.dp)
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
                        val itemBorder = if (eInkMode) {
                            BorderStroke(if (isSelected) 1.5.dp else 1.25.dp, Color.Black)
                        } else {
                            null
                        }
                        val tooltipText = when (tab) {
                            DesktopTopTab.SHELF -> "瀏覽書架與分類"
                            DesktopTopTab.READING -> if (!latestUnfinishedTitle.isNullOrBlank()) {
                                "繼續閱讀：$latestUnfinishedTitle"
                            } else {
                                "目前沒有進行中的書籍"
                            }
                            DesktopTopTab.STUDY -> "書房（同步、雲端、備份、偏好與擴充）"
                        }

                        val tabPill: @Composable () -> Unit = {
                            Surface(
                                color = itemBg,
                                shape = pillShape,
                                border = itemBorder,
                                modifier = Modifier
                                    .then(if (isWide) Modifier.widthIn(min = 96.dp) else Modifier.fillMaxWidth())
                                    .clip(pillShape)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .semantics { selected = isSelected }
                                    .clickable(role = Role.Tab) { onSelectTab(tab) },
                            ) {
                                Row(
                                    modifier = Modifier.padding(
                                        horizontal = when {
                                            isUltraNarrow -> 6.dp
                                            isWide -> 14.dp
                                            else -> 10.dp
                                        },
                                        vertical = 6.dp,
                                    ),
                                    horizontalArrangement = Arrangement.spacedBy(
                                        if (isUltraNarrow) 4.dp else 6.dp,
                                        Alignment.CenterHorizontally,
                                    ),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = tab.icon(),
                                        contentDescription = null,
                                        tint = itemFg,
                                        modifier = Modifier.size(if (isUltraNarrow) 15.dp else 17.dp),
                                    )
                                    Text(
                                        text = tab.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontSize = if (isUltraNarrow) 12.sp else 13.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = itemFg,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        TooltipArea(
                            tooltip = {
                                Surface(
                                    color = if (eInkMode) Color.White else scheme.inverseSurface,
                                    contentColor = if (eInkMode) Color.Black else scheme.inverseOnSurface,
                                    shape = RoundedCornerShape(if (eInkMode) 4.dp else 6.dp),
                                    shadowElevation = if (eInkMode) 0.dp else 4.dp,
                                    border = if (eInkMode) BorderStroke(1.25.dp, Color.Black) else null,
                                ) {
                                    Text(
                                        text = tooltipText,
                                        fontSize = 11.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 320.dp).padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            },
                            delayMillis = if (eInkMode) 150 else 420,
                            modifier = if (isWide) Modifier else Modifier.weight(1f),
                        ) {
                            tabPill()
                        }
                    }

                    if (isWide) {
                        Spacer(Modifier.weight(1f))
                    }
                }
                HorizontalDivider(thickness = dividerThickness, color = dividerColor)
            }
        }
    }
}

/**
 * Clean empty state shown when the user selects the "閱讀" tab while no unfinished book exists.
 * Never throws or auto-imports. Mirrors Android WP1 `ReadingEmptyTabScreen`.
 */
@Composable
fun DesktopReadingEmptyTabScreen(
    onGoToShelf: () -> Unit,
    modifier: Modifier = Modifier,
    eInkMode: Boolean = LocalEInkMode.current,
) {
    val scheme = MaterialTheme.colorScheme
    val bgColor = if (eInkMode) Color.White else scheme.background
    val fgColor = if (eInkMode) Color.Black else scheme.onBackground
    val subFgColor = if (eInkMode) Color(0xFF222222) else scheme.onSurfaceVariant

    Surface(
        color = bgColor,
        modifier = modifier.fillMaxSize(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                color = if (eInkMode) Color.White else scheme.surfaceContainerLow,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                border = if (eInkMode) {
                    BorderStroke(1.5.dp, Color.Black)
                } else {
                    BorderStroke(1.dp, scheme.outlineVariant)
                },
                shape = RoundedCornerShape(if (eInkMode) 6.dp else 16.dp),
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
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Text("前往書架")
                    }
                }
            }
        }
    }
}
