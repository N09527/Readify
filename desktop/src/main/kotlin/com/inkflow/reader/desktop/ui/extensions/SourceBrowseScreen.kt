package com.inkflow.reader.desktop.ui.extensions

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkflow.reader.desktop.ExtensionRemoteImage
import com.inkflow.reader.desktop.FileDialogs
import com.inkflow.reader.desktop.ui.*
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
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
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

    var baselineFilters by remember(source.id) { mutableStateOf<List<HostFilterDto>>(emptyList()) }
    var filters by remember(source.id) { mutableStateOf<List<HostFilterDto>>(emptyList()) }
    var showFilterDialog by remember { mutableStateOf(false) }
    var showPrefsDialog by remember { mutableStateOf(false) }

    val hasActiveCustomFilters = remember(filters, baselineFilters) {
        baselineFilters.isNotEmpty() && filters != baselineFilters
    }

    LaunchedEffect(source.id) {
        val loaded = extensionManager.fetchFilters(source.id)
        baselineFilters = loaded
        filters = loaded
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

    fun dismissSearchAndReset() {
        searchInput = ""
        committedQuery = ""
        filters = baselineFilters
        if (mode == BrowseMode.SEARCH) {
            mode = BrowseMode.POPULAR
        } else {
            scope.launch { loadPage(1, reset = true) }
        }
    }

    LaunchedEffect(source.id, mode, committedQuery) {
        items = emptyList()
        currentPage = 1
        hasNextPage = false
        loadPage(1, reset = true)
    }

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

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(cs.background)) {
        val windowWidth = maxWidth
        val isCompact = windowWidth < 760.dp
        val isUltraNarrow = windowWidth < 380.dp
        val sidePad = if (isUltraNarrow) 10.dp else 18.dp
        val borderDefault = BorderStroke(1.dp, if (eInk) Color.Black else cs.outlineVariant)

        Scaffold(
            containerColor = cs.background,
            topBar = {
                Surface(
                    color = if (eInk) Color.White else cs.surface,
                    tonalElevation = if (eInk) 0.dp else 2.dp
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // Row 1: Back + Source Title + Search/Filter + Quick Actions
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = sidePad, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ReadifyTooltipIconButton(
                                tooltip = "返回擴充中心 (Esc)",
                                onClick = onBack,
                                size = 36.dp
                            ) {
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
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            if (!isCompact) {
                                OutlinedTextField(
                                    value = searchInput,
                                    onValueChange = { searchInput = it },
                                    placeholder = { Text("輸入關鍵字按 Enter 搜尋…", fontSize = 12.sp) },
                                    singleLine = true,
                                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(17.dp)) },
                                    trailingIcon = if (searchInput.isNotEmpty()) {
                                        {
                                            IconButton(
                                                onClick = {
                                                    searchInput = ""
                                                    if (mode == BrowseMode.SEARCH && !hasActiveCustomFilters) {
                                                        committedQuery = ""
                                                        mode = BrowseMode.POPULAR
                                                    }
                                                },
                                                modifier = Modifier.size(26.dp)
                                            ) {
                                                Icon(Icons.Default.Clear, contentDescription = "清除", modifier = Modifier.size(15.dp))
                                            }
                                        }
                                    } else null,
                                    modifier = Modifier
                                        .width(230.dp)
                                        .onPreviewKeyEvent { evt ->
                                            if (evt.type == KeyEventType.KeyDown && (evt.key == Key.Enter || evt.key == Key.NumPadEnter)) {
                                                committedQuery = searchInput.trim()
                                                mode = BrowseMode.SEARCH
                                                true
                                            } else false
                                        },
                                    textStyle = LocalTextStyle.current.copy(fontSize = 13.sp),
                                    shape = RoundedCornerShape(if (eInk) 6.dp else 10.dp)
                                )
                                Button(
                                    onClick = {
                                        committedQuery = searchInput.trim()
                                        mode = BrowseMode.SEARCH
                                    },
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                ) { Text("搜尋") }

                                if (filters.isNotEmpty()) {
                                    if (hasActiveCustomFilters) {
                                        FilledTonalButton(
                                            onClick = { showFilterDialog = true },
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                        ) {
                                            Icon(Icons.Default.FilterList, contentDescription = null, modifier = Modifier.size(17.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("篩選 (已套用)")
                                        }
                                    } else {
                                        OutlinedButton(
                                            onClick = { showFilterDialog = true },
                                            border = borderDefault,
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                        ) {
                                            Icon(Icons.Default.FilterList, contentDescription = null, modifier = Modifier.size(17.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("篩選")
                                        }
                                    }
                                }
                            }

                            Box {
                                ReadifyTooltipIconButton(
                                    tooltip = "封面尺寸 (${coverSize.label})",
                                    onClick = { showCoverMenu = true },
                                    size = 34.dp
                                ) {
                                    Icon(Icons.Default.PhotoSizeSelectLarge, contentDescription = "封面縮放")
                                }
                                DropdownMenu(expanded = showCoverMenu, onDismissRequest = { showCoverMenu = false }) {
                                    ShelfCoverSize.entries.forEach { sz ->
                                        val sel = coverSize == sz
                                        DropdownMenuItem(
                                            leadingIcon = if (sel) ({ Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }) else null,
                                            text = { Text("尺寸：${sz.label}") },
                                            onClick = { coverSize = sz; showCoverMenu = false }
                                        )
                                    }
                                }
                            }

                            if (!source.baseUrl.isNullOrBlank()) {
                                ReadifyTooltipIconButton(
                                    tooltip = "在系統瀏覽器開啟來源網站",
                                    onClick = { FileDialogs.openSystemBrowser(source.baseUrl) },
                                    size = 34.dp
                                ) {
                                    Icon(Icons.Default.OpenInBrowser, contentDescription = "在系統瀏覽器開啟網站")
                                }
                            }

                            if (source.isConfigurable) {
                                ReadifyTooltipIconButton(
                                    tooltip = "來源偏好設定",
                                    onClick = { showPrefsDialog = true },
                                    size = 34.dp
                                ) {
                                    Icon(Icons.Default.Settings, contentDescription = "來源設定")
                                }
                            }
                        }

                        // Row 2 (Compact only): Search + Filter Bar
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
                                    trailingIcon = if (searchInput.isNotEmpty()) {
                                        {
                                            IconButton(onClick = { searchInput = "" }, modifier = Modifier.size(24.dp)) {
                                                Icon(Icons.Default.Clear, contentDescription = "清除", modifier = Modifier.size(14.dp))
                                            }
                                        }
                                    } else null,
                                    modifier = Modifier
                                        .weight(1f)
                                        .onPreviewKeyEvent { evt ->
                                            if (evt.type == KeyEventType.KeyDown && (evt.key == Key.Enter || evt.key == Key.NumPadEnter)) {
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
                                        Icon(
                                            Icons.Default.FilterList,
                                            contentDescription = "篩選條件",
                                            tint = if (hasActiveCustomFilters) cs.primary else cs.onSurface
                                        )
                                    }
                                }
                            }
                        }

                        // Row 3: Vector-Icon Mode Chips + Active Search Dismiss Pill + Loaded Count
                        FlowRow(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = sidePad, vertical = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            FilterChip(
                                selected = mode == BrowseMode.POPULAR,
                                onClick = { mode = BrowseMode.POPULAR },
                                leadingIcon = {
                                    Icon(Icons.Default.Whatshot, contentDescription = null, modifier = Modifier.size(15.dp))
                                },
                                label = { Text("熱門", fontSize = 12.sp) },
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                            )
                            if (source.supportsLatest) {
                                FilterChip(
                                    selected = mode == BrowseMode.LATEST,
                                    onClick = { mode = BrowseMode.LATEST },
                                    leadingIcon = {
                                        Icon(Icons.Default.NewReleases, contentDescription = null, modifier = Modifier.size(15.dp))
                                    },
                                    label = { Text("最新更新", fontSize = 12.sp) },
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                )
                            }
                            if (mode == BrowseMode.SEARCH) {
                                FilterChip(
                                    selected = true,
                                    onClick = ::dismissSearchAndReset,
                                    leadingIcon = {
                                        Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(15.dp))
                                    },
                                    trailingIcon = {
                                        Icon(Icons.Default.Close, contentDescription = "結束搜尋", modifier = Modifier.size(14.dp))
                                    },
                                    label = {
                                        val qText = buildString {
                                            append("搜尋")
                                            if (committedQuery.isNotBlank()) append("：$committedQuery")
                                            if (hasActiveCustomFilters) append(" (含篩選)")
                                        }
                                        Text(
                                            qText,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                )
                            }
                            Text(
                                "已載入 ${items.size} 部（P.$currentPage）",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.CenterVertically).padding(start = 4.dp)
                            )
                        }

                        HorizontalDivider(
                            thickness = if (eInk) 1.25.dp else 1.dp,
                            color = if (eInk) Color.Black else cs.outlineVariant
                        )
                    }
                }
            }
        ) { padding ->
            val effectiveMinColWidth = minOf(
                coverSize.minWidthDp.dp,
                (windowWidth - sidePad * 2 - 8.dp).coerceAtLeast(104.dp)
            )
            val gridGap = if (isUltraNarrow) 10.dp else 14.dp

            val showInitialSkeleton = rememberDelayedLoading(items.isEmpty() && isLoading)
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
                when {
                    // Calm E-Ink-safe Skeleton Grid when initially loading (>= 200ms threshold)
                    items.isEmpty() && isLoading -> {
                        if (showInitialSkeleton) {
                            CalmBrowseSkeletonGrid(
                                minColWidth = effectiveMinColWidth,
                                sidePad = sidePad,
                                gridGap = gridGap
                            )
                        }
                    }

                    // Error State
                    items.isEmpty() && errorMsg != null -> {
                        Column(
                            modifier = Modifier.align(Alignment.Center).widthIn(max = 480.dp).padding(sidePad * 2),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(Icons.Default.Warning, contentDescription = null, tint = cs.error, modifier = Modifier.size(44.dp))
                            Text("載入來源失敗：$errorMsg", color = cs.error, textAlign = TextAlign.Center)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Button(
                                    onClick = { scope.launch { loadPage(1, reset = true) } },
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                ) { Text("重新載入") }
                                if (!source.baseUrl.isNullOrBlank()) {
                                    OutlinedButton(
                                        onClick = { FileDialogs.openSystemBrowser(source.baseUrl) },
                                        border = borderDefault,
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    ) {
                                        Text("開啟網站瀏覽器")
                                    }
                                }
                            }
                        }
                    }

                    // Proper 0-Results Empty State with Reset CTA
                    items.isEmpty() && !isLoading -> {
                        Column(
                            modifier = Modifier.align(Alignment.Center).widthIn(max = 460.dp).padding(sidePad * 2),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = if (eInk) Color(0xFFEDEDED) else cs.surfaceContainerHigh,
                                border = if (eInk) BorderStroke(1.25.dp, Color.Black) else null,
                                modifier = Modifier.size(64.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.Search, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(30.dp))
                                }
                            }
                            Text(
                                text = if (mode == BrowseMode.SEARCH) "找不到符合條件的作品" else "此分類目前沒有作品",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = if (mode == BrowseMode.SEARCH) {
                                    "請嘗試更換搜尋關鍵字、重設來源篩選條件，或返回熱門作品列表。"
                                } else {
                                    "來源未回傳任何項目，您可重新整理或開啟原網站確認連線狀態。"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (mode == BrowseMode.SEARCH || hasActiveCustomFilters) {
                                    Button(
                                        onClick = ::dismissSearchAndReset,
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    ) { Text("重設搜尋並返回熱門") }
                                } else {
                                    Button(
                                        onClick = { scope.launch { loadPage(1, reset = true) } },
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    ) { Text("重新整理") }
                                }
                            }
                        }
                    }

                    // Populated Manga Grid + Scrollbar
                    else -> {
                        LazyVerticalGrid(
                            state = gridState,
                            columns = GridCells.Adaptive(minSize = effectiveMinColWidth),
                            contentPadding = PaddingValues(start = sidePad, end = sidePad + 10.dp, top = 14.dp, bottom = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(gridGap),
                            verticalArrangement = Arrangement.spacedBy(gridGap),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(items, key = { it.url }) { manga ->
                                val wk = OnlineKeys.workKey(source.id, manga.url)
                                val existing = worksMap[wk]
                                val inShelf = existing?.inShelf == true
                                var isHovered by remember { mutableStateOf(false) }
                                val cardShape = RoundedCornerShape(if (eInk) 6.dp else 11.dp)

                                Surface(
                                    shape = cardShape,
                                    color = if (eInk) Color.White else cs.surface,
                                    tonalElevation = if (eInk) 0.dp else (if (isHovered) 3.dp else 1.dp),
                                    shadowElevation = if (eInk) 0.dp else (if (isHovered) 4.dp else 1.dp),
                                    border = BorderStroke(
                                        width = if (eInk && isHovered) 1.8.dp else (if (isHovered) 1.5.dp else 1.dp),
                                        color = when {
                                            eInk -> Color.Black
                                            isHovered -> cs.primary
                                            else -> cs.outlineVariant.copy(alpha = 0.7f)
                                        }
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(cardShape)
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .pointerInput(Unit) {
                                            awaitPointerEventScope {
                                                while (true) {
                                                    val evt = awaitPointerEvent()
                                                    when (evt.type) {
                                                        PointerEventType.Enter -> isHovered = true
                                                        PointerEventType.Exit -> isHovered = false
                                                    }
                                                }
                                            }
                                        }
                                        .clickable {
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
                                                    ReadifyBookCoverFallback(
                                                        title = manga.title,
                                                        author = manga.author ?: source.name,
                                                        badgeLabel = source.name.take(8),
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                }
                                            )
                                            if (inShelf) {
                                                Surface(
                                                    color = if (eInk) Color.White else cs.primary,
                                                    border = if (eInk) BorderStroke(1.dp, Color.Black) else null,
                                                    shape = RoundedCornerShape(bottomEnd = 8.dp),
                                                    modifier = Modifier.align(Alignment.TopStart)
                                                ) {
                                                    Text(
                                                        "已在書架",
                                                        color = if (eInk) Color.Black else cs.onPrimary,
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                        }
                                        Text(
                                            text = manga.title,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 13.sp,
                                            lineHeight = 17.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 8.dp)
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
                                        isLoading -> ReadifyLoadingIndicator(label = "正在載入更多作品…")
                                        errorMsg != null -> {
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text("下一頁載入失敗：$errorMsg", color = cs.error, fontSize = 13.sp)
                                                OutlinedButton(
                                                    onClick = { scope.launch { loadPage(currentPage + 1, reset = false) } },
                                                    border = borderDefault
                                                ) {
                                                    Text("重試載入")
                                                }
                                            }
                                        }
                                        !hasNextPage && items.isNotEmpty() -> {
                                            Text("已顯示全部結果", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }

                        ReadifyVerticalScrollbar(
                            lazyGridState = gridState,
                            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp)
                        )
                    }
                }
            }
        }
    }

    if (showFilterDialog) {
        val filterListState = rememberLazyListState()
        ResponsiveModalDialog(
            title = "來源篩選條件",
            onDismissRequest = { showFilterDialog = false },
            scrollableBody = false,
            buttons = {
                TextButton(onClick = {
                    scope.launch {
                        val fresh = extensionManager.fetchFilters(source.id)
                        baselineFilters = fresh
                        filters = fresh
                    }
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
            Box(modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                LazyColumn(
                    state = filterListState,
                    modifier = Modifier.fillMaxWidth().padding(end = 10.dp),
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
                ReadifyVerticalScrollbar(
                    lazyListState = filterListState,
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight()
                )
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

/**
 * Calm static archival skeleton grid for initial catalogue fetch (zero 60fps ghosting in E-Ink!).
 */
@Composable
private fun CalmBrowseSkeletonGrid(
    minColWidth: Dp,
    sidePad: Dp,
    gridGap: Dp
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(if (eInk) 6.dp else 11.dp)

    Column(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier.fillMaxWidth().padding(horizontal = sidePad, vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "正在向來源索取作品目錄…",
                style = MaterialTheme.typography.bodySmall,
                color = if (eInk) Color.Black else cs.onSurfaceVariant
            )
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = minColWidth),
            contentPadding = PaddingValues(horizontal = sidePad, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(gridGap),
            verticalArrangement = Arrangement.spacedBy(gridGap),
            userScrollEnabled = false,
            modifier = Modifier.fillMaxSize()
        ) {
            items(12) {
                Surface(
                    shape = shape,
                    color = if (eInk) Color.White else cs.surface,
                    border = BorderStroke(1.dp, if (eInk) Color.Black else cs.outlineVariant.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(0.72f)
                                .background(if (eInk) Color(0xFFF3F3F3) else cs.surfaceContainerHigh)
                        )
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(0.82f)
                                    .height(11.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (eInk) Color(0xFFE0E0E0) else cs.surfaceContainerHighest)
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(0.52f)
                                    .height(9.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (eInk) Color(0xFFEAEAEA) else cs.surfaceContainer)
                            )
                        }
                    }
                }
            }
        }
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
