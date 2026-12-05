package com.inkflow.reader.ui.extensions

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.extensions.OnlineKeys
import com.inkflow.reader.extensions.OnlineLibraryRepository
import com.inkflow.reader.extensions.OnlineWorkRecord
import com.inkflow.reader.model.ShelfCoverSize
import com.inkflow.reader.ui.theme.ReadifyProgressIndicator
import eu.kanade.tachiyomi.network.CloudflareProtectedException
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.encodeMemo
import eu.kanade.tachiyomi.source.model.safeMemo
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class SourceBrowseMode(val label: String) {
    POPULAR("熱門"),
    LATEST("最新更新"),
    SEARCH("搜尋"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourceBrowseScreen(
    source: CatalogueSource,
    extensionManager: ExtensionManager,
    onlineRepository: OnlineLibraryRepository,
    eInkMode: Boolean,
    coverSize: ShelfCoverSize,
    onCoverSizeChange: (ShelfCoverSize) -> Unit,
    onOpenWork: (OnlineWorkRecord) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val currentCoverSizeState = rememberUpdatedState(coverSize)
    val currentOnCoverSizeChange = rememberUpdatedState(onCoverSizeChange)

    val onlineWorksMap by onlineRepository.worksFlow.collectAsState()
    val installedExtensions by extensionManager.installedFlow.collectAsState()
    val liveSource = remember(installedExtensions, source.id) {
        installedExtensions.asSequence()
            .flatMap { it.sources.asSequence() }
            .filterIsInstance<CatalogueSource>()
            .firstOrNull { it.id == source.id }
            ?: source
    }

    val gridState = rememberLazyGridState()
    var mode by remember(source.id) { mutableStateOf(SourceBrowseMode.POPULAR) }
    var searchQuery by remember(source.id) { mutableStateOf("") }
    var filters by remember(liveSource) {
        mutableStateOf(runCatching { liveSource.getFilterList() }.getOrDefault(FilterList()))
    }
    var hasActiveFilterApplied by remember(source.id) { mutableStateOf(false) }

    var results by remember(source.id) { mutableStateOf<List<SManga>>(emptyList()) }
    var currentPage by remember(source.id) { mutableIntStateOf(1) }
    var hasNextPage by remember(source.id) { mutableStateOf(false) }
    var isLoading by remember(source.id) { mutableStateOf(false) }
    var errorMessage by remember(source.id) { mutableStateOf<String?>(null) }
    var paginationError by remember(source.id) { mutableStateOf<String?>(null) }
    var cloudflareChallengeUrl by remember(source.id) { mutableStateOf<String?>(null) }
    var cloudflareChallengeUa by remember(source.id) { mutableStateOf<String?>(null) }

    var showFilterSheet by remember { mutableStateOf(false) }
    var showPreferences by remember { mutableStateOf(false) }
    var showCoverSizeMenu by remember { mutableStateOf(false) }
    var activeWebViewUrl by remember { mutableStateOf<String?>(null) }

    var zoomToastText by remember { mutableStateOf<String?>(null) }
    var zoomToastTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(zoomToastTick) {
        if (zoomToastTick > 0) {
            delay(1300L)
            zoomToastText = null
        }
    }

    BackHandler(onBack = onBack)

    fun loadPage(reset: Boolean) {
        if (isLoading) return
        scope.launch {
            isLoading = true
            if (reset) {
                errorMessage = null
                paginationError = null
                cloudflareChallengeUrl = null
                cloudflareChallengeUa = null
            } else {
                paginationError = null
            }
            val targetPage = if (reset) 1 else currentPage + 1
            val outcome = runCatching {
                when (mode) {
                    SourceBrowseMode.POPULAR -> liveSource.getPopularManga(targetPage)
                    SourceBrowseMode.LATEST -> liveSource.getLatestUpdates(targetPage)
                    SourceBrowseMode.SEARCH -> liveSource.getSearchManga(targetPage, searchQuery.trim(), filters)
                }
            }
            outcome.fold(
                onSuccess = { page ->
                    if (reset) {
                        results = page.mangas.distinctBy { it.url }
                        hasNextPage = page.hasNextPage && page.mangas.isNotEmpty()
                        runCatching { gridState.scrollToItem(0) }
                    } else {
                        val existingUrls = results.asSequence().map { it.url }.toHashSet()
                        val newlyAdded = page.mangas.count { it.url !in existingUrls }
                        results = (results + page.mangas).distinctBy { it.url }
                        hasNextPage = page.hasNextPage && page.mangas.isNotEmpty() && newlyAdded > 0
                    }
                    currentPage = targetPage
                    errorMessage = null
                    paginationError = null
                    cloudflareChallengeUrl = null
                    cloudflareChallengeUa = null
                },
                onFailure = { err ->
                    val cf = (err as? CloudflareProtectedException)
                        ?: (err.cause as? CloudflareProtectedException)
                    if (cf != null) {
                        cloudflareChallengeUrl = cf.url
                        cloudflareChallengeUa = cf.userAgent
                    } else if (err.message?.contains("403") == true || err.message?.contains("503") == true) {
                        cloudflareChallengeUrl = (liveSource as? HttpSource)?.getHomeUrl()?.takeIf { it.startsWith("http") }
                    }
                    val msg = err.message ?: "載入失敗"
                    if (reset || results.isEmpty()) {
                        errorMessage = msg
                    } else {
                        paginationError = msg
                    }
                },
            )
            isLoading = false
        }
    }

    LaunchedEffect(source.id, mode) {
        if (mode != SourceBrowseMode.SEARCH || searchQuery.isNotBlank() || hasActiveFilterApplied) {
            loadPage(reset = true)
        }
    }

    val shouldAutoLoadMore by remember {
        derivedStateOf {
            val layoutInfo = gridState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val lastVisibleIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            results.isNotEmpty() &&
                hasNextPage &&
                !isLoading &&
                paginationError == null &&
                totalItems > 0 &&
                lastVisibleIndex >= (totalItems - 6).coerceAtLeast(0)
        }
    }

    LaunchedEffect(shouldAutoLoadMore, results.size, currentPage) {
        if (shouldAutoLoadMore && hasNextPage && !isLoading && paginationError == null) {
            loadPage(reset = false)
        }
    }

    val bgColor = if (eInkMode) Color.White else scheme.background
    val fgColor = if (eInkMode) Color.Black else scheme.onBackground
    val homeUrl = remember(liveSource) { (liveSource as? HttpSource)?.getHomeUrl()?.takeIf { it.startsWith("http") } }

    Scaffold(
        containerColor = bgColor,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = bgColor,
                    titleContentColor = fgColor,
                    navigationIconContentColor = fgColor,
                    actionIconContentColor = fgColor,
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回擴充來源")
                    }
                },
                title = {
                    Column {
                        Text(source.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${source.lang.uppercase()} · 書封：${coverSize.label}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (eInkMode) Color(0xFF222222) else scheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { showCoverSizeMenu = true }) {
                            Icon(Icons.Default.GridView, contentDescription = "書封大小")
                        }
                        DropdownMenu(
                            expanded = showCoverSizeMenu,
                            onDismissRequest = { showCoverSizeMenu = false },
                        ) {
                            Text(
                                text = "書封大小（亦支援雙指縮放）",
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                            ShelfCoverSize.entries.forEach { sizeOption ->
                                val selected = coverSize == sizeOption
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (sizeOption == ShelfCoverSize.STANDARD) "${sizeOption.label}（預設）" else sizeOption.label,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        )
                                    },
                                    leadingIcon = {
                                        if (selected) {
                                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                        }
                                    },
                                    onClick = {
                                        onCoverSizeChange(sizeOption)
                                        zoomToastText = "書封尺寸：${sizeOption.label}"
                                        zoomToastTick++
                                        showCoverSizeMenu = false
                                    },
                                )
                            }
                        }
                    }
                    if (homeUrl != null) {
                        IconButton(onClick = { activeWebViewUrl = homeUrl }) {
                            Icon(Icons.Default.Public, contentDescription = "在內建瀏覽器開啟")
                        }
                    }
                    if (source is ConfigurableSource) {
                        IconButton(onClick = { showPreferences = true }) {
                            Icon(Icons.Default.Settings, contentDescription = "來源設定")
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Mode pills + Filter shortcut
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = mode == SourceBrowseMode.POPULAR,
                    onClick = { mode = SourceBrowseMode.POPULAR },
                    label = { Text("熱門") },
                )
                if (source.supportsLatest) {
                    FilterChip(
                        selected = mode == SourceBrowseMode.LATEST,
                        onClick = { mode = SourceBrowseMode.LATEST },
                        label = { Text("最新更新") },
                    )
                }
                FilterChip(
                    selected = mode == SourceBrowseMode.SEARCH,
                    onClick = { mode = SourceBrowseMode.SEARCH },
                    label = { Text("搜尋") },
                )

                Spacer(Modifier.weight(1f))

                if (filters.isNotEmpty()) {
                    FilterChip(
                        selected = hasActiveFilterApplied,
                        onClick = { showFilterSheet = true },
                        leadingIcon = {
                            Icon(Icons.Default.FilterList, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = {
                            Text(if (hasActiveFilterApplied) "篩選 ●" else "篩選")
                        },
                    )
                }
            }

            // Aligned Search Bar + Search Action + Filter Button when in Search mode
            if (mode == SourceBrowseMode.SEARCH) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("輸入作品關鍵字…") },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Default.Clear, contentDescription = "清除")
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                focusManager.clearFocus()
                                loadPage(reset = true)
                            }
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            focusManager.clearFocus()
                            loadPage(reset = true)
                        },
                        modifier = Modifier.height(52.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("搜尋")
                    }
                    if (filters.isNotEmpty()) {
                        FilledTonalButton(
                            onClick = { showFilterSheet = true },
                            modifier = Modifier.height(52.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp),
                        ) {
                            Icon(Icons.Default.FilterList, contentDescription = "篩選條件", modifier = Modifier.size(18.dp))
                            if (hasActiveFilterApplied) {
                                Spacer(Modifier.width(4.dp))
                                Text("●", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }

            if (isLoading && results.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        ReadifyProgressIndicator(eInkLabel = "載入清單中")
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "正在載入作品清單…",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (eInkMode) Color.Black else scheme.onSurfaceVariant,
                        )
                    }
                }
            } else if (errorMessage != null && results.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(24.dp),
                    ) {
                        Text(errorMessage!!, color = fgColor)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = { loadPage(reset = true) }) {
                                Text("重試")
                            }
                            val verifyUrl = cloudflareChallengeUrl ?: homeUrl
                            if (verifyUrl != null) {
                                Button(onClick = { activeWebViewUrl = verifyUrl }) {
                                    Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("開啟網站瀏覽器")
                                }
                            }
                        }
                    }
                }
            } else {
                val hSpacing = when (coverSize) {
                    ShelfCoverSize.COMPACT -> 10.dp
                    ShelfCoverSize.STANDARD -> 12.dp
                    ShelfCoverSize.MEDIUM -> 14.dp
                    ShelfCoverSize.LARGE -> 18.dp
                    ShelfCoverSize.EXTRA_LARGE -> 22.dp
                }
                val vSpacing = hSpacing + 2.dp
                val titleStyle = when (coverSize) {
                    ShelfCoverSize.COMPACT -> MaterialTheme.typography.bodySmall
                    ShelfCoverSize.STANDARD, ShelfCoverSize.MEDIUM -> MaterialTheme.typography.bodyMedium
                    ShelfCoverSize.LARGE, ShelfCoverSize.EXTRA_LARGE -> MaterialTheme.typography.titleSmall
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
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
                        state = gridState,
                        columns = GridCells.Adaptive(minSize = coverSize.minWidthDp.dp),
                        contentPadding = PaddingValues(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(hSpacing),
                        verticalArrangement = Arrangement.spacedBy(vSpacing),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(results, key = { it.url }) { manga ->
                            val sourceIdStr = source.id.toString()
                            val workKey = OnlineKeys.workKey(sourceIdStr, manga.url)
                            val existing = onlineWorksMap[workKey]
                            val inShelf = existing?.inShelf == true

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        val record = (existing ?: OnlineWorkRecord(
                                            sourceId = sourceIdStr,
                                            sourceName = source.name,
                                            workUrl = manga.url,
                                            title = manga.title,
                                            author = manga.author,
                                            artist = manga.artist,
                                            description = manga.description,
                                            genre = manga.genre,
                                            status = manga.status,
                                            thumbnailUrl = manga.thumbnail_url,
                                            initialized = manga.initialized,
                                            memoJson = manga.safeMemo().encodeMemo(),
                                        )).mergedWithSManga(manga)
                                        onOpenWork(record)
                                    }
                            ) {
                                Box {
                                    ExtensionRemoteCoverImage(
                                        extensionManager = extensionManager,
                                        sourceId = sourceIdStr,
                                        imageUrl = manga.thumbnail_url,
                                        titleFallback = manga.title,
                                        eInkMode = eInkMode,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(0.7f),
                                    )
                                    if (inShelf) {
                                        Surface(
                                            color = if (eInkMode) Color.White else scheme.primary,
                                            border = if (eInkMode) BorderStroke(1.25.dp, Color.Black) else null,
                                            shape = RoundedCornerShape(bottomEnd = 8.dp, topStart = 8.dp),
                                            modifier = Modifier.align(Alignment.TopStart),
                                        ) {
                                            Text(
                                                "已在書架",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = if (eInkMode) Color.Black else scheme.onPrimary,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(5.dp))
                                Text(
                                    text = manga.title,
                                    style = titleStyle,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    color = fgColor,
                                )
                            }
                        }

                        if (hasNextPage || isLoading || paginationError != null) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 14.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    when {
                                        isLoading -> {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                ReadifyProgressIndicator(size = 20.dp, strokeWidth = 2.dp, eInkLabel = "載入中")
                                                Text(
                                                    "正在載入下一頁…",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = fgColor.copy(alpha = 0.7f),
                                                )
                                            }
                                        }
                                        paginationError != null -> {
                                            Column(
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Text(
                                                    text = paginationError!!,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = scheme.error,
                                                )
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    OutlinedButton(onClick = { loadPage(reset = false) }) {
                                                        Text("重試載入下一頁")
                                                    }
                                                    val verifyUrl = cloudflareChallengeUrl ?: homeUrl
                                                    if (verifyUrl != null) {
                                                        TextButton(onClick = { activeWebViewUrl = verifyUrl }) {
                                                            Text("開啟網站瀏覽器")
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        else -> {
                                            OutlinedButton(onClick = { loadPage(reset = false) }) {
                                                Text("載入下一頁")
                                            }
                                        }
                                    }
                                }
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
            }
        }
    }

    if (showFilterSheet) {
        SourceFilterBottomSheet(
            filters = filters,
            onReset = {
                filters = runCatching { liveSource.getFilterList() }.getOrDefault(FilterList())
                hasActiveFilterApplied = false
            },
            onApply = {
                showFilterSheet = false
                hasActiveFilterApplied = true
                mode = SourceBrowseMode.SEARCH
                loadPage(reset = true)
            },
            onDismiss = { showFilterSheet = false },
        )
    }

    if (showPreferences && liveSource is ConfigurableSource) {
        SourcePreferencesDialog(
            extensionManager = extensionManager,
            source = liveSource,
            onDismiss = { showPreferences = false },
            onChanged = { loadPage(reset = true) },
        )
    }

    activeWebViewUrl?.let { url ->
        val fallbackUa = remember(liveSource, cloudflareChallengeUa) {
            cloudflareChallengeUa
                ?: (liveSource as? HttpSource)?.let { runCatching { it.headers["User-Agent"] }.getOrNull() }
        }
        SourceWebViewDialog(
            initialUrl = url,
            title = liveSource.name,
            userAgentOverride = fallbackUa,
            onDismissAndReload = {
                activeWebViewUrl = null
                loadPage(reset = true)
            },
        )
    }
}
