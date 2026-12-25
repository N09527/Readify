package com.inkflow.reader.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.SubdirectoryArrowRight
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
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
import com.inkflow.reader.sync.CloudLibraryModel
import com.inkflow.reader.sync.CloudOnlyBook
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.SideEffect
import com.inkflow.reader.ui.theme.LocalAnimationsEnabled
import com.inkflow.reader.ui.theme.ReadifyBookCoverFallback
import com.inkflow.reader.ui.theme.ReadifyLinearProgress
import com.inkflow.reader.ui.theme.ReadifyMotionTokens
import com.inkflow.reader.ui.theme.ReadifyProgressIndicator
import com.inkflow.reader.ui.theme.ReadifySlidingFilterBar
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private object ShelfCoverMemoryCache {
    private val cache = object : LruCache<String, ImageBitmap>(180) {}

    fun get(path: String): ImageBitmap? = synchronized(cache) { cache.get(path) }

    fun put(path: String, bitmap: ImageBitmap) {
        synchronized(cache) { cache.put(path, bitmap) }
    }
}

private fun decodeDownsampledCover(path: String, reqMaxPx: Int = 540): ImageBitmap? {
    val file = File(path)
    if (!file.exists() || file.length() <= 0L) return null
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while ((bounds.outWidth / sample) > reqMaxPx * 2 || (bounds.outHeight / sample) > reqMaxPx * 2) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        BitmapFactory.decodeFile(path, decodeOpts)?.asImageBitmap()
    }.getOrNull()
}

