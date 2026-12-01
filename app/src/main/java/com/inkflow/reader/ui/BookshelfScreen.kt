package com.inkflow.reader.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inkflow.reader.model.AppThemeMode
import com.inkflow.reader.model.BookContentType
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.model.FolderPaths
import com.inkflow.reader.model.ReadStatusFilter
import com.inkflow.reader.model.ShelfCoverSize
import com.inkflow.reader.model.ShelfSortField
import com.inkflow.reader.parser.NaturalSort
import kotlinx.coroutines.delay
import java.io.File

private data class ShelfFolderEntry(
    val path: String,
    val name: String,
    val totalBooksCount: Int,
    val matchingBooksCount: Int,
    val directSubfolderCount: Int,
    val previewBooks: List<BookItem>,
    val allFinishedRead: Boolean,
    val latestAddedTime: Long
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookshelfScreen(
    books: List<BookItem>,
    savedFolders: Set<String>,
    currentFolderPath: String,
    onCurrentFolderChange: (String) -> Unit,
    appThemeMode: AppThemeMode,
    eInkMode: Boolean,
    sortField: ShelfSortField,
    sortAscending: Boolean,
    coverSize: ShelfCoverSize,
    isImporting: Boolean,
    importStatusMessage: String?,
    onDismissStatus: () -> Unit,
    onImportFilesClick: () -> Unit,
    onImportFolderClick: () -> Unit,
    onOpenExtensions: () -> Unit,
    onOpenBook: (BookItem) -> Unit,
    onDeleteBook: (BookItem) -> Unit,
    onBatchDeleteBooks: (Set<String>) -> Unit,
    onUpdateBookTags: (BookItem, List<String>) -> Unit,
    onBatchAddTags: (Set<String>, List<String>) -> Unit,
    onBatchRemoveTags: (Set<String>, List<String>) -> Unit,
    onCreateFolder: (String) -> Unit,
    onMoveBooksToFolder: (Set<String>, String) -> Unit,
    onRenameFolder: (String, String) -> Unit,
    onMoveFolder: (String, String) -> Unit,
    onDeleteFolder: (String, Boolean) -> Unit,
    onSetBookReadStatus: (BookItem, Boolean) -> Unit,
    onBatchSetReadStatus: (Set<String>, Boolean) -> Unit,
    onUpdateBookContentType: (BookItem, BookContentType) -> Unit,
    onSortChange: (ShelfSortField, Boolean) -> Unit,
    onCoverSizeChange: (ShelfCoverSize) -> Unit,
    onAppThemeChange: (AppThemeMode, Boolean) -> Unit,
    onOpenCloudSync: () -> Unit
) {
    var isGridView by remember { mutableStateOf(true) }
    val haptic = LocalHapticFeedback.current
    val currentCoverSizeState = rememberUpdatedState(coverSize)
    val currentOnCoverSizeChange = rememberUpdatedState(onCoverSizeChange)

    val normalizedCurrentFolder = remember(currentFolderPath) {
        FolderPaths.normalize(currentFolderPath)
    }

    // Separate, orthogonal filters: Read Status vs Multi-Tags vs Search Query
    var selectedStatus by remember { mutableStateOf(ReadStatusFilter.ALL) }
    var selectedTags by remember { mutableStateOf<Set<String>>(emptySet()) }
    var isSearchActive by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showSortMenu by remember { mutableStateOf(false) }
    var showThemeMenu by remember { mutableStateOf(false) }
    var showViewMenu by remember { mutableStateOf(false) }
    var zoomToastText by remember { mutableStateOf<String?>(null) }
    var zoomToastTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(zoomToastTick) {
        if (zoomToastTick > 0) {
            delay(1300L)
            zoomToastText = null
        }
    }

    var editingBook by remember { mutableStateOf<BookItem?>(null) }
    var movingBookIdsTarget by remember { mutableStateOf<Set<String>?>(null) }

    var createFolderParentTarget by remember { mutableStateOf<String?>(null) }
    var managingFolderPath by remember { mutableStateOf<String?>(null) }
    var renamingFolderPath by remember { mutableStateOf<String?>(null) }
    var movingFolderSourcePath by remember { mutableStateOf<String?>(null) }
    var confirmHardDeleteFolderPath by remember { mutableStateOf<String?>(null) }

    var isSelectionMode by remember { mutableStateOf(false) }
    var selectedBookIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBatchTagDialog by remember { mutableStateOf(false) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }

    var showImportSheet by remember { mutableStateOf(false) }

    val allFolderPaths = remember(books, savedFolders) {
        (
            savedFolders.flatMap { FolderPaths.ancestorsAndSelf(it) } +
                books.flatMap { FolderPaths.ancestorsAndSelf(it.folderPath) }
            )
            .distinct()
            .sortedWith(NaturalSort.COMPARATOR)
    }

    LaunchedEffect(allFolderPaths, normalizedCurrentFolder) {
        if (normalizedCurrentFolder.isNotEmpty() && normalizedCurrentFolder !in allFolderPaths.toSet()) {
            var candidate = FolderPaths.parentOf(normalizedCurrentFolder)
            val knownSet = allFolderPaths.toSet()
            while (candidate.isNotEmpty() && candidate !in knownSet) {
                candidate = FolderPaths.parentOf(candidate)
            }
            onCurrentFolderChange(candidate)
        }
    }

    val allAvailableTags = remember(books) {
        books.flatMap { it.tags }
            .map { it.trim() }
            .filter { it.isNotBlank() && it != "未分類" }
            .distinct()
            .sortedWith(NaturalSort.COMPARATOR)
    }

    // Prune any selected tag that no longer exists on any book
    LaunchedEffect(allAvailableTags) {
        val validTags = allAvailableTags.toSet()
        val pruned = selectedTags.intersect(validTags)
        if (pruned != selectedTags) selectedTags = pruned
    }

    LaunchedEffect(books) {
        val validIds = books.map { it.id }.toSet()
        val pruned = selectedBookIds.intersect(validIds)
        if (pruned != selectedBookIds) selectedBookIds = pruned
        if (books.isEmpty()) isSelectionMode = false
    }

    BackHandler(enabled = isSelectionMode || isSearchActive || normalizedCurrentFolder.isNotEmpty()) {
        when {
            isSelectionMode -> {
                isSelectionMode = false
                selectedBookIds = emptySet()
            }
            isSearchActive -> {
                isSearchActive = false
                searchQuery = ""
            }
            normalizedCurrentFolder.isNotEmpty() -> {
                onCurrentFolderChange(FolderPaths.parentOf(normalizedCurrentFolder))
            }
        }
    }

    val filteredBooksAllLevels = remember(books, selectedStatus, selectedTags, searchQuery, sortField, sortAscending) {
        val q = searchQuery.trim()
        val filtered = books.filter { book ->
            val statusMatches = when (selectedStatus) {
                ReadStatusFilter.ALL -> true
                ReadStatusFilter.UNREAD -> book.isUnread
                ReadStatusFilter.READING -> book.isInProgress
                ReadStatusFilter.FINISHED -> book.isMarkedOrFinishedRead
            }
            val tagsMatch = selectedTags.isEmpty() || selectedTags.all { tag -> tag in book.tags }
            val queryMatches = q.isEmpty() ||
                book.title.contains(q, ignoreCase = true) ||
                book.author.contains(q, ignoreCase = true) ||
                FolderPaths.nameOf(book.folderPath).contains(q, ignoreCase = true)
            statusMatches && tagsMatch && queryMatches
        }

        val comparator = Comparator<BookItem> { a, b ->
            val aRead = a.isMarkedOrFinishedRead
            val bRead = b.isMarkedOrFinishedRead
            if (aRead != bRead) {
                return@Comparator if (aRead) 1 else -1
            }

            val primary = when (sortField) {
                ShelfSortField.ADDED_TIME -> a.addedTime.compareTo(b.addedTime)
                ShelfSortField.TITLE -> NaturalSort.compareNatural(a.title.lowercase(), b.title.lowercase())
                ShelfSortField.AUTHOR -> {
                    val c = NaturalSort.compareNatural(a.author.lowercase(), b.author.lowercase())
                    if (c != 0) c else NaturalSort.compareNatural(a.title.lowercase(), b.title.lowercase())
                }
            }
            val ordered = if (sortAscending) primary else -primary
            if (ordered != 0) ordered else a.id.compareTo(b.id)
        }
        filtered.sortedWith(comparator)
    }

    val hasActiveBookFilter = selectedStatus != ReadStatusFilter.ALL || selectedTags.isNotEmpty()
    val trimmedQuery = searchQuery.trim()

    val visibleFolders = remember(
        allFolderPaths,
        books,
        filteredBooksAllLevels,
        normalizedCurrentFolder,
        hasActiveBookFilter,
        trimmedQuery,
        sortField,
        sortAscending
    ) {
        val candidateFolders = if (trimmedQuery.isEmpty()) {
            allFolderPaths.filter { FolderPaths.parentOf(it) == normalizedCurrentFolder }
        } else {
            allFolderPaths.filter { path ->
                FolderPaths.isStrictDescendant(path, normalizedCurrentFolder) &&
                    FolderPaths.nameOf(path).contains(trimmedQuery, ignoreCase = true)
            }
        }

        val entries = candidateFolders.mapNotNull { folderPath ->
            val descendantBooks = books.filter { FolderPaths.isInsideOrEqual(it.folderPath, folderPath) }
            val matchingBooks = filteredBooksAllLevels.filter { FolderPaths.isInsideOrEqual(it.folderPath, folderPath) }
            if (hasActiveBookFilter && matchingBooks.isEmpty()) {
                return@mapNotNull null
            }
            val directSubfolders = allFolderPaths.count { FolderPaths.parentOf(it) == folderPath }
            val previewSource = if (matchingBooks.isNotEmpty()) matchingBooks else descendantBooks
            val previewWithCovers = previewSource.filter { !it.coverPath.isNullOrBlank() }
            val previews = (previewWithCovers + previewSource.filter { it.coverPath.isNullOrBlank() }).take(4)
            val allRead = descendantBooks.isNotEmpty() && descendantBooks.all { it.isMarkedOrFinishedRead }
            val latestAdded = descendantBooks.maxOfOrNull { it.addedTime } ?: 0L
            ShelfFolderEntry(
                path = folderPath,
                name = FolderPaths.nameOf(folderPath),
                totalBooksCount = descendantBooks.size,
                matchingBooksCount = matchingBooks.size,
                directSubfolderCount = directSubfolders,
                previewBooks = previews,
                allFinishedRead = allRead,
                latestAddedTime = latestAdded
            )
        }

        val folderComparator = Comparator<ShelfFolderEntry> { a, b ->
            if (a.allFinishedRead != b.allFinishedRead) {
                return@Comparator if (a.allFinishedRead) 1 else -1
            }
            val primary = when (sortField) {
                ShelfSortField.ADDED_TIME -> a.latestAddedTime.compareTo(b.latestAddedTime)
                ShelfSortField.TITLE, ShelfSortField.AUTHOR ->
                    NaturalSort.compareNatural(a.name.lowercase(), b.name.lowercase())
            }
            val ordered = if (sortAscending) primary else -primary
            if (ordered != 0) ordered else NaturalSort.compareNatural(a.path.lowercase(), b.path.lowercase())
        }
        entries.sortedWith(folderComparator)
    }

    val visibleBooks = remember(filteredBooksAllLevels, normalizedCurrentFolder, trimmedQuery) {
        if (trimmedQuery.isEmpty()) {
            filteredBooksAllLevels.filter { FolderPaths.normalize(it.folderPath) == normalizedCurrentFolder }
        } else {
            filteredBooksAllLevels.filter { FolderPaths.isInsideOrEqual(it.folderPath, normalizedCurrentFolder) }
        }
    }

    val allVisibleSelected = remember(visibleBooks, selectedBookIds) {
        visibleBooks.isNotEmpty() && visibleBooks.all { it.id in selectedBookIds }
    }

    fun toggleBookSelection(bookId: String) {
        selectedBookIds = if (bookId in selectedBookIds) {
            selectedBookIds - bookId
        } else {
            selectedBookIds + bookId
        }
    }

    fun exitSelectionMode() {
        isSelectionMode = false
        selectedBookIds = emptySet()
    }

    val bgColor = if (eInkMode) Color.White else MaterialTheme.colorScheme.background
    val textColor = if (eInkMode) Color.Black else MaterialTheme.colorScheme.onBackground
    val sortArrow = if (sortAscending) "↑" else "↓"

    Scaffold(
        containerColor = bgColor,
        topBar = {
            if (isSelectionMode) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = if (eInkMode) Color(0xFFEEEEEE) else MaterialTheme.colorScheme.secondaryContainer,
                        titleContentColor = textColor,
                        navigationIconContentColor = textColor,
                        actionIconContentColor = textColor
                    ),
                    navigationIcon = {
                        IconButton(onClick = { exitSelectionMode() }) {
                            Icon(Icons.Default.Close, contentDescription = "結束多選")
                        }
                    },
                    title = {
                        Text(
                            text = "已選取 ${selectedBookIds.size} 本",
                            fontWeight = FontWeight.Bold
                        )
                    },
                    actions = {
                        TextButton(
                            onClick = {
                                val visibleIds = visibleBooks.map { it.id }.toSet()
                                selectedBookIds = if (allVisibleSelected) {
                                    selectedBookIds - visibleIds
                                } else {
                                    selectedBookIds + visibleIds
                                }
                            }
                        ) {
                            Text(
                                text = if (allVisibleSelected) "取消全選" else "全選本層",
                                color = textColor,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                )
            } else {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = bgColor,
                        titleContentColor = textColor,
                        actionIconContentColor = textColor
                    ),
                    title = {
                        Column {
                            Text("Readify 書架", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val countText = if (normalizedCurrentFolder.isNotEmpty()) {
                                "📁 ${FolderPaths.nameOf(normalizedCurrentFolder)} · ${visibleBooks.size} 本"
                            } else if (filteredBooksAllLevels.size != books.size) {
                                "${filteredBooksAllLevels.size}/${books.size} 本"
                            } else {
                                "${books.size} 本"
                            }
                            val themeSuffix = when {
                                eInkMode -> " · 電子紙"
                                appThemeMode != AppThemeMode.SYSTEM -> " · ${appThemeMode.label}"
                                else -> ""
                            }
                            Text(
                                text = "$countText · ${sortField.label}$sortArrow$themeSuffix",
                                style = MaterialTheme.typography.labelSmall,
                                color = textColor.copy(alpha = 0.65f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = {
                            if (isSearchActive) {
                                isSearchActive = false
                                searchQuery = ""
                            } else {
                                isSearchActive = true
                            }
                        }) {
                            Icon(
                                imageVector = if (isSearchActive) Icons.Default.SearchOff else Icons.Default.Search,
                                contentDescription = "搜尋書名或作者"
                            )
                        }
                        Box {
                            IconButton(onClick = { showSortMenu = true }) {
                                Icon(Icons.Default.Sort, contentDescription = "排序方式")
                            }
                            DropdownMenu(
                                expanded = showSortMenu,
                                onDismissRequest = { showSortMenu = false }
                            ) {
                                ShelfSortField.entries.forEach { field ->
                                    val selected = sortField == field
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = "依${field.label}",
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                            )
                                        },
                                        leadingIcon = {
                                            if (selected) {
                                                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                            }
                                        },
                                        onClick = {
                                            val defaultAsc = when (field) {
                                                ShelfSortField.ADDED_TIME -> false
                                                ShelfSortField.TITLE, ShelfSortField.AUTHOR -> true
                                            }
                                            val nextAsc = if (sortField == field) sortAscending else defaultAsc
                                            onSortChange(field, nextAsc)
                                            showSortMenu = false
                                        }
                                    )
                                }
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "升序（↑）",
                                            fontWeight = if (sortAscending) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    leadingIcon = {
                                        if (sortAscending) {
                                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                        }
                                    },
                                    onClick = {
                                        onSortChange(sortField, true)
                                        showSortMenu = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "降序（↓）",
                                            fontWeight = if (!sortAscending) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    leadingIcon = {
                                        if (!sortAscending) {
                                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                        }
                                    },
                                    onClick = {
                                        onSortChange(sortField, false)
                                        showSortMenu = false
                                    }
                                )
                            }
                        }
                        if (books.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    isSelectionMode = true
                                    selectedBookIds = emptySet()
                                },
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(Icons.Default.CheckBox, contentDescription = "多選管理")
                            }
                        }
                        IconButton(onClick = onOpenExtensions, modifier = Modifier.size(38.dp)) {
                            Icon(Icons.Default.Extension, contentDescription = "擴充來源")
                        }
                        IconButton(onClick = onOpenCloudSync, modifier = Modifier.size(38.dp)) {
                            Icon(Icons.Default.CloudSync, contentDescription = "雲端同步與備份")
                        }
                        Box {
                            IconButton(onClick = { showThemeMenu = true }, modifier = Modifier.size(38.dp)) {
                                val themeIcon = when {
                                    eInkMode -> Icons.Default.Contrast
                                    appThemeMode == AppThemeMode.DARK -> Icons.Default.DarkMode
                                    appThemeMode == AppThemeMode.LIGHT -> Icons.Default.LightMode
                                    else -> Icons.Default.BrightnessAuto
                                }
                                Icon(themeIcon, contentDescription = "主題與電子紙設定")
                            }
                            DropdownMenu(
                                expanded = showThemeMenu,
                                onDismissRequest = { showThemeMenu = false }
                            ) {
                                AppThemeMode.entries.forEach { mode ->
                                    val selected = !eInkMode && appThemeMode == mode
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = mode.label,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                            )
                                        },
                                        leadingIcon = {
                                            if (selected) {
                                                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                            }
                                        },
                                        onClick = {
                                            onAppThemeChange(mode, false)
                                            showThemeMenu = false
                                        }
                                    )
                                }
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "電子紙模式（E-Ink 高對比）",
                                            fontWeight = if (eInkMode) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    leadingIcon = {
                                        if (eInkMode) {
                                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                        }
                                    },
                                    onClick = {
                                        onAppThemeChange(appThemeMode, !eInkMode)
                                        showThemeMenu = false
                                    }
                                )
                            }
                        }
                        Box {
                            IconButton(onClick = { showViewMenu = true }, modifier = Modifier.size(38.dp)) {
                                Icon(
                                    imageVector = if (isGridView) Icons.Default.GridView else Icons.AutoMirrored.Filled.ViewList,
                                    contentDescription = "檢視與書封大小"
                                )
                            }
                            DropdownMenu(
                                expanded = showViewMenu,
                                onDismissRequest = { showViewMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "網格書封檢視",
                                            fontWeight = if (isGridView) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    leadingIcon = {
                                        if (isGridView) {
                                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                        }
                                    },
                                    onClick = {
                                        isGridView = true
                                        showViewMenu = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "清單檢視",
                                            fontWeight = if (!isGridView) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    leadingIcon = {
                                        if (!isGridView) {
                                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                        }
                                    },
                                    onClick = {
                                        isGridView = false
                                        showViewMenu = false
                                    }
                                )
                                HorizontalDivider()
                                Text(
                                    text = "書封大小（亦支援雙指縮放）",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                                ShelfCoverSize.entries.forEach { sizeOption ->
                                    val selected = isGridView && coverSize == sizeOption
                                    val titleText = if (sizeOption == ShelfCoverSize.STANDARD) {
                                        "${sizeOption.label}（預設）"
                                    } else {
                                        sizeOption.label
                                    }
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = titleText,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                            )
                                        },
                                        leadingIcon = {
                                            if (selected) {
                                                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                            }
                                        },
                                        onClick = {
                                            isGridView = true
                                            onCoverSizeChange(sizeOption)
                                            zoomToastText = "書封尺寸：${sizeOption.label}"
                                            zoomToastTick++
                                            showViewMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                )
            }
        },
        bottomBar = {
            if (isSelectionMode) {
                val hasSelection = selectedBookIds.isNotEmpty()
                val actionTint = if (eInkMode) Color.Black else MaterialTheme.colorScheme.onSurface
                val deleteTint = if (eInkMode) Color.Black else MaterialTheme.colorScheme.error
                Surface(
                    color = if (eInkMode) Color.White else MaterialTheme.colorScheme.surface,
                    tonalElevation = if (eInkMode) 0.dp else 6.dp,
                    shadowElevation = if (eInkMode) 0.dp else 6.dp,
                    border = if (eInkMode) BorderStroke(1.dp, Color.Black) else null
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 4.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        BatchActionItem(
                            icon = Icons.Default.CheckCircle,
                            label = "設為已讀",
                            enabled = hasSelection,
                            tint = actionTint,
                            onClick = {
                                onBatchSetReadStatus(selectedBookIds, true)
                                exitSelectionMode()
                            }
                        )
                        BatchActionItem(
                            icon = Icons.Default.RadioButtonUnchecked,
                            label = "設為未讀",
                            enabled = hasSelection,
                            tint = actionTint,
                            onClick = {
                                onBatchSetReadStatus(selectedBookIds, false)
                                exitSelectionMode()
                            }
                        )
                        BatchActionItem(
                            icon = Icons.Default.Folder,
                            label = "移至資料夾",
                            enabled = hasSelection,
                            tint = actionTint,
                            onClick = { movingBookIdsTarget = selectedBookIds }
                        )
                        BatchActionItem(
                            icon = Icons.Default.LocalOffer,
                            label = "批次標籤",
                            enabled = hasSelection,
                            tint = actionTint,
                            onClick = { showBatchTagDialog = true }
                        )
                        BatchActionItem(
                            icon = Icons.Default.Delete,
                            label = "刪除選取",
                            enabled = hasSelection,
                            tint = deleteTint,
                            onClick = { showBatchDeleteConfirm = true }
                        )
                    }
                }
            }
        },
        floatingActionButton = {
            if (!isSelectionMode) {
                ExtendedFloatingActionButton(
                    onClick = { if (!isImporting) showImportSheet = true },
                    containerColor = if (eInkMode) Color.Black else MaterialTheme.colorScheme.primary,
                    contentColor = Color.White,
                    icon = {
                        if (isImporting) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            Icon(Icons.Default.Add, contentDescription = null)
                        }
                    },
                    text = { Text(if (isImporting) "匯入中…" else "匯入 / 新增") }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // ---------------- Bookshelf Search Bar ----------------
            if (isSearchActive && !isSelectionMode) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(
                            if (normalizedCurrentFolder.isEmpty()) "搜尋書名、作者或資料夾…"
                            else "在「${FolderPaths.nameOf(normalizedCurrentFolder)}」及子資料夾中搜尋…"
                        )
                    },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        IconButton(onClick = {
                            if (searchQuery.isNotEmpty()) {
                                searchQuery = ""
                            } else {
                                isSearchActive = false
                            }
                        }) {
                            Icon(Icons.Default.Close, contentDescription = "清除搜尋")
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }

            // ---------------- Import / Action Status Banner ----------------
            if (importStatusMessage != null) {
                Surface(
                    color = if (eInkMode) Color(0xFFEEEEEE) else MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = importStatusMessage,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = textColor
                            )
                            if (!isImporting) {
                                IconButton(onClick = onDismissStatus, modifier = Modifier.size(24.dp)) {
                                    Icon(Icons.Default.Close, contentDescription = "關閉", tint = textColor)
                                }
                            }
                        }
                        if (isImporting) {
                            Spacer(Modifier.height(6.dp))
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }

            // ---------------- Folder Breadcrumb Bar (when inside a folder) ----------------
            if (normalizedCurrentFolder.isNotEmpty()) {
                val breadcrumbs = remember(normalizedCurrentFolder) {
                    FolderPaths.ancestorsAndSelf(normalizedCurrentFolder)
                }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    item(key = "crumb_up") {
                        AssistChip(
                            onClick = { onCurrentFolderChange(FolderPaths.parentOf(normalizedCurrentFolder)) },
                            label = { Text("上一層") },
                            leadingIcon = {
                                Icon(Icons.Default.ArrowUpward, contentDescription = null, modifier = Modifier.size(15.dp))
                            }
                        )
                    }
                    item(key = "crumb_root") {
                        FilterChip(
                            selected = false,
                            onClick = { onCurrentFolderChange("") },
                            leadingIcon = {
                                Icon(Icons.Default.Home, contentDescription = null, modifier = Modifier.size(15.dp))
                            },
                            label = { Text("書架") }
                        )
                    }
                    items(breadcrumbs, key = { "crumb_$it" }) { ancPath ->
                        val isCurrent = ancPath == normalizedCurrentFolder
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = textColor.copy(alpha = 0.45f),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            FilterChip(
                                selected = isCurrent,
                                onClick = { if (!isCurrent) onCurrentFolderChange(ancPath) },
                                leadingIcon = {
                                    Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(15.dp))
                                },
                                label = { Text(FolderPaths.nameOf(ancPath)) }
                            )
                        }
                    }
                    if (!isSelectionMode) {
                        item(key = "crumb_new_subfolder") {
                            AssistChip(
                                onClick = { createFolderParentTarget = normalizedCurrentFolder },
                                leadingIcon = {
                                    Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                label = { Text("新增子資料夾") }
                            )
                        }
                        item(key = "crumb_manage_current") {
                            IconButton(
                                onClick = { managingFolderPath = normalizedCurrentFolder },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Default.MoreVert, contentDescription = "管理目前資料夾", tint = textColor)
                            }
                        }
                    }
                }
            }

            // ---------------- Row 1: Reading Status Filter + Quick New Folder ----------------
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items(ReadStatusFilter.entries) { status ->
                    FilterChip(
                        selected = selectedStatus == status,
                        onClick = { selectedStatus = status },
                        label = { Text(status.label) }
                    )
                }
                if (!isSelectionMode && normalizedCurrentFolder.isEmpty()) {
                    item(key = "root_create_folder_chip") {
                        AssistChip(
                            onClick = { createFolderParentTarget = "" },
                            leadingIcon = {
                                Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("新資料夾") }
                        )
                    }
                }
            }

            // ---------------- Row 2: Multi-Tag Filter Bar ----------------
            if (allAvailableTags.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    item {
                        Icon(
                            imageVector = Icons.Default.LocalOffer,
                            contentDescription = "標籤分類",
                            tint = textColor.copy(alpha = 0.55f),
                            modifier = Modifier
                                .padding(end = 2.dp)
                                .size(16.dp)
                        )
                    }
                    if (selectedTags.isNotEmpty()) {
                        item {
                            AssistChip(
                                onClick = { selectedTags = emptySet() },
                                label = { Text("清除標籤 (${selectedTags.size})") },
                                leadingIcon = {
                                    Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(14.dp))
                                }
                            )
                        }
                    }
                    items(allAvailableTags, key = { it }) { tag ->
                        val isTagSelected = tag in selectedTags
                        FilterChip(
                            selected = isTagSelected,
                            onClick = {
                                selectedTags = if (isTagSelected) selectedTags - tag else selectedTags + tag
                            },
                            label = { Text("#$tag") }
                        )
                    }
                }
            }

            // ---------------- Folders + Books Grid / List / Empty State ----------------
            if (visibleFolders.isEmpty() && visibleBooks.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                        Icon(
                            imageVector = if (normalizedCurrentFolder.isNotEmpty()) Icons.Default.FolderOpen else Icons.Default.Book,
                            contentDescription = null,
                            modifier = Modifier.size(56.dp),
                            tint = textColor.copy(alpha = 0.35f)
                        )
                        Spacer(Modifier.height(12.dp))
                        if (books.isEmpty() && allFolderPaths.isEmpty()) {
                            Text("書架目前是空的", style = MaterialTheme.typography.titleMedium, color = textColor)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "支援 TXT / EPUB(文字+漫畫) / PDF / CBZ / CBR / ZIP / MOBI / AZW3",
                                style = MaterialTheme.typography.bodySmall,
                                color = textColor.copy(alpha = 0.6f)
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "可點右下角選擇單檔、多檔、整個資料夾匯入，或建立資料夾分類",
                                style = MaterialTheme.typography.labelSmall,
                                color = textColor.copy(alpha = 0.5f)
                            )
                        } else if (!hasActiveBookFilter && trimmedQuery.isEmpty() && normalizedCurrentFolder.isNotEmpty()) {
                            Text(
                                text = "資料夾「${FolderPaths.nameOf(normalizedCurrentFolder)}」目前是空的",
                                style = MaterialTheme.typography.titleMedium,
                                color = textColor
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "可直接在此匯入書籍、建立子資料夾，或從外層書架將書籍移入",
                                style = MaterialTheme.typography.bodySmall,
                                color = textColor.copy(alpha = 0.6f)
                            )
                            Spacer(Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedButton(onClick = { createFolderParentTarget = normalizedCurrentFolder }) {
                                    Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("新增子資料夾")
                                }
                                Button(onClick = { showImportSheet = true }) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("匯入至此資料夾")
                                }
                            }
                        } else {
                            val activeFiltersDesc = buildList {
                                if (selectedStatus != ReadStatusFilter.ALL) add(selectedStatus.label)
                                if (selectedTags.isNotEmpty()) add(selectedTags.joinToString(" ") { "#$it" })
                                if (trimmedQuery.isNotEmpty()) add("「$trimmedQuery」")
                            }.joinToString(" · ")
                            Text(
                                text = if (activeFiltersDesc.isNotEmpty()) {
                                    "符合條件（$activeFiltersDesc）的項目目前為 0 個"
                                } else {
                                    "此層目前沒有未歸檔書籍"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                color = textColor
                            )
                            if (activeFiltersDesc.isNotEmpty()) {
                                Spacer(Modifier.height(10.dp))
                                OutlinedButton(onClick = {
                                    selectedStatus = ReadStatusFilter.ALL
                                    selectedTags = emptySet()
                                    searchQuery = ""
                                }) {
                                    Text("重設篩選條件")
                                }
                            }
                        }
                    }
                }
            } else if (isGridView) {
                val hSpacing = when (coverSize) {
                    ShelfCoverSize.COMPACT -> 10.dp
                    ShelfCoverSize.STANDARD -> 12.dp
                    ShelfCoverSize.MEDIUM -> 14.dp
                    ShelfCoverSize.LARGE -> 18.dp
                    ShelfCoverSize.EXTRA_LARGE -> 22.dp
                }
                val vSpacing = hSpacing + 2.dp

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(isGridView) {
                            awaitEachGesture {
                                var accumScale = 1f
                                do {
                                    val event = awaitPointerEvent()
                                    val pressedCount = event.changes.count { it.pressed }
                                    if (pressedCount >= 2) {
                                        val zoom = event.calculateZoom()
                                        if (zoom > 0f && zoom != 1f) {
                                            accumScale *= zoom
                                            val cur = currentCoverSizeState.value
                                            if (accumScale >= 1.28f) {
                                                val next = cur.stepLarger()
                                                accumScale = 1f
                                                if (next != cur) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    currentOnCoverSizeChange.value(next)
                                                    zoomToastText = "書封尺寸：${next.label}"
                                                    zoomToastTick++
                                                }
                                            } else if (accumScale <= 0.78f) {
                                                val prev = cur.stepSmaller()
                                                accumScale = 1f
                                                if (prev != cur) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    currentOnCoverSizeChange.value(prev)
                                                    zoomToastText = "書封尺寸：${prev.label}"
                                                    zoomToastTick++
                                                }
                                            }
                                            event.changes.forEach { change ->
                                                if (change.position != change.previousPosition) {
                                                    change.consume()
                                                }
                                            }
                                        }
                                    } else {
                                        accumScale = 1f
                                    }
                                } while (event.changes.any { it.pressed })
                            }
                        }
                ) {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = coverSize.minWidthDp.dp),
                        contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, 88.dp),
                        horizontalArrangement = Arrangement.spacedBy(hSpacing),
                        verticalArrangement = Arrangement.spacedBy(vSpacing),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(visibleFolders, key = { "folder_${it.path}" }) { folder ->
                            FolderGridCard(
                                folder = folder,
                                coverSize = coverSize,
                                eInkMode = eInkMode,
                                showMenuButton = !isSelectionMode,
                                onClick = {
                                    if (!isSelectionMode) {
                                        if (trimmedQuery.isNotEmpty()) {
                                            searchQuery = ""
                                            isSearchActive = false
                                        }
                                        onCurrentFolderChange(folder.path)
                                    }
                                },
                                onLongClick = {
                                    if (!isSelectionMode) {
                                        managingFolderPath = folder.path
                                    }
                                },
                                onMoreClick = { managingFolderPath = folder.path }
                            )
                        }

                        items(visibleBooks, key = { it.id }) { book ->
                            val isSelected = book.id in selectedBookIds
                            val folderHint = if (trimmedQuery.isNotEmpty() && book.folderPath != normalizedCurrentFolder && book.folderPath.isNotBlank()) {
                                "📁 ${book.folderPath} · ${book.author.ifBlank { "未知作者" }}"
                            } else null
                            BookGridCard(
                                book = book,
                                subtitleOverride = folderHint,
                                coverSize = coverSize,
                                eInkMode = eInkMode,
                                isSelectionMode = isSelectionMode,
                                isSelected = isSelected,
                                onClick = {
                                    if (isSelectionMode) toggleBookSelection(book.id)
                                    else onOpenBook(book)
                                },
                                onLongClick = {
                                    if (!isSelectionMode) {
                                        isSelectionMode = true
                                        selectedBookIds = setOf(book.id)
                                    } else {
                                        toggleBookSelection(book.id)
                                    }
                                },
                                onMoreClick = { editingBook = book }
                            )
                        }
                    }

                    zoomToastText?.let { toast ->
                        Surface(
                            color = if (eInkMode) Color.Black else Color(0xD9111827),
                            shape = CircleShape,
                            shadowElevation = if (eInkMode) 0.dp else 4.dp,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 12.dp)
                        ) {
                            Text(
                                text = toast,
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, 88.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(visibleFolders, key = { "folder_row_${it.path}" }) { folder ->
                        FolderListRow(
                            folder = folder,
                            eInkMode = eInkMode,
                            showMenuButton = !isSelectionMode,
                            onClick = {
                                if (!isSelectionMode) {
                                    if (trimmedQuery.isNotEmpty()) {
                                        searchQuery = ""
                                        isSearchActive = false
                                    }
                                    onCurrentFolderChange(folder.path)
                                }
                            },
                            onLongClick = {
                                if (!isSelectionMode) {
                                    managingFolderPath = folder.path
                                }
                            },
                            onMoreClick = { managingFolderPath = folder.path }
                        )
                    }

                    items(visibleBooks, key = { it.id }) { book ->
                        val isSelected = book.id in selectedBookIds
                        BookListRow(
                            book = book,
                            showFolderBadge = trimmedQuery.isNotEmpty() && book.folderPath != normalizedCurrentFolder,
                            eInkMode = eInkMode,
                            isSelectionMode = isSelectionMode,
                            isSelected = isSelected,
                            onClick = {
                                if (isSelectionMode) toggleBookSelection(book.id)
                                else onOpenBook(book)
                            },
                            onLongClick = {
                                if (!isSelectionMode) {
                                    isSelectionMode = true
                                    selectedBookIds = setOf(book.id)
                                } else {
                                    toggleBookSelection(book.id)
                                }
                            },
                            onMoreClick = { editingBook = book }
                        )
                    }
                }
            }
        }
    }

    // ---------------- Import & New Folder Bottom Sheet ----------------
    if (showImportSheet) {
        ModalBottomSheet(onDismissRequest = { showImportSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("匯入電子書 / 管理資料夾", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    text = if (normalizedCurrentFolder.isEmpty()) {
                        "支援 TXT、EPUB（文字與漫畫）、PDF、CBZ、CBR、ZIP、MOBI、AZW3"
                    } else {
                        "目前位於「📁 $normalizedCurrentFolder」，匯入或建立的子資料夾將自動歸入此處"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            showImportSheet = false
                            createFolderParentTarget = normalizedCurrentFolder
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.CreateNewFolder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (normalizedCurrentFolder.isEmpty()) "建立新資料夾" else "在此建立新子資料夾",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                "支援多層巢狀子資料夾整理書籍與漫畫系列",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                OutlinedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            showImportSheet = false
                            onImportFilesClick()
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Description,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text("選擇檔案匯入（支援單選 / 多選）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                            Text(
                                if (normalizedCurrentFolder.isEmpty()) "在檔案總管中長按可一次勾選多本電子書匯入"
                                else "匯入後將自動放入「${FolderPaths.nameOf(normalizedCurrentFolder)}」",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                OutlinedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            showImportSheet = false
                            onImportFolderClick()
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.FolderOpen,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text("選擇整個資料夾匯入", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                            Text(
                                "自動依該資料夾與內部子資料夾名稱建立對應書櫃資料夾，並略過重複檔案",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                OutlinedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            showImportSheet = false
                            onOpenExtensions()
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Extension,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text("從擴充來源新增線上作品", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                            Text(
                                "管理相容於 Tachiyomi / Mihon 的擴充儲存庫、瀏覽來源並加入書架",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
            }
        }
    }

    // ---------------- Create Folder / Subfolder Dialog ----------------
    createFolderParentTarget?.let { parentFolder ->
        var folderNameInput by remember(parentFolder) { mutableStateOf("") }
        val sanitizedPreview = FolderPaths.sanitizeSegmentName(folderNameInput)
        AlertDialog(
            onDismissRequest = { createFolderParentTarget = null },
            title = { Text(if (parentFolder.isEmpty()) "建立新資料夾" else "新增子資料夾") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (parentFolder.isEmpty()) "建立於：書架根目錄" else "建立於：📁 $parentFolder",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = folderNameInput,
                        onValueChange = { folderNameInput = it },
                        label = { Text("資料夾名稱") },
                        placeholder = { Text("例如：漫畫收藏、第一部") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = sanitizedPreview.isNotEmpty(),
                    onClick = {
                        val fullPath = FolderPaths.joinSegment(parentFolder, sanitizedPreview)
                        if (fullPath.isNotEmpty()) {
                            onCreateFolder(fullPath)
                        }
                        createFolderParentTarget = null
                    }
                ) { Text("建立") }
            },
            dismissButton = {
                TextButton(onClick = { createFolderParentTarget = null }) { Text("取消") }
            }
        )
    }

    // ---------------- Folder Manage Dialog (⋮ on Folder Card or Breadcrumb) ----------------
    managingFolderPath?.let { targetFolder ->
        val folderBooksCount = remember(books, targetFolder) {
            books.count { FolderPaths.isInsideOrEqual(it.folderPath, targetFolder) }
        }
        val subfolderCount = remember(allFolderPaths, targetFolder) {
            allFolderPaths.count { FolderPaths.isStrictDescendant(it, targetFolder) }
        }
        AlertDialog(
            onDismissRequest = { managingFolderPath = null },
            title = { Text("📁 ${FolderPaths.nameOf(targetFolder)}", maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "完整路徑：$targetFolder\n包含 $folderBooksCount 本書籍" +
                            if (subfolderCount > 0) " · $subfolderCount 個子資料夾" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    HorizontalDivider()
                    OutlinedButton(
                        onClick = {
                            managingFolderPath = null
                            createFolderParentTarget = targetFolder
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("在此新增子資料夾")
                    }
                    OutlinedButton(
                        onClick = {
                            managingFolderPath = null
                            renamingFolderPath = targetFolder
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("重新命名資料夾")
                    }
                    OutlinedButton(
                        onClick = {
                            managingFolderPath = null
                            movingFolderSourcePath = targetFolder
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("移動資料夾位置…")
                    }
                    OutlinedButton(
                        onClick = {
                            val stepUp = if (FolderPaths.isInsideOrEqual(normalizedCurrentFolder, targetFolder)) {
                                FolderPaths.parentOf(targetFolder)
                            } else null
                            onDeleteFolder(targetFolder, false)
                            if (stepUp != null) onCurrentFolderChange(stepUp)
                            managingFolderPath = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.ArrowUpward, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("解散資料夾（保留書籍移至上一層）")
                    }
                    TextButton(
                        onClick = {
                            managingFolderPath = null
                            confirmHardDeleteFolderPath = targetFolder
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("刪除資料夾與內部所有書籍")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { managingFolderPath = null }) { Text("關閉") }
            }
        )
    }

    // ---------------- Rename Folder Dialog ----------------
    renamingFolderPath?.let { targetFolder ->
        var newNameInput by remember(targetFolder) { mutableStateOf(FolderPaths.nameOf(targetFolder)) }
        val cleanName = FolderPaths.sanitizeSegmentName(newNameInput)
        AlertDialog(
            onDismissRequest = { renamingFolderPath = null },
            title = { Text("重新命名資料夾") },
            text = {
                OutlinedTextField(
                    value = newNameInput,
                    onValueChange = { newNameInput = it },
                    label = { Text("新資料夾名稱") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    enabled = cleanName.isNotEmpty(),
                    onClick = {
                        val expectedNewPath = FolderPaths.joinSegment(FolderPaths.parentOf(targetFolder), cleanName)
                        onRenameFolder(targetFolder, cleanName)
                        if (FolderPaths.isInsideOrEqual(normalizedCurrentFolder, targetFolder)) {
                            onCurrentFolderChange(FolderPaths.rewritePrefix(normalizedCurrentFolder, targetFolder, expectedNewPath))
                        }
                        renamingFolderPath = null
                    }
                ) { Text("儲存") }
            },
            dismissButton = {
                TextButton(onClick = { renamingFolderPath = null }) { Text("取消") }
            }
        )
    }

    // ---------------- Hard Delete Folder + Books Confirm Dialog ----------------
    confirmHardDeleteFolderPath?.let { targetFolder ->
        val countInside = remember(books, targetFolder) {
            books.count { FolderPaths.isInsideOrEqual(it.folderPath, targetFolder) }
        }
        AlertDialog(
            onDismissRequest = { confirmHardDeleteFolderPath = null },
            title = { Text("確定刪除「${FolderPaths.nameOf(targetFolder)}」？") },
            text = {
                Text(
                    if (countInside > 0) {
                        "此操作將一併刪除資料夾（含所有子資料夾）內的 $countInside 本書檔與書籤。若想保留書籍，請改用「解散資料夾」。"
                    } else {
                        "此空資料夾（及其空子資料夾）將從書架移除。"
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val stepUp = if (FolderPaths.isInsideOrEqual(normalizedCurrentFolder, targetFolder)) {
                            FolderPaths.parentOf(targetFolder)
                        } else null
                        onDeleteFolder(targetFolder, true)
                        if (stepUp != null) onCurrentFolderChange(stepUp)
                        confirmHardDeleteFolderPath = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text("確定一併刪除") }
            },
            dismissButton = {
                TextButton(onClick = { confirmHardDeleteFolderPath = null }) { Text("取消") }
            }
        )
    }

    // ---------------- Move Books to Folder Picker Dialog ----------------
    movingBookIdsTarget?.let { targetBookIds ->
        FolderDestinationPickerDialog(
            title = "移動 ${targetBookIds.size} 本書至資料夾",
            allFolderPaths = allFolderPaths,
            initialSelectedPath = if (targetBookIds.size == 1) {
                books.firstOrNull { it.id in targetBookIds }?.folderPath.orEmpty()
            } else {
                normalizedCurrentFolder
            },
            excludedSubtreePrefix = null,
            onCreateFolder = onCreateFolder,
            onConfirmDestination = { destFolder ->
                onMoveBooksToFolder(targetBookIds, destFolder)
                editingBook = editingBook?.let { eb ->
                    if (eb.id in targetBookIds) eb.copy(folderPath = destFolder) else eb
                }
                movingBookIdsTarget = null
                if (isSelectionMode) exitSelectionMode()
            },
            onDismiss = { movingBookIdsTarget = null }
        )
    }

    // ---------------- Move Folder to New Parent Picker Dialog ----------------
    movingFolderSourcePath?.let { sourceFolder ->
        FolderDestinationPickerDialog(
            title = "將「${FolderPaths.nameOf(sourceFolder)}」移至…",
            allFolderPaths = allFolderPaths,
            initialSelectedPath = FolderPaths.parentOf(sourceFolder),
            excludedSubtreePrefix = sourceFolder,
            onCreateFolder = onCreateFolder,
            onConfirmDestination = { newParent ->
                val expectedNewPath = FolderPaths.joinSegment(newParent, FolderPaths.nameOf(sourceFolder))
                onMoveFolder(sourceFolder, newParent)
                if (FolderPaths.isInsideOrEqual(normalizedCurrentFolder, sourceFolder)) {
                    onCurrentFolderChange(FolderPaths.rewritePrefix(normalizedCurrentFolder, sourceFolder, expectedNewPath))
                }
                movingFolderSourcePath = null
            },
            onDismiss = { movingFolderSourcePath = null }
        )
    }

    // ---------------- Batch Tag Dialog (Multi-Tag Add / Remove) ----------------
    if (showBatchTagDialog) {
        var newTagInput by remember { mutableStateOf("") }
        var pickedTags by remember { mutableStateOf<Set<String>>(emptySet()) }

        fun parseTypedTags(): List<String> {
            return newTagInput
                .split(',', '，', '、', ';', '；')
                .map { it.trim().removePrefix("#") }
                .filter { it.isNotBlank() && it != "未分類" }
        }

        val combinedTags = (pickedTags + parseTypedTags()).toList()

        AlertDialog(
            onDismissRequest = { showBatchTagDialog = false },
            title = { Text("批次標籤（已選 ${selectedBookIds.size} 本）") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = newTagInput,
                        onValueChange = { newTagInput = it },
                        label = { Text("輸入標籤（多個可用逗號分隔）") },
                        placeholder = { Text("例如：科幻, 最愛") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (allAvailableTags.isNotEmpty()) {
                        Text("點選現有標籤（可複選）：", style = MaterialTheme.typography.labelMedium)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(allAvailableTags) { tag ->
                                val active = tag in pickedTags
                                FilterChip(
                                    selected = active,
                                    onClick = {
                                        pickedTags = if (active) pickedTags - tag else pickedTags + tag
                                    },
                                    label = { Text("#$tag") }
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(
                        enabled = combinedTags.isNotEmpty(),
                        onClick = {
                            onBatchRemoveTags(selectedBookIds, combinedTags)
                            showBatchTagDialog = false
                            exitSelectionMode()
                        }
                    ) { Text("移除標籤") }
                    Button(
                        enabled = combinedTags.isNotEmpty(),
                        onClick = {
                            onBatchAddTags(selectedBookIds, combinedTags)
                            showBatchTagDialog = false
                            exitSelectionMode()
                        }
                    ) { Text("加入標籤") }
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchTagDialog = false }) { Text("取消") }
            }
        )
    }

    // ---------------- Batch Delete Confirm Dialog ----------------
    if (showBatchDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            title = { Text("確定要刪除 ${selectedBookIds.size} 本書嗎？") },
            text = {
                Text("刪除後會移除 App 內匯入的書檔與對應書籤（不會影響你手機原本資料夾裡的原始檔）。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onBatchDeleteBooks(selectedBookIds)
                        showBatchDeleteConfirm = false
                        exitSelectionMode()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text("確定刪除") }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteConfirm = false }) { Text("取消") }
            }
        )
    }

    // ---------------- Single Book Manage Dialog (Folder + Multi-Tags + Read Status + Comic Switch) ----------------
    editingBook?.let { book ->
        var currentTags by remember(book.id) { mutableStateOf(book.tags) }
        var tagInput by remember(book.id) { mutableStateOf("") }

        fun addTagsFromInput() {
            val added = tagInput
                .split(',', '，', '、', ';', '；')
                .map { it.trim().removePrefix("#") }
                .filter { it.isNotBlank() && it != "未分類" }
            if (added.isNotEmpty()) {
                currentTags = (currentTags + added).distinct()
                tagInput = ""
            }
        }

        val statusLabel = when {
            book.isMarkedOrFinishedRead -> "已讀"
            book.isInProgress -> "閱讀中 (${book.displayProgressPercent}%)"
            else -> "未讀"
        }

        AlertDialog(
            onDismissRequest = { editingBook = null },
            title = { Text(book.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "作者：${book.author.ifBlank { "未知作者" }} · ${book.format.label}（${book.contentType.label}）\n狀態：$statusLabel",
                        style = MaterialTheme.typography.bodySmall
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = book.isMarkedOrFinishedRead,
                            onClick = {
                                onSetBookReadStatus(book, true)
                                editingBook = book.copy(isRead = true, hasStartedReading = true, readingProgress = 1f)
                            },
                            leadingIcon = {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("標記已讀") },
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = book.isUnread,
                            onClick = {
                                onSetBookReadStatus(book, false)
                                editingBook = book.copy(
                                    isRead = false,
                                    hasStartedReading = false,
                                    readingProgress = 0f,
                                    lastChapterIndex = 0,
                                    lastCharOffset = 0,
                                    lastPageIndex = 0
                                )
                            },
                            leadingIcon = {
                                Icon(Icons.Default.RadioButtonUnchecked, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("標記未讀") },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("所在資料夾", style = MaterialTheme.typography.labelLarge)
                            Text(
                                text = if (book.folderPath.isBlank()) "🏠 書架根目錄（未歸檔）" else "📁 ${book.folderPath}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        FilledTonalButton(onClick = { movingBookIdsTarget = setOf(book.id) }) {
                            Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("移動…")
                        }
                    }

                    HorizontalDivider()
                    Text("標籤分類（可設定多個 Tag）", style = MaterialTheme.typography.labelLarge)

                    if (currentTags.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(currentTags, key = { it }) { tag ->
                                InputChip(
                                    selected = true,
                                    onClick = { currentTags = currentTags - tag },
                                    label = { Text("#$tag") },
                                    trailingIcon = {
                                        Icon(Icons.Default.Close, contentDescription = "移除標籤", modifier = Modifier.size(14.dp))
                                    }
                                )
                            }
                        }
                    } else {
                        Text(
                            text = "目前無標籤",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = tagInput,
                            onValueChange = { tagInput = it },
                            label = { Text("新增標籤") },
                            placeholder = { Text("例：推理, 收藏") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        FilledTonalButton(
                            onClick = { addTagsFromInput() },
                            enabled = tagInput.isNotBlank()
                        ) { Text("加入") }
                    }

                    val suggestedTags = allAvailableTags.filterNot { it in currentTags }
                    if (suggestedTags.isNotEmpty()) {
                        Text("點選加入現有標籤：", style = MaterialTheme.typography.labelSmall)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(suggestedTags, key = { it }) { tag ->
                                AssistChip(
                                    onClick = { currentTags = (currentTags + tag).distinct() },
                                    label = { Text("+#$tag") }
                                )
                            }
                        }
                    }

                    if (book.format in setOf(BookFormat.EPUB, BookFormat.MOBI, BookFormat.AZW3)) {
                        HorizontalDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("以漫畫圖片模式閱讀", style = MaterialTheme.typography.bodyMedium)
                            Switch(
                                checked = book.contentType == BookContentType.COMIC,
                                onCheckedChange = { isComic ->
                                    val newType = if (isComic) BookContentType.COMIC else BookContentType.TEXT
                                    onUpdateBookContentType(book, newType)
                                    editingBook = book.copy(contentType = newType)
                                }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    addTagsFromInput()
                    onUpdateBookTags(book, currentTags)
                    editingBook = null
                }) { Text("儲存變更") }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            onDeleteBook(book)
                            editingBook = null
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) { Text("刪除書籍") }
                    TextButton(onClick = { editingBook = null }) { Text("取消") }
                }
            }
        )
    }
}

@Composable
private fun BatchActionItem(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    tint: Color,
    onClick: () -> Unit
) {
    val effectiveTint = if (enabled) tint else tint.copy(alpha = 0.35f)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Icon(icon, contentDescription = label, tint = effectiveTint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(2.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = effectiveTint)
    }
}

@Composable
private fun ReadStatusCornerBadge(
    book: BookItem,
    eInkMode: Boolean,
    modifier: Modifier = Modifier
) {
    when {
        book.isMarkedOrFinishedRead -> {
            Surface(
                color = if (eInkMode) Color.Black else Color(0xE615803D),
                shape = RoundedCornerShape(topStart = 6.dp),
                modifier = modifier
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "已讀",
                        tint = Color.White,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = "已讀",
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        book.isInProgress -> {
            Surface(
                color = if (eInkMode) Color.White else Color.Black.copy(alpha = 0.76f),
                border = if (eInkMode) BorderStroke(1.dp, Color.Black) else null,
                shape = RoundedCornerShape(topStart = 6.dp),
                modifier = modifier
            ) {
                Text(
                    text = "${book.displayProgressPercent}%",
                    color = if (eInkMode) Color.Black else Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun FolderDestinationPickerDialog(
    title: String,
    allFolderPaths: List<String>,
    initialSelectedPath: String,
    excludedSubtreePrefix: String?,
    onCreateFolder: (String) -> Unit,
    onConfirmDestination: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val allowedFolders = remember(allFolderPaths, excludedSubtreePrefix) {
        if (excludedSubtreePrefix.isNullOrBlank()) {
            allFolderPaths
        } else {
            allFolderPaths.filterNot { FolderPaths.isInsideOrEqual(it, excludedSubtreePrefix) }
        }
    }
    var selectedDest by remember(initialSelectedPath) {
        val norm = FolderPaths.normalize(initialSelectedPath)
        mutableStateOf(if (norm in allowedFolders.toSet()) norm else "")
    }
    var newChildName by remember { mutableStateOf("") }
    val cleanNewChild = FolderPaths.sanitizeSegmentName(newChildName)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (selectedDest.isEmpty()) "目前選取：🏠 書架根目錄" else "目前選取：📁 $selectedDest",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    item(key = "__root__") {
                        val isRootSelected = selectedDest.isEmpty()
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (isRootSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { selectedDest = "" }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.Home,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = if (isRootSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "書架根目錄（外層書架）",
                                    fontWeight = if (isRootSelected) FontWeight.Bold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f)
                                )
                                if (isRootSelected) {
                                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }

                    items(allowedFolders, key = { it }) { path ->
                        val isPicked = selectedDest == path
                        val depth = FolderPaths.depthOf(path)
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (isPicked) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { selectedDest = path }
                        ) {
                            Row(
                                modifier = Modifier
                                    .padding(
                                        start = (10 + ((depth - 1).coerceAtLeast(0) * 16)).dp,
                                        end = 10.dp,
                                        top = 8.dp,
                                        bottom = 8.dp
                                    ),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (depth > 1) {
                                    Icon(
                                        Icons.Default.SubdirectoryArrowRight,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                }
                                Icon(
                                    Icons.Default.Folder,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = if (isPicked) MaterialTheme.colorScheme.primary else Color(0xFFD97706)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = FolderPaths.nameOf(path),
                                        fontWeight = if (isPicked) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (depth > 1) {
                                        Text(
                                            text = path,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (isPicked) {
                                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }

                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newChildName,
                        onValueChange = { newChildName = it },
                        label = {
                            Text(
                                if (selectedDest.isEmpty()) "在根目錄新增資料夾"
                                else "在「${FolderPaths.nameOf(selectedDest)}」下新增"
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalButton(
                        enabled = cleanNewChild.isNotEmpty(),
                        onClick = {
                            val created = FolderPaths.joinSegment(selectedDest, cleanNewChild)
                            if (created.isNotEmpty()) {
                                onCreateFolder(created)
                                selectedDest = created
                                newChildName = ""
                            }
                        }
                    ) { Text("新增") }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val finalDest = if (cleanNewChild.isNotEmpty()) {
                    val created = FolderPaths.joinSegment(selectedDest, cleanNewChild)
                    onCreateFolder(created)
                    created
                } else {
                    selectedDest
                }
                onConfirmDestination(finalDest)
            }) { Text("移至此處") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderGridCard(
    folder: ShelfFolderEntry,
    coverSize: ShelfCoverSize,
    eInkMode: Boolean,
    showMenuButton: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMoreClick: () -> Unit
) {
    val cornerRadius = when (coverSize) {
        ShelfCoverSize.COMPACT, ShelfCoverSize.STANDARD -> 6.dp
        ShelfCoverSize.MEDIUM -> 8.dp
        ShelfCoverSize.LARGE -> 10.dp
        ShelfCoverSize.EXTRA_LARGE -> 12.dp
    }
    val titleStyle = when (coverSize) {
        ShelfCoverSize.COMPACT -> MaterialTheme.typography.bodySmall
        ShelfCoverSize.STANDARD, ShelfCoverSize.MEDIUM -> MaterialTheme.typography.bodyMedium
        ShelfCoverSize.LARGE, ShelfCoverSize.EXTRA_LARGE -> MaterialTheme.typography.titleSmall
    }
    val subtitleStyle = when (coverSize) {
        ShelfCoverSize.LARGE, ShelfCoverSize.EXTRA_LARGE -> MaterialTheme.typography.bodySmall
        else -> MaterialTheme.typography.labelSmall
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(cornerRadius))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.70f),
            shape = RoundedCornerShape(cornerRadius),
            border = if (eInkMode) BorderStroke(1.5.dp, Color.Black) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            tonalElevation = if (eInkMode) 0.dp else 3.dp,
            color = if (eInkMode) Color.White else Color(0xFF1E293B)
        ) {
            Box(Modifier.fillMaxSize()) {
                FolderCoverCollage(
                    previewBooks = folder.previewBooks,
                    eInkMode = eInkMode,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp)
                )

                Surface(
                    color = if (eInkMode) Color.Black else Color(0xE6D97706),
                    shape = RoundedCornerShape(bottomEnd = 6.dp),
                    modifier = Modifier.align(Alignment.TopStart)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Icon(
                            Icons.Default.Folder,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = if (folder.directSubfolderCount > 0) "資料夾·${folder.directSubfolderCount}" else "資料夾",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Surface(
                    color = when {
                        folder.allFinishedRead && eInkMode -> Color.Black
                        folder.allFinishedRead -> Color(0xE615803D)
                        eInkMode -> Color.White
                        else -> Color.Black.copy(alpha = 0.78f)
                    },
                    border = if (eInkMode && !folder.allFinishedRead) BorderStroke(1.dp, Color.Black) else null,
                    shape = RoundedCornerShape(topStart = 6.dp),
                    modifier = Modifier.align(Alignment.BottomEnd)
                ) {
                    Text(
                        text = if (folder.allFinishedRead) "已讀 · ${folder.totalBooksCount} 本" else "${folder.totalBooksCount} 本",
                        color = if (eInkMode && !folder.allFinishedRead) Color.Black else Color.White,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                if (showMenuButton) {
                    IconButton(
                        onClick = onMoreClick,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(28.dp)
                    ) {
                        Icon(
                            Icons.Default.MoreVert,
                            contentDescription = "管理資料夾",
                            tint = if (eInkMode) Color.Black else Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = folder.name,
            style = titleStyle,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = if (eInkMode) Color.Black else MaterialTheme.colorScheme.onBackground
        )
        Text(
            text = if (folder.directSubfolderCount > 0) {
                "${folder.totalBooksCount} 本 · ${folder.directSubfolderCount} 個子資料夾"
            } else {
                "${folder.totalBooksCount} 本書"
            },
            style = subtitleStyle,
            color = if (eInkMode) Color.DarkGray else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderListRow(
    folder: ShelfFolderEntry,
    eInkMode: Boolean,
    showMenuButton: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMoreClick: () -> Unit
) {
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (eInkMode) Color.White else MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, if (eInkMode) Color.Black else MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier
                    .width(48.dp)
                    .height(66.dp),
                shape = RoundedCornerShape(6.dp),
                border = if (eInkMode) BorderStroke(1.dp, Color.Black) else null,
                color = if (eInkMode) Color.White else Color(0xFF1E293B)
            ) {
                FolderCoverCollage(
                    previewBooks = folder.previewBooks,
                    eInkMode = eInkMode,
                    compact = true,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(3.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.Folder,
                        contentDescription = null,
                        tint = if (eInkMode) Color.Black else Color(0xFFD97706),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = folder.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (eInkMode) Color.Black else MaterialTheme.colorScheme.onSurface
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = buildString {
                        append("資料夾 · 共 ${folder.totalBooksCount} 本")
                        if (folder.directSubfolderCount > 0) {
                            append(" · ${folder.directSubfolderCount} 個子資料夾")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (eInkMode) Color.DarkGray else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (folder.allFinishedRead) {
                Surface(
                    color = if (eInkMode) Color.Black else Color(0xFFDCFCE7),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.padding(end = 4.dp)
                ) {
                    Text(
                        text = "已讀",
                        color = if (eInkMode) Color.White else Color(0xFF166534),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }
            if (showMenuButton) {
                IconButton(onClick = onMoreClick) {
                    Icon(Icons.Default.MoreVert, contentDescription = "管理資料夾")
                }
            }
        }
    }
}

@Composable
private fun FolderCoverCollage(
    previewBooks: List<BookItem>,
    eInkMode: Boolean,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    if (previewBooks.isEmpty()) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Default.FolderOpen,
                contentDescription = null,
                tint = if (eInkMode) Color.Black.copy(alpha = 0.45f) else Color(0xFFFBBF24),
                modifier = Modifier.size(if (compact) 24.dp else 44.dp)
            )
        }
        return
    }
    val cellGap = if (compact) 2.dp else 5.dp
    val cellCorner = if (compact) 2.dp else 4.dp
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(cellGap)
    ) {
        for (rowIdx in 0..1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(cellGap)
            ) {
                for (colIdx in 0..1) {
                    val slotBook = previewBooks.getOrNull(rowIdx * 2 + colIdx)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(cellCorner))
                            .background(
                                if (eInkMode) Color(0xFFF3F4F6)
                                else Color.White.copy(alpha = 0.08f)
                            )
                    ) {
                        if (slotBook != null) {
                            BookCoverVisual(book = slotBook, eInkMode = eInkMode)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookGridCard(
    book: BookItem,
    subtitleOverride: String? = null,
    coverSize: ShelfCoverSize,
    eInkMode: Boolean,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMoreClick: () -> Unit
) {
    val border = when {
        isSelected && eInkMode -> BorderStroke(3.dp, Color.Black)
        isSelected -> BorderStroke(2.5.dp, MaterialTheme.colorScheme.primary)
        eInkMode -> BorderStroke(1.dp, Color.Black)
        else -> null
    }
    val cornerRadius = when (coverSize) {
        ShelfCoverSize.COMPACT, ShelfCoverSize.STANDARD -> 6.dp
        ShelfCoverSize.MEDIUM -> 8.dp
        ShelfCoverSize.LARGE -> 10.dp
        ShelfCoverSize.EXTRA_LARGE -> 12.dp
    }
    val titleStyle = when (coverSize) {
        ShelfCoverSize.COMPACT -> MaterialTheme.typography.bodySmall
        ShelfCoverSize.STANDARD, ShelfCoverSize.MEDIUM -> MaterialTheme.typography.bodyMedium
        ShelfCoverSize.LARGE, ShelfCoverSize.EXTRA_LARGE -> MaterialTheme.typography.titleSmall
    }
    val authorStyle = when (coverSize) {
        ShelfCoverSize.LARGE, ShelfCoverSize.EXTRA_LARGE -> MaterialTheme.typography.bodySmall
        else -> MaterialTheme.typography.labelSmall
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(cornerRadius))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.70f),
            shape = RoundedCornerShape(cornerRadius),
            border = border,
            tonalElevation = if (eInkMode) 0.dp else 2.dp,
            color = if (eInkMode) Color.White else Color(0xFF2B3440)
        ) {
            Box(Modifier.fillMaxSize()) {
                BookCoverVisual(book = book, eInkMode = eInkMode)

                if (isSelected && !eInkMode) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f))
                    )
                }

                Surface(
                    color = Color.Black.copy(alpha = 0.72f),
                    shape = RoundedCornerShape(bottomEnd = 6.dp),
                    modifier = Modifier.align(Alignment.TopStart)
                ) {
                    Text(
                        text = if (book.contentType == BookContentType.COMIC && book.format in setOf(BookFormat.EPUB, BookFormat.MOBI, BookFormat.AZW3)) "${book.format.label}·漫" else book.format.label,
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                ReadStatusCornerBadge(
                    book = book,
                    eInkMode = eInkMode,
                    modifier = Modifier.align(Alignment.BottomEnd)
                )

                if (isSelectionMode) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(5.dp)
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.92f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                            contentDescription = if (isSelected) "已選取" else "未選取",
                            tint = when {
                                isSelected && eInkMode -> Color.Black
                                isSelected -> MaterialTheme.colorScheme.primary
                                else -> Color.Gray
                            },
                            modifier = Modifier.size(22.dp)
                        )
                    }
                } else {
                    IconButton(
                        onClick = onMoreClick,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(28.dp)
                    ) {
                        Icon(
                            Icons.Default.MoreVert,
                            contentDescription = "管理",
                            tint = if (eInkMode && book.coverPath == null) Color.Black else Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = book.title,
            style = titleStyle,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = if (eInkMode) Color.Black else MaterialTheme.colorScheme.onBackground
        )
        Text(
            text = subtitleOverride ?: book.author.ifBlank { "未知作者" },
            style = authorStyle,
            color = if (eInkMode) Color.DarkGray else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookListRow(
    book: BookItem,
    showFolderBadge: Boolean = false,
    eInkMode: Boolean,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMoreClick: () -> Unit
) {
    val containerColor = when {
        isSelected && eInkMode -> Color(0xFFEEEEEE)
        isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        eInkMode -> Color.White
        else -> MaterialTheme.colorScheme.surface
    }
    val borderColor = when {
        isSelected && eInkMode -> Color.Black
        isSelected -> MaterialTheme.colorScheme.primary
        eInkMode -> Color.Black
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        colors = CardDefaults.outlinedCardColors(containerColor = containerColor),
        border = BorderStroke(if (isSelected) 2.dp else 1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isSelectionMode) {
                Icon(
                    imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    contentDescription = if (isSelected) "已選取" else "未選取",
                    tint = when {
                        isSelected && eInkMode -> Color.Black
                        isSelected -> MaterialTheme.colorScheme.primary
                        else -> Color.Gray
                    },
                    modifier = Modifier
                        .padding(end = 10.dp)
                        .size(24.dp)
                )
            }
            Box(
                modifier = Modifier
                    .width(48.dp)
                    .height(66.dp)
                    .clip(RoundedCornerShape(4.dp))
            ) {
                BookCoverVisual(book = book, eInkMode = eInkMode)
                if (book.isMarkedOrFinishedRead) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .clip(RoundedCornerShape(topStart = 4.dp))
                            .background(if (eInkMode) Color.Black else Color(0xE615803D))
                            .padding(2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "已讀",
                            tint = Color.White,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                } else if (book.isInProgress) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .clip(RoundedCornerShape(topStart = 4.dp))
                            .background(if (eInkMode) Color.Black else Color.Black.copy(alpha = 0.78f))
                            .padding(horizontal = 3.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = "${book.displayProgressPercent}%",
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = book.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (eInkMode) Color.Black else MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(2.dp))
                val folderPrefix = if (showFolderBadge && book.folderPath.isNotBlank()) "📁 ${book.folderPath} · " else ""
                val tagsSuffix = if (book.tags.isNotEmpty()) " · " + book.tags.joinToString(" ") { "#$it" } else ""
                Text(
                    text = "$folderPrefix${book.author.ifBlank { "未知作者" }} · ${book.format.label}$tagsSuffix",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (eInkMode) Color.DarkGray else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (book.isMarkedOrFinishedRead) {
                Surface(
                    color = if (eInkMode) Color.Black else Color(0xFFDCFCE7),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.padding(end = 4.dp)
                ) {
                    Text(
                        text = "已讀",
                        color = if (eInkMode) Color.White else Color(0xFF166534),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            } else if (book.isInProgress) {
                Surface(
                    color = if (eInkMode) Color(0xFFEEEEEE) else MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.padding(end = 4.dp)
                ) {
                    Text(
                        text = "${book.displayProgressPercent}%",
                        color = if (eInkMode) Color.Black else MaterialTheme.colorScheme.onSecondaryContainer,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }
            if (!isSelectionMode) {
                IconButton(onClick = onMoreClick) {
                    Icon(Icons.Default.MoreVert, contentDescription = "管理")
                }
            }
        }
    }
}

@Composable
private fun BookCoverVisual(book: BookItem, eInkMode: Boolean) {
    val coverBitmap = remember(book.coverPath) {
        book.coverPath?.takeIf { File(it).exists() }?.let { path ->
            runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()
        }
    }

    if (coverBitmap != null) {
        Image(
            bitmap = coverBitmap,
            contentDescription = book.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    } else {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(if (eInkMode) Color.White else Color(0xFF334155))
                .padding(8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = book.title,
                color = if (eInkMode) Color.Black else Color(0xFFF8FAFC),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
