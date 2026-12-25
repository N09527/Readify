package com.inkflow.reader.desktop.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkflow.reader.desktop.LocalFileAsyncImage
import com.inkflow.reader.extensions.OnlineWorkRecord
import com.inkflow.reader.model.*
import com.inkflow.reader.parser.NaturalSort
import com.inkflow.reader.sync.CloudLibraryModel
import com.inkflow.reader.sync.CloudOnlyBook
import kotlin.math.abs

private data class ShelfSubfolderSummary(
    val fullPath: String,
    val name: String,
    val totalBooksInside: Int,
    val directChildFolderCount: Int,
    val previewCoverPaths: List<String>,
    val allFinishedRead: Boolean = false,
    val latestAddedTime: Long = 0L
)

internal fun sortDesktopShelfBooks(
    books: List<BookItem>,
    sortField: ShelfSortField,
    sortAscending: Boolean,
    isDefaultUnfiltered: Boolean,
    statusFilter: ReadStatusFilter = ReadStatusFilter.ALL
): List<BookItem> {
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
        if (statusFilter == ReadStatusFilter.ALL && aRead != bRead) {
            return@Comparator if (aRead) 1 else -1
        }

        val primary = when (sortField) {
            ShelfSortField.ADDED_TIME -> {
                if (statusFilter == ReadStatusFilter.READING) {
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
    return books.sortedWith(comparator)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun BookshelfScreen(
    books: List<BookItem>,
    onlineWorksMap: Map<String, OnlineWorkRecord>,
    savedFolders: Set<String>,
    currentFolder: String,
    onNavigateFolder: (String) -> Unit,
    settings: ReaderSettings,
    isImporting: Boolean,
    statusBanner: String?,
    onDismissBanner: () -> Unit,
    onImportFilesClick: () -> Unit,
    onImportFolderClick: () -> Unit,
    onOpenBook: (BookItem) -> Unit,
    onOpenExtensionsHub: () -> Unit,
    onOpenCloudSync: () -> Unit,
    onUpdateSettings: (ReaderSettings) -> Unit,
    onCreateFolder: (String) -> Unit,
    onRenameFolder: (oldPath: String, newName: String) -> Unit,
    onMoveFolder: (oldPath: String, newParentPath: String) -> Unit,
    onDeleteFolder: (folderPath: String, deleteBooksInside: Boolean) -> Unit,
    onMoveBooksToFolder: (Set<String>, String) -> Unit,
    onSetBooksReadStatus: (Set<String>, Boolean) -> Unit,
    onUpdateBookTags: (String, List<String>) -> Unit,
    onAddBatchTags: (Set<String>, List<String>) -> Unit,
    onToggleBookContentType: (BookItem) -> Unit,
    onDeleteBooks: (Set<String>) -> Unit,
    shelfSource: ShelfSource,
    onShelfSourceChange: (ShelfSource) -> Unit,
    cloudLibrary: CloudLibraryModel,
    onRefreshCloudLibrary: () -> Unit,
    onRetrieveCloudBook: (CloudOnlyBook) -> Unit,
    onConfirmCloudDelete: () -> Unit,
) {
    val eInk = LocalEInkMode.current
    val searchFocusRequester = remember { FocusRequester() }
    val cloudState by cloudLibrary.state.collectAsState()
    val isCloudOnly = shelfSource == ShelfSource.CLOUD

    var searchQuery by remember { mutableStateOf("") }
    var compactSearchExpanded by remember { mutableStateOf(false) }
    var statusFilter by remember { mutableStateOf(ReadStatusFilter.ALL) }
    var selectedTag by remember { mutableStateOf<String?>(null) }
    var isGridView by remember { mutableStateOf(true) }

    var selectionMode by remember { mutableStateOf(false) }
    var selectedBookIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    // Dialog & menu states
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var newFolderInput by remember { mutableStateOf("") }

    var folderToRename by remember { mutableStateOf<String?>(null) }
    var renameFolderInput by remember { mutableStateOf("") }

    var folderToMove by remember { mutableStateOf<String?>(null) }
    var folderToDelete by remember { mutableStateOf<String?>(null) }

    var booksToMoveFolder by remember { mutableStateOf<Set<String>?>(null) }
    var booksPendingDelete by remember { mutableStateOf<Set<String>?>(null) }
    var bookForTagEdit by remember { mutableStateOf<BookItem?>(null) }
    var batchTagDialogOpen by remember { mutableStateOf(false) }
    var tagEditorInput by remember { mutableStateOf("") }

    var showSortMenu by remember { mutableStateOf(false) }
    var showCoverSizeMenu by remember { mutableStateOf(false) }
    var showCompactImportMenu by remember { mutableStateOf(false) }
    var showShelfDisplayDialog by remember { mutableStateOf(false) }
    var showEmptySpaceMenu by remember { mutableStateOf(false) }
    var emptySpaceMenuOffset by remember { mutableStateOf(DpOffset.Zero) }
    val density = LocalDensity.current

    val normCurrentFolder = FolderPaths.normalize(currentFolder)

    val allKnownFolders = remember(books, savedFolders) {
        (savedFolders + books.map { it.folderPath })
            .flatMap { FolderPaths.ancestorsAndSelf(it) }
            .toSortedSet(NaturalSort.COMPARATOR)
    }

    val folderBookCounts = remember(books, allKnownFolders) {
        allKnownFolders.associateWith { folder ->
            books.count { FolderPaths.isInsideOrEqual(it.folderPath, folder) }
        }
    }

    val allKnownTags = remember(books) {
        books.flatMap { it.tags }.distinct().sortedWith(NaturalSort.COMPARATOR)
    }

    val isSearchOrGlobalFilter = searchQuery.isNotBlank() || selectedTag != null

    val directSubfolders = remember(
        allKnownFolders,
        books,
        normCurrentFolder,
        isSearchOrGlobalFilter,
        settings.shelfSortField,
        settings.shelfSortAscending
    ) {
        if (isSearchOrGlobalFilter) emptyList()
        else {
            val summaries = allKnownFolders
                .filter { FolderPaths.parentOf(it) == normCurrentFolder }
                .map { subPath ->
                    val insideBooks = books.filter { FolderPaths.isInsideOrEqual(it.folderPath, subPath) }
                    val childDirs = allKnownFolders.count { FolderPaths.parentOf(it) == subPath }
                    val covers = insideBooks.mapNotNull { it.coverPath?.takeIf { p -> p.isNotBlank() } }.take(4)
                    val allRead = insideBooks.isNotEmpty() && insideBooks.all { it.isMarkedOrFinishedRead }
                    val latestAdded = insideBooks.maxOfOrNull { it.addedTime } ?: 0L
                    ShelfSubfolderSummary(
                        fullPath = subPath,
                        name = FolderPaths.nameOf(subPath),
                        totalBooksInside = insideBooks.size,
                        directChildFolderCount = childDirs,
                        previewCoverPaths = covers,
                        allFinishedRead = allRead,
                        latestAddedTime = latestAdded
                    )
                }
            summaries.sortedWith(
                Comparator { a, b ->
                    if (a.allFinishedRead != b.allFinishedRead) {
                        return@Comparator if (a.allFinishedRead) 1 else -1
                    }
                    val primary = when (settings.shelfSortField) {
                        ShelfSortField.ADDED_TIME -> a.latestAddedTime.compareTo(b.latestAddedTime)
                        ShelfSortField.TITLE, ShelfSortField.AUTHOR ->
                            NaturalSort.compareNatural(a.name.lowercase(), b.name.lowercase())
                    }
                    val ordered = if (settings.shelfSortAscending) primary else -primary
                    if (ordered != 0) ordered else NaturalSort.compareNatural(a.fullPath.lowercase(), b.fullPath.lowercase())
                }
            )
        }
    }

    val filteredBooks = remember(
        books,
        normCurrentFolder,
        searchQuery,
        statusFilter,
        selectedTag,
        settings.shelfSortField,
        settings.shelfSortAscending
    ) {
        val q = searchQuery.trim().lowercase()
        val base = books.filter { book ->
            val folderOk = if (isSearchOrGlobalFilter) {
                FolderPaths.isInsideOrEqual(book.folderPath, normCurrentFolder)
            } else {
                FolderPaths.normalize(book.folderPath) == normCurrentFolder
            }
            val queryOk = q.isEmpty() || book.title.lowercase().contains(q) || book.author.lowercase().contains(q) ||
                book.tags.any { it.lowercase().contains(q) }
            val statusOk = when (statusFilter) {
                ReadStatusFilter.ALL -> true
                ReadStatusFilter.UNREAD -> book.isUnread
                ReadStatusFilter.READING -> book.isInProgress
                ReadStatusFilter.FINISHED -> book.isMarkedOrFinishedRead
            }
            val tagOk = selectedTag == null || selectedTag in book.tags
            folderOk && queryOk && statusOk && tagOk
        }

        val isDefaultUnfiltered = statusFilter == ReadStatusFilter.ALL && selectedTag == null && q.isEmpty()
        sortDesktopShelfBooks(
            books = base,
            sortField = settings.shelfSortField,
            sortAscending = settings.shelfSortAscending,
            isDefaultUnfiltered = isDefaultUnfiltered,
            statusFilter = statusFilter
        )
    }

    val visibleCloudBooks = remember(shelfSource, cloudState.books, books, selectedTag, searchQuery) {
        ShelfSources.visibleCloudBooks(
            source = shelfSource,
            cloudBooks = cloudState.books.orEmpty(),
            localIds = books.mapTo(HashSet()) { it.id },
            hasTagFilter = selectedTag != null,
            query = searchQuery,
        )
    }
    val shelfEntries = remember(
        shelfSource,
        filteredBooks,
        visibleCloudBooks,
        settings.shelfSortField,
        settings.shelfSortAscending,
        statusFilter
    ) {
        ShelfSources.merge(
            source = shelfSource,
            localBooks = filteredBooks,
            cloudBooks = visibleCloudBooks,
            sortField = settings.shelfSortField,
            ascending = settings.shelfSortAscending,
            finishedLast = statusFilter == ReadStatusFilter.ALL,
        )
    }
    val shownSubfolders = if (isCloudOnly) emptyList() else directSubfolders
    val canUseCloud = cloudState.busy == null && !selectionMode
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

    // Fixed SEPIA lock bug: explicitly picking Light / Dark / System always updates cleanly
    fun applyAppThemeMode(mode: AppThemeMode) {
        val syncedReaderTheme = when (mode) {
            AppThemeMode.SYSTEM -> ReaderTheme.SYSTEM
            AppThemeMode.LIGHT -> ReaderTheme.DAY
            AppThemeMode.DARK -> ReaderTheme.NIGHT
        }
        onUpdateSettings(
            settings.copy(
                eInkMode = false,
                appThemeMode = mode,
                theme = syncedReaderTheme
            )
        )
    }

    var wheelZoomCooldownMs by remember { mutableLongStateOf(0L) }
    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { evt ->
                if (evt.type == KeyEventType.KeyDown && evt.key == Key.F && (evt.isCtrlPressed || evt.isMetaPressed)) {
                    compactSearchExpanded = true
                    runCatching { searchFocusRequester.requestFocus() }
                    true
                } else false
            }
    ) {
        val windowWidth = maxWidth
        // Too low for a fixed header: the card, tabs and filters then scroll with the books.
        val isLowWindow = maxHeight < 480.dp
        val isDesktopStudio = windowWidth >= 860.dp
        val isNarrow = windowWidth < 520.dp
        val isUltraNarrow = windowWidth < 380.dp
        val contentSidePad = when {
            isUltraNarrow -> 10.dp
            isDesktopStudio -> 20.dp
            else -> 14.dp
        }
        val availableMainWidth = if (isDesktopStudio) (windowWidth - 217.dp).coerceAtLeast(200.dp) else windowWidth

        Row(modifier = Modifier.fillMaxSize()) {
            // ---------------- Left Desktop Studio Sidebar (>= 860dp) ----------------
            if (isDesktopStudio) {
                DesktopShelfSidebar(
                    totalBookCount = books.size,
                    allKnownFolders = allKnownFolders.toList(),
                    folderBookCounts = folderBookCounts,
                    currentFolder = normCurrentFolder,
                    settings = settings,
                    onNavigateFolder = { path ->
                        // The cloud tab has no folders, so picking one leaves it.
                        if (isCloudOnly) onShelfSourceChange(ShelfSource.ALL)
                        onNavigateFolder(path)
                    },
                    onOpenExtensionsHub = onOpenExtensionsHub,
                    onOpenCloudSync = onOpenCloudSync,
                    onRenameFolder = { path ->
                        folderToRename = path
                        renameFolderInput = FolderPaths.nameOf(path)
                    },
                    onMoveFolder = { path -> folderToMove = path },
                    onDeleteFolder = { path -> folderToDelete = path },
                    onApplyAppTheme = ::applyAppThemeMode,
                    onToggleEInk = { onUpdateSettings(settings.copy(eInkMode = !settings.eInkMode)) },
                    modifier = Modifier.width(216.dp).fillMaxHeight()
                )
                VerticalDivider(
                    thickness = if (eInk) 1.25.dp else 1.dp,
                    color = if (eInk) Color.Black else MaterialTheme.colorScheme.outlineVariant
                )
            }

            val shelfTitle = when {
                isCloudOnly -> if (cloudState.books == null) "雲端" else "雲端 ${visibleCloudBooks.size} 本"
                normCurrentFolder.isEmpty() -> "Readify 書架"
                else -> FolderPaths.nameOf(normCurrentFolder)
            }

            // Continue reading, source tabs, folder location and filters
            val shelfHeader: @Composable (sidePad: Dp) -> Unit = { sidePad ->
                Column(modifier = Modifier.fillMaxWidth()) {
                    continueReadingBook?.let { book ->
                        ContinueReadingCard(
                            book = book,
                            position = continueReadingPosition(
                                book = book,
                                pdfReflowMode = settings.pdfReflowMode,
                                onlineChapterName = onlineWorksMap[book.localPath]?.nextChapterToRead()?.name,
                            ),
                            onContinue = { onOpenBook(book) },
                            modifier = Modifier.padding(horizontal = sidePad, vertical = 4.dp)
                        )
                    }

                    ShelfSourceTabs(
                        selectedSource = shelfSource,
                        onSelect = { source ->
                            // Only books on this device can be selected.
                            if (source == ShelfSource.CLOUD) {
                                selectionMode = false
                                selectedBookIds = emptySet()
                            }
                            onShelfSourceChange(source)
                        },
                        modifier = Modifier.padding(horizontal = sidePad, vertical = 4.dp)
                    )
                    if (isCloudOnly) {
                        CloudShelfStatusRow(
                            state = cloudState,
                            onRetry = onRefreshCloudLibrary,
                            modifier = Modifier.padding(horizontal = sidePad, vertical = 4.dp)
                        )
                    }

                    // Folder Breadcrumb (when inside a folder)
                    if (!isCloudOnly && normCurrentFolder.isNotEmpty()) {
                        FolderBreadcrumbBar(
                            currentFolder = normCurrentFolder,
                            onNavigateFolder = onNavigateFolder,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = sidePad, vertical = 2.dp)
                        )
                    }

                    // Row 1: Read Status Filter Strip
                    if (!isCloudOnly) Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = sidePad, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ReadifySlidingFilterBar(
                            items = ReadStatusFilter.entries,
                            selectedItem = statusFilter,
                            itemLabel = { it.label },
                            onSelect = { statusFilter = it },
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Text(
                            text = "共 ${filteredBooks.size} 本" +
                                (if (visibleCloudBooks.isNotEmpty() && !isUltraNarrow) " · 雲端 ${visibleCloudBooks.size} 本" else "") +
                                (if (directSubfolders.isNotEmpty()) " · ${directSubfolders.size} 資料夾" else ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }

                    // Row 2: #Tag Filter Strip (Directly Below Reading Status)
                    if (!isCloudOnly && allKnownTags.isNotEmpty()) {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth().padding(start = sidePad, end = sidePad, bottom = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            item(key = "desktop_tag_leading_icon") {
                                Icon(
                                    Icons.Default.LocalOffer,
                                    contentDescription = "標籤分類",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(end = 2.dp).size(15.dp)
                                )
                            }
                            if (selectedTag != null) {
                                item(key = "desktop_clear_tag") {
                                    AssistChip(
                                        onClick = { selectedTag = null },
                                        leadingIcon = {
                                            Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(14.dp))
                                        },
                                        label = { Text("清除標籤", fontSize = 12.sp) },
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    )
                                }
                            }
                            items(allKnownTags, key = { it }) { tag ->
                                FilterChip(
                                    selected = selectedTag == tag,
                                    onClick = { selectedTag = if (selectedTag == tag) null else tag },
                                    label = { Text("#$tag", fontSize = 12.sp) },
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                )
                            }
                        }
                    }
                }
            }

            // ---------------- Right Main Shelf Workspace ----------------
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                // Top Header Surface
                Surface(
                    color = if (eInk) Color.White else MaterialTheme.colorScheme.surface,
                    tonalElevation = if (eInk) 0.dp else 1.dp
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (isDesktopStudio) {
                            // Wide Single-Row Command Bar
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = contentSidePad, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                // Folder Location
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    if (!isCloudOnly && normCurrentFolder.isNotEmpty()) {
                                        ReadifyTooltipIconButton(
                                            tooltip = "返回上層資料夾 (Alt+←)",
                                            onClick = { onNavigateFolder(FolderPaths.parentOf(normCurrentFolder)) },
                                            size = 32.dp
                                        ) {
                                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回上層", modifier = Modifier.size(18.dp))
                                        }
                                    }
                                    Text(
                                        text = shelfTitle,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 16.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                // Ctrl+F Search Input
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    placeholder = { Text("搜尋書名、作者、#標籤 (Ctrl+F)", fontSize = 12.sp) },
                                    singleLine = true,
                                    leadingIcon = {
                                        Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(17.dp))
                                    },
                                    trailingIcon = if (searchQuery.isNotEmpty()) {
                                        {
                                            IconButton(
                                                onClick = { searchQuery = "" },
                                                modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand)
                                            ) {
                                                Icon(Icons.Default.Clear, contentDescription = "清除搜尋", modifier = Modifier.size(15.dp))
                                            }
                                        }
                                    } else null,
                                    modifier = Modifier
                                        .widthIn(min = 190.dp, max = 250.dp)
                                        .focusRequester(searchFocusRequester),
                                    textStyle = LocalTextStyle.current.copy(fontSize = 13.sp),
                                    shape = RoundedCornerShape(if (eInk) 6.dp else 10.dp)
                                )

                                // Primary Import & Folder Actions
                                Button(
                                    onClick = onImportFilesClick,
                                    enabled = !isImporting,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                    shape = RoundedCornerShape(if (eInk) 6.dp else 10.dp),
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("匯入", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }

                                OutlinedButton(
                                    onClick = onImportFolderClick,
                                    enabled = !isImporting,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                    shape = RoundedCornerShape(if (eInk) 6.dp else 10.dp),
                                    border = BorderStroke(1.dp, if (eInk) Color.Black else MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                ) {
                                    Icon(Icons.Default.DriveFolderUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("資料夾", fontSize = 12.sp)
                                }

                                VerticalDivider(modifier = Modifier.height(24.dp))

                                // Grid / List Segmented Toggle
                                Surface(
                                    shape = RoundedCornerShape(if (eInk) 6.dp else 9.dp),
                                    color = if (eInk) Color.White else MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(1.dp, if (eInk) Color.Black else MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        ReadifyTooltipIconButton(
                                            tooltip = "封面網格檢視",
                                            onClick = { isGridView = true },
                                            size = 32.dp
                                        ) {
                                            Icon(
                                                Icons.Default.GridView,
                                                contentDescription = "封面網格",
                                                tint = if (isGridView) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(17.dp)
                                            )
                                        }
                                        ReadifyTooltipIconButton(
                                            tooltip = "詳細清單檢視",
                                            onClick = { isGridView = false },
                                            size = 32.dp
                                        ) {
                                            Icon(
                                                Icons.AutoMirrored.Filled.ViewList,
                                                contentDescription = "詳細清單",
                                                tint = if (!isGridView) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(17.dp)
                                            )
                                        }
                                    }
                                }

                                // Cover Size Menu
                                Box {
                                    ReadifyTooltipIconButton(
                                        tooltip = "封面尺寸 (${settings.shelfCoverSize.label} · Ctrl+滾輪)",
                                        onClick = { showCoverSizeMenu = true },
                                        size = 34.dp
                                    ) {
                                        Icon(Icons.Default.PhotoSizeSelectLarge, contentDescription = "封面尺寸", modifier = Modifier.size(19.dp))
                                    }
                                    DropdownMenu(expanded = showCoverSizeMenu, onDismissRequest = { showCoverSizeMenu = false }) {
                                        ShelfCoverSize.entries.forEach { sz ->
                                            val active = settings.shelfCoverSize == sz
                                            DropdownMenuItem(
                                                leadingIcon = if (active) ({ Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }) else null,
                                                text = { Text("封面尺寸：${sz.label}") },
                                                onClick = {
                                                    onUpdateSettings(settings.copy(shelfCoverSize = sz))
                                                    showCoverSizeMenu = false
                                                }
                                            )
                                        }
                                    }
                                }

                                // Sort Menu
                                Box {
                                    ReadifyTooltipIconButton(
                                        tooltip = "排序：${settings.shelfSortField.label} ${if (settings.shelfSortAscending) "↑" else "↓"}",
                                        onClick = { showSortMenu = true },
                                        size = 34.dp
                                    ) {
                                        Icon(Icons.Default.Sort, contentDescription = "排序方式", modifier = Modifier.size(19.dp))
                                    }
                                    DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                                        ShelfSortField.entries.forEach { field ->
                                            val selected = settings.shelfSortField == field
                                            val arrow = if (selected) (if (settings.shelfSortAscending) " ↑" else " ↓") else ""
                                            DropdownMenuItem(
                                                leadingIcon = if (selected) ({ Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }) else null,
                                                text = { Text("${field.label}$arrow") },
                                                onClick = {
                                                    val nextAsc = if (selected) !settings.shelfSortAscending else (field != ShelfSortField.ADDED_TIME)
                                                    onUpdateSettings(settings.copy(shelfSortField = field, shelfSortAscending = nextAsc))
                                                    showSortMenu = false
                                                }
                                            )
                                        }
                                    }
                                }

                                // Batch Selection Toggle
                                ReadifyTooltipIconButton(
                                    tooltip = if (selectionMode) "結束批次選取" else "批次選取管理",
                                    onClick = {
                                        selectionMode = !selectionMode
                                        if (!selectionMode) selectedBookIds = emptySet()
                                    },
                                    enabled = !isCloudOnly,
                                    size = 34.dp
                                ) {
                                    Icon(
                                        if (selectionMode) Icons.Default.Close else Icons.Default.Checklist,
                                        contentDescription = "批次選取",
                                        tint = if (selectionMode) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                        } else {
                            // Compact Header (< 860dp down to 280dp — zero clipping!)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = contentSidePad, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (!isCloudOnly && normCurrentFolder.isNotEmpty()) {
                                    IconButton(
                                        onClick = { onNavigateFolder(FolderPaths.parentOf(normCurrentFolder)) },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回上層資料夾")
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = shelfTitle,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = if (isUltraNarrow) 16.sp else 18.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (!isNarrow) {
                                        Text(
                                            text = "拖放檔案直接匯入 · Ctrl+滾輪縮放封面",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                ReadifyTooltipIconButton(
                                    tooltip = "搜尋 (Ctrl+F)",
                                    onClick = { compactSearchExpanded = !compactSearchExpanded },
                                    size = 34.dp
                                ) {
                                    Icon(
                                        Icons.Default.Search,
                                        contentDescription = "搜尋",
                                        tint = if (searchQuery.isNotEmpty() || compactSearchExpanded) MaterialTheme.colorScheme.primary else LocalContentColor.current
                                    )
                                }

                                Box {
                                    ReadifyTooltipIconButton(
                                        tooltip = "匯入書籍",
                                        onClick = { showCompactImportMenu = true },
                                        enabled = !isImporting,
                                        size = 34.dp
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = "匯入書籍")
                                    }
                                    DropdownMenu(
                                        expanded = showCompactImportMenu,
                                        onDismissRequest = { showCompactImportMenu = false }
                                    ) {
                                        DropdownMenuItem(
                                            leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                                            text = { Text("匯入書籍檔案") },
                                            onClick = {
                                                showCompactImportMenu = false
                                                onImportFilesClick()
                                            }
                                        )
                                        DropdownMenuItem(
                                            leadingIcon = { Icon(Icons.Default.DriveFolderUpload, contentDescription = null) },
                                            text = { Text("匯入整個資料夾") },
                                            onClick = {
                                                showCompactImportMenu = false
                                                onImportFolderClick()
                                            }
                                        )
                                    }
                                }

                                ReadifyTooltipIconButton(
                                    tooltip = "擴充來源中心",
                                    onClick = onOpenExtensionsHub,
                                    size = 34.dp
                                ) {
                                    Icon(Icons.Default.Extension, contentDescription = "擴充來源")
                                }

                                ReadifyTooltipIconButton(
                                    tooltip = "雲端同步與備份",
                                    onClick = onOpenCloudSync,
                                    size = 34.dp
                                ) {
                                    Icon(Icons.Default.CloudSync, contentDescription = "雲端與備份")
                                }

                                ReadifyTooltipIconButton(
                                    tooltip = "版面、排序與外觀設定",
                                    onClick = { showShelfDisplayDialog = true },
                                    size = 34.dp
                                ) {
                                    Icon(Icons.Default.Tune, contentDescription = "檢視與外觀")
                                }
                            }

                            if (compactSearchExpanded || searchQuery.isNotEmpty()) {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    placeholder = { Text("搜尋書名、作者、#標籤…", fontSize = 13.sp) },
                                    singleLine = true,
                                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                    trailingIcon = {
                                        IconButton(onClick = {
                                            if (searchQuery.isNotEmpty()) searchQuery = "" else compactSearchExpanded = false
                                        }) {
                                            Icon(Icons.Default.Clear, contentDescription = "關閉搜尋", modifier = Modifier.size(16.dp))
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = contentSidePad, vertical = 4.dp)
                                        .focusRequester(searchFocusRequester),
                                    textStyle = LocalTextStyle.current.copy(fontSize = 13.sp)
                                )
                            }
                        }

                        // Status / Import Banner
                        if (!statusBanner.isNullOrBlank()) {
                            Surface(
                                color = if (eInk) Color(0xFFEDEDED) else MaterialTheme.colorScheme.secondaryContainer,
                                border = if (eInk) BorderStroke(1.dp, Color.Black) else null,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = contentSidePad, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (isImporting) {
                                        ReadifyLoadingIndicator(size = 16.dp)
                                    } else {
                                        Icon(
                                            Icons.Default.Info,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    Text(
                                        text = statusBanner,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (!isImporting) {
                                        TextButton(
                                            onClick = onDismissBanner,
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                        ) { Text("關閉", fontSize = 12.sp) }
                                    }
                                }
                            }
                        }

                        if (!isLowWindow) shelfHeader(contentSidePad)

                        // Batch Selection Action Toolbar
                        if (selectionMode) {
                            Surface(
                                color = if (eInk) Color(0xFFEDEDED) else MaterialTheme.colorScheme.primaryContainer,
                                border = if (eInk) BorderStroke(1.dp, Color.Black) else null,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                FlowRow(
                                    modifier = Modifier.padding(horizontal = contentSidePad, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        "已選 ${selectedBookIds.size} 本",
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.align(Alignment.CenterVertically).padding(end = 4.dp)
                                    )
                                    TextButton(
                                        onClick = { selectedBookIds = filteredBooks.map { it.id }.toSet() },
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    ) { Text("全選", fontSize = 12.sp) }
                                    TextButton(
                                        onClick = { selectedBookIds = emptySet() },
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    ) { Text("取消全選", fontSize = 12.sp) }
                                    OutlinedButton(
                                        enabled = selectedBookIds.isNotEmpty(),
                                        onClick = { booksToMoveFolder = selectedBookIds },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) { Text("移至資料夾", fontSize = 12.sp) }
                                    OutlinedButton(
                                        enabled = selectedBookIds.isNotEmpty(),
                                        onClick = {
                                            tagEditorInput = ""
                                            batchTagDialogOpen = true
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) { Text("批次標籤", fontSize = 12.sp) }
                                    OutlinedButton(
                                        enabled = selectedBookIds.isNotEmpty(),
                                        onClick = {
                                            onSetBooksReadStatus(selectedBookIds, true)
                                            selectionMode = false
                                            selectedBookIds = emptySet()
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) { Text("標為已讀", fontSize = 12.sp) }
                                    OutlinedButton(
                                        enabled = selectedBookIds.isNotEmpty(),
                                        onClick = {
                                            onSetBooksReadStatus(selectedBookIds, false)
                                            selectionMode = false
                                            selectedBookIds = emptySet()
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) { Text("標為未讀", fontSize = 12.sp) }
                                    Button(
                                        enabled = selectedBookIds.isNotEmpty(),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = if (eInk) Color.Black else MaterialTheme.colorScheme.error,
                                            contentColor = Color.White
                                        ),
                                        onClick = { booksPendingDelete = selectedBookIds },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) { Text("刪除…", fontSize = 12.sp) }
                                    TextButton(onClick = {
                                        selectionMode = false
                                        selectedBookIds = emptySet()
                                    }) { Text("結束選取", fontSize = 12.sp) }
                                }
                            }
                        }

                        HorizontalDivider(
                            thickness = if (eInk) 1.25.dp else 1.dp,
                            color = if (eInk) Color.Black else MaterialTheme.colorScheme.outlineVariant
                        )
                    }
                }

                // Shelf Grid / List Content Area
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .pointerInput(settings.shelfCoverSize) {
                            awaitPointerEventScope {
                                while (true) {
                                    val evt = awaitPointerEvent(PointerEventPass.Initial)
                                    if (evt.type == PointerEventType.Scroll && evt.keyboardModifiers.isCtrlPressed) {
                                        val ch = evt.changes.firstOrNull() ?: continue
                                        val dy = ch.scrollDelta.y
                                        val now = System.currentTimeMillis()
                                        if (abs(dy) > 0.1f && now - wheelZoomCooldownMs > 140L) {
                                            wheelZoomCooldownMs = now
                                            val nextSize = if (dy < 0f) settings.shelfCoverSize.stepLarger() else settings.shelfCoverSize.stepSmaller()
                                            if (nextSize != settings.shelfCoverSize) {
                                                onUpdateSettings(settings.copy(shelfCoverSize = nextSize))
                                            }
                                            ch.consume()
                                        }
                                    }
                                }
                            }
                        }
                        .pointerInput(selectionMode, normCurrentFolder, isCloudOnly) {
                            if (!selectionMode && !isCloudOnly) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val evt = awaitPointerEvent(PointerEventPass.Main)
                                        if (evt.type == PointerEventType.Press &&
                                            evt.buttons.isSecondaryPressed &&
                                            evt.changes.none { it.isConsumed }
                                        ) {
                                            val pos = evt.changes.firstOrNull()?.position ?: continue
                                            evt.changes.forEach { it.consume() }
                                            emptySpaceMenuOffset = with(density) {
                                                DpOffset(pos.x.toDp(), pos.y.toDp())
                                            }
                                            showEmptySpaceMenu = true
                                        }
                                    }
                                }
                            }
                        }
                        .pointerInput(selectionMode, normCurrentFolder, isCloudOnly) {
                            if (!selectionMode && !isCloudOnly) {
                                detectTapGestures(
                                    onLongPress = { pos ->
                                        emptySpaceMenuOffset = with(density) {
                                            DpOffset(pos.x.toDp(), pos.y.toDp())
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
                        offset = emptySpaceMenuOffset
                    ) {
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(17.dp)) },
                            text = { Text(if (normCurrentFolder.isEmpty()) "新增資料夾…" else "新增子資料夾…") },
                            onClick = {
                                showEmptySpaceMenu = false
                                newFolderInput = ""
                                showCreateFolderDialog = true
                            }
                        )
                    }

                    if (isCloudOnly && shelfEntries.isEmpty()) {
                        Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                            if (isLowWindow) shelfHeader(contentSidePad)
                            // Until the list has been read, the status row says why there is nothing here.
                            if (cloudState.books != null) {
                                CloudShelfEmptyText(
                                    text = if (searchQuery.isBlank()) {
                                        "目前沒有只存在雲端的書。"
                                    } else {
                                        "找不到符合「${searchQuery.trim()}」的雲端書"
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    } else if (shownSubfolders.isEmpty() && shelfEntries.isEmpty()) {
                        val hasActiveFilter = searchQuery.isNotBlank() || statusFilter != ReadStatusFilter.ALL || selectedTag != null
                        Column(
                            modifier = Modifier
                                .align(if (isLowWindow) Alignment.TopCenter else Alignment.Center)
                                .verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                        if (isLowWindow) shelfHeader(contentSidePad)
                        Column(
                            modifier = Modifier
                                .widthIn(max = 500.dp)
                                .padding(if (isUltraNarrow) 16.dp else 32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = if (eInk) Color(0xFFEDEDED) else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                                border = if (eInk) BorderStroke(1.25.dp, Color.Black) else null,
                                modifier = Modifier.size(if (isUltraNarrow) 56.dp else 72.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        if (hasActiveFilter) Icons.Default.Search else Icons.Default.MenuBook,
                                        contentDescription = null,
                                        modifier = Modifier.size(if (isUltraNarrow) 28.dp else 36.dp),
                                        tint = if (eInk) Color.Black else MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            Text(
                                text = when {
                                    hasActiveFilter -> "找不到符合篩選條件的書籍"
                                    normCurrentFolder.isEmpty() -> "書架目前尚無藏書"
                                    else -> "資料夾「${FolderPaths.nameOf(normCurrentFolder)}」目前是空的"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = if (hasActiveFilter) {
                                    "請嘗試放寬關鍵字、閱讀狀態或 #標籤篩選條件。"
                                } else {
                                    "直接將 EPUB / TXT / PDF / CBZ / CBR / MOBI / AZW3 檔案或資料夾拖曳進視窗即可匯入，也可前往「擴充來源中心」探索線上作品或透過「雲端同步」還原書庫。"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (hasActiveFilter) {
                                    Button(
                                        onClick = {
                                            searchQuery = ""
                                            statusFilter = ReadStatusFilter.ALL
                                            selectedTag = null
                                        },
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    ) { Text("清除所有篩選") }
                                } else {
                                    Button(
                                        onClick = onImportFilesClick,
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("選擇書籍匯入")
                                    }
                                    OutlinedButton(
                                        onClick = onOpenExtensionsHub,
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    ) { Text("探索擴充來源") }
                                    OutlinedButton(
                                        onClick = onOpenCloudSync,
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    ) { Text("雲端同步 / 還原") }
                                }
                            }
                        }
                        }
                    } else if (isGridView) {
                        val effectiveMinColWidth = minOf(
                            settings.shelfCoverSize.minWidthDp.dp,
                            (availableMainWidth - contentSidePad * 2 - 8.dp).coerceAtLeast(104.dp)
                        )
                        val gridGap = if (isUltraNarrow) 10.dp else 16.dp
                        LazyVerticalGrid(
                            state = gridState,
                            columns = GridCells.Adaptive(minSize = effectiveMinColWidth),
                            contentPadding = PaddingValues(
                                start = contentSidePad,
                                end = contentSidePad + 10.dp,
                                top = 14.dp,
                                bottom = 20.dp
                            ),
                            horizontalArrangement = Arrangement.spacedBy(gridGap),
                            verticalArrangement = Arrangement.spacedBy(gridGap),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            if (isLowWindow) {
                                item(key = "shelf_header", span = { GridItemSpan(maxLineSpan) }) { shelfHeader(0.dp) }
                            }
                            items(shownSubfolders, key = { "folder:${it.fullPath}" }) { sub ->
                                FolderGridCard(
                                    summary = sub,
                                    onClick = { onNavigateFolder(sub.fullPath) },
                                    onRename = {
                                        folderToRename = sub.fullPath
                                        renameFolderInput = sub.name
                                    },
                                    onMove = { folderToMove = sub.fullPath },
                                    onDelete = { folderToDelete = sub.fullPath }
                                )
                            }
                            items(shelfEntries, key = { it.key }) { entry ->
                                val book = when (entry) {
                                    is ShelfEntry.Local -> entry.book
                                    is ShelfEntry.Cloud -> {
                                        CloudBookGridCard(
                                            book = entry.book,
                                            enabled = canUseCloud,
                                            onRetrieve = { onRetrieveCloudBook(entry.book) },
                                            onDelete = { cloudLibrary.askDelete(entry.book) }
                                        )
                                        return@items
                                    }
                                }
                                val onlineWork = if (book.format == BookFormat.ONLINE) onlineWorksMap[book.localPath] else null
                                val isSelected = book.id in selectedBookIds
                                Box(
                                    modifier = if (shouldAnimateBookDelta) {
                                        Modifier.animateItem(
                                            fadeInSpec = null,
                                            placementSpec = tween(
                                                durationMillis = ReadifyMotionTokens.ListItemMoveMs,
                                                easing = FastOutSlowInEasing
                                            ),
                                            fadeOutSpec = null
                                        )
                                    } else Modifier
                                ) {
                                    BookGridCard(
                                        book = book,
                                        onlineWork = onlineWork,
                                        selectionMode = selectionMode,
                                        isSelected = isSelected,
                                        onClick = {
                                            if (selectionMode) {
                                                selectedBookIds = if (isSelected) selectedBookIds - book.id else selectedBookIds + book.id
                                            } else {
                                                onOpenBook(book)
                                            }
                                        },
                                        onToggleSelect = {
                                            selectedBookIds = if (isSelected) selectedBookIds - book.id else selectedBookIds + book.id
                                        },
                                        onSelectBatch = {
                                            selectionMode = true
                                            selectedBookIds = selectedBookIds + book.id
                                        },
                                        onCreateFolder = {
                                            newFolderInput = ""
                                            showCreateFolderDialog = true
                                        },
                                        createFolderLabel = if (normCurrentFolder.isEmpty()) "新增資料夾…" else "新增子資料夾…",
                                        onMoveToFolder = { booksToMoveFolder = setOf(book.id) },
                                    onEditTags = {
                                        bookForTagEdit = book
                                        tagEditorInput = book.tags.joinToString(", ")
                                    },
                                    onToggleRead = { onSetBooksReadStatus(setOf(book.id), !book.isMarkedOrFinishedRead) },
                                    onToggleContentType = { onToggleBookContentType(book) },
                                    onRequestDelete = { booksPendingDelete = setOf(book.id) }
                                )
                                }
                            }
                        }
                        ReadifyVerticalScrollbar(
                            lazyGridState = gridState,
                            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp)
                        )
                    } else {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(
                                start = contentSidePad,
                                end = contentSidePad + 10.dp,
                                top = 12.dp,
                                bottom = 20.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            if (isLowWindow) {
                                item(key = "shelf_header") { shelfHeader(0.dp) }
                            }
                            items(shownSubfolders, key = { "folder_row:${it.fullPath}" }) { sub ->
                                FolderListRow(
                                    summary = sub,
                                    onClick = { onNavigateFolder(sub.fullPath) },
                                    onRename = {
                                        folderToRename = sub.fullPath
                                        renameFolderInput = sub.name
                                    },
                                    onMove = { folderToMove = sub.fullPath },
                                    onDelete = { folderToDelete = sub.fullPath }
                                )
                            }
                            items(shelfEntries, key = { it.key }) { entry ->
                                val book = when (entry) {
                                    is ShelfEntry.Local -> entry.book
                                    is ShelfEntry.Cloud -> {
                                        CloudBookListRow(
                                            book = entry.book,
                                            enabled = canUseCloud,
                                            onRetrieve = { onRetrieveCloudBook(entry.book) },
                                            onDelete = { cloudLibrary.askDelete(entry.book) }
                                        )
                                        return@items
                                    }
                                }
                                val onlineWork = if (book.format == BookFormat.ONLINE) onlineWorksMap[book.localPath] else null
                                val isSelected = book.id in selectedBookIds
                                Box(
                                    modifier = if (shouldAnimateBookDelta) {
                                        Modifier.animateItem(
                                            fadeInSpec = null,
                                            placementSpec = tween(
                                                durationMillis = ReadifyMotionTokens.ListItemMoveMs,
                                                easing = FastOutSlowInEasing
                                            ),
                                            fadeOutSpec = null
                                        )
                                    } else Modifier
                                ) {
                                    BookListRow(
                                        book = book,
                                        onlineWork = onlineWork,
                                        selectionMode = selectionMode,
                                        isSelected = isSelected,
                                        onClick = {
                                            if (selectionMode) {
                                                selectedBookIds = if (isSelected) selectedBookIds - book.id else selectedBookIds + book.id
                                            } else {
                                                onOpenBook(book)
                                            }
                                        },
                                        onToggleSelect = {
                                            selectedBookIds = if (isSelected) selectedBookIds - book.id else selectedBookIds + book.id
                                        },
                                        onSelectBatch = {
                                            selectionMode = true
                                            selectedBookIds = selectedBookIds + book.id
                                        },
                                        onCreateFolder = {
                                            newFolderInput = ""
                                            showCreateFolderDialog = true
                                        },
                                        createFolderLabel = if (normCurrentFolder.isEmpty()) "新增資料夾…" else "新增子資料夾…",
                                        onMoveToFolder = { booksToMoveFolder = setOf(book.id) },
                                        onEditTags = {
                                            bookForTagEdit = book
                                            tagEditorInput = book.tags.joinToString(", ")
                                        },
                                        onToggleRead = { onSetBooksReadStatus(setOf(book.id), !book.isMarkedOrFinishedRead) },
                                        onToggleContentType = { onToggleBookContentType(book) },
                                        onRequestDelete = { booksPendingDelete = setOf(book.id) }
                                    )
                                }
                            }
                        }
                        ReadifyVerticalScrollbar(
                            lazyListState = listState,
                            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp)
                        )
                    }
                }
            }
        }
    }

    // ---------------- Dialogs ----------------

    CloudDeleteConfirmDialog(cloudLibrary, enabled = cloudState.busy == null, onConfirm = onConfirmCloudDelete)

    // Compact Shelf Display, Sort & Theme Settings Dialog
    if (showShelfDisplayDialog) {
        ResponsiveModalDialog(
            title = "書架版面、排序與外觀設定",
            onDismissRequest = { showShelfDisplayDialog = false },
            buttons = {
                Button(onClick = { showShelfDisplayDialog = false }) { Text("完成") }
            }
        ) {
            SettingChipSection(label = "檢視與批次管理") {
                FilterChip(
                    selected = isGridView,
                    onClick = { isGridView = true },
                    label = { Text("封面格狀", fontSize = 12.sp) }
                )
                FilterChip(
                    selected = !isGridView,
                    onClick = { isGridView = false },
                    label = { Text("詳細清單", fontSize = 12.sp) }
                )
                FilterChip(
                    enabled = !isCloudOnly,
                    selected = selectionMode,
                    onClick = {
                        selectionMode = !selectionMode
                        if (!selectionMode) selectedBookIds = emptySet()
                        showShelfDisplayDialog = false
                    },
                    label = { Text(if (selectionMode) "結束批次選取" else "開啟批次選取", fontSize = 12.sp) }
                )
            }

            SettingChipSection(label = "封面網格尺寸") {
                ShelfCoverSize.entries.forEach { sz ->
                    FilterChip(
                        selected = settings.shelfCoverSize == sz,
                        onClick = { onUpdateSettings(settings.copy(shelfCoverSize = sz)) },
                        label = { Text(sz.label, fontSize = 12.sp) }
                    )
                }
            }

            SettingChipSection(label = "排序方式（再點一次切換升／降冪）") {
                ShelfSortField.entries.forEach { field ->
                    val selected = settings.shelfSortField == field
                    val arrow = if (selected) (if (settings.shelfSortAscending) " ↑" else " ↓") else ""
                    FilterChip(
                        selected = selected,
                        onClick = {
                            val nextAsc = if (selected) !settings.shelfSortAscending else (field != ShelfSortField.ADDED_TIME)
                            onUpdateSettings(settings.copy(shelfSortField = field, shelfSortAscending = nextAsc))
                        },
                        label = { Text("${field.label}$arrow", fontSize = 12.sp) }
                    )
                }
            }

            SettingChipSection(label = "應用程式外觀主題") {
                AppThemeMode.entries.forEach { mode ->
                    FilterChip(
                        selected = !settings.eInkMode && settings.appThemeMode == mode,
                        onClick = { applyAppThemeMode(mode) },
                        label = { Text(mode.label, fontSize = 12.sp) }
                    )
                }
                FilterChip(
                    selected = settings.eInkMode,
                    onClick = { onUpdateSettings(settings.copy(eInkMode = !settings.eInkMode)) },
                    label = { Text("電子紙 (E-Ink)", fontSize = 12.sp) }
                )
            }
        }
    }

    // Create Folder Dialog
    if (showCreateFolderDialog) {
        ResponsiveModalDialog(
            title = if (normCurrentFolder.isEmpty()) "新增書架資料夾" else "在「${FolderPaths.nameOf(normCurrentFolder)}」下新增子資料夾",
            onDismissRequest = { showCreateFolderDialog = false },
            buttons = {
                TextButton(onClick = { showCreateFolderDialog = false }) { Text("取消") }
                Button(
                    enabled = newFolderInput.isNotBlank(),
                    onClick = {
                        val full = FolderPaths.join(normCurrentFolder, newFolderInput)
                        if (full.isNotEmpty()) onCreateFolder(full)
                        showCreateFolderDialog = false
                    }
                ) { Text("建立") }
            }
        ) {
            OutlinedTextField(
                value = newFolderInput,
                onValueChange = { newFolderInput = it },
                label = { Text("資料夾名稱（可用 / 一次建立多層）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    // Rename Folder Dialog
    folderToRename?.let { targetFolder ->
        ResponsiveModalDialog(
            title = "重新命名資料夾",
            onDismissRequest = { folderToRename = null },
            buttons = {
                TextButton(onClick = { folderToRename = null }) { Text("取消") }
                Button(
                    enabled = renameFolderInput.isNotBlank(),
                    onClick = {
                        onRenameFolder(targetFolder, renameFolderInput)
                        folderToRename = null
                    }
                ) { Text("儲存") }
            }
        ) {
            OutlinedTextField(
                value = renameFolderInput,
                onValueChange = { renameFolderInput = it },
                label = { Text("新名稱") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    // Move Folder Dialog
    folderToMove?.let { movingFolder ->
        val validDestinations = remember(allKnownFolders, movingFolder) {
            listOf("") + allKnownFolders.filter { cand ->
                cand != movingFolder && !FolderPaths.isStrictDescendant(cand, movingFolder)
            }
        }
        FolderPickerDialog(
            title = "將資料夾「${FolderPaths.nameOf(movingFolder)}」移動至…",
            folders = validDestinations,
            currentSelection = FolderPaths.parentOf(movingFolder),
            onSelect = { dest ->
                onMoveFolder(movingFolder, dest)
                folderToMove = null
            },
            onDismiss = { folderToMove = null }
        )
    }

    // Delete Folder Dialog
    folderToDelete?.let { delFolder ->
        ResponsiveModalDialog(
            title = "刪除資料夾「${FolderPaths.nameOf(delFolder)}」",
            onDismissRequest = { folderToDelete = null },
            buttons = {
                TextButton(onClick = { folderToDelete = null }) { Text("取消") }
                OutlinedButton(onClick = {
                    onDeleteFolder(delFolder, false)
                    folderToDelete = null
                }) { Text("僅移除資料夾") }
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (eInk) Color.Black else MaterialTheme.colorScheme.error,
                        contentColor = Color.White
                    ),
                    onClick = {
                        onDeleteFolder(delFolder, true)
                        folderToDelete = null
                    }
                ) { Text("連同內容刪除") }
            }
        ) {
            Text("請選擇要僅移除資料夾結構（書籍移回上層目錄），還是連同資料夾內的所有書籍一併刪除？")
        }
    }

    // Delete Books Confirmation Dialog (prevents accidental 1-click deletion!)
    booksPendingDelete?.let { idsToDelete ->
        val targetTitles = remember(idsToDelete, books) {
            books.filter { it.id in idsToDelete }.map { it.title }
        }
        val titleHeader = if (targetTitles.size == 1) {
            "確認刪除「${targetTitles.first()}」？"
        } else {
            "確認刪除已選取的 ${idsToDelete.size} 本書籍？"
        }
        ResponsiveModalDialog(
            title = titleHeader,
            onDismissRequest = { booksPendingDelete = null },
            buttons = {
                TextButton(onClick = { booksPendingDelete = null }) { Text("取消") }
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (eInk) Color.Black else MaterialTheme.colorScheme.error,
                        contentColor = Color.White
                    ),
                    onClick = {
                        onDeleteBooks(idsToDelete)
                        selectedBookIds = selectedBookIds - idsToDelete
                        if (selectedBookIds.isEmpty()) selectionMode = false
                        booksPendingDelete = null
                    }
                ) { Text("確認刪除") }
            }
        ) {
            Text(
                text = if (targetTitles.size == 1) {
                    "刪除後將從 Readify 書架移除此書籍與對應的閱讀進度及書籤（您電腦原始位置的檔案不會受影響）。"
                } else {
                    "即將從書架移除 ${idsToDelete.size} 本書籍與其閱讀進度記錄，此操作無法復原。"
                },
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }

    // Move Books to Folder Dialog
    booksToMoveFolder?.let { targetIds ->
        var quickSubfolder by remember { mutableStateOf("") }
        val folderListState = rememberLazyListState()
        ResponsiveModalDialog(
            title = "移動 ${targetIds.size} 本書籍至資料夾",
            onDismissRequest = { booksToMoveFolder = null },
            scrollableBody = false,
            buttons = {
                TextButton(onClick = { booksToMoveFolder = null }) { Text("取消") }
            }
        ) {
            OutlinedTextField(
                value = quickSubfolder,
                onValueChange = { quickSubfolder = it },
                placeholder = { Text("輸入新資料夾路徑（例：漫畫/熱血）", fontSize = 13.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (quickSubfolder.isNotBlank()) {
                Button(
                    onClick = {
                        val created = FolderPaths.normalize(quickSubfolder)
                        if (created.isNotEmpty()) {
                            onMoveBooksToFolder(targetIds, created)
                            selectionMode = false
                            selectedBookIds = emptySet()
                            booksToMoveFolder = null
                        }
                    },
                    modifier = Modifier.align(Alignment.End)
                ) { Text("建立並移入") }
            }
            HorizontalDivider()
            Box(modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp)) {
                val choices = listOf("") + allKnownFolders.toList()
                LazyColumn(state = folderListState, modifier = Modifier.fillMaxWidth().padding(end = 10.dp)) {
                    items(choices) { path ->
                        ListItem(
                            leadingContent = {
                                Icon(
                                    if (path.isEmpty()) Icons.Default.Home else Icons.Default.Folder,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            },
                            headlineContent = { Text(if (path.isEmpty()) "書架根目錄" else path) },
                            modifier = Modifier
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable {
                                    onMoveBooksToFolder(targetIds, path)
                                    selectionMode = false
                                    selectedBookIds = emptySet()
                                    booksToMoveFolder = null
                                }
                        )
                    }
                }
                ReadifyVerticalScrollbar(
                    lazyListState = folderListState,
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight()
                )
            }
        }
    }

    // Single Book Edit Tags Dialog
    bookForTagEdit?.let { targetBook ->
        ResponsiveModalDialog(
            title = "編輯「${targetBook.title}」的標籤",
            onDismissRequest = { bookForTagEdit = null },
            buttons = {
                TextButton(onClick = { bookForTagEdit = null }) { Text("取消") }
                Button(onClick = {
                    val tags = tagEditorInput.split(',', '，').map { it.trim() }.filter { it.isNotBlank() }
                    onUpdateBookTags(targetBook.id, tags)
                    bookForTagEdit = null
                }) { Text("儲存") }
            }
        ) {
            OutlinedTextField(
                value = tagEditorInput,
                onValueChange = { tagEditorInput = it },
                label = { Text("多個標籤請以逗號分隔（例：科幻, 收藏）") },
                modifier = Modifier.fillMaxWidth()
            )
            if (allKnownTags.isNotEmpty()) {
                SettingChipSection("點擊快速套用現有標籤") {
                    allKnownTags.forEach { existingTag ->
                        AssistChip(
                            onClick = {
                                val currentList = tagEditorInput.split(',', '，').map { it.trim() }.filter { it.isNotBlank() }
                                if (existingTag !in currentList) {
                                    tagEditorInput = (currentList + existingTag).joinToString(", ")
                                }
                            },
                            label = { Text("#$existingTag", fontSize = 12.sp) }
                        )
                    }
                }
            }
        }
    }

    // Batch Add Tags Dialog
    if (batchTagDialogOpen) {
        ResponsiveModalDialog(
            title = "為已選取的 ${selectedBookIds.size} 本書新增標籤",
            onDismissRequest = { batchTagDialogOpen = false },
            buttons = {
                TextButton(onClick = { batchTagDialogOpen = false }) { Text("取消") }
                Button(
                    enabled = tagEditorInput.isNotBlank(),
                    onClick = {
                        val tags = tagEditorInput.split(',', '，').map { it.trim() }.filter { it.isNotBlank() }
                        onAddBatchTags(selectedBookIds, tags)
                        batchTagDialogOpen = false
                        selectionMode = false
                        selectedBookIds = emptySet()
                    }
                ) { Text("套用") }
            }
        ) {
            OutlinedTextField(
                value = tagEditorInput,
                onValueChange = { tagEditorInput = it },
                label = { Text("輸入要加入的標籤（逗號分隔）") },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

// ---------------- Desktop Studio Sidebar & Navigation Helpers ----------------

@Composable
private fun DesktopShelfSidebar(
    totalBookCount: Int,
    allKnownFolders: List<String>,
    folderBookCounts: Map<String, Int>,
    currentFolder: String,
    settings: ReaderSettings,
    onNavigateFolder: (String) -> Unit,
    onOpenExtensionsHub: () -> Unit,
    onOpenCloudSync: () -> Unit,
    onRenameFolder: (String) -> Unit,
    onMoveFolder: (String) -> Unit,
    onDeleteFolder: (String) -> Unit,
    onApplyAppTheme: (AppThemeMode) -> Unit,
    onToggleEInk: () -> Unit,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    val folderListState = rememberLazyListState()

    Surface(
        color = if (eInk) Color.White else cs.surfaceContainerLow,
        modifier = modifier
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(vertical = 14.dp)) {
            // Brand Header
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(if (eInk) 6.dp else 10.dp),
                    color = if (eInk) Color.Black else cs.primary,
                    modifier = Modifier.size(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.MenuBook,
                            contentDescription = null,
                            tint = cs.onPrimary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Readify",
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = cs.onSurface,
                        maxLines = 1
                    )
                    Text(
                        text = "松墨典藏書房",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // Primary Navigation
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SidebarNavButton(
                    icon = Icons.Default.MenuBook,
                    label = "我的書架",
                    badge = totalBookCount.toString(),
                    selected = true,
                    onClick = { if (currentFolder.isNotEmpty()) onNavigateFolder("") }
                )
                SidebarNavButton(
                    icon = Icons.Default.Extension,
                    label = "擴充來源中心",
                    selected = false,
                    onClick = onOpenExtensionsHub
                )
                SidebarNavButton(
                    icon = Icons.Default.CloudSync,
                    label = "雲端同步與備份",
                    selected = false,
                    onClick = onOpenCloudSync
                )
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 14.dp),
                color = if (eInk) Color.Black else cs.outlineVariant
            )
            Spacer(Modifier.height(10.dp))

            // Quick Folder Tree Header
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "資料夾目錄",
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(Modifier.height(4.dp))

            // Scrollable Folder Tree
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = folderListState,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxSize().padding(end = 6.dp)
                ) {
                    item(key = "tree_root") {
                        SidebarFolderItem(
                            icon = Icons.Default.Home,
                            label = "書架根目錄",
                            count = totalBookCount,
                            depth = 0,
                            selected = currentFolder.isEmpty(),
                            onClick = { onNavigateFolder("") }
                        )
                    }
                    items(allKnownFolders, key = { "tree:$it" }) { folderPath ->
                        val depth = FolderPaths.depthOf(folderPath)
                        val isCurrent = currentFolder == folderPath
                        var ctxMenuOpen by remember { mutableStateOf(false) }
                        Box {
                            SidebarFolderItem(
                                icon = if (isCurrent) Icons.Default.FolderOpen else Icons.Default.Folder,
                                label = FolderPaths.nameOf(folderPath),
                                count = folderBookCounts[folderPath] ?: 0,
                                depth = depth,
                                selected = isCurrent,
                                onClick = { onNavigateFolder(folderPath) },
                                onSecondaryClick = { ctxMenuOpen = true }
                            )
                            DropdownMenu(expanded = ctxMenuOpen, onDismissRequest = { ctxMenuOpen = false }) {
                                DropdownMenuItem(
                                    leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                    text = { Text("重新命名") },
                                    onClick = { ctxMenuOpen = false; onRenameFolder(folderPath) }
                                )
                                DropdownMenuItem(
                                    leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                    text = { Text("移動資料夾…") },
                                    onClick = { ctxMenuOpen = false; onMoveFolder(folderPath) }
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = cs.error, modifier = Modifier.size(16.dp)) },
                                    text = { Text("刪除資料夾…", color = cs.error) },
                                    onClick = { ctxMenuOpen = false; onDeleteFolder(folderPath) }
                                )
                            }
                        }
                    }
                }
                ReadifyVerticalScrollbar(
                    lazyListState = folderListState,
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight()
                )
            }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 14.dp),
                color = if (eInk) Color.Black else cs.outlineVariant
            )
            Spacer(Modifier.height(10.dp))

            // Bottom Appearance & E-Ink Quick Switcher
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "外觀與電子紙",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val themeItems = listOf(
                        AppThemeMode.SYSTEM to "系統",
                        AppThemeMode.LIGHT to "淺色",
                        AppThemeMode.DARK to "深色"
                    )
                    themeItems.forEach { (mode, shortLabel) ->
                        val active = !settings.eInkMode && settings.appThemeMode == mode
                        Surface(
                            shape = RoundedCornerShape(if (eInk) 4.dp else 7.dp),
                            color = when {
                                eInk && active -> Color(0xFFEDEDED)
                                active -> cs.primaryContainer
                                else -> Color.Transparent
                            },
                            border = BorderStroke(
                                width = if (active) 1.25.dp else 1.dp,
                                color = when {
                                    eInk -> if (active) Color.Black else Color(0xFF666666)
                                    active -> cs.primary
                                    else -> cs.outlineVariant
                                }
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(if (eInk) 4.dp else 7.dp))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { onApplyAppTheme(mode) }
                        ) {
                            Text(
                                text = shortLabel,
                                fontSize = 11.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(vertical = 5.dp)
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(if (eInk) 5.dp else 8.dp),
                    color = if (settings.eInkMode) Color.Black else Color.Transparent,
                    border = BorderStroke(
                        width = if (settings.eInkMode) 1.5.dp else 1.dp,
                        color = if (eInk) Color.Black else cs.outlineVariant
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(if (eInk) 5.dp else 8.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable(onClick = onToggleEInk)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Default.Contrast,
                                contentDescription = null,
                                tint = if (settings.eInkMode) Color.White else cs.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "電子紙高對比 (E-Ink)",
                                fontSize = 11.sp,
                                fontWeight = if (settings.eInkMode) FontWeight.Bold else FontWeight.Medium,
                                color = if (settings.eInkMode) Color.White else cs.onSurface
                            )
                        }
                        if (settings.eInkMode) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SidebarNavButton(
    icon: ImageVector,
    label: String,
    badge: String? = null,
    selected: Boolean,
    onClick: () -> Unit
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    val bg = when {
        eInk && selected -> Color(0xFFEDEDED)
        eInk -> Color.White
        selected -> cs.primaryContainer
        else -> Color.Transparent
    }
    val fg = when {
        eInk -> Color.Black
        selected -> cs.onPrimaryContainer
        else -> cs.onSurface
    }
    Surface(
        shape = RoundedCornerShape(if (eInk) 6.dp else 9.dp),
        color = bg,
        border = if (eInk && selected) BorderStroke(1.25.dp, Color.Black) else null,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(if (eInk) 6.dp else 9.dp))
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
            Text(
                text = label,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (badge != null) {
                Text(
                    text = badge,
                    fontSize = 11.sp,
                    color = fg.copy(alpha = 0.78f),
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun SidebarFolderItem(
    icon: ImageVector,
    label: String,
    count: Int,
    depth: Int,
    selected: Boolean,
    onClick: () -> Unit,
    onSecondaryClick: (() -> Unit)? = null
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    val indent = (depth.coerceAtMost(4) * 10).dp
    val bg = when {
        eInk && selected -> Color(0xFFEDEDED)
        selected -> cs.secondaryContainer
        else -> Color.Transparent
    }
    val fg = when {
        eInk -> Color.Black
        selected -> cs.onSecondaryContainer
        else -> cs.onSurface
    }
    Surface(
        shape = RoundedCornerShape(if (eInk) 5.dp else 8.dp),
        color = bg,
        border = if (eInk && selected) BorderStroke(1.dp, Color.Black) else null,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(if (eInk) 5.dp else 8.dp))
            .pointerHoverIcon(PointerIcon.Hand)
            .then(
                if (onSecondaryClick != null) {
                    Modifier.pointerInput(onSecondaryClick) {
                        awaitPointerEventScope {
                            while (true) {
                                val evt = awaitPointerEvent()
                                if (evt.type == PointerEventType.Press && evt.buttons.isSecondaryPressed) {
                                    evt.changes.forEach { it.consume() }
                                    onSecondaryClick()
                                }
                            }
                        }
                    }
                } else Modifier
            )
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(start = 8.dp + indent, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (selected) cs.primary else cs.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = count.toString(),
                fontSize = 10.sp,
                color = cs.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun FolderBreadcrumbBar(
    currentFolder: String,
    onNavigateFolder: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    if (currentFolder.isEmpty()) {
        Row(
            modifier = modifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Default.Home, contentDescription = null, tint = cs.primary, modifier = Modifier.size(18.dp))
            Text(
                text = "書架根目錄",
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    } else {
        val crumbs = FolderPaths.ancestorsAndSelf(currentFolder)
        LazyRow(
            modifier = modifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            item {
                TextButton(
                    onClick = { onNavigateFolder("") },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Icon(Icons.Default.Home, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("根目錄", fontSize = 12.sp)
                }
            }
            items(crumbs) { anc ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(15.dp)
                    )
                    val isCurrent = anc == currentFolder
                    if (isCurrent) {
                        Text(
                            text = FolderPaths.nameOf(anc),
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = cs.onSurface,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    } else {
                        TextButton(
                            onClick = { onNavigateFolder(anc) },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                        ) {
                            Text(FolderPaths.nameOf(anc), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FolderPickerDialog(
    title: String,
    folders: List<String>,
    currentSelection: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val listState = rememberLazyListState()
    ResponsiveModalDialog(
        title = title,
        onDismissRequest = onDismiss,
        scrollableBody = false,
        buttons = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    ) {
        Box(modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().padding(end = 10.dp)) {
                items(folders) { path ->
                    val isSel = path == currentSelection
                    ListItem(
                        leadingContent = {
                            Icon(
                                if (path.isEmpty()) Icons.Default.Home else Icons.Default.Folder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        headlineContent = {
                            Text(
                                text = if (path.isEmpty()) "書架根目錄" else path,
                                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal
                            )
                        },
                        trailingContent = if (isSel) {
                            { Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary) }
                        } else null,
                        modifier = Modifier
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { onSelect(path) }
                    )
                }
            }
            ReadifyVerticalScrollbar(
                lazyListState = listState,
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight()
            )
        }
    }
}

// ---------------- Editorial Folder & Book Cards + List Rows ----------------

@Composable
internal fun Modifier.desktopCardMouseBehavior(
    onSecondaryClick: () -> Unit,
    onHoverChanged: (Boolean) -> Unit
): Modifier = this
    .pointerHoverIcon(PointerIcon.Hand)
    .pointerInput(onSecondaryClick) {
        awaitPointerEventScope {
            while (true) {
                val evt = awaitPointerEvent()
                when (evt.type) {
                    PointerEventType.Enter -> onHoverChanged(true)
                    PointerEventType.Exit -> onHoverChanged(false)
                    PointerEventType.Press -> {
                        if (evt.buttons.isSecondaryPressed) {
                            evt.changes.forEach { it.consume() }
                            onSecondaryClick()
                        }
                    }
                }
            }
        }
    }

@Composable
private fun FolderGridCard(
    summary: ShelfSubfolderSummary,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    var menuOpen by remember { mutableStateOf(false) }
    var isHovered by remember { mutableStateOf(false) }

    val shape = RoundedCornerShape(if (eInk) 6.dp else 12.dp)
    val borderStroke = when {
        eInk -> BorderStroke(if (isHovered) 2.dp else 1.25.dp, Color.Black)
        isHovered -> BorderStroke(1.5.dp, cs.primary)
        else -> BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.7f))
    }

    Surface(
        shape = shape,
        color = if (eInk) Color.White else cs.surface,
        tonalElevation = if (eInk) 0.dp else (if (isHovered) 3.dp else 1.dp),
        shadowElevation = if (eInk) 0.dp else (if (isHovered) 4.dp else 1.dp),
        border = borderStroke,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .desktopCardMouseBehavior(
                onSecondaryClick = { menuOpen = true },
                onHoverChanged = { isHovered = it }
            )
            .clickable(onClick = onClick)
    ) {
        Column {
            // Exact 0.72f aspect ratio matching BookGridCard!
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.72f)
                    .background(if (eInk) Color(0xFFF6F6F6) else cs.surfaceContainer)
            ) {
                if (summary.previewCoverPaths.isNotEmpty()) {
                    // 2x2 Mini-Cover Collage
                    Column(
                        modifier = Modifier.fillMaxSize().padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        for (row in 0 until 2) {
                            Row(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                for (col in 0 until 2) {
                                    val idx = row * 2 + col
                                    val coverPath = summary.previewCoverPaths.getOrNull(idx)
                                    val cellShape = RoundedCornerShape(if (eInk) 3.dp else 6.dp)
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .clip(cellShape)
                                            .background(if (eInk) Color.White else cs.surfaceContainerHigh)
                                            .then(
                                                if (eInk) Modifier.border(0.8.dp, Color.Black, cellShape)
                                                else Modifier
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (coverPath != null) {
                                            LocalFileAsyncImage(
                                                filePath = coverPath,
                                                contentDescription = null,
                                                maxDim = 240,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                                fallback = {
                                                    Icon(
                                                        Icons.Default.MenuBook,
                                                        contentDescription = null,
                                                        tint = cs.onSurfaceVariant.copy(alpha = 0.45f),
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            )
                                        } else {
                                            Icon(
                                                Icons.Default.Folder,
                                                contentDescription = null,
                                                tint = cs.onSurfaceVariant.copy(alpha = 0.28f),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // Clean Archival Folder Plate when empty
                    Column(
                        modifier = Modifier.align(Alignment.Center).padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            Icons.Default.Folder,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = if (eInk) Color.Black else cs.primary
                        )
                        Text(
                            text = "資料夾",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                }

                // Top-left folder badge
                Surface(
                    color = if (eInk) Color.White else cs.primaryContainer.copy(alpha = 0.94f),
                    border = if (eInk) BorderStroke(1.dp, Color.Black) else null,
                    shape = RoundedCornerShape(bottomEnd = 8.dp),
                    modifier = Modifier.align(Alignment.TopStart)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            Icons.Default.Folder,
                            contentDescription = null,
                            tint = if (eInk) Color.Black else cs.onPrimaryContainer,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = "${summary.totalBooksInside} 本",
                            color = if (eInk) Color.Black else cs.onPrimaryContainer,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                // Top-right 3-dot menu
                Box(modifier = Modifier.align(Alignment.TopEnd).padding(2.dp)) {
                    IconButton(
                        onClick = { menuOpen = true },
                        modifier = Modifier.size(30.dp).pointerHoverIcon(PointerIcon.Hand)
                    ) {
                        Surface(
                            color = if (eInk) Color.White else Color.Black.copy(alpha = 0.50f),
                            border = if (eInk) BorderStroke(1.dp, Color.Black) else null,
                            shape = CircleShape
                        ) {
                            Icon(
                                Icons.Default.MoreVert,
                                contentDescription = "資料夾選單",
                                tint = if (eInk) Color.Black else Color.White,
                                modifier = Modifier.padding(3.dp).size(16.dp)
                            )
                        }
                    }
                    FolderActionDropdown(
                        expanded = menuOpen,
                        onDismiss = { menuOpen = false },
                        onRename = onRename,
                        onMove = onMove,
                        onDelete = onDelete
                    )
                }
            }

            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = summary.name,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 13.sp,
                    lineHeight = 17.sp
                )
                val subDesc = buildString {
                    append("${summary.totalBooksInside} 本書")
                    if (summary.directChildFolderCount > 0) append(" · ${summary.directChildFolderCount} 子目錄")
                }
                Text(
                    text = subDesc,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun FolderListRow(
    summary: ShelfSubfolderSummary,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    var menuOpen by remember { mutableStateOf(false) }
    var isHovered by remember { mutableStateOf(false) }

    val shape = RoundedCornerShape(if (eInk) 6.dp else 10.dp)
    Surface(
        shape = shape,
        color = if (eInk) Color.White else cs.surface,
        border = BorderStroke(
            width = if (eInk && isHovered) 1.75.dp else 1.dp,
            color = when {
                eInk -> Color.Black
                isHovered -> cs.primary
                else -> cs.outlineVariant
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .desktopCardMouseBehavior(
                onSecondaryClick = { menuOpen = true },
                onHoverChanged = { isHovered = it }
            )
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(if (eInk) 4.dp else 8.dp),
                color = if (eInk) Color(0xFFEDEDED) else cs.primaryContainer,
                border = if (eInk) BorderStroke(1.dp, Color.Black) else null,
                modifier = Modifier.size(42.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.Folder,
                        contentDescription = null,
                        tint = if (eInk) Color.Black else cs.onPrimaryContainer,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    summary.name,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${summary.totalBooksInside} 本書" +
                        if (summary.directChildFolderCount > 0) " · ${summary.directChildFolderCount} 個子資料夾" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box {
                IconButton(
                    onClick = { menuOpen = true },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Icon(Icons.Default.MoreVert, contentDescription = "資料夾選單")
                }
                FolderActionDropdown(
                    expanded = menuOpen,
                    onDismiss = { menuOpen = false },
                    onRename = onRename,
                    onMove = onMove,
                    onDelete = onDelete
                )
            }
        }
    }
}

@Composable
private fun FolderActionDropdown(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(17.dp)) },
            text = { Text("重新命名") },
            onClick = { onDismiss(); onRename() }
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(17.dp)) },
            text = { Text("移動資料夾…") },
            onClick = { onDismiss(); onMove() }
        )
        HorizontalDivider()
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(17.dp)) },
            text = { Text("刪除資料夾…", color = MaterialTheme.colorScheme.error) },
            onClick = { onDismiss(); onDelete() }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookGridCard(
    book: BookItem,
    onlineWork: OnlineWorkRecord?,
    selectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onToggleSelect: () -> Unit,
    onSelectBatch: () -> Unit,
    onCreateFolder: () -> Unit,
    createFolderLabel: String,
    onMoveToFolder: () -> Unit,
    onEditTags: () -> Unit,
    onToggleRead: () -> Unit,
    onToggleContentType: () -> Unit,
    onRequestDelete: () -> Unit
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    var menuOpen by remember { mutableStateOf(false) }
    var isHovered by remember { mutableStateOf(false) }

    val shape = RoundedCornerShape(if (eInk) 6.dp else 12.dp)
    val borderStroke = when {
        isSelected -> BorderStroke(2.2.dp, if (eInk) Color.Black else cs.primary)
        eInk -> BorderStroke(if (isHovered) 1.8.dp else 1.25.dp, Color.Black)
        isHovered -> BorderStroke(1.5.dp, cs.primary)
        else -> BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.65f))
    }

    Surface(
        shape = shape,
        color = if (eInk) Color.White else cs.surface,
        tonalElevation = if (eInk) 0.dp else (if (isHovered) 3.dp else 1.dp),
        shadowElevation = if (eInk) 0.dp else (if (isHovered) 5.dp else 1.dp),
        border = borderStroke,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .desktopCardMouseBehavior(
                onSecondaryClick = { if (!selectionMode) menuOpen = true },
                onHoverChanged = { isHovered = it }
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    if (selectionMode) onToggleSelect() else menuOpen = true
                }
            )
    ) {
        Column {
            Box(modifier = Modifier.fillMaxWidth().aspectRatio(0.72f)) {
                LocalFileAsyncImage(
                    filePath = book.coverPath,
                    contentDescription = book.title,
                    modifier = Modifier.fillMaxSize(),
                    fallback = {
                        ReadifyBookCoverFallback(
                            title = book.title,
                            author = book.author,
                            badgeLabel = book.format.label,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                )

                // Format / Unread badge top-left
                val badge = when {
                    onlineWork != null && onlineWork.unreadChapterCount > 0 -> "線上 · 未讀 ${onlineWork.unreadChapterCount}"
                    book.isMarkedOrFinishedRead -> "${book.format.label} · 已讀"
                    book.isInProgress -> "${book.format.label} · ${book.displayProgressPercent}%"
                    else -> book.format.label
                }
                Surface(
                    color = if (eInk) Color.White else Color.Black.copy(alpha = 0.68f),
                    border = if (eInk) BorderStroke(1.dp, Color.Black) else null,
                    shape = RoundedCornerShape(bottomEnd = 8.dp),
                    modifier = Modifier.align(Alignment.TopStart)
                ) {
                    Text(
                        text = badge,
                        color = if (eInk) Color.Black else Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }

                // Selection checkmark badge OR 3-dot menu top-right
                if (selectionMode) {
                    Surface(
                        shape = CircleShape,
                        color = when {
                            isSelected -> if (eInk) Color.Black else cs.primary
                            eInk -> Color.White
                            else -> Color.Black.copy(alpha = 0.48f)
                        },
                        border = BorderStroke(1.5.dp, if (eInk) Color.Black else Color.White),
                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (isSelected) {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = "已選取",
                                    tint = Color.White,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                } else {
                    Box(modifier = Modifier.align(Alignment.TopEnd).padding(2.dp)) {
                        IconButton(
                            onClick = { menuOpen = true },
                            modifier = Modifier.size(30.dp).pointerHoverIcon(PointerIcon.Hand)
                        ) {
                            Surface(
                                color = if (eInk) Color.White else Color.Black.copy(alpha = 0.52f),
                                border = if (eInk) BorderStroke(1.dp, Color.Black) else null,
                                shape = CircleShape
                            ) {
                                Icon(
                                    Icons.Default.MoreVert,
                                    contentDescription = "書籍選單",
                                    tint = if (eInk) Color.Black else Color.White,
                                    modifier = Modifier.padding(3.dp).size(16.dp)
                                )
                            }
                        }
                        BookActionDropdown(
                            book = book,
                            expanded = menuOpen,
                            createFolderLabel = createFolderLabel,
                            onDismiss = { menuOpen = false },
                            onOpenBook = onClick,
                            onCreateFolder = onCreateFolder,
                            onToggleRead = onToggleRead,
                            onMoveToFolder = onMoveToFolder,
                            onEditTags = onEditTags,
                            onToggleContentType = onToggleContentType,
                            onSelectBatch = onSelectBatch,
                            onRequestDelete = onRequestDelete
                        )
                    }
                }

                if (book.readingProgress > 0f) {
                    LinearProgressIndicator(
                        progress = { book.readingProgress.coerceIn(0f, 1f) },
                        color = if (eInk) Color.Black else cs.tertiary,
                        trackColor = if (eInk) Color(0xFFE0E0E0) else Color.Black.copy(alpha = 0.25f),
                        modifier = Modifier.fillMaxWidth().height(4.dp).align(Alignment.BottomCenter)
                    )
                }
            }

            Column(
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = book.title,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 17.sp
                )
                Text(
                    text = book.author,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (book.tags.isNotEmpty()) {
                    Text(
                        text = book.tags.joinToString(" ") { "#$it" },
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun BookListRow(
    book: BookItem,
    onlineWork: OnlineWorkRecord?,
    selectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onToggleSelect: () -> Unit,
    onSelectBatch: () -> Unit,
    onCreateFolder: () -> Unit,
    createFolderLabel: String,
    onMoveToFolder: () -> Unit,
    onEditTags: () -> Unit,
    onToggleRead: () -> Unit,
    onToggleContentType: () -> Unit,
    onRequestDelete: () -> Unit
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    var menuOpen by remember { mutableStateOf(false) }
    var isHovered by remember { mutableStateOf(false) }

    val shape = RoundedCornerShape(if (eInk) 6.dp else 10.dp)
    val borderStroke = when {
        isSelected -> BorderStroke(2.dp, if (eInk) Color.Black else cs.primary)
        eInk -> BorderStroke(if (isHovered) 1.75.dp else 1.dp, Color.Black)
        isHovered -> BorderStroke(1.5.dp, cs.primary)
        else -> BorderStroke(1.dp, cs.outlineVariant)
    }

    Surface(
        shape = shape,
        color = if (eInk) Color.White else cs.surface,
        border = borderStroke,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .desktopCardMouseBehavior(
                onSecondaryClick = { if (!selectionMode) menuOpen = true },
                onHoverChanged = { isHovered = it }
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    if (selectionMode) onToggleSelect() else menuOpen = true
                }
            )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (selectionMode) {
                Checkbox(checked = isSelected, onCheckedChange = { onClick() })
            }
            LocalFileAsyncImage(
                filePath = book.coverPath,
                contentDescription = book.title,
                modifier = Modifier
                    .width(45.dp)
                    .height(63.dp)
                    .clip(RoundedCornerShape(if (eInk) 3.dp else 6.dp)),
                fallback = {
                    ReadifyBookCoverFallback(
                        title = book.title,
                        badgeLabel = book.format.label,
                        compact = true,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    book.title,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = buildString {
                            append(book.author)
                            append(" · ")
                            append(book.format.label)
                            if (onlineWork != null && onlineWork.unreadChapterCount > 0) {
                                append(" · 未讀 ${onlineWork.unreadChapterCount} 話")
                            } else if (book.isMarkedOrFinishedRead) {
                                append(" · 已讀完")
                            } else if (book.isInProgress) {
                                append(" · 進度 ${book.displayProgressPercent}%")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (book.folderPath.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                Icons.Default.Folder,
                                contentDescription = null,
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = book.folderPath,
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (book.tags.isNotEmpty() || book.readingProgress > 0f) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        book.tags.forEach { tag ->
                            Surface(
                                color = if (eInk) Color(0xFFEDEDED) else cs.primaryContainer.copy(alpha = 0.65f),
                                border = if (eInk) BorderStroke(0.8.dp, Color.Black) else null,
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    text = "#$tag",
                                    fontSize = 10.sp,
                                    color = if (eInk) Color.Black else cs.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                        if (book.readingProgress > 0f) {
                            LinearProgressIndicator(
                                progress = { book.readingProgress.coerceIn(0f, 1f) },
                                color = if (eInk) Color.Black else cs.tertiary,
                                trackColor = if (eInk) Color(0xFFE0E0E0) else cs.surfaceVariant,
                                modifier = Modifier
                                    .width(88.dp)
                                    .height(4.dp)
                                    .align(Alignment.CenterVertically)
                                    .clip(RoundedCornerShape(2.dp))
                            )
                        }
                    }
                }
            }
            Box {
                IconButton(
                    onClick = { menuOpen = true },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Icon(Icons.Default.MoreVert, contentDescription = "書籍選單")
                }
                BookActionDropdown(
                    book = book,
                    expanded = menuOpen,
                    createFolderLabel = createFolderLabel,
                    onDismiss = { menuOpen = false },
                    onOpenBook = onClick,
                    onCreateFolder = onCreateFolder,
                    onToggleRead = onToggleRead,
                    onMoveToFolder = onMoveToFolder,
                    onEditTags = onEditTags,
                    onToggleContentType = onToggleContentType,
                    onSelectBatch = onSelectBatch,
                    onRequestDelete = onRequestDelete
                )
            }
        }
    }
}

@Composable
private fun BookActionDropdown(
    book: BookItem,
    expanded: Boolean,
    createFolderLabel: String,
    onDismiss: () -> Unit,
    onOpenBook: () -> Unit,
    onCreateFolder: () -> Unit,
    onToggleRead: () -> Unit,
    onMoveToFolder: () -> Unit,
    onEditTags: () -> Unit,
    onToggleContentType: () -> Unit,
    onSelectBatch: () -> Unit,
    onRequestDelete: () -> Unit
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.MenuBook, contentDescription = null, modifier = Modifier.size(17.dp)) },
            text = { Text("開啟閱讀") },
            onClick = { onDismiss(); onOpenBook() }
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(17.dp)) },
            text = { Text(createFolderLabel) },
            onClick = { onDismiss(); onCreateFolder() }
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(17.dp)) },
            text = { Text(if (book.isMarkedOrFinishedRead) "標記為未讀" else "標記為已讀") },
            onClick = { onDismiss(); onToggleRead() }
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(17.dp)) },
            text = { Text("移動至資料夾…") },
            onClick = { onDismiss(); onMoveToFolder() }
        )
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.Label, contentDescription = null, modifier = Modifier.size(17.dp)) },
            text = { Text("編輯標籤…") },
            onClick = { onDismiss(); onEditTags() }
        )
        if (book.format in setOf(BookFormat.EPUB, BookFormat.MOBI, BookFormat.AZW3)) {
            DropdownMenuItem(
                leadingIcon = { Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(17.dp)) },
                text = {
                    Text(if (book.contentType == BookContentType.COMIC) "切換為文字排版模式" else "切換為圖片漫畫模式")
                },
                onClick = { onDismiss(); onToggleContentType() }
            )
        }
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.Checklist, contentDescription = null, modifier = Modifier.size(17.dp)) },
            text = { Text("加入批次選取") },
            onClick = { onDismiss(); onSelectBatch() }
        )
        HorizontalDivider()
        DropdownMenuItem(
            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(17.dp)) },
            text = { Text("從書架刪除…", color = MaterialTheme.colorScheme.error) },
            onClick = { onDismiss(); onRequestDelete() }
        )
    }
}