private data class ShelfFolderEntry(
    val path: String,
    val name: String,
    val totalBooksCount: Int,
    val matchingBooksCount: Int,
    val directSubfolderCount: Int,
    val previewBooks: List<BookItem>,
    val allFinishedRead: Boolean,
    val latestAddedTime: Long,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
    onOpenCloudSync: () -> Unit,
    shelfSource: ShelfSource,
    onShelfSourceChange: (ShelfSource) -> Unit,
    cloudLibrary: CloudLibraryModel,
    onRefreshCloudLibrary: () -> Unit,
    onRetrieveCloudBook: (CloudOnlyBook) -> Unit,
    onConfirmCloudDelete: () -> Unit,
    continueReadingPosition: (BookItem) -> String,
    syncStatusStrip: (@Composable () -> Unit)? = null,
) {
    var isGridView by remember { mutableStateOf(true) }
    val haptic = LocalHapticFeedback.current
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val isWideScreen = screenWidthDp >= 640
    // Too low for a fixed header, e.g. a phone held sideways: the header then scrolls with the books.
    val isLowScreen = LocalConfiguration.current.screenHeightDp < 480
    val cloudState by cloudLibrary.state.collectAsState()
    val isCloudOnly = shelfSource == ShelfSource.CLOUD
    val currentCoverSizeState = rememberUpdatedState(coverSize)
    val currentOnCoverSizeChange = rememberUpdatedState(onCoverSizeChange)

    val normalizedCurrentFolder = remember(currentFolderPath) {
        FolderPaths.normalize(currentFolderPath)
    }

    var selectedStatus by remember { mutableStateOf(ReadStatusFilter.ALL) }
    var selectedTags by remember { mutableStateOf<Set<String>>(emptySet()) }
    var isSearchActive by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showDisplayAndSortSheet by remember { mutableStateOf(false) }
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
    var longPressedMenuBookId by remember { mutableStateOf<String?>(null) }
    var showEmptySpaceMenu by remember { mutableStateOf(false) }
    var emptySpaceMenuOffset by remember { mutableStateOf(DpOffset.Zero) }
    val density = LocalDensity.current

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

    BackHandler(enabled = isSelectionMode || isSearchActive || (!isCloudOnly && normalizedCurrentFolder.isNotEmpty())) {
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

        val isDefaultUnfiltered = selectedStatus == ReadStatusFilter.ALL && selectedTags.isEmpty() && q.isEmpty()

        val comparator = Comparator<BookItem> { a, b ->
            if (isDefaultUnfiltered && sortField == ShelfSortField.ADDED_TIME) {
                val tierA = when {
                    a.isInProgress -> 0
                    a.isUnread -> 1
                    else -> 2
                }
                val tierB = when {
                    b.isInProgress -> 0
                    b.isUnread -> 1
                    else -> 2
                }
                if (tierA != tierB) {
                    return@Comparator tierA.compareTo(tierB)
                }
                if (tierA == 0) {
                    val recentCmp = b.lastReadTime.compareTo(a.lastReadTime)
                    if (recentCmp != 0) return@Comparator recentCmp
                }
                val addedCmp = a.addedTime.compareTo(b.addedTime)
                val ordered = if (sortAscending) addedCmp else -addedCmp
                return@Comparator if (ordered != 0) ordered else a.id.compareTo(b.id)
            }

            val aRead = a.isMarkedOrFinishedRead
            val bRead = b.isMarkedOrFinishedRead
            if (selectedStatus == ReadStatusFilter.ALL && aRead != bRead) {
                return@Comparator if (aRead) 1 else -1
            }

            val primary = when (sortField) {
                ShelfSortField.ADDED_TIME -> {
                    if (selectedStatus == ReadStatusFilter.READING) {
                        a.lastReadTime.compareTo(b.lastReadTime)
                    } else {
                        a.addedTime.compareTo(b.addedTime)
                    }
                }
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
        sortAscending,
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
                latestAddedTime = latestAdded,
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

    val visibleCloudBooks = remember(shelfSource, cloudState.books, books, selectedTags, trimmedQuery) {
        ShelfSources.visibleCloudBooks(
            source = shelfSource,
            cloudBooks = cloudState.books.orEmpty(),
            localIds = books.mapTo(HashSet()) { it.id },
            hasTagFilter = selectedTags.isNotEmpty(),
            query = trimmedQuery,
        )
    }
    val shelfEntries = remember(shelfSource, visibleBooks, visibleCloudBooks, sortField, sortAscending, selectedStatus) {
        ShelfSources.merge(
            source = shelfSource,
            localBooks = visibleBooks,
            cloudBooks = visibleCloudBooks,
            sortField = sortField,
            ascending = sortAscending,
            finishedLast = selectedStatus == ReadStatusFilter.ALL,
        )
    }
    val shownFolders = if (isCloudOnly) emptyList() else visibleFolders
    val canUseCloud = cloudState.busy == null && !isSelectionMode
    val continueReadingBook = remember(books) { findLatestUnfinishedBook(books) }

    val animationsEnabled = LocalAnimationsEnabled.current
    val prevBookKeysRef = remember { object { var keys: List<String> = emptyList() } }
    val currentBookKeys = remember(shelfEntries) { shelfEntries.map { it.key } }
    val shouldAnimateBookDelta = remember(animationsEnabled, currentBookKeys) {
        animationsEnabled && ReadifyMotionTokens.isSmallListDelta(prevBookKeysRef.keys, currentBookKeys)
    }
    SideEffect {
        prevBookKeysRef.keys = currentBookKeys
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

    val scheme = MaterialTheme.colorScheme
    val bgColor = if (eInkMode) Color.White else scheme.background
    val textColor = if (eInkMode) Color.Black else scheme.onBackground
    val subTextColor = if (eInkMode) Color(0xFF222222) else scheme.onSurfaceVariant
    val sortArrow = if (sortAscending) "↑" else "↓"
    val sheetBgColor = if (eInkMode) Color.White else scheme.surfaceContainerLow
    val sheetScrim = if (eInkMode) Color.Black.copy(alpha = 0.28f) else BottomSheetDefaults.ScrimColor

    fun chipBorder(selected: Boolean): BorderStroke = BorderStroke(
        width = if (selected && eInkMode) 1.5.dp else if (eInkMode) 1.25.dp else 1.dp,
        color = when {
            eInkMode -> Color.Black
            selected -> scheme.primary
            else -> scheme.outlineVariant
        },
    )
    val assistBorder = BorderStroke(
        width = if (eInkMode) 1.25.dp else 1.dp,
        color = if (eInkMode) Color.Black else scheme.outlineVariant,
    )

    Scaffold(
        containerColor = bgColor,
        topBar = {
            if (isSelectionMode) {
                Surface(
                    color = if (eInkMode) Color(0xFFEDEDED) else scheme.secondaryContainer,
                    border = if (eInkMode) BorderStroke(1.25.dp, Color.Black) else null,
                ) {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color.Transparent,
                            titleContentColor = textColor,
                            navigationIconContentColor = textColor,
                            actionIconContentColor = textColor,
                        ),
                        navigationIcon = {
                            IconButton(onClick = { exitSelectionMode() }) {
                                Icon(Icons.Default.Close, contentDescription = "結束多選")
                            }
                        },
                        title = {
                            Text(
                                text = "已選取 ${selectedBookIds.size} 本",
                                fontWeight = FontWeight.Bold,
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
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        },
                    )
                }
            } else {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = bgColor,
                        titleContentColor = textColor,
                        actionIconContentColor = textColor,
                    ),
                    title = {
                        Column {
                            Text(
                                text = "Readify",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val countText = when {
                                isCloudOnly -> if (cloudState.books == null) "雲端" else "雲端 ${visibleCloudBooks.size} 本"
                                normalizedCurrentFolder.isNotEmpty() ->
                                    "${FolderPaths.nameOf(normalizedCurrentFolder)} · ${visibleBooks.size} 本"
                                filteredBooksAllLevels.size != books.size ->
                                    "${filteredBooksAllLevels.size}/${books.size} 本"
                                else -> "${books.size} 本"
                            }
                            val eInkSuffix = if (eInkMode) " · 電子紙" else ""
                            Text(
                                text = "$countText · ${sortField.label}$sortArrow$eInkSuffix",
                                style = MaterialTheme.typography.labelSmall,
                                color = subTextColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                if (isSearchActive) {
                                    isSearchActive = false
                                    searchQuery = ""
                                } else {
                                    isSearchActive = true
                                }
                            }
                        ) {
                            Icon(
                                imageVector = if (isSearchActive) Icons.Default.SearchOff else Icons.Default.Search,
                                contentDescription = "搜尋書名或作者",
                            )
                        }

                        if (isWideScreen && books.isNotEmpty() && !isCloudOnly) {
                            IconButton(
                                onClick = {
                                    isSelectionMode = true
                                    selectedBookIds = emptySet()
                                }
                            ) {
                                Icon(Icons.Default.CheckBox, contentDescription = "批次選取")
                            }
                        }

                        if (isWideScreen) {
                            IconButton(onClick = { isGridView = !isGridView }) {
                                Icon(
                                    imageVector = if (isGridView) Icons.Default.GridView else Icons.AutoMirrored.Filled.ViewList,
                                    contentDescription = "切換網格與清單",
                                )
                            }
                        }

                        IconButton(onClick = onOpenExtensions) {
                            Icon(Icons.Default.Explore, contentDescription = "擴充探索")
                        }

                        IconButton(onClick = onOpenCloudSync) {
                            Icon(Icons.Default.CloudSync, contentDescription = "雲端同步與備份")
                        }

                        IconButton(onClick = { showDisplayAndSortSheet = true }) {
                            Icon(Icons.Default.Tune, contentDescription = "檢視與外觀設定")
                        }
                    },
                )
            }
        },
        bottomBar = {
            if (isSelectionMode) {
                val hasSelection = selectedBookIds.isNotEmpty()
                val actionTint = if (eInkMode) Color.Black else scheme.onSurface
                val deleteTint = if (eInkMode) Color.Black else scheme.error
                Surface(
                    color = if (eInkMode) Color.White else scheme.surfaceContainerLow,
                    tonalElevation = if (eInkMode) 0.dp else 3.dp,
                    shadowElevation = if (eInkMode) 0.dp else 4.dp,
                    border = if (eInkMode) BorderStroke(1.25.dp, Color.Black) else BorderStroke(0.5.dp, scheme.outlineVariant),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 4.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        BatchActionItem(
                            icon = Icons.Default.CheckCircle,
                            label = "設為已讀",
                            enabled = hasSelection,
                            tint = actionTint,
                            onClick = {
                                onBatchSetReadStatus(selectedBookIds, true)
                                exitSelectionMode()
                            },
                        )
                        BatchActionItem(
                            icon = Icons.Default.RadioButtonUnchecked,
                            label = "設為未讀",
                            enabled = hasSelection,
                            tint = actionTint,
                            onClick = {
                                onBatchSetReadStatus(selectedBookIds, false)
                                exitSelectionMode()
                            },
                        )
                        BatchActionItem(
                            icon = Icons.Default.Folder,
                            label = "移至資料夾",
                            enabled = hasSelection,
                            tint = actionTint,
                            onClick = { movingBookIdsTarget = selectedBookIds },
                        )
                        BatchActionItem(
                            icon = Icons.Default.LocalOffer,
                            label = "批次標籤",
                            enabled = hasSelection,
                            tint = actionTint,
                            onClick = { showBatchTagDialog = true },
                        )
                        BatchActionItem(
                            icon = Icons.Default.Delete,
                            label = "刪除選取",
                            enabled = hasSelection,
                            tint = deleteTint,
                            onClick = { showBatchDeleteConfirm = true },
                        )
                    }
                }
            }
        },
        floatingActionButton = {
            if (!isSelectionMode) {
                ExtendedFloatingActionButton(
                    onClick = { if (!isImporting) showImportSheet = true },
                    containerColor = if (eInkMode) Color.Black else scheme.primary,
                    contentColor = if (eInkMode) Color.White else scheme.onPrimary,
                    icon = {
                        if (isImporting) {
                            ReadifyProgressIndicator(
                                size = 18.dp,
                                strokeWidth = 2.dp,
                                eInkLabel = "匯入",
                                color = scheme.onPrimary,
                            )
                        } else {
                            Icon(Icons.Default.Add, contentDescription = null)
                        }
                    },
                    text = { Text(if (isImporting) "匯入中…" else "匯入") },
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            syncStatusStrip?.invoke()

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
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                )
            }

            // ---------------- Import / Action Status Banner ----------------
            if (importStatusMessage != null) {
                Surface(
                    color = if (eInkMode) Color(0xFFF2F2F2) else scheme.secondaryContainer,
                    border = if (eInkMode) BorderStroke(1.25.dp, Color.Black) else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = importStatusMessage,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (eInkMode) Color.Black else scheme.onSecondaryContainer,
                            )
                            if (!isImporting) {
                                IconButton(onClick = onDismissStatus, modifier = Modifier.size(28.dp)) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "關閉",
                                        tint = if (eInkMode) Color.Black else scheme.onSecondaryContainer,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                        if (isImporting) {
                            Spacer(Modifier.height(6.dp))
                            ReadifyLinearProgress(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }

            val shelfHeader: @Composable () -> Unit = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // ---------------- Continue Reading ----------------
                    continueReadingBook?.let { book ->
                        ContinueReadingCard(
                            book = book,
                            position = continueReadingPosition(book),
                            eInkMode = eInkMode,
                            onContinue = { onOpenBook(book) },
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                        )
                    }

                    // ---------------- Source Tabs ----------------
                    ShelfSourceTabs(
                        selectedSource = shelfSource,
                        eInkMode = eInkMode,
                        onSelect = { source ->
                            // Only books on this device can be selected.
                            if (source == ShelfSource.CLOUD) exitSelectionMode()
                            onShelfSourceChange(source)
                        },
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                    )
                    if (isCloudOnly) {
                        CloudShelfStatusRow(
                            state = cloudState,
                            eInkMode = eInkMode,
                            onRetry = onRefreshCloudLibrary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                        )
                    }

                    // ---------------- Folder Breadcrumb Bar (when inside a folder) ----------------
                    if (!isCloudOnly && normalizedCurrentFolder.isNotEmpty()) {
                        val breadcrumbs = remember(normalizedCurrentFolder) {
                            FolderPaths.ancestorsAndSelf(normalizedCurrentFolder)
                        }
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            item(key = "crumb_up") {
                                AssistChip(
                                    onClick = { onCurrentFolderChange(FolderPaths.parentOf(normalizedCurrentFolder)) },
                                    label = { Text("上一層") },
                                    leadingIcon = {
                                        Icon(Icons.Default.ArrowUpward, contentDescription = null, modifier = Modifier.size(15.dp))
                                    },
                                    border = assistBorder,
                                )
                            }
                            item(key = "crumb_root") {
                                FilterChip(
                                    selected = false,
                                    onClick = { onCurrentFolderChange("") },
                                    leadingIcon = {
                                        Icon(Icons.Default.Home, contentDescription = null, modifier = Modifier.size(15.dp))
                                    },
                                    label = { Text("書架") },
                                    border = chipBorder(selected = false),
                                )
                            }
                            items(breadcrumbs, key = { "crumb_$it" }) { ancPath ->
                                val isCurrent = ancPath == normalizedCurrentFolder
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        Icons.Default.ChevronRight,
                                        contentDescription = null,
                                        tint = subTextColor,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    FilterChip(
                                        selected = isCurrent,
                                        onClick = { if (!isCurrent) onCurrentFolderChange(ancPath) },
                                        leadingIcon = {
                                            Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(15.dp))
                                        },
                                        label = { Text(FolderPaths.nameOf(ancPath)) },
                                        border = chipBorder(selected = isCurrent),
                                    )
                                }
                            }
                            if (!isSelectionMode) {
                                item(key = "crumb_manage_current") {
                                    IconButton(
                                        onClick = { managingFolderPath = normalizedCurrentFolder },
                                        modifier = Modifier.size(40.dp),
                                    ) {
                                        Icon(Icons.Default.MoreVert, contentDescription = "管理目前資料夾", tint = textColor)
                                    }
                                }
                            }
                        }
                    }

                    // ---------------- Row 1: Reading Status Filter Strip ----------------
                    if (!isCloudOnly) {
                        ReadifySlidingFilterBar(
                            items = ReadStatusFilter.entries,
                            selectedItem = selectedStatus,
                            itemLabel = { it.label },
                            onSelect = { selectedStatus = it },
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                        )
                    }

                    // ---------------- Row 2: Multi-Tag Filter Row (Directly Below Reading Status) ----------------
                    if (!isCloudOnly && allAvailableTags.isNotEmpty()) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            item(key = "tag_row_leading_icon") {
                                Icon(
                                    imageVector = Icons.Default.LocalOffer,
                                    contentDescription = "標籤分類",
                                    tint = subTextColor,
                                    modifier = Modifier.padding(end = 2.dp).size(16.dp),
                                )
                            }
                            if (selectedTags.isNotEmpty()) {
                                item(key = "clear_tags_chip") {
                                    AssistChip(
                                        onClick = { selectedTags = emptySet() },
                                        label = { Text("清除標籤 (${selectedTags.size})") },
                                        leadingIcon = {
                                            Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(14.dp))
                                        },
                                        border = assistBorder,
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
                                    label = { Text("#$tag") },
                                    border = chipBorder(selected = isTagSelected),
                                )
                            }
                        }
                    }
                }
            }
            if (!isLowScreen) shelfHeader()

            // ---------------- Folders + Books Grid / List / Empty State ----------------
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pointerInput(isSelectionMode, normalizedCurrentFolder, isCloudOnly) {
                        if (!isSelectionMode && !isCloudOnly) {
                            detectTapGestures(
                                onLongPress = { offset ->
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    emptySpaceMenuOffset = with(density) {
                                        DpOffset(offset.x.toDp(), offset.y.toDp())
                                    }
                                    showEmptySpaceMenu = true
                                }
                            )
                        }
                    }
            ) {
                DropdownMenu(
                    expanded = showEmptySpaceMenu,
                    onDismissRequest = { showEmptySpaceMenu = false },
                    offset = emptySpaceMenuOffset,
                ) {
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        text = {
                            Text(if (normalizedCurrentFolder.isEmpty()) "新增資料夾" else "新增子資料夾")
                        },
                        onClick = {
                            showEmptySpaceMenu = false
                            createFolderParentTarget = normalizedCurrentFolder
                        },
                    )
                }

            if (shownFolders.isEmpty() && shelfEntries.isEmpty()) {
                Column(
                    modifier = if (isLowScreen) Modifier.fillMaxSize().verticalScroll(rememberScrollState()) else Modifier.fillMaxSize(),
                ) {
                if (isLowScreen) shelfHeader()
                Box(
                    modifier = if (isLowScreen) Modifier.fillMaxWidth() else Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isCloudOnly) {
                        // Until the list has been read, the status row says why there is nothing here.
                        if (cloudState.books != null) {
                            CloudShelfEmptyText(
                                text = if (trimmedQuery.isEmpty()) "目前沒有只存在雲端的書。" else "找不到符合「$trimmedQuery」的雲端書",
                                eInkMode = eInkMode,
                            )
                        }
                    } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(28.dp),
                    ) {
                        Icon(
                            imageVector = if (normalizedCurrentFolder.isNotEmpty()) Icons.Default.FolderOpen else Icons.Default.Book,
                            contentDescription = null,
                            modifier = Modifier.size(56.dp),
                            tint = if (eInkMode) Color.Black else scheme.primary.copy(alpha = 0.55f),
                        )
                        Spacer(Modifier.height(14.dp))
                        if (books.isEmpty() && allFolderPaths.isEmpty()) {
                            Text(
                                text = "書架目前尚無藏書",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = textColor,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "支援 TXT · EPUB（小說／漫畫）· PDF · CBZ · CBR · ZIP · MOBI · AZW3",
                                style = MaterialTheme.typography.bodySmall,
                                color = subTextColor,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "點擊右下角「匯入」加入書籍，長按空白處可新增資料夾，或前往擴充探索線上作品",
                                style = MaterialTheme.typography.labelSmall,
                                color = subTextColor,
                            )
                        } else if (!hasActiveBookFilter && trimmedQuery.isEmpty() && normalizedCurrentFolder.isNotEmpty()) {
                            Text(
                                text = "資料夾「${FolderPaths.nameOf(normalizedCurrentFolder)}」目前是空的",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = textColor,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "可直接在此匯入書籍、長按空白處建立子資料夾，或從外層書架將書籍移入",
                                style = MaterialTheme.typography.bodySmall,
                                color = subTextColor,
                            )
                            Spacer(Modifier.height(14.dp))
                            Button(onClick = { showImportSheet = true }) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("匯入至此資料夾")
                            }
                        } else {
                            val activeFiltersDesc = buildList {
                                if (selectedStatus != ReadStatusFilter.ALL) add(selectedStatus.label)
                                if (selectedTags.isNotEmpty()) add(selectedTags.joinToString(" ") { "#$it" })
                                if (trimmedQuery.isNotEmpty()) add("「$trimmedQuery」")
                            }.joinToString(" · ")
                            Text(
                                text = if (activeFiltersDesc.isNotEmpty()) {
                                    "找不到符合「$activeFiltersDesc」的藏書"
                                } else {
                                    "此層目前沒有未歸檔書籍"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                color = textColor,
                            )
                            if (activeFiltersDesc.isNotEmpty()) {
                                Spacer(Modifier.height(12.dp))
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
                val vSpacing = hSpacing + 4.dp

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
                        contentPadding = PaddingValues(14.dp, 8.dp, 14.dp, 92.dp),
                        horizontalArrangement = Arrangement.spacedBy(hSpacing),
                        verticalArrangement = Arrangement.spacedBy(vSpacing),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        if (isLowScreen) {
                            item(key = "shelf_header", span = { GridItemSpan(maxLineSpan) }) { shelfHeader() }
                        }
                        items(shownFolders, key = { "folder_${it.path}" }) { folder ->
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
                                onMoreClick = { managingFolderPath = folder.path },
                            )
                        }

                        items(shelfEntries, key = { it.key }) { entry ->
                            val book = when (entry) {
                                is ShelfEntry.Local -> entry.book
                                is ShelfEntry.Cloud -> {
                                    CloudBookGridCard(
                                        book = entry.book,
                                        coverSize = coverSize,
                                        eInkMode = eInkMode,
                                        enabled = canUseCloud,
                                        onRetrieve = { onRetrieveCloudBook(entry.book) },
                                        onDelete = { cloudLibrary.askDelete(entry.book) },
                                    )
                                    return@items
                                }
                            }
                            val isSelected = book.id in selectedBookIds
                            val folderHint = if (trimmedQuery.isNotEmpty() && book.folderPath != normalizedCurrentFolder && book.folderPath.isNotBlank()) {
                                "📁 ${book.folderPath} · ${book.author.ifBlank { "未知作者" }}"
                            } else null
                            Box(
                                modifier = if (shouldAnimateBookDelta) {
                                    Modifier.animateItem(
                                        fadeInSpec = null,
                                        placementSpec = tween(
                                            durationMillis = ReadifyMotionTokens.ListItemMoveMs,
                                            easing = FastOutSlowInEasing,
                                        ),
                                        fadeOutSpec = null,
                                    )
                                } else Modifier
                            ) {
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
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            longPressedMenuBookId = book.id
                                        } else {
                                            toggleBookSelection(book.id)
                                        }
                                    },
                                    onMoreClick = { editingBook = book },
                                )
                                BookLongPressDropdownMenu(
                                    book = book,
                                    expanded = longPressedMenuBookId == book.id,
                                    createFolderLabel = if (normalizedCurrentFolder.isEmpty()) "新增資料夾" else "新增子資料夾",
                                    onDismiss = { longPressedMenuBookId = null },
                                    onOpenBook = { onOpenBook(book) },
                                    onCreateFolder = { createFolderParentTarget = normalizedCurrentFolder },
                                    onMoveToFolder = { movingBookIdsTarget = setOf(book.id) },
                                    onToggleReadStatus = { onSetBookReadStatus(book, !book.isMarkedOrFinishedRead) },
                                    onEditInfoAndTags = { editingBook = book },
                                    onStartBatchSelect = {
                                        isSelectionMode = true
                                        selectedBookIds = setOf(book.id)
                                    },
                                    onDeleteBook = { onDeleteBook(book) },
                                )
                            }
                        }
                    }

                    zoomToastText?.let { toast ->
                        Surface(
                            color = if (eInkMode) Color.Black else scheme.inverseSurface,
                            shape = CircleShape,
                            shadowElevation = if (eInkMode) 0.dp else 4.dp,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 12.dp),
                        ) {
                            Text(
                                text = toast,
                                color = if (eInkMode) Color.White else scheme.inverseOnSurface,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(14.dp, 8.dp, 14.dp, 92.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (isLowScreen) {
                        item(key = "shelf_header") { shelfHeader() }
                    }
                    items(shownFolders, key = { "folder_row_${it.path}" }) { folder ->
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
                            onMoreClick = { managingFolderPath = folder.path },
                        )
                    }

                    items(shelfEntries, key = { it.key }) { entry ->
                        val book = when (entry) {
                            is ShelfEntry.Local -> entry.book
                            is ShelfEntry.Cloud -> {
                                CloudBookListRow(
                                    book = entry.book,
                                    eInkMode = eInkMode,
                                    enabled = canUseCloud,
                                    onRetrieve = { onRetrieveCloudBook(entry.book) },
                                    onDelete = { cloudLibrary.askDelete(entry.book) },
                                )
                                return@items
                            }
                        }
                        val isSelected = book.id in selectedBookIds
                        Box(
                            modifier = if (shouldAnimateBookDelta) {
                                Modifier.animateItem(
                                    fadeInSpec = null,
                                    placementSpec = tween(
                                        durationMillis = ReadifyMotionTokens.ListItemMoveMs,
                                        easing = FastOutSlowInEasing,
                                    ),
                                    fadeOutSpec = null,
                                )
                            } else Modifier
                        ) {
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
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        longPressedMenuBookId = book.id
                                    } else {
                                        toggleBookSelection(book.id)
                                    }
                                },
                                onMoreClick = { editingBook = book },
                            )
                            BookLongPressDropdownMenu(
                                book = book,
                                expanded = longPressedMenuBookId == book.id,
                                createFolderLabel = if (normalizedCurrentFolder.isEmpty()) "新增資料夾" else "新增子資料夾",
                                onDismiss = { longPressedMenuBookId = null },
                                onOpenBook = { onOpenBook(book) },
                                onCreateFolder = { createFolderParentTarget = normalizedCurrentFolder },
                                onMoveToFolder = { movingBookIdsTarget = setOf(book.id) },
                                onToggleReadStatus = { onSetBookReadStatus(book, !book.isMarkedOrFinishedRead) },
                                onEditInfoAndTags = { editingBook = book },
                                onStartBatchSelect = {
                                    isSelectionMode = true
                                    selectedBookIds = setOf(book.id)
                                },
                                onDeleteBook = { onDeleteBook(book) },
                            )
                        }
                    }
                }
            }
            }
        }
    }

    CloudDeleteConfirmDialog(cloudLibrary, enabled = cloudState.busy == null, onConfirm = onConfirmCloudDelete)

    // ---------------- Unified Display, Sort, Theme & Batch Select Sheet ----------------
    if (showDisplayAndSortSheet) {
        ModalBottomSheet(
            onDismissRequest = { showDisplayAndSortSheet = false },
            containerColor = sheetBgColor,
            contentColor = textColor,
            tonalElevation = 0.dp,
            scrimColor = sheetScrim,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 6.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "檢視、排序與外觀",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    if (books.isNotEmpty() && !isCloudOnly) {
                        OutlinedButton(
                            onClick = {
                                showDisplayAndSortSheet = false
                                isSelectionMode = true
                                selectedBookIds = emptySet()
                            },
                            border = BorderStroke(1.dp, if (eInkMode) Color.Black else scheme.outline),
                        ) {
                            Icon(Icons.Default.CheckBox, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("批次多選")
                        }
                    }
                }

                HorizontalDivider(color = if (eInkMode) Color.Black else scheme.outlineVariant)

                Text("書架版面與書封尺寸", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = isGridView,
                        onClick = { isGridView = true },
                        leadingIcon = {
                            Icon(Icons.Default.GridView, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text("網格書封") },
                        border = chipBorder(selected = isGridView),
                        modifier = Modifier.weight(1f),
                    )
                    FilterChip(
                        selected = !isGridView,
                        onClick = { isGridView = false },
                        leadingIcon = {
                            Icon(Icons.AutoMirrored.Filled.ViewList, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text("清單檢視") },
                        border = chipBorder(selected = !isGridView),
                        modifier = Modifier.weight(1f),
                    )
                }

                if (isGridView) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ShelfCoverSize.entries.forEach { sizeOption ->
                            val selected = coverSize == sizeOption
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    onCoverSizeChange(sizeOption)
                                    zoomToastText = "書封尺寸：${sizeOption.label}"
                                    zoomToastTick++
                                },
                                label = { Text(sizeOption.label) },
                                border = chipBorder(selected = selected),
                            )
                        }
                    }
                }

                HorizontalDivider(color = if (eInkMode) Color.Black else scheme.outlineVariant)

                Text("排序依據與方向", style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ShelfSortField.entries.forEach { field ->
                        val selected = sortField == field
                        FilterChip(
                            selected = selected,
                            onClick = {
                                val defaultAsc = when (field) {
                                    ShelfSortField.ADDED_TIME -> false
                                    ShelfSortField.TITLE, ShelfSortField.AUTHOR -> true
                                }
                                val nextAsc = if (sortField == field) !sortAscending else defaultAsc
                                onSortChange(field, nextAsc)
                            },
                            label = {
                                val suffix = if (selected) " ${if (sortAscending) "↑" else "↓"}" else ""
                                Text("依${field.label}$suffix")
                            },
                            border = chipBorder(selected = selected),
                        )
                    }
                    FilterChip(
                        selected = sortAscending,
                        onClick = { onSortChange(sortField, true) },
                        label = { Text("升序 ↑") },
                        border = chipBorder(selected = sortAscending),
                    )
                    FilterChip(
                        selected = !sortAscending,
                        onClick = { onSortChange(sortField, false) },
                        label = { Text("降序 ↓") },
                        border = chipBorder(selected = !sortAscending),
                    )
                }

                HorizontalDivider(color = if (eInkMode) Color.Black else scheme.outlineVariant)

                Text("介面主題與電子紙模式", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppThemeMode.entries.forEach { mode ->
                        val selected = !eInkMode && appThemeMode == mode
                        val modeIcon = when (mode) {
                            AppThemeMode.SYSTEM -> Icons.Default.BrightnessAuto
                            AppThemeMode.LIGHT -> Icons.Default.LightMode
                            AppThemeMode.DARK -> Icons.Default.DarkMode
                        }
                        FilterChip(
                            selected = selected,
                            onClick = { onAppThemeChange(mode, false) },
                            leadingIcon = {
                                Icon(modeIcon, contentDescription = null, modifier = Modifier.size(15.dp))
                            },
                            label = { Text(mode.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            border = chipBorder(selected = selected),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                OutlinedCard(
                    colors = CardDefaults.outlinedCardColors(
                        containerColor = if (eInkMode) Color(0xFFF2F2F2) else scheme.surface,
                    ),
                    border = BorderStroke(if (eInkMode) 1.5.dp else 1.dp, if (eInkMode) Color.Black else scheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onAppThemeChange(appThemeMode, !eInkMode) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                Icons.Default.Contrast,
                                contentDescription = null,
                                tint = if (eInkMode) Color.Black else scheme.primary,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "電子紙模式（E-Ink 高對比）",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = "純黑白實框、零陰影、停用翻頁與載入旋轉動畫",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = subTextColor,
                                )
                            }
                        }
                        Switch(
                            checked = eInkMode,
                            onCheckedChange = { onAppThemeChange(appThemeMode, it) },
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
            }
        }
    }

    // ---------------- Import & New Folder Bottom Sheet ----------------
    if (showImportSheet) {
        ModalBottomSheet(
            onDismissRequest = { showImportSheet = false },
            containerColor = sheetBgColor,
            contentColor = textColor,
            tonalElevation = 0.dp,
            scrimColor = sheetScrim,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("匯入電子書與漫畫", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    text = if (normalizedCurrentFolder.isEmpty()) {
                        "支援 TXT、EPUB（文字與漫畫）、PDF、CBZ、CBR、ZIP、MOBI、AZW3"
                    } else {
                        "目前位於「📁 $normalizedCurrentFolder」，匯入的書籍將自動歸入此處"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = subTextColor,
                )

                ImportSheetActionCard(
                    icon = Icons.Default.Description,
                    title = "選擇檔案匯入（支援單選 / 多選）",
                    subtitle = if (normalizedCurrentFolder.isEmpty()) {
                        "在檔案總管中長按可一次勾選多本電子書匯入"
                    } else {
                        "匯入後將自動放入「${FolderPaths.nameOf(normalizedCurrentFolder)}」"
                    },
                    eInkMode = eInkMode,
                    onClick = {
                        showImportSheet = false
                        onImportFilesClick()
                    },
                )

                ImportSheetActionCard(
                    icon = Icons.Default.FolderOpen,
                    title = "選擇整個資料夾匯入",
                    subtitle = "自動依資料夾與子資料夾名稱建立對應書櫃分類，並略過重複檔案",
                    eInkMode = eInkMode,
                    onClick = {
                        showImportSheet = false
                        onImportFolderClick()
                    },
                )

                ImportSheetActionCard(
                    icon = Icons.Default.Extension,
                    title = "從擴充來源探索線上作品",
                    subtitle = "管理相容於 Tachiyomi / Mihon 的擴充儲存庫、瀏覽來源並加入書架",
                    eInkMode = eInkMode,
                    onClick = {
                        showImportSheet = false
                        onOpenExtensions()
                    },
                )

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
            containerColor = if (eInkMode) Color.White else scheme.surface,
            tonalElevation = if (eInkMode) 0.dp else 4.dp,
            title = { Text(if (parentFolder.isEmpty()) "建立新資料夾" else "新增子資料夾") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (parentFolder.isEmpty()) "建立於：書架根目錄" else "建立於：📁 $parentFolder",
                        style = MaterialTheme.typography.bodySmall,
                        color = subTextColor,
                    )
                    OutlinedTextField(
                        value = folderNameInput,
                        onValueChange = { folderNameInput = it },
                        label = { Text("資料夾名稱") },
                        placeholder = { Text("例如：漫畫收藏、第一部") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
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
                    },
                ) { Text("建立") }
            },
            dismissButton = {
                TextButton(onClick = { createFolderParentTarget = null }) { Text("取消") }
            },
        )
    }

    // ---------------- Folder Manage Bottom Sheet ----------------
    managingFolderPath?.let { targetFolder ->
        val folderBooksCount = remember(books, targetFolder) {
            books.count { FolderPaths.isInsideOrEqual(it.folderPath, targetFolder) }
        }
        val subfolderCount = remember(allFolderPaths, targetFolder) {
            allFolderPaths.count { FolderPaths.isStrictDescendant(it, targetFolder) }
        }
        ModalBottomSheet(
            onDismissRequest = { managingFolderPath = null },
            containerColor = sheetBgColor,
            contentColor = textColor,
            tonalElevation = 0.dp,
            scrimColor = sheetScrim,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        color = if (eInkMode) Color(0xFFEDEDED) else scheme.tertiaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        border = if (eInkMode) BorderStroke(1.25.dp, Color.Black) else null,
                        modifier = Modifier.size(44.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Default.Folder,
                                contentDescription = null,
                                tint = if (eInkMode) Color.Black else scheme.tertiary,
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = FolderPaths.nameOf(targetFolder),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "路徑：$targetFolder · 共 $folderBooksCount 本書" +
                                if (subfolderCount > 0) " · $subfolderCount 個子資料夾" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = subTextColor,
                        )
                    }
                }

                HorizontalDivider(color = if (eInkMode) Color.Black else scheme.outlineVariant)

                OutlinedButton(
                    onClick = {
                        managingFolderPath = null
                        createFolderParentTarget = targetFolder
                    },
                    border = BorderStroke(1.dp, if (eInkMode) Color.Black else scheme.outline),
                    modifier = Modifier.fillMaxWidth(),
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
                    border = BorderStroke(1.dp, if (eInkMode) Color.Black else scheme.outline),
                    modifier = Modifier.fillMaxWidth(),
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
                    border = BorderStroke(1.dp, if (eInkMode) Color.Black else scheme.outline),
                    modifier = Modifier.fillMaxWidth(),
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
                    border = BorderStroke(1.dp, if (eInkMode) Color.Black else scheme.outline),
                    modifier = Modifier.fillMaxWidth(),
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
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = if (eInkMode) Color.Black else scheme.error
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("刪除資料夾與內部所有書籍")
                }

                Spacer(Modifier.height(8.dp))
            }
        }
    }

    // ---------------- Rename Folder Dialog ----------------
    renamingFolderPath?.let { targetFolder ->
        var newNameInput by remember(targetFolder) { mutableStateOf(FolderPaths.nameOf(targetFolder)) }
        val cleanName = FolderPaths.sanitizeSegmentName(newNameInput)
        AlertDialog(
            onDismissRequest = { renamingFolderPath = null },
            containerColor = if (eInkMode) Color.White else scheme.surface,
            tonalElevation = if (eInkMode) 0.dp else 4.dp,
            title = { Text("重新命名資料夾") },
            text = {
                OutlinedTextField(
                    value = newNameInput,
                    onValueChange = { newNameInput = it },
                    label = { Text("新資料夾名稱") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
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
                    },
                ) { Text("儲存") }
            },
            dismissButton = {
                TextButton(onClick = { renamingFolderPath = null }) { Text("取消") }
            },
        )
    }

    // ---------------- Hard Delete Folder + Books Confirm Dialog ----------------
    confirmHardDeleteFolderPath?.let { targetFolder ->
        val countInside = remember(books, targetFolder) {
            books.count { FolderPaths.isInsideOrEqual(it.folderPath, targetFolder) }
        }
        AlertDialog(
            onDismissRequest = { confirmHardDeleteFolderPath = null },
            containerColor = if (eInkMode) Color.White else scheme.surface,
            tonalElevation = if (eInkMode) 0.dp else 4.dp,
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
                    colors = ButtonDefaults.textButtonColors(contentColor = if (eInkMode) Color.Black else scheme.error),
                ) { Text("確定一併刪除") }
            },
            dismissButton = {
                TextButton(onClick = { confirmHardDeleteFolderPath = null }) { Text("取消") }
            },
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
            eInkMode = eInkMode,
            onCreateFolder = onCreateFolder,
            onConfirmDestination = { destFolder ->
                onMoveBooksToFolder(targetBookIds, destFolder)
                editingBook = editingBook?.let { eb ->
                    if (eb.id in targetBookIds) eb.copy(folderPath = destFolder) else eb
                }
                movingBookIdsTarget = null
                if (isSelectionMode) exitSelectionMode()
            },
            onDismiss = { movingBookIdsTarget = null },
        )
    }

    // ---------------- Move Folder to New Parent Picker Dialog ----------------
    movingFolderSourcePath?.let { sourceFolder ->
        FolderDestinationPickerDialog(
            title = "將「${FolderPaths.nameOf(sourceFolder)}」移至…",
            allFolderPaths = allFolderPaths,
            initialSelectedPath = FolderPaths.parentOf(sourceFolder),
            excludedSubtreePrefix = sourceFolder,
            eInkMode = eInkMode,
            onCreateFolder = onCreateFolder,
            onConfirmDestination = { newParent ->
                val expectedNewPath = FolderPaths.joinSegment(newParent, FolderPaths.nameOf(sourceFolder))
                onMoveFolder(sourceFolder, newParent)
                if (FolderPaths.isInsideOrEqual(normalizedCurrentFolder, sourceFolder)) {
                    onCurrentFolderChange(FolderPaths.rewritePrefix(normalizedCurrentFolder, sourceFolder, expectedNewPath))
                }
                movingFolderSourcePath = null
            },
            onDismiss = { movingFolderSourcePath = null },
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
            containerColor = if (eInkMode) Color.White else scheme.surface,
            tonalElevation = if (eInkMode) 0.dp else 4.dp,
            title = { Text("批次標籤（已選 ${selectedBookIds.size} 本）") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = newTagInput,
                        onValueChange = { newTagInput = it },
                        label = { Text("輸入標籤（多個可用逗號分隔）") },
                        placeholder = { Text("例如：科幻, 最愛") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (allAvailableTags.isNotEmpty()) {
                        Text("點選現有標籤（可複選）：", style = MaterialTheme.typography.labelMedium)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            allAvailableTags.forEach { tag ->
                                val active = tag in pickedTags
                                FilterChip(
                                    selected = active,
                                    onClick = {
                                        pickedTags = if (active) pickedTags - tag else pickedTags + tag
                                    },
                                    label = { Text("#$tag") },
                                    border = chipBorder(selected = active),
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
                        },
                    ) { Text("移除標籤") }
                    Button(
                        enabled = combinedTags.isNotEmpty(),
                        onClick = {
                            onBatchAddTags(selectedBookIds, combinedTags)
                            showBatchTagDialog = false
                            exitSelectionMode()
                        },
                    ) { Text("加入標籤") }
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchTagDialog = false }) { Text("取消") }
            },
        )
    }

    // ---------------- Batch Delete Confirm Dialog ----------------
    if (showBatchDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            containerColor = if (eInkMode) Color.White else scheme.surface,
            tonalElevation = if (eInkMode) 0.dp else 4.dp,
            title = { Text("確定要刪除 ${selectedBookIds.size} 本書嗎？") },
            text = {
                Text("刪除後會移除 App 內匯入的書檔與對應書籤（不會影響裝置原本資料夾裡的原始檔）。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onBatchDeleteBooks(selectedBookIds)
                        showBatchDeleteConfirm = false
                        exitSelectionMode()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = if (eInkMode) Color.Black else scheme.error),
                ) { Text("確定刪除") }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteConfirm = false }) { Text("取消") }
            },
        )
    }

    // ---------------- Single Book Manage Bottom Sheet ----------------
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
            book.isMarkedOrFinishedRead -> "已讀完"
            book.isInProgress -> "閱讀中 (${book.displayProgressPercent}%)"
            else -> "未讀"
        }

        ModalBottomSheet(
            onDismissRequest = { editingBook = null },
            containerColor = sheetBgColor,
            contentColor = textColor,
            tonalElevation = 0.dp,
            scrimColor = sheetScrim,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 6.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Header with miniature cover
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        modifier = Modifier
                            .width(52.dp)
                            .height(74.dp),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(if (eInkMode) 1.25.dp else 1.dp, if (eInkMode) Color.Black else scheme.outlineVariant),
                    ) {
                        BookCoverVisual(book = book, eInkMode = eInkMode, compact = true)
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = book.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "${book.author.ifBlank { "未知作者" }} · ${book.format.label}（${book.contentType.label}）",
                            style = MaterialTheme.typography.bodySmall,
                            color = subTextColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "閱讀狀態：$statusLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (eInkMode) Color.Black else scheme.primary,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                        border = chipBorder(selected = book.isMarkedOrFinishedRead),
                        modifier = Modifier.weight(1f),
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
                                lastPageIndex = 0,
                            )
                        },
                        leadingIcon = {
                            Icon(Icons.Default.RadioButtonUnchecked, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = { Text("重設未讀") },
                        border = chipBorder(selected = book.isUnread),
                        modifier = Modifier.weight(1f),
                    )
                }

                HorizontalDivider(color = if (eInkMode) Color.Black else scheme.outlineVariant)

                // Folder placement
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("所在資料夾", style = MaterialTheme.typography.labelLarge)
                        Text(
                            text = if (book.folderPath.isBlank()) "書架根目錄（未歸檔）" else "📁 ${book.folderPath}",
                            style = MaterialTheme.typography.bodySmall,
                            color = subTextColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = {
                            editingBook = null
                            createFolderParentTarget = normalizedCurrentFolder
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("新資料夾")
                    }
                    Spacer(Modifier.width(6.dp))
                    FilledTonalButton(onClick = { movingBookIdsTarget = setOf(book.id) }) {
                        Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("移動…")
                    }
                }

                HorizontalDivider(color = if (eInkMode) Color.Black else scheme.outlineVariant)

                // Tags editor
                Text("標籤分類（可設定多個 #Tag）", style = MaterialTheme.typography.labelLarge)
                if (currentTags.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        currentTags.forEach { tag ->
                            InputChip(
                                selected = true,
                                onClick = { currentTags = currentTags - tag },
                                label = { Text("#$tag") },
                                trailingIcon = {
                                    Icon(Icons.Default.Close, contentDescription = "移除標籤", modifier = Modifier.size(14.dp))
                                },
                            )
                        }
                    }
                } else {
                    Text(
                        text = "尚未設定標籤",
                        style = MaterialTheme.typography.bodySmall,
                        color = subTextColor,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = tagInput,
                        onValueChange = { tagInput = it },
                        label = { Text("新增標籤") },
                        placeholder = { Text("例：推理, 收藏") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    FilledTonalButton(
                        onClick = { addTagsFromInput() },
                        enabled = tagInput.isNotBlank(),
                    ) { Text("加入") }
                }

                val suggestedTags = allAvailableTags.filterNot { it in currentTags }
                if (suggestedTags.isNotEmpty()) {
                    Text("快速加入現有標籤：", style = MaterialTheme.typography.labelSmall, color = subTextColor)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        suggestedTags.forEach { tag ->
                            AssistChip(
                                onClick = { currentTags = (currentTags + tag).distinct() },
                                label = { Text("+#$tag") },
                                border = assistBorder,
                            )
                        }
                    }
                }

                if (book.format in setOf(BookFormat.EPUB, BookFormat.MOBI, BookFormat.AZW3)) {
                    HorizontalDivider(color = if (eInkMode) Color.Black else scheme.outlineVariant)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("以漫畫圖片模式閱讀", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "適用於圖片型漫畫 EPUB / MOBI",
                                style = MaterialTheme.typography.labelSmall,
                                color = subTextColor,
                            )
                        }
                        Switch(
                            checked = book.contentType == BookContentType.COMIC,
                            onCheckedChange = { isComic ->
                                val newType = if (isComic) BookContentType.COMIC else BookContentType.TEXT
                                onUpdateBookContentType(book, newType)
                                editingBook = book.copy(contentType = newType)
                            },
                        )
                    }
                }

                HorizontalDivider(color = if (eInkMode) Color.Black else scheme.outlineVariant)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = {
                            onDeleteBook(book)
                            editingBook = null
                        },
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = if (eInkMode) Color.Black else scheme.error
                        ),
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("刪除書籍")
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { editingBook = null }) { Text("取消") }
                        Button(onClick = {
                            addTagsFromInput()
                            onUpdateBookTags(book, currentTags)
                            editingBook = null
                        }) { Text("儲存變更") }
                    }
                }

                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

