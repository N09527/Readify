package com.inkflow.reader.desktop.ui.extensions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkflow.reader.desktop.ExtensionRemoteImage
import com.inkflow.reader.desktop.FileDialogs
import com.inkflow.reader.desktop.ui.ResponsiveModalDialog
import com.inkflow.reader.extensions.*
import com.inkflow.reader.model.ShelfCoverSize
import kotlinx.coroutines.launch
import kotlin.math.abs

private enum class BrowseMode { POPULAR, LATEST, SEARCH }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SourceBrowseScreen(
    source: DesktopCatalogueSource,
    extensionManager: ExtensionManager,
    onlineRepository: OnlineLibraryRepository,
    onSelectWork: (OnlineWorkRecord) -> Unit,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()
    val worksMap by onlineRepository.worksFlow.collectAsState()

    var mode by remember(source.id) { mutableStateOf(BrowseMode.POPULAR) }
    var searchInput by remember(source.id) { mutableStateOf("") }
    var committedQuery by remember(source.id) { mutableStateOf("") }

    var items by remember(source.id) { mutableStateOf<List<HostMangaDto>>(emptyList()) }
    var currentPage by remember(source.id) { mutableIntStateOf(1) }
    var hasNextPage by remember(source.id) { mutableStateOf(false) }
    var isLoading by remember(source.id) { mutableStateOf(false) }
    var errorMsg by remember(source.id) { mutableStateOf<String?>(null) }

    var coverSize by remember { mutableStateOf(ShelfCoverSize.STANDARD) }
    var showCoverMenu by remember { mutableStateOf(false) }
    var wheelCooldownMs by remember { mutableLongStateOf(0L) }

    var filters by remember(source.id) { mutableStateOf<List<HostFilterDto>>(emptyList()) }
    var showFilterDialog by remember { mutableStateOf(false) }
    var showPrefsDialog by remember { mutableStateOf(false) }

    LaunchedEffect(source.id) {
        filters = extensionManager.fetchFilters(source.id)
    }

    suspend fun loadPage(pageToLoad: Int, reset: Boolean) {
        if (isLoading) return
        isLoading = true
        errorMsg = null
        val res = when (mode) {
            BrowseMode.POPULAR -> extensionManager.fetchPopular(source.id, pageToLoad)
            BrowseMode.LATEST -> extensionManager.fetchLatest(source.id, pageToLoad)
            BrowseMode.SEARCH -> extensionManager.fetchSearch(
                sourceId = source.id,
                page = pageToLoad,
                query = committedQuery,
                filters = filters.takeIf { it.isNotEmpty() }
            )
        }
        res.onSuccess { pageDto ->
            val merged = if (reset) {
                pageDto.mangas.distinctBy { it.url }
            } else {
                val existingUrls = items.map { it.url }.toHashSet()
                items + pageDto.mangas.filter { it.url !in existingUrls }
            }
            items = merged
            currentPage = pageToLoad
            hasNextPage = pageDto.hasNextPage && pageDto.mangas.isNotEmpty()
        }.onFailure { err ->
            errorMsg = err.message ?: "載入失敗"
        }
        isLoading = false
    }

    LaunchedEffect(source.id, mode, committedQuery) {
        items = emptyList()
        currentPage = 1
        hasNextPage = false
        loadPage(1, reset = true)
    }

    // Automatic infinite scroll when scrolling near bottom!
    val shouldLoadMore by remember {
        derivedStateOf {
            val layout = gridState.layoutInfo
            val total = layout.totalItemsCount
            val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 6
        }
    }

    LaunchedEffect(shouldLoadMore, hasNextPage, isLoading) {
        if (shouldLoadMore && hasNextPage && !isLoading && errorMsg == null) {
            loadPage(currentPage + 1, reset = false)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val windowWidth = maxWidth
        val isCompact = windowWidth < 740.dp
        val isUltraNarrow = windowWidth < 380.dp
        val sidePad = if (isUltraNarrow) 10.dp else 16.dp

        Scaffold(
            topBar = {
                Surface(tonalElevation = 2.dp) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // Row 1: Back + Source Title + Quick Icon Actions
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = sidePad, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    source.name,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = if (isUltraNarrow) 16.sp else 18.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (!isCompact) {
                                    Text(
                                        "${source.lang.uppercase()} · Ctrl+滾輪縮放封面 · 捲動到底自動載入下一頁",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            if (!isCompact) {
                                OutlinedTextField(
                                    value = searchInput,
                                    onValueChange = { searchInput = it },
                                    placeholder = { Text("輸入關鍵字按 Enter 搜尋…", fontSize = 13.sp) },
                                    singleLine = true,
                                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                    modifier = Modifier
                                        .width(230.dp)
                                        .onPreviewKeyEvent { evt ->
                                            if (evt.type == KeyEventType.KeyDown && evt.key == Key.Enter) {
                                                committedQuery = searchInput.trim()
                                                mode = BrowseMode.SEARCH
                                                true
                                            } else false
                                        },
                                    textStyle = LocalTextStyle.current.copy(fontSize = 13.sp)
                                )
                                Button(onClick = {
                                    committedQuery = searchInput.trim()
                                    mode = BrowseMode.SEARCH
                                }) { Text("搜尋") }

                                if (filters.isNotEmpty()) {
                                    OutlinedButton(onClick = { showFilterDialog = true }) {
                                        Icon(Icons.Default.FilterList, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("篩選")
                                    }
                                }
                            }

                            Box {
                                IconButton(onClick = { showCoverMenu = true }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Default.PhotoSizeSelectLarge, contentDescription = "封面縮放")
                                }
                                DropdownMenu(expanded = showCoverMenu, onDismissRequest = { showCoverMenu = false }) {
                                    ShelfCoverSize.entries.forEach { sz ->
                                        DropdownMenuItem(
                                            text = { Text(if (coverSize == sz) "✓ 尺寸：${sz.label}" else "尺寸：${sz.label}") },
                                            onClick = { coverSize = sz; showCoverMenu = false }
                                        )
                                    }
                                }
                            }

                            if (!source.baseUrl.isNullOrBlank()) {
                                IconButton(onClick = { FileDialogs.openSystemBrowser(source.baseUrl) }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Default.OpenInBrowser, contentDescription = "在系統瀏覽器開啟網站")
                                }
                            }

                            if (source.isConfigurable) {
                                IconButton(onClick = { showPrefsDialog = true }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Default.Settings, contentDescription = "來源設定")
                                }
                            }
                        }

                        // Row 2 (Compact only): Search Bar + Search / Filter Buttons
                        if (isCompact) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = sidePad, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OutlinedTextField(
                                    value = searchInput,
                                    onValueChange = { searchInput = it },
                                    placeholder = { Text("搜尋關鍵字…", fontSize = 13.sp) },
                                    singleLine = true,
                                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .onPreviewKeyEvent { evt ->
                                            if (evt.type == KeyEventType.KeyDown && evt.key == Key.Enter) {
                                                committedQuery = searchInput.trim()
                                                mode = BrowseMode.SEARCH
                                                true
                                            } else false
                                        },
                                    textStyle = LocalTextStyle.current.copy(fontSize = 13.sp)
                                )
                                Button(
                                    onClick = {
                                        committedQuery = searchInput.trim()
                                        mode = BrowseMode.SEARCH
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) { Text("搜尋", fontSize = 12.sp) }

                                if (filters.isNotEmpty()) {
                                    IconButton(
                                        onClick = { showFilterDialog = true },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(Icons.Default.FilterList, contentDescription = "篩選條件")
                                    }
                                }
                            }
                        }

                        // Row 3: Mode Chips + Count (FlowRow wraps cleanly down to 280dp!)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = sidePad, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            FilterChip(
                                selected = mode == BrowseMode.POPULAR,
                                onClick = { mode = BrowseMode.POPULAR },
                                label = { Text("🔥 熱門", fontSize = 12.sp) }
                            )
                            if (source.supportsLatest) {
                                FilterChip(
                                    selected = mode == BrowseMode.LATEST,
                                    onClick = { mode = BrowseMode.LATEST },
                                    label = { Text("🆕 最新", fontSize = 12.sp) }
                                )
                            }
                            if (mode == BrowseMode.SEARCH) {
                                FilterChip(
                                    selected = true,
                                    onClick = {},
                                    label = {
                                        Text(
                                            "🔍 搜尋${if (committedQuery.isNotBlank()) "：$committedQuery" else ""}",
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                )
                            }
                            Text(
                                "已載入 ${items.size} 部（P.$currentPage）",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.CenterVertically).padding(start = 4.dp)
                            )
                        }
                        HorizontalDivider()
                    }
                }
            }
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .pointerInput(coverSize) {
                        awaitPointerEventScope {
                            while (true) {
                                val evt = awaitPointerEvent(PointerEventPass.Initial)
                                if (evt.type == PointerEventType.Scroll && evt.keyboardModifiers.isCtrlPressed) {
                                    val ch = evt.changes.firstOrNull() ?: continue
                                    val dy = ch.scrollDelta.y
                                    val now = System.currentTimeMillis()
                                    if (abs(dy) > 0.1f && now - wheelCooldownMs > 140L) {
                                        wheelCooldownMs = now
                                        coverSize = if (dy < 0f) coverSize.stepLarger() else coverSize.stepSmaller()
                                        ch.consume()
                                    }
                                }
                            }
                        }
                    }
            ) {
                if (items.isEmpty() && isLoading) {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                } else if (items.isEmpty() && errorMsg != null) {
                    Column(
                        modifier = Modifier.align(Alignment.Center).padding(sidePad * 2),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("載入來源失敗：$errorMsg", color = MaterialTheme.colorScheme.error)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Button(onClick = { scope.launch { loadPage(1, reset = true) } }) { Text("重試") }
                            if (!source.baseUrl.isNullOrBlank()) {
                                OutlinedButton(onClick = { FileDialogs.openSystemBrowser(source.baseUrl) }) {
                                    Text("開啟網站瀏覽器")
                                }
                            }
                        }
                    }
                } else {
                    val effectiveMinColWidth = minOf(
                        coverSize.minWidthDp.dp,
                        (windowWidth - sidePad * 2 - 4.dp).coerceAtLeast(104.dp)
                    )
                    val gridGap = if (isUltraNarrow) 10.dp else 14.dp
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Adaptive(minSize = effectiveMinColWidth),
                        contentPadding = PaddingValues(sidePad),
                        horizontalArrangement = Arrangement.spacedBy(gridGap),
                        verticalArrangement = Arrangement.spacedBy(gridGap),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(items, key = { it.url }) { manga ->
                            val wk = OnlineKeys.workKey(source.id, manga.url)
                            val existing = worksMap[wk]
                            val inShelf = existing?.inShelf == true

                            ElevatedCard(
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth().clickable {
                                    val record = (existing ?: OnlineWorkRecord(
                                        sourceId = source.id,
                                        sourceName = source.name,
                                        workUrl = manga.url,
                                        title = manga.title,
                                        author = manga.author,
                                        artist = manga.artist,
                                        description = manga.description,
                                        genre = manga.genre,
                                        status = manga.status,
                                        thumbnailUrl = manga.thumbnailUrl,
                                        initialized = manga.initialized,
                                        updateStrategy = manga.updateStrategy,
                                        memoJson = manga.memo.toString()
                                    )).let { base ->
                                        base.copy(
                                            title = manga.title.ifBlank { base.title },
                                            thumbnailUrl = manga.thumbnailUrl ?: base.thumbnailUrl
                                        )
                                    }
                                    onlineRepository.upsertWork(record)
                                    onSelectWork(record)
                                }
                            ) {
                                Column {
                                    Box(modifier = Modifier.fillMaxWidth().aspectRatio(0.72f)) {
                                        ExtensionRemoteImage(
                                            sourceId = source.id,
                                            imageUrl = manga.thumbnailUrl,
                                            contentDescription = manga.title,
                                            modifier = Modifier.fillMaxSize(),
                                            fallback = {
                                                Box(
                                                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(manga.title, maxLines = 3, fontSize = 12.sp, modifier = Modifier.padding(8.dp))
                                                }
                                            }
                                        )
                                        if (inShelf) {
                                            Surface(
                                                color = MaterialTheme.colorScheme.primary,
                                                shape = RoundedCornerShape(bottomEnd = 8.dp),
                                                modifier = Modifier.align(Alignment.TopStart)
                                            ) {
                                                Text(
                                                    "已在書架",
                                                    color = MaterialTheme.colorScheme.onPrimary,
                                                    fontSize = 10.sp,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = manga.title,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(8.dp)
                                    )
                                }
                            }
                        }

                        // Bottom loading / retry footer across full grid span
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                when {
                                    isLoading -> CircularProgressIndicator(modifier = Modifier.size(28.dp))
                                    errorMsg != null -> {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text("下一頁載入失敗：$errorMsg", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                                            OutlinedButton(onClick = { scope.launch { loadPage(currentPage + 1, reset = false) } }) {
                                                Text("重試載入")
                                            }
                                        }
                                    }
                                    !hasNextPage && items.isNotEmpty() -> {
                                        Text("已顯示全部結果", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showFilterDialog) {
        ResponsiveModalDialog(
            title = "來源篩選條件",
            onDismissRequest = { showFilterDialog = false },
            scrollableBody = false,
            buttons = {
                TextButton(onClick = {
                    scope.launch { filters = extensionManager.fetchFilters(source.id) }
                }) { Text("重設") }
                TextButton(onClick = { showFilterDialog = false }) { Text("關閉") }
                Button(onClick = {
                    showFilterDialog = false
                    committedQuery = searchInput.trim()
                    mode = BrowseMode.SEARCH
                    scope.launch {
                        items = emptyList()
                        currentPage = 1
                        loadPage(1, reset = true)
                    }
                }) { Text("套用篩選搜尋") }
            }
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(filters) { idx, filter ->
                    FilterItemEditor(
                        filter = filter,
                        onUpdate = { updated ->
                            val next = filters.toMutableList()
                            next[idx] = updated
                            filters = next
                        }
                    )
                }
            }
        }
    }

    if (showPrefsDialog) {
        SourcePreferencesDialog(
            source = source,
            extensionManager = extensionManager,
            onDismiss = { showPrefsDialog = false }
        )
    }
}

@Composable
private fun FilterItemEditor(
    filter: HostFilterDto,
    onUpdate: (HostFilterDto) -> Unit
) {
    when (filter) {
        is HostFilterDto.Header -> Text(filter.name, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
        is HostFilterDto.Separator -> HorizontalDivider()
        is HostFilterDto.Text -> {
            OutlinedTextField(
                value = filter.state,
                onValueChange = { onUpdate(filter.copy(state = it)) },
                label = { Text(filter.name) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        is HostFilterDto.CheckBox -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = filter.state, onCheckedChange = { onUpdate(filter.copy(state = it)) })
                Text(filter.name)
            }
        }
        is HostFilterDto.TriState -> {
            val statusLabel = when (filter.state) {
                1 -> "包含 (✓)"
                2 -> "排除 (✕)"
                else -> "不限"
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(filter.name, modifier = Modifier.weight(1f).padding(end = 8.dp))
                OutlinedButton(onClick = { onUpdate(filter.copy(state = (filter.state + 1) % 3)) }) {
                    Text(statusLabel)
                }
            }
        }
        is HostFilterDto.Select -> {
            var expanded by remember { mutableStateOf(false) }
            val currentLabel = filter.values.getOrNull(filter.state) ?: ""
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(filter.name, modifier = Modifier.weight(1f).padding(end = 8.dp))
                Box {
                    OutlinedButton(onClick = { expanded = true }) { Text(currentLabel) }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        filter.values.forEachIndexed { idx, label ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = {
                                    expanded = false
                                    onUpdate(filter.copy(state = idx))
                                }
                            )
                        }
                    }
                }
            }
        }
        is HostFilterDto.Sort -> {
            var expanded by remember { mutableStateOf(false) }
            val sel = filter.state
            val curText = if (sel != null) {
                "${filter.values.getOrElse(sel.index) { "" }} ${if (sel.ascending) "↑" else "↓"}"
            } else "預設"
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(filter.name, modifier = Modifier.weight(1f).padding(end = 8.dp))
                Box {
                    OutlinedButton(onClick = { expanded = true }) { Text(curText) }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        filter.values.forEachIndexed { idx, label ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = {
                                    expanded = false
                                    val nextAsc = if (sel?.index == idx) !sel.ascending else false
                                    onUpdate(filter.copy(state = HostFilterDto.SortSelection(idx, nextAsc)))
                                }
                            )
                        }
                    }
                }
            }
        }
        is HostFilterDto.Group -> {
            var open by remember { mutableStateOf(false) }
            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { open = !open },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(filter.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text(if (open) "收合 ▲" else "展開 ▼", fontSize = 12.sp)
                    }
                    if (open) {
                        Spacer(Modifier.height(6.dp))
                        filter.state.forEachIndexed { cIdx, child ->
                            FilterItemEditor(
                                filter = child,
                                onUpdate = { nextChild ->
                                    val m = filter.state.toMutableList()
                                    m[cIdx] = nextChild
                                    onUpdate(filter.copy(state = m))
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
