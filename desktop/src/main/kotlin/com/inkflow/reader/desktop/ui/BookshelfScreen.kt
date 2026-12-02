package com.inkflow.reader.desktop.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkflow.reader.desktop.LocalFileAsyncImage
import com.inkflow.reader.extensions.OnlineWorkRecord
import com.inkflow.reader.model.*
import com.inkflow.reader.parser.NaturalSort
import kotlin.math.abs

private data class ShelfSubfolderSummary(
    val fullPath: String,
    val name: String,
    val totalBooksInside: Int,
    val directChildFolderCount: Int
)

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
) {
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
    var bookForTagEdit by remember { mutableStateOf<BookItem?>(null) }
    var batchTagDialogOpen by remember { mutableStateOf(false) }
    var tagEditorInput by remember { mutableStateOf("") }

    var showSortMenu by remember { mutableStateOf(false) }
    var showCoverSizeMenu by remember { mutableStateOf(false) }
    var showThemeMenu by remember { mutableStateOf(false) }
    var showCompactImportMenu by remember { mutableStateOf(false) }
    var showShelfDisplayDialog by remember { mutableStateOf(false) }

    val normCurrentFolder = FolderPaths.normalize(currentFolder)

    val allKnownFolders = remember(books, savedFolders) {
        (savedFolders + books.map { it.folderPath })
            .flatMap { FolderPaths.ancestorsAndSelf(it) }
            .toSortedSet(NaturalSort.COMPARATOR)
    }

    val allKnownTags = remember(books) {
        books.flatMap { it.tags }.distinct().sortedWith(NaturalSort.COMPARATOR)
    }

    val isSearchOrGlobalFilter = searchQuery.isNotBlank() || selectedTag != null

    val directSubfolders = remember(allKnownFolders, books, normCurrentFolder, isSearchOrGlobalFilter) {
        if (isSearchOrGlobalFilter) emptyList()
        else {
            allKnownFolders
                .filter { FolderPaths.parentOf(it) == normCurrentFolder }
                .map { subPath ->
                    val countBooks = books.count { FolderPaths.isInsideOrEqual(it.folderPath, subPath) }
                    val childDirs = allKnownFolders.count { FolderPaths.parentOf(it) == subPath }
                    ShelfSubfolderSummary(
                        fullPath = subPath,
                        name = FolderPaths.nameOf(subPath),
                        totalBooksInside = countBooks,
                        directChildFolderCount = childDirs
                    )
                }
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

        val comparator = when (settings.shelfSortField) {
            ShelfSortField.ADDED_TIME -> compareBy<BookItem> { it.addedTime }
            ShelfSortField.TITLE -> Comparator { a, b -> NaturalSort.compareNatural(a.title.lowercase(), b.title.lowercase()) }
            ShelfSortField.AUTHOR -> Comparator { a, b -> NaturalSort.compareNatural(a.author.lowercase(), b.author.lowercase()) }
        }
        if (settings.shelfSortAscending) base.sortedWith(comparator) else base.sortedWith(comparator.reversed())
    }

    fun applyAppThemeMode(mode: AppThemeMode) {
        val syncedReaderTheme = when (settings.theme) {
            ReaderTheme.SYSTEM, ReaderTheme.DAY, ReaderTheme.NIGHT, ReaderTheme.EINK ->
                when (mode) {
                    AppThemeMode.SYSTEM -> ReaderTheme.SYSTEM
                    AppThemeMode.LIGHT -> ReaderTheme.DAY
                    AppThemeMode.DARK -> ReaderTheme.NIGHT
                }
            ReaderTheme.SEPIA -> ReaderTheme.SEPIA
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

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val windowWidth = maxWidth
        val isCompact = windowWidth < 780.dp
        val isNarrow = windowWidth < 520.dp
        val isUltraNarrow = windowWidth < 380.dp
        val sidePad = if (isUltraNarrow) 10.dp else 16.dp

        Scaffold(
            topBar = {
                Surface(tonalElevation = 2.dp) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // Primary Header Row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = sidePad, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (normCurrentFolder.isNotEmpty()) {
                                IconButton(
                                    onClick = { onNavigateFolder(FolderPaths.parentOf(normCurrentFolder)) },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回上層資料夾")
                                }
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (normCurrentFolder.isEmpty()) "Readify 書架" else FolderPaths.nameOf(normCurrentFolder),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = if (isUltraNarrow) 16.sp else 19.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (!isNarrow) {
                                    Text(
                                        text = "支援拖放書籍／資料夾直接匯入 · Ctrl+滾輪調整封面大小",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            if (!isCompact) {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    placeholder = { Text("搜尋書名、作者、標籤…", fontSize = 13.sp) },
                                    singleLine = true,
                                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                    trailingIcon = if (searchQuery.isNotEmpty()) {
                                        {
                                            IconButton(onClick = { searchQuery = "" }) {
                                                Icon(Icons.Default.Clear, contentDescription = "清除搜尋", modifier = Modifier.size(16.dp))
                                            }
                                        }
                                    } else null,
                                    modifier = Modifier.widthIn(min = 180.dp, max = 250.dp),
                                    textStyle = LocalTextStyle.current.copy(fontSize = 13.sp)
                                )

                                // View Mode Toggle
                                IconButton(onClick = { isGridView = !isGridView }) {
                                    Icon(
                                        if (isGridView) Icons.AutoMirrored.Filled.ViewList else Icons.Default.GridView,
                                        contentDescription = "切換檢視模式"
                                    )
                                }

                                // Cover Size Menu
                                Box {
                                    IconButton(onClick = { showCoverSizeMenu = true }) {
                                        Icon(Icons.Default.PhotoSizeSelectLarge, contentDescription = "封面尺寸")
                                    }
                                    DropdownMenu(expanded = showCoverSizeMenu, onDismissRequest = { showCoverSizeMenu = false }) {
                                        ShelfCoverSize.entries.forEach { sz ->
                                            DropdownMenuItem(
                                                text = {
                                                    Text(if (settings.shelfCoverSize == sz) "✓ 封面：${sz.label}" else "封面：${sz.label}")
                                                },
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
                                    IconButton(onClick = { showSortMenu = true }) {
                                        Icon(Icons.Default.Sort, contentDescription = "排序方式")
                                    }
                                    DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                                        ShelfSortField.entries.forEach { field ->
                                            val selected = settings.shelfSortField == field
                                            val arrow = if (selected) (if (settings.shelfSortAscending) " ↑" else " ↓") else ""
                                            DropdownMenuItem(
                                                text = { Text("${if (selected) "✓ " else ""}${field.label}$arrow") },
                                                onClick = {
                                                    val nextAsc = if (selected) !settings.shelfSortAscending else (field != ShelfSortField.ADDED_TIME)
                                                    onUpdateSettings(settings.copy(shelfSortField = field, shelfSortAscending = nextAsc))
                                                    showSortMenu = false
                                                }
                                            )
                                        }
                                    }
                                }

                                // Theme Menu
                                Box {
                                    IconButton(onClick = { showThemeMenu = true }) {
                                        Icon(Icons.Default.Palette, contentDescription = "外觀主題")
                                    }
                                    DropdownMenu(expanded = showThemeMenu, onDismissRequest = { showThemeMenu = false }) {
                                        AppThemeMode.entries.forEach { mode ->
                                            val active = !settings.eInkMode && settings.appThemeMode == mode
                                            DropdownMenuItem(
                                                text = { Text("${if (active) "✓ " else ""}${mode.label}") },
                                                onClick = {
                                                    applyAppThemeMode(mode)
                                                    showThemeMenu = false
                                                }
                                            )
                                        }
                                        HorizontalDivider()
                                        DropdownMenuItem(
                                            text = { Text("${if (settings.eInkMode) "✓ " else ""}電子紙高對比模式 (E-Ink)") },
                                            onClick = {
                                                onUpdateSettings(settings.copy(eInkMode = !settings.eInkMode))
                                                showThemeMenu = false
                                            }
                                        )
                                    }
                                }

                                // Batch Selection Mode Toggle
                                IconButton(
                                    onClick = {
                                        selectionMode = !selectionMode
                                        if (!selectionMode) selectedBookIds = emptySet()
                                    }
                                ) {
                                    Icon(
                                        if (selectionMode) Icons.Default.Close else Icons.Default.Checklist,
                                        contentDescription = "批次選取"
                                    )
                                }
                            } else {
                                // Compact Window Icons (works smoothly down to 280dp width!)
                                IconButton(
                                    onClick = { compactSearchExpanded = !compactSearchExpanded },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Search,
                                        contentDescription = "搜尋",
                                        tint = if (searchQuery.isNotEmpty() || compactSearchExpanded) MaterialTheme.colorScheme.primary else LocalContentColor.current
                                    )
                                }

                                Box {
                                    IconButton(
                                        onClick = { showCompactImportMenu = true },
                                        enabled = !isImporting,
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = "匯入與資料夾")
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
                                        DropdownMenuItem(
                                            leadingIcon = { Icon(Icons.Default.CreateNewFolder, contentDescription = null) },
                                            text = { Text("新增書架資料夾") },
                                            onClick = {
                                                showCompactImportMenu = false
                                                newFolderInput = ""
                                                showCreateFolderDialog = true
                                            }
                                        )
                                    }
                                }

                                IconButton(
                                    onClick = onOpenExtensionsHub,
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(Icons.Default.Extension, contentDescription = "擴充來源")
                                }

                                IconButton(
                                    onClick = onOpenCloudSync,
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(Icons.Default.CloudSync, contentDescription = "雲端與備份")
                                }

                                IconButton(
                                    onClick = { showShelfDisplayDialog = true },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(Icons.Default.Tune, contentDescription = "版面、排序與外觀設定")
                                }
                            }
                        }

                        // Secondary Row: Wide Action Buttons OR Compact Expandable Search Bar
                        if (!isCompact) {
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = sidePad, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                FilledTonalButton(
                                    onClick = onImportFilesClick,
                                    enabled = !isImporting,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("匯入書籍")
                                }

                                OutlinedButton(
                                    onClick = onImportFolderClick,
                                    enabled = !isImporting,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Icon(Icons.Default.DriveFolderUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("匯入資料夾")
                                }

                                OutlinedButton(
                                    onClick = {
                                        newFolderInput = ""
                                        showCreateFolderDialog = true
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("新增資料夾")
                                }

                                FilledTonalButton(
                                    onClick = onOpenExtensionsHub,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Icon(Icons.Default.Extension, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("擴充來源")
                                }

                                FilledTonalButton(
                                    onClick = onOpenCloudSync,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Icon(Icons.Default.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("雲端與備份")
                                }
                            }
                        } else if (compactSearchExpanded || searchQuery.isNotEmpty()) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = { Text("搜尋書名、作者、標籤…", fontSize = 13.sp) },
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
                                    .padding(horizontal = sidePad, vertical = 4.dp),
                                textStyle = LocalTextStyle.current.copy(fontSize = 13.sp)
                            )
                        }

                        // Status / Import Banner
                        if (!statusBanner.isNullOrBlank()) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = sidePad, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (isImporting) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    Text(
                                        text = statusBanner,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (!isImporting) {
                                        TextButton(onClick = onDismissBanner) { Text("關閉") }
                                    }
                                }
                            }
                        }

                        // Multi-level Breadcrumbs Bar
                        if (normCurrentFolder.isNotEmpty()) {
                            val crumbs = FolderPaths.ancestorsAndSelf(normCurrentFolder)
                            LazyRow(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = sidePad, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                item {
                                    AssistChip(
                                        onClick = { onNavigateFolder("") },
                                        label = { Text("🏠 根目錄", fontSize = 12.sp) }
                                    )
                                }
                                items(crumbs) { anc ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(" / ", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        val isCurrent = anc == normCurrentFolder
                                        FilterChip(
                                            selected = isCurrent,
                                            onClick = { if (!isCurrent) onNavigateFolder(anc) },
                                            label = { Text(FolderPaths.nameOf(anc), fontSize = 12.sp) }
                                        )
                                    }
                                }
                            }
                        }

                        // Horizontally Scrollable Read Status & Tag Filter Row (never clips on 280dp!)
                        LazyRow(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = sidePad, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(ReadStatusFilter.entries) { rf ->
                                FilterChip(
                                    selected = statusFilter == rf,
                                    onClick = { statusFilter = rf },
                                    label = { Text(rf.label, fontSize = 12.sp) }
                                )
                            }
                            if (allKnownTags.isNotEmpty()) {
                                item {
                                    Text("·", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 2.dp))
                                }
                                item {
                                    FilterChip(
                                        selected = selectedTag == null,
                                        onClick = { selectedTag = null },
                                        label = { Text("全部標籤", fontSize = 12.sp) }
                                    )
                                }
                                items(allKnownTags) { tag ->
                                    FilterChip(
                                        selected = selectedTag == tag,
                                        onClick = { selectedTag = if (selectedTag == tag) null else tag },
                                        label = { Text("#$tag", fontSize = 12.sp) }
                                    )
                                }
                            }
                            item {
                                Text(
                                    text = "共 ${filteredBooks.size} 本" +
                                        (if (directSubfolders.isNotEmpty()) " · ${directSubfolders.size} 資料夾" else ""),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 6.dp)
                                )
                            }
                        }

                        // Batch Action Toolbar (FlowRow wraps cleanly down to 280dp!)
                        if (selectionMode) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                FlowRow(
                                    modifier = Modifier.padding(horizontal = sidePad, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        "已選 ${selectedBookIds.size} 本",
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.align(Alignment.CenterVertically)
                                    )
                                    TextButton(onClick = { selectedBookIds = filteredBooks.map { it.id }.toSet() }) {
                                        Text("全選", fontSize = 12.sp)
                                    }
                                    TextButton(onClick = { selectedBookIds = emptySet() }) {
                                        Text("取消全選", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        enabled = selectedBookIds.isNotEmpty(),
                                        onClick = { booksToMoveFolder = selectedBookIds },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Text("移至資料夾", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        enabled = selectedBookIds.isNotEmpty(),
                                        onClick = {
                                            tagEditorInput = ""
                                            batchTagDialogOpen = true
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Text("批次標籤", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        enabled = selectedBookIds.isNotEmpty(),
                                        onClick = {
                                            onSetBooksReadStatus(selectedBookIds, true)
                                            selectionMode = false
                                            selectedBookIds = emptySet()
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Text("標為已讀", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        enabled = selectedBookIds.isNotEmpty(),
                                        onClick = {
                                            onSetBooksReadStatus(selectedBookIds, false)
                                            selectionMode = false
                                            selectedBookIds = emptySet()
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Text("標為未讀", fontSize = 12.sp)
                                    }
                                    Button(
                                        enabled = selectedBookIds.isNotEmpty(),
                                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                        onClick = {
                                            onDeleteBooks(selectedBookIds)
                                            selectionMode = false
                                            selectedBookIds = emptySet()
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Text("刪除", fontSize = 12.sp)
                                    }
                                    TextButton(onClick = {
                                        selectionMode = false
                                        selectedBookIds = emptySet()
                                    }) {
                                        Text("結束選取", fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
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
            ) {
                if (directSubfolders.isEmpty() && filteredBooks.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .verticalScroll(rememberScrollState())
                            .padding(if (isUltraNarrow) 16.dp else 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            Icons.Default.MenuBook,
                            contentDescription = null,
                            modifier = Modifier.size(if (isUltraNarrow) 48.dp else 64.dp),
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                        )
                        Text(
                            text = if (normCurrentFolder.isEmpty()) "書架目前還是空的" else "資料夾「${FolderPaths.nameOf(normCurrentFolder)}」內尚無符合條件的書籍",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "您可以直接將 EPUB / TXT / PDF / CBZ / CBR / MOBI / AZW3 檔案或資料夾拖曳進視窗，或前往「擴充來源」瀏覽線上漫畫、「雲端與備份」同步進度！",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(onClick = onImportFilesClick) { Text("選擇書籍匯入") }
                            OutlinedButton(onClick = onOpenCloudSync) { Text("雲端同步 / 還原備份") }
                        }
                    }
                } else if (isGridView) {
                    val effectiveMinColWidth = minOf(
                        settings.shelfCoverSize.minWidthDp.dp,
                        (windowWidth - sidePad * 2 - 4.dp).coerceAtLeast(104.dp)
                    )
                    val gridGap = if (isUltraNarrow) 10.dp else 16.dp
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = effectiveMinColWidth),
                        contentPadding = PaddingValues(sidePad),
                        horizontalArrangement = Arrangement.spacedBy(gridGap),
                        verticalArrangement = Arrangement.spacedBy(gridGap),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(directSubfolders, key = { "folder:${it.fullPath}" }) { sub ->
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
                        items(filteredBooks, key = { it.id }) { book ->
                            val onlineWork = if (book.format == BookFormat.ONLINE) onlineWorksMap[book.localPath] else null
                            val isSelected = book.id in selectedBookIds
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
                                onLongClick = {
                                    selectionMode = true
                                    selectedBookIds = selectedBookIds + book.id
                                },
                                onMoveToFolder = { booksToMoveFolder = setOf(book.id) },
                                onEditTags = {
                                    bookForTagEdit = book
                                    tagEditorInput = book.tags.joinToString(", ")
                                },
                                onToggleRead = { onSetBooksReadStatus(setOf(book.id), !book.isMarkedOrFinishedRead) },
                                onToggleContentType = { onToggleBookContentType(book) },
                                onDelete = { onDeleteBooks(setOf(book.id)) }
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(sidePad),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(directSubfolders, key = { "folder_row:${it.fullPath}" }) { sub ->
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
                        items(filteredBooks, key = { it.id }) { book ->
                            val onlineWork = if (book.format == BookFormat.ONLINE) onlineWorksMap[book.localPath] else null
                            val isSelected = book.id in selectedBookIds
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
                                onMoveToFolder = { booksToMoveFolder = setOf(book.id) },
                                onEditTags = {
                                    bookForTagEdit = book
                                    tagEditorInput = book.tags.joinToString(", ")
                                },
                                onToggleRead = { onSetBooksReadStatus(setOf(book.id), !book.isMarkedOrFinishedRead) },
                                onDelete = { onDeleteBooks(setOf(book.id)) }
                            )
                        }
                    }
                }
            }
        }
    }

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
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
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

    // Move Books to Folder Dialog
    booksToMoveFolder?.let { targetIds ->
        var quickSubfolder by remember { mutableStateOf("") }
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
            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp)) {
                val choices = listOf("") + allKnownFolders.toList()
                items(choices) { path ->
                    ListItem(
                        headlineContent = { Text(if (path.isEmpty()) "🏠 書架根目錄" else "📁 $path") },
                        modifier = Modifier.clickable {
                            onMoveBooksToFolder(targetIds, path)
                            selectionMode = false
                            selectedBookIds = emptySet()
                            booksToMoveFolder = null
                        }
                    )
                }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FolderPickerDialog(
    title: String,
    folders: List<String>,
    currentSelection: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    ResponsiveModalDialog(
        title = title,
        onDismissRequest = onDismiss,
        scrollableBody = false,
        buttons = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    ) {
        LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
            items(folders) { path ->
                val label = if (path.isEmpty()) "🏠 書架根目錄" else "📁 $path"
                ListItem(
                    headlineContent = {
                        Text(
                            text = label,
                            fontWeight = if (path == currentSelection) FontWeight.Bold else FontWeight.Normal
                        )
                    },
                    modifier = Modifier.clickable { onSelect(path) }
                )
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
    var menuOpen by remember { mutableStateOf(false) }
    ElevatedCard(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.74f)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                MaterialTheme.colorScheme.primaryContainer,
                                MaterialTheme.colorScheme.secondaryContainer
                            )
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.Folder,
                    contentDescription = null,
                    modifier = Modifier.size(56.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Box(modifier = Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "資料夾選單")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("重新命名") }, onClick = { menuOpen = false; onRename() })
                        DropdownMenuItem(text = { Text("移動資料夾…") }, onClick = { menuOpen = false; onMove() })
                        DropdownMenuItem(text = { Text("刪除資料夾…") }, onClick = { menuOpen = false; onDelete() })
                    }
                }
            }
            Column(modifier = Modifier.padding(10.dp)) {
                Text(
                    text = summary.name,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 14.sp
                )
                val subDesc = buildString {
                    append("${summary.totalBooksInside} 本書")
                    if (summary.directChildFolderCount > 0) append(" · ${summary.directChildFolderCount} 個子資料夾")
                }
                Text(
                    text = subDesc,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
    var menuOpen by remember { mutableStateOf(false) }
    OutlinedCard(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(Icons.Default.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(summary.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${summary.totalBooksInside} 本書" +
                        if (summary.directChildFolderCount > 0) " · ${summary.directChildFolderCount} 個子資料夾" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, contentDescription = "選單") }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("重新命名") }, onClick = { menuOpen = false; onRename() })
                    DropdownMenuItem(text = { Text("移動資料夾…") }, onClick = { menuOpen = false; onMove() })
                    DropdownMenuItem(text = { Text("刪除資料夾…") }, onClick = { menuOpen = false; onDelete() })
                }
            }
        }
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
    onLongClick: () -> Unit,
    onMoveToFolder: () -> Unit,
    onEditTags: () -> Unit,
    onToggleRead: () -> Unit,
    onToggleContentType: () -> Unit,
    onDelete: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column {
            Box(modifier = Modifier.fillMaxWidth().aspectRatio(0.72f)) {
                LocalFileAsyncImage(
                    filePath = book.coverPath,
                    contentDescription = book.title,
                    modifier = Modifier.fillMaxSize(),
                    fallback = {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(0xFF2C4A6E), Color(0xFF182C42))
                                    )
                                )
                                .padding(10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    book.format.label,
                                    color = Color.White.copy(alpha = 0.75f),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    book.title,
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                )

                // Format / Unread badge top-left
                Surface(
                    color = Color.Black.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(bottomEnd = 8.dp),
                    modifier = Modifier.align(Alignment.TopStart)
                ) {
                    val badge = when {
                        onlineWork != null && onlineWork.unreadChapterCount > 0 -> "線上 · 未讀 ${onlineWork.unreadChapterCount}"
                        book.isMarkedOrFinishedRead -> "${book.format.label} · 已讀"
                        book.isInProgress -> "${book.format.label} · ${book.displayProgressPercent}%"
                        else -> book.format.label
                    }
                    Text(
                        text = badge,
                        color = Color.White,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                // Selection checkbox OR 3-dot menu top-right
                if (selectionMode) {
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = { onClick() },
                        modifier = Modifier.align(Alignment.TopEnd).padding(2.dp)
                    )
                } else {
                    Box(modifier = Modifier.align(Alignment.TopEnd)) {
                        IconButton(onClick = { menuOpen = true }) {
                            Surface(color = Color.Black.copy(alpha = 0.45f), shape = RoundedCornerShape(50)) {
                                Icon(
                                    Icons.Default.MoreVert,
                                    contentDescription = "書籍選單",
                                    tint = Color.White,
                                    modifier = Modifier.padding(3.dp).size(18.dp)
                                )
                            }
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(if (book.isMarkedOrFinishedRead) "標記為未讀" else "標記為已讀") },
                                onClick = { menuOpen = false; onToggleRead() }
                            )
                            DropdownMenuItem(
                                text = { Text("移動至資料夾…") },
                                onClick = { menuOpen = false; onMoveToFolder() }
                            )
                            DropdownMenuItem(
                                text = { Text("編輯標籤…") },
                                onClick = { menuOpen = false; onEditTags() }
                            )
                            if (book.format in setOf(BookFormat.EPUB, BookFormat.MOBI, BookFormat.AZW3)) {
                                DropdownMenuItem(
                                    text = {
                                        Text(if (book.contentType == BookContentType.COMIC) "切換為文字排版模式" else "切換為圖片漫畫模式")
                                    },
                                    onClick = { menuOpen = false; onToggleContentType() }
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("從書架刪除", color = MaterialTheme.colorScheme.error) },
                                onClick = { menuOpen = false; onDelete() }
                            )
                        }
                    }
                }

                if (book.readingProgress > 0f) {
                    LinearProgressIndicator(
                        progress = { book.readingProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(4.dp).align(Alignment.BottomCenter)
                    )
                }
            }

            Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (book.tags.isNotEmpty()) {
                    Text(
                        text = book.tags.joinToString(" ") { "#$it" },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun BookListRow(
    book: BookItem,
    onlineWork: OnlineWorkRecord?,
    selectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onMoveToFolder: () -> Unit,
    onEditTags: () -> Unit,
    onToggleRead: () -> Unit,
    onDelete: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    OutlinedCard(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (selectionMode) {
                Checkbox(checked = isSelected, onCheckedChange = { onClick() })
            }
            LocalFileAsyncImage(
                filePath = book.coverPath,
                contentDescription = book.title,
                modifier = Modifier.width(44.dp).height(62.dp).clip(RoundedCornerShape(6.dp)),
                fallback = {
                    Box(
                        modifier = Modifier.fillMaxSize().background(Color(0xFF2C4A6E)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(book.format.label, color = Color.White, fontSize = 10.sp)
                    }
                }
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(book.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    buildString {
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
                        if (book.folderPath.isNotBlank()) append(" · 📁 ${book.folderPath}")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, contentDescription = "選單") }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(if (book.isMarkedOrFinishedRead) "標記為未讀" else "標記為已讀") },
                        onClick = { menuOpen = false; onToggleRead() }
                    )
                    DropdownMenuItem(text = { Text("移動至資料夾…") }, onClick = { menuOpen = false; onMoveToFolder() })
                    DropdownMenuItem(text = { Text("編輯標籤…") }, onClick = { menuOpen = false; onEditTags() })
                    DropdownMenuItem(
                        text = { Text("刪除", color = MaterialTheme.colorScheme.error) },
                        onClick = { menuOpen = false; onDelete() }
                    )
                }
            }
        }
    }
}