@Composable
private fun ImportSheetActionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    eInkMode: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    OutlinedCard(
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (eInkMode) Color.White else scheme.surface,
        ),
        border = BorderStroke(if (eInkMode) 1.25.dp else 1.dp, if (eInkMode) Color.Black else scheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (eInkMode) Color.Black else scheme.primary,
                modifier = Modifier.size(26.dp),
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (eInkMode) Color(0xFF222222) else scheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun BatchActionItem(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    tint: Color,
    onClick: () -> Unit,
) {
    val effectiveTint = if (enabled) tint else tint.copy(alpha = 0.35f)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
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
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    when {
        book.isMarkedOrFinishedRead -> {
            Surface(
                color = if (eInkMode) Color.Black else scheme.primary,
                shape = RoundedCornerShape(topStart = 6.dp),
                modifier = modifier,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "已讀",
                        tint = if (eInkMode) Color.White else scheme.onPrimary,
                        modifier = Modifier.size(11.dp),
                    )
                    Text(
                        text = "已讀",
                        color = if (eInkMode) Color.White else scheme.onPrimary,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        book.isInProgress -> {
            Surface(
                color = if (eInkMode) Color.White else Color.Black.copy(alpha = 0.78f),
                border = if (eInkMode) BorderStroke(1.dp, Color.Black) else null,
                shape = RoundedCornerShape(topStart = 6.dp),
                modifier = modifier,
            ) {
                Text(
                    text = "${book.displayProgressPercent}%",
                    color = if (eInkMode) Color.Black else Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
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
    eInkMode: Boolean,
    onCreateFolder: (String) -> Unit,
    onConfirmDestination: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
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
        containerColor = if (eInkMode) Color.White else scheme.surface,
        tonalElevation = if (eInkMode) 0.dp else 4.dp,
        title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (selectedDest.isEmpty()) "目前選取：書架根目錄" else "目前選取：📁 $selectedDest",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (eInkMode) Color.Black else scheme.primary,
                )

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    item(key = "__root__") {
                        val isRootSelected = selectedDest.isEmpty()
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (isRootSelected) scheme.primaryContainer else Color.Transparent,
                            border = if (eInkMode && isRootSelected) BorderStroke(1.25.dp, Color.Black) else null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { selectedDest = "" },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Default.Home,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = if (isRootSelected) scheme.primary else scheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "書架根目錄（外層書架）",
                                    fontWeight = if (isRootSelected) FontWeight.Bold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f),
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
                            color = if (isPicked) scheme.primaryContainer else Color.Transparent,
                            border = if (eInkMode && isPicked) BorderStroke(1.25.dp, Color.Black) else null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { selectedDest = path },
                        ) {
                            Row(
                                modifier = Modifier
                                    .padding(
                                        start = (10 + ((depth - 1).coerceAtLeast(0) * 16)).dp,
                                        end = 10.dp,
                                        top = 8.dp,
                                        bottom = 8.dp,
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (depth > 1) {
                                    Icon(
                                        Icons.Default.SubdirectoryArrowRight,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp),
                                        tint = scheme.onSurfaceVariant,
                                    )
                                    Spacer(Modifier.width(4.dp))
                                }
                                Icon(
                                    Icons.Default.Folder,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = if (eInkMode) Color.Black else if (isPicked) scheme.primary else scheme.tertiary,
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = FolderPaths.nameOf(path),
                                        fontWeight = if (isPicked) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (depth > 1) {
                                        Text(
                                            text = path,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = scheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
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

                HorizontalDivider(color = if (eInkMode) Color.Black else scheme.outlineVariant)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                        modifier = Modifier.weight(1f),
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
                        },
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
        },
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
    onMoreClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val cornerRadius = when (coverSize) {
        ShelfCoverSize.COMPACT, ShelfCoverSize.STANDARD -> 8.dp
        ShelfCoverSize.MEDIUM -> 10.dp
        ShelfCoverSize.LARGE -> 12.dp
        ShelfCoverSize.EXTRA_LARGE -> 14.dp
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
                onLongClick = onLongClick,
            )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.70f),
            shape = RoundedCornerShape(cornerRadius),
            border = if (eInkMode) BorderStroke(1.5.dp, Color.Black) else BorderStroke(1.dp, scheme.outlineVariant),
            tonalElevation = if (eInkMode) 0.dp else 2.dp,
            color = if (eInkMode) Color.White else scheme.surfaceContainerHigh,
        ) {
            Box(Modifier.fillMaxSize()) {
                FolderCoverCollage(
                    previewBooks = folder.previewBooks,
                    eInkMode = eInkMode,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp),
                )

                Surface(
                    color = if (eInkMode) Color.Black else scheme.tertiary,
                    shape = RoundedCornerShape(bottomEnd = 8.dp),
                    modifier = Modifier.align(Alignment.TopStart),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Icon(
                            Icons.Default.Folder,
                            contentDescription = null,
                            tint = if (eInkMode) Color.White else scheme.onTertiary,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = if (folder.directSubfolderCount > 0) "資料夾·${folder.directSubfolderCount}" else "資料夾",
                            color = if (eInkMode) Color.White else scheme.onTertiary,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                Surface(
                    color = when {
                        folder.allFinishedRead && eInkMode -> Color.Black
                        folder.allFinishedRead -> scheme.primary
                        eInkMode -> Color.White
                        else -> Color.Black.copy(alpha = 0.76f)
                    },
                    border = if (eInkMode && !folder.allFinishedRead) BorderStroke(1.dp, Color.Black) else null,
                    shape = RoundedCornerShape(topStart = 8.dp),
                    modifier = Modifier.align(Alignment.BottomEnd),
                ) {
                    Text(
                        text = if (folder.allFinishedRead) "已讀 · ${folder.totalBooksCount} 本" else "${folder.totalBooksCount} 本",
                        color = when {
                            folder.allFinishedRead && !eInkMode -> scheme.onPrimary
                            eInkMode && !folder.allFinishedRead -> Color.Black
                            else -> Color.White
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }

                if (showMenuButton) {
                    CardOverflowScrimButton(
                        eInkMode = eInkMode,
                        contentDescription = "管理資料夾",
                        onClick = onMoreClick,
                        modifier = Modifier.align(Alignment.TopEnd),
                    )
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
            color = if (eInkMode) Color.Black else scheme.onBackground,
        )
        Text(
            text = if (folder.directSubfolderCount > 0) {
                "${folder.totalBooksCount} 本 · ${folder.directSubfolderCount} 個子資料夾"
            } else {
                "${folder.totalBooksCount} 本書"
            },
            style = subtitleStyle,
            color = if (eInkMode) Color(0xFF222222) else scheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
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
    onMoreClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (eInkMode) Color.White else scheme.surface
        ),
        border = BorderStroke(if (eInkMode) 1.25.dp else 1.dp, if (eInkMode) Color.Black else scheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier
                    .width(48.dp)
                    .height(68.dp),
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, if (eInkMode) Color.Black else scheme.outlineVariant),
                color = if (eInkMode) Color.White else scheme.surfaceContainerHigh,
            ) {
                FolderCoverCollage(
                    previewBooks = folder.previewBooks,
                    eInkMode = eInkMode,
                    compact = true,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(3.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.Folder,
                        contentDescription = null,
                        tint = if (eInkMode) Color.Black else scheme.tertiary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = folder.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (eInkMode) Color.Black else scheme.onSurface,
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
                    color = if (eInkMode) Color(0xFF222222) else scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (folder.allFinishedRead) {
                Surface(
                    color = if (eInkMode) Color.Black else scheme.primaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.padding(end = 4.dp),
                ) {
                    Text(
                        text = "已讀",
                        color = if (eInkMode) Color.White else scheme.onPrimaryContainer,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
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
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    if (previewBooks.isEmpty()) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Default.FolderOpen,
                contentDescription = null,
                tint = if (eInkMode) Color.Black else scheme.tertiary,
                modifier = Modifier.size(if (compact) 24.dp else 40.dp),
            )
        }
        return
    }
    val cellGap = if (compact) 2.dp else 5.dp
    val cellCorner = if (compact) 2.dp else 4.dp
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(cellGap),
    ) {
        for (rowIdx in 0..1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(cellGap),
            ) {
                for (colIdx in 0..1) {
                    val slotBook = previewBooks.getOrNull(rowIdx * 2 + colIdx)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(cellCorner))
                            .background(
                                if (eInkMode) Color(0xFFF2F2F2)
                                else scheme.surfaceContainerLowest
                            )
                            .then(
                                if (eInkMode) Modifier.border(0.75.dp, Color.Black, RoundedCornerShape(cellCorner))
                                else Modifier
                            )
                    ) {
                        if (slotBook != null) {
                            BookCoverVisual(book = slotBook, eInkMode = eInkMode, compact = true)
                        }
                    }
                }
            }
        }
    }
}

internal fun shelfCoverCorner(coverSize: ShelfCoverSize): Dp = when (coverSize) {
    ShelfCoverSize.COMPACT, ShelfCoverSize.STANDARD -> 8.dp
    ShelfCoverSize.MEDIUM -> 10.dp
    ShelfCoverSize.LARGE -> 12.dp
    ShelfCoverSize.EXTRA_LARGE -> 14.dp
}

@Composable
internal fun shelfTitleStyle(coverSize: ShelfCoverSize): TextStyle = when (coverSize) {
    ShelfCoverSize.COMPACT -> MaterialTheme.typography.bodySmall
    ShelfCoverSize.STANDARD, ShelfCoverSize.MEDIUM -> MaterialTheme.typography.bodyMedium
    ShelfCoverSize.LARGE, ShelfCoverSize.EXTRA_LARGE -> MaterialTheme.typography.titleSmall
}

@Composable
internal fun shelfAuthorStyle(coverSize: ShelfCoverSize): TextStyle = when (coverSize) {
    ShelfCoverSize.LARGE, ShelfCoverSize.EXTRA_LARGE -> MaterialTheme.typography.bodySmall
    else -> MaterialTheme.typography.labelSmall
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
    onMoreClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val border = when {
        isSelected && eInkMode -> BorderStroke(3.dp, Color.Black)
        isSelected -> BorderStroke(2.5.dp, scheme.primary)
        eInkMode -> BorderStroke(1.25.dp, Color.Black)
        else -> BorderStroke(0.75.dp, scheme.outlineVariant)
    }
    val cornerRadius = shelfCoverCorner(coverSize)
    val titleStyle = shelfTitleStyle(coverSize)
    val authorStyle = shelfAuthorStyle(coverSize)

    val progressFraction = when {
        book.isMarkedOrFinishedRead -> 1f
        book.isInProgress -> book.readingProgress.coerceIn(0.03f, 0.99f)
        else -> 0f
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(cornerRadius))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.70f),
            shape = RoundedCornerShape(cornerRadius),
            border = border,
            tonalElevation = if (eInkMode) 0.dp else 2.dp,
            shadowElevation = if (eInkMode) 0.dp else 1.5.dp,
            color = if (eInkMode) Color.White else scheme.surfaceContainer,
        ) {
            Box(Modifier.fillMaxSize()) {
                BookCoverVisual(book = book, eInkMode = eInkMode, compact = false)

                if (isSelected && !eInkMode) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(scheme.primary.copy(alpha = 0.20f))
                    )
                }

                // Format tag on top-left
                Surface(
                    color = if (eInkMode) Color.White else Color.Black.copy(alpha = 0.68f),
                    border = if (eInkMode) BorderStroke(1.dp, Color.Black) else null,
                    shape = RoundedCornerShape(bottomEnd = 7.dp),
                    modifier = Modifier.align(Alignment.TopStart),
                ) {
                    Text(
                        text = if (book.contentType == BookContentType.COMIC && book.format in setOf(BookFormat.EPUB, BookFormat.MOBI, BookFormat.AZW3)) {
                            "${book.format.label}·漫"
                        } else {
                            book.format.label
                        },
                        color = if (eInkMode) Color.Black else Color.White,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }

                // Corner reading status pill (above the thin bottom progress bar)
                ReadStatusCornerBadge(
                    book = book,
                    eInkMode = eInkMode,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(bottom = if (progressFraction > 0f) 4.dp else 0.dp),
                )

                // Thin bottom-edge linear reading progress bar
                if (progressFraction > 0f) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(4.dp)
                            .background(
                                if (eInkMode) Color(0xFFEDEDED)
                                else Color.Black.copy(alpha = 0.36f)
                            )
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(progressFraction)
                                .background(
                                    when {
                                        eInkMode -> Color.Black
                                        book.isMarkedOrFinishedRead -> scheme.primary
                                        else -> scheme.tertiary
                                    }
                                )
                        )
                    }
                }

                if (isSelectionMode) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                            .then(
                                if (eInkMode) Modifier.border(1.dp, Color.Black, CircleShape) else Modifier
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                            contentDescription = if (isSelected) "已選取" else "未選取",
                            tint = when {
                                isSelected && eInkMode -> Color.Black
                                isSelected -> scheme.primary
                                else -> Color(0xFF6B7280)
                            },
                            modifier = Modifier.size(22.dp),
                        )
                    }
                } else {
                    CardOverflowScrimButton(
                        eInkMode = eInkMode,
                        contentDescription = "管理書籍",
                        onClick = onMoreClick,
                        modifier = Modifier.align(Alignment.TopEnd),
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = book.title,
            style = titleStyle,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = if (eInkMode) Color.Black else scheme.onBackground,
        )
        Text(
            text = subtitleOverride ?: book.author.ifBlank { "未知作者" },
            style = authorStyle,
            color = if (eInkMode) Color(0xFF222222) else scheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun BookLongPressDropdownMenu(
    book: BookItem,
    expanded: Boolean,
    createFolderLabel: String,
    onDismiss: () -> Unit,
    onOpenBook: () -> Unit,
    onCreateFolder: () -> Unit,
    onMoveToFolder: () -> Unit,
    onToggleReadStatus: () -> Unit,
    onEditInfoAndTags: () -> Unit,
    onStartBatchSelect: () -> Unit,
    onDeleteBook: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
    ) {
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.Book, contentDescription = null, modifier = Modifier.size(18.dp)) },
            text = { Text("開啟閱讀") },
            onClick = {
                onDismiss()
                onOpenBook()
            },
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp)) },
            text = { Text(createFolderLabel) },
            onClick = {
                onDismiss()
                onCreateFolder()
            },
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp)) },
            text = { Text("移至資料夾…") },
            onClick = {
                onDismiss()
                onMoveToFolder()
            },
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp)) },
            text = { Text(if (book.isMarkedOrFinishedRead) "設為未讀" else "標記已讀") },
            onClick = {
                onDismiss()
                onToggleReadStatus()
            },
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.LocalOffer, contentDescription = null, modifier = Modifier.size(18.dp)) },
            text = { Text("書籍資訊與標籤…") },
            onClick = {
                onDismiss()
                onEditInfoAndTags()
            },
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.CheckBox, contentDescription = null, modifier = Modifier.size(18.dp)) },
            text = { Text("批次多選") },
            onClick = {
                onDismiss()
                onStartBatchSelect()
            },
        )
        HorizontalDivider()
        DropdownMenuItem(
            leadingIcon = {
                Icon(Icons.Default.Delete, contentDescription = null, tint = scheme.error, modifier = Modifier.size(18.dp))
            },
            text = { Text("刪除書籍", color = scheme.error) },
            onClick = {
                onDismiss()
                onDeleteBook()
            },
        )
    }
}

