package com.inkflow.reader.ui.extensions

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.extensions.OnlineKeys
import com.inkflow.reader.extensions.OnlineLibraryRepository
import com.inkflow.reader.extensions.OnlineWorkRecord
import eu.kanade.tachiyomi.network.CloudflareProtectedException
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.encodeMemo
import eu.kanade.tachiyomi.source.model.safeMemo
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.launch

private enum class SourceBrowseMode(val label: String) {
    POPULAR("熱門"),
    LATEST("最新"),
    SEARCH("搜尋"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourceBrowseScreen(
    source: CatalogueSource,
    extensionManager: ExtensionManager,
    onlineRepository: OnlineLibraryRepository,
    eInkMode: Boolean,
    onOpenWork: (OnlineWorkRecord) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val onlineWorksMap by onlineRepository.worksFlow.collectAsState()
    val installedExtensions by extensionManager.installedFlow.collectAsState()
    val liveSource = remember(installedExtensions, source.id) {
        installedExtensions.asSequence()
            .flatMap { it.sources.asSequence() }
            .filterIsInstance<CatalogueSource>()
            .firstOrNull { it.id == source.id }
            ?: source
    }

    var mode by remember(source.id) { mutableStateOf(SourceBrowseMode.POPULAR) }
    var searchQuery by remember(source.id) { mutableStateOf("") }
    var filters by remember(liveSource) {
        mutableStateOf(runCatching { liveSource.getFilterList() }.getOrDefault(FilterList()))
    }

    var results by remember(source.id) { mutableStateOf<List<SManga>>(emptyList()) }
    var currentPage by remember(source.id) { mutableIntStateOf(1) }
    var hasNextPage by remember(source.id) { mutableStateOf(false) }
    var isLoading by remember(source.id) { mutableStateOf(false) }
    var errorMessage by remember(source.id) { mutableStateOf<String?>(null) }
    var cloudflareChallengeUrl by remember(source.id) { mutableStateOf<String?>(null) }
    var cloudflareChallengeUa by remember(source.id) { mutableStateOf<String?>(null) }

    var showFilterSheet by remember { mutableStateOf(false) }
    var showPreferences by remember { mutableStateOf(false) }
    var activeWebViewUrl by remember { mutableStateOf<String?>(null) }

    BackHandler(onBack = onBack)

    fun loadPage(reset: Boolean) {
        if (isLoading) return
        scope.launch {
            isLoading = true
            if (reset) {
                errorMessage = null
                cloudflareChallengeUrl = null
                cloudflareChallengeUa = null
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
                    val merged = if (reset) page.mangas else (results + page.mangas).distinctBy { it.url }
                    results = merged
                    currentPage = targetPage
                    hasNextPage = page.hasNextPage
                    errorMessage = null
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
                    errorMessage = err.message ?: "載入失敗"
                }
            )
            isLoading = false
        }
    }

    LaunchedEffect(source.id, mode) {
        if (mode != SourceBrowseMode.SEARCH || searchQuery.isNotBlank()) {
            loadPage(reset = true)
        }
    }

    val bgColor = if (eInkMode) Color.White else MaterialTheme.colorScheme.background
    val fgColor = if (eInkMode) Color.Black else MaterialTheme.colorScheme.onBackground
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
                            source.lang.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = fgColor.copy(alpha = 0.65f),
                        )
                    }
                },
                actions = {
                    if (filters.isNotEmpty()) {
                        IconButton(onClick = { showFilterSheet = true }) {
                            Icon(Icons.Default.FilterList, contentDescription = "篩選條件")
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
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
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
            }

            if (mode == SourceBrowseMode.SEARCH) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("輸入作品關鍵字…") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { loadPage(reset = true) }),
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = { loadPage(reset = true) }) {
                        Text("搜尋")
                    }
                }
            }

            if (isLoading && results.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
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
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 115.dp),
                    contentPadding = PaddingValues(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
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
                                        color = MaterialTheme.colorScheme.primary,
                                        shape = RoundedCornerShape(bottomEnd = 8.dp, topStart = 8.dp),
                                        modifier = Modifier.align(Alignment.TopStart),
                                    ) {
                                        Text(
                                            "已在書架",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = manga.title,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                color = fgColor,
                            )
                        }
                    }

                    if (hasNextPage || isLoading) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isLoading) {
                                    CircularProgressIndicator(modifier = Modifier.size(26.dp))
                                } else {
                                    OutlinedButton(onClick = { loadPage(reset = false) }) {
                                        Text("載入下一頁")
                                    }
                                }
                            }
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
            },
            onApply = {
                showFilterSheet = false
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