@Composable
private fun CardOverflowScrimButton(
    eInkMode: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(40.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.TopEnd,
    ) {
        Surface(
            color = if (eInkMode) Color.White else Color.Black.copy(alpha = 0.56f),
            border = if (eInkMode) BorderStroke(1.dp, Color.Black) else null,
            shape = CircleShape,
            modifier = Modifier
                .padding(top = 4.dp, end = 4.dp)
                .size(28.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Default.MoreVert,
                    contentDescription = contentDescription,
                    tint = if (eInkMode) Color.Black else Color.White,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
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
    onMoreClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val containerColor = when {
        isSelected && eInkMode -> Color(0xFFEDEDED)
        isSelected -> scheme.primaryContainer.copy(alpha = 0.45f)
        eInkMode -> Color.White
        else -> scheme.surface
    }
    val borderColor = when {
        isSelected && eInkMode -> Color.Black
        isSelected -> scheme.primary
        eInkMode -> Color.Black
        else -> scheme.outlineVariant
    }

    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        colors = CardDefaults.outlinedCardColors(containerColor = containerColor),
        border = BorderStroke(if (isSelected) 2.dp else if (eInkMode) 1.25.dp else 1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isSelectionMode) {
                Icon(
                    imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    contentDescription = if (isSelected) "已選取" else "未選取",
                    tint = when {
                        isSelected && eInkMode -> Color.Black
                        isSelected -> scheme.primary
                        else -> scheme.onSurfaceVariant
                    },
                    modifier = Modifier
                        .padding(end = 10.dp)
                        .size(24.dp),
                )
            }
            Surface(
                modifier = Modifier
                    .width(48.dp)
                    .height(68.dp),
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(0.75.dp, if (eInkMode) Color.Black else scheme.outlineVariant),
            ) {
                BookCoverVisual(book = book, eInkMode = eInkMode, compact = true)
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
                val folderPrefix = if (showFolderBadge && book.folderPath.isNotBlank()) "📁 ${book.folderPath} · " else ""
                val tagsSuffix = if (book.tags.isNotEmpty()) " · " + book.tags.joinToString(" ") { "#$it" } else ""
                Text(
                    text = "$folderPrefix${book.author.ifBlank { "未知作者" }} · ${book.format.label}$tagsSuffix",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (eInkMode) Color(0xFF222222) else scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (book.isInProgress) {
                    Spacer(Modifier.height(5.dp))
                    ReadifyLinearProgress(
                        progress = book.readingProgress.coerceIn(0.02f, 0.99f),
                        modifier = Modifier.fillMaxWidth(0.65f),
                    )
                }
            }
            if (book.isMarkedOrFinishedRead) {
                Surface(
                    color = if (eInkMode) Color.Black else scheme.primaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.padding(end = 4.dp),
                ) {
                    Text(
                        text = "已讀",
                        color = if (eInkMode) Color.White else scheme.onPrimaryContainer,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            } else if (book.isInProgress) {
                Surface(
                    color = if (eInkMode) Color(0xFFEDEDED) else scheme.tertiaryContainer,
                    border = if (eInkMode) BorderStroke(1.dp, Color.Black) else null,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.padding(end = 4.dp),
                ) {
                    Text(
                        text = "${book.displayProgressPercent}%",
                        color = if (eInkMode) Color.Black else scheme.onTertiaryContainer,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
            if (!isSelectionMode) {
                IconButton(onClick = onMoreClick) {
                    Icon(Icons.Default.MoreVert, contentDescription = "管理書籍")
                }
            }
        }
    }
}

@Composable
internal fun BookCoverVisual(
    book: BookItem,
    eInkMode: Boolean,
    compact: Boolean = false,
) {
    val cleanPath = book.coverPath?.takeIf { it.isNotBlank() }
    var coverBitmap by remember(cleanPath) {
        mutableStateOf(cleanPath?.let { ShelfCoverMemoryCache.get(it) })
    }

    LaunchedEffect(cleanPath, compact) {
        if (cleanPath == null) {
            coverBitmap = null
        } else if (coverBitmap == null) {
            val decoded = withContext(Dispatchers.IO) {
                decodeDownsampledCover(cleanPath, reqMaxPx = if (compact) 260 else 560)
            }
            if (decoded != null) {
                ShelfCoverMemoryCache.put(cleanPath, decoded)
                coverBitmap = decoded
            }
        }
    }

    val bmp = coverBitmap
    if (bmp != null) {
        Box(Modifier.fillMaxSize()) {
            Image(
                bitmap = bmp,
                contentDescription = book.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            // Subtle book-spine crease highlight on left edge (omitted in E-Ink mode)
            if (!eInkMode && !compact) {
                Row(modifier = Modifier.fillMaxHeight()) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(3.dp)
                            .background(Color.Black.copy(alpha = 0.22f))
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(1.dp)
                            .background(Color.White.copy(alpha = 0.26f))
                    )
                }
            }
        }
    } else {
        ReadifyBookCoverFallback(
            title = book.title,
            author = book.author,
            format = book.format,
            eInkMode = eInkMode,
            compact = compact,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
