package com.inkflow.reader.desktop.ui.extensions

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.deletionProblem
import com.inkflow.reader.desktop.ExtensionRemoteImage
import com.inkflow.reader.desktop.FileDialogs
import com.inkflow.reader.desktop.ui.*
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.extensions.OnlineChapterRecord
import com.inkflow.reader.extensions.OnlineLibraryRepository
import com.inkflow.reader.extensions.OnlineWorkRecord
import com.inkflow.reader.model.FolderPaths
import com.inkflow.reader.parser.NaturalSort
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun OnlineWorkScreen(
    initialWork: OnlineWorkRecord,
    repository: AppRepository,
    extensionManager: ExtensionManager,
    onlineRepository: OnlineLibraryRepository,
    defaultShelfFolder: String,
    onReadChapter: (OnlineWorkRecord, OnlineChapterRecord, Int) -> Unit,
    onShelfChanged: () -> Unit,
    onBack: () -> Unit
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val worksMap by onlineRepository.worksFlow.collectAsState()
    val work = worksMap[initialWork.workKey] ?: initialWork

    var isLoading by remember(work.workKey) { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var reverseChapterOrder by remember { mutableStateOf(false) }
    var chapterSearchQuery by remember { mutableStateOf("") }
    var synopsisExpanded by remember { mutableStateOf(false) }
    var downloadingChapterUrl by remember { mutableStateOf<String?>(null) }

    var showShelfDialog by remember { mutableStateOf(false) }
    var folderInput by remember { mutableStateOf(work.folderPath.ifBlank { defaultShelfFolder }) }
    var tagsInput by remember { mutableStateOf(work.tags.joinToString(", ")) }

    fun refreshDetails() {
        scope.launch {
            isLoading = true
            errorMsg = null
            extensionManager.fetchWorkDetailsAndChapters(work)
                .onSuccess { updated ->
                    onlineRepository.upsertWork(updated, if (updated.inShelf) repository else null)
                    if (updated.inShelf) onShelfChanged()
                }
                .onFailure { err ->
                    errorMsg = err.message ?: "載入章節失敗"
                }
            isLoading = false
        }
    }

    LaunchedEffect(work.workKey) {
        if (!work.initialized || work.chapters.isEmpty()) {
            refreshDetails()
        }
    }

    val displayedChapters = remember(work.chapters, reverseChapterOrder, chapterSearchQuery) {
        val base = if (reverseChapterOrder) work.chapters.reversed() else work.chapters
        val q = chapterSearchQuery.trim().lowercase()
        if (q.isEmpty()) base else base.filter { it.name.lowercase().contains(q) }
    }

    val genrePills = remember(work.genre) {
        work.genre?.split(',', '，', '、', '/', ';')
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            .orEmpty()
    }

    fun openAddOrEditShelfDialog() {
        folderInput = if (work.inShelf) work.folderPath else work.folderPath.ifBlank { defaultShelfFolder }
        tagsInput = work.tags.joinToString(", ")
        showShelfDialog = true
    }

    fun downloadChapter(ch: OnlineChapterRecord) {
        scope.launch {
            downloadingChapterUrl = ch.url
            statusBanner = "正在下載「${ch.name}」為本地 CBZ…"
            val res = extensionManager.downloadChapterAsCbz(
                work = work,
                chapter = ch,
                repository = repository,
                targetFolderPath = work.folderPath.ifBlank { defaultShelfFolder }
            ) { cur, total ->
                statusBanner = "正在下載「${ch.name}」($cur / $total)…"
            }
            statusBanner = res.fold(
                onSuccess = {
                    onShelfChanged()
                    "已下載為本地漫畫「${it.title}」並加入書架！"
                },
                onFailure = { "下載失敗：${it.message}" }
            )
            downloadingChapterUrl = null
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(cs.background)) {
        val winWidth = maxWidth
        val isDesktopSplit = winWidth >= 860.dp
        val isNarrow = winWidth < 560.dp
        val isUltraNarrow = winWidth < 380.dp
        val sidePad = if (isUltraNarrow) 10.dp else 18.dp
        val borderDefault = BorderStroke(1.dp, if (eInk) Color.Black else cs.outlineVariant)

        Scaffold(
            containerColor = cs.background,
            topBar = {
                Surface(
                    color = if (eInk) Color.White else cs.surface,
                    tonalElevation = if (eInk) 0.dp else 2.dp
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = sidePad, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ReadifyTooltipIconButton(
                                tooltip = "返回來源列表 (Esc)",
                                onClick = onBack,
                                size = 36.dp
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    work.title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = if (isUltraNarrow) 16.sp else 18.sp
                                )
                                Text(
                                    "${work.sourceName} · ${OnlineWorkRecord.statusLabel(work.status)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (isNarrow) {
                                ReadifyTooltipIconButton(
                                    tooltip = "重新整理作品與章節",
                                    enabled = !isLoading,
                                    onClick = ::refreshDetails,
                                    size = 34.dp
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = "重新整理")
                                }
                                ReadifyTooltipIconButton(
                                    tooltip = "在系統瀏覽器開啟原網頁",
                                    onClick = {
                                        scope.launch {
                                            val webUrl = extensionManager.resolveMangaWebUrl(work)
                                            if (!webUrl.isNullOrBlank()) FileDialogs.openSystemBrowser(webUrl)
                                        }
                                    },
                                    size = 34.dp
                                ) {
                                    Icon(Icons.Default.OpenInBrowser, contentDescription = "開啟原網頁")
                                }
                            } else {
                                OutlinedButton(
                                    enabled = !isLoading,
                                    border = borderDefault,
                                    onClick = ::refreshDetails,
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("重新整理", fontSize = 12.sp)
                                }
                                OutlinedButton(
                                    border = borderDefault,
                                    onClick = {
                                        scope.launch {
                                            val webUrl = extensionManager.resolveMangaWebUrl(work)
                                            if (!webUrl.isNullOrBlank()) FileDialogs.openSystemBrowser(webUrl)
                                        }
                                    },
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                ) {
                                    Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("開啟原網頁", fontSize = 12.sp)
                                }
                            }
                        }

                        if (!statusBanner.isNullOrBlank()) {
                            Surface(
                                color = if (eInk) Color(0xFFEDEDED) else cs.secondaryContainer,
                                border = if (eInk) BorderStroke(1.dp, Color.Black) else null,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = sidePad, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (downloadingChapterUrl != null) {
                                        ReadifyLoadingIndicator(size = 15.dp)
                                    }
                                    Text(
                                        statusBanner.orEmpty(),
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSecondaryContainer
                                    )
                                    TextButton(onClick = { statusBanner = null }) { Text("關閉", fontSize = 12.sp) }
                                }
                            }
                        }

                        HorizontalDivider(
                            thickness = if (eInk) 1.25.dp else 1.dp,
                            color = if (eInk) Color.Black else cs.outlineVariant
                        )
                    }
                }
            }
        ) { padding ->
            if (isDesktopSplit) {
                // ---------------- 2-Pane Desktop Split (>= 860.dp) ----------------
                val heroScroll = rememberScrollState()
                val chapterListState = rememberLazyListState()

                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                ) {
                    // Left Sticky / Scrollable Work Hero Pane (340.dp)
                    Surface(
                        color = if (eInk) Color.White else cs.surfaceContainerLow,
                        modifier = Modifier.width(340.dp).fillMaxHeight()
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(heroScroll)
                                    .padding(start = 20.dp, end = 24.dp, top = 20.dp, bottom = 24.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                WorkHeroMetadataBlock(
                                    work = work,
                                    genrePills = genrePills,
                                    synopsisExpanded = synopsisExpanded,
                                    onToggleSynopsis = { synopsisExpanded = !synopsisExpanded },
                                    onReadChapter = onReadChapter,
                                    onOpenShelfDialog = ::openAddOrEditShelfDialog,
                                    verticalCardStyle = true,
                                    isUltraNarrow = false
                                )
                            }
                            ReadifyVerticalScrollbar(
                                scrollState = heroScroll,
                                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp)
                            )
                        }
                    }

                    VerticalDivider(
                        thickness = if (eInk) 1.25.dp else 1.dp,
                        color = if (eInk) Color.Black else cs.outlineVariant
                    )

                    // Right Searchable Chapter List Pane
                    Column(
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    ) {
                        Surface(
                            color = if (eInk) Color.White else cs.surface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "章節列表（共 ${work.chapters.size} 話）",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            "未讀 ${work.unreadChapterCount} 話" +
                                                if (chapterSearchQuery.isNotBlank()) " · 篩選顯示 ${displayedChapters.size} 話" else "",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = cs.onSurfaceVariant
                                        )
                                    }

                                    OutlinedTextField(
                                        value = chapterSearchQuery,
                                        onValueChange = { chapterSearchQuery = it },
                                        placeholder = { Text("搜尋話數…", fontSize = 12.sp) },
                                        singleLine = true,
                                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                        trailingIcon = if (chapterSearchQuery.isNotEmpty()) {
                                            {
                                                IconButton(onClick = { chapterSearchQuery = "" }, modifier = Modifier.size(24.dp)) {
                                                    Icon(Icons.Default.Clear, contentDescription = "清除", modifier = Modifier.size(14.dp))
                                                }
                                            }
                                        } else null,
                                        modifier = Modifier.width(195.dp),
                                        textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                                        shape = RoundedCornerShape(if (eInk) 6.dp else 9.dp)
                                    )

                                    OutlinedButton(
                                        onClick = { reverseChapterOrder = !reverseChapterOrder },
                                        border = borderDefault,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    ) {
                                        Icon(Icons.Default.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(if (reverseChapterOrder) "舊 → 新" else "新 → 舊", fontSize = 12.sp)
                                    }
                                }
                                HorizontalDivider(color = if (eInk) Color.Black else cs.outlineVariant)
                            }
                        }

                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            LazyColumn(
                                state = chapterListState,
                                contentPadding = PaddingValues(start = 20.dp, end = 26.dp, top = 12.dp, bottom = 24.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxSize()
                            ) {
                                if (isLoading) {
                                    item(key = "loading_ch") {
                                        Box(modifier = Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                                            ReadifyLoadingIndicator(label = "正在載入章節列表…")
                                        }
                                    }
                                }
                                if (errorMsg != null) {
                                    item(key = "err_ch") {
                                        Text("載入錯誤：$errorMsg", color = cs.error)
                                    }
                                }
                                if (!isLoading && displayedChapters.isEmpty()) {
                                    item(key = "empty_ch") {
                                        Text(
                                            if (chapterSearchQuery.isNotBlank()) "找不到符合「$chapterSearchQuery」的話數" else "目前尚無章節資料",
                                            color = cs.onSurfaceVariant,
                                            modifier = Modifier.padding(vertical = 16.dp)
                                        )
                                    }
                                }
                                items(displayedChapters, key = { it.url }) { ch ->
                                    ChapterRowCard(
                                        work = work,
                                        chapter = ch,
                                        isUltraNarrow = false,
                                        isDownloading = downloadingChapterUrl == ch.url,
                                        downloadDisabled = downloadingChapterUrl != null,
                                        onOpenChapter = {
                                            val prog = work.chapterProgress[ch.url]
                                            val resumePg = if (prog != null && !prog.read) prog.lastPageRead else 0
                                            onReadChapter(work, ch, resumePg)
                                        },
                                        onToggleRead = {
                                            val curRead = work.chapterProgress[ch.url]?.read == true
                                            onlineRepository.setChapterReadStatus(work.workKey, ch.url, !curRead, repository)
                                            if (work.inShelf) onShelfChanged()
                                        },
                                        onDownloadCbz = { downloadChapter(ch) }
                                    )
                                }
                            }
                            ReadifyVerticalScrollbar(
                                lazyListState = chapterListState,
                                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp)
                            )
                        }
                    }
                }
            } else {
                // ---------------- Responsive 1-Column Layout (< 860.dp down to 280.dp) ----------------
                val singleListState = rememberLazyListState()
                Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                    LazyColumn(
                        state = singleListState,
                        contentPadding = PaddingValues(start = sidePad, end = sidePad + 10.dp, top = 14.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        item(key = "hero_card") {
                            Surface(
                                shape = RoundedCornerShape(if (eInk) 6.dp else 14.dp),
                                color = if (eInk) Color.White else cs.surface,
                                border = borderDefault,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Box(modifier = Modifier.padding(if (isUltraNarrow) 12.dp else 16.dp)) {
                                    WorkHeroMetadataBlock(
                                        work = work,
                                        genrePills = genrePills,
                                        synopsisExpanded = synopsisExpanded,
                                        onToggleSynopsis = { synopsisExpanded = !synopsisExpanded },
                                        onReadChapter = onReadChapter,
                                        onOpenShelfDialog = ::openAddOrEditShelfDialog,
                                        verticalCardStyle = isNarrow,
                                        isUltraNarrow = isUltraNarrow
                                    )
                                }
                            }
                        }

                        if (isLoading) {
                            item(key = "loading_single") {
                                Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                    ReadifyLoadingIndicator(label = "正在載入章節列表…")
                                }
                            }
                        }

                        if (errorMsg != null) {
                            item(key = "err_single") {
                                Text("載入錯誤：$errorMsg", color = cs.error)
                            }
                        }

                        item(key = "chapters_hdr") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        "章節列表（共 ${work.chapters.size} 話 · 未讀 ${work.unreadChapterCount} 話）",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.align(Alignment.CenterVertically)
                                    )
                                    OutlinedButton(
                                        onClick = { reverseChapterOrder = !reverseChapterOrder },
                                        border = borderDefault,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Icon(Icons.Default.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(if (reverseChapterOrder) "舊 → 新" else "新 → 舊", fontSize = 12.sp)
                                    }
                                }
                                if (work.chapters.size > 6) {
                                    OutlinedTextField(
                                        value = chapterSearchQuery,
                                        onValueChange = { chapterSearchQuery = it },
                                        placeholder = { Text("搜尋話數…", fontSize = 12.sp) },
                                        singleLine = true,
                                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                        trailingIcon = if (chapterSearchQuery.isNotEmpty()) {
                                            {
                                                IconButton(onClick = { chapterSearchQuery = "" }, modifier = Modifier.size(24.dp)) {
                                                    Icon(Icons.Default.Clear, contentDescription = "清除", modifier = Modifier.size(14.dp))
                                                }
                                            }
                                        } else null,
                                        modifier = Modifier.fillMaxWidth(),
                                        textStyle = LocalTextStyle.current.copy(fontSize = 12.sp)
                                    )
                                }
                            }
                        }

                        items(displayedChapters, key = { it.url }) { ch ->
                            ChapterRowCard(
                                work = work,
                                chapter = ch,
                                isUltraNarrow = isUltraNarrow,
                                isDownloading = downloadingChapterUrl == ch.url,
                                downloadDisabled = downloadingChapterUrl != null,
                                onOpenChapter = {
                                    val prog = work.chapterProgress[ch.url]
                                    val resumePg = if (prog != null && !prog.read) prog.lastPageRead else 0
                                    onReadChapter(work, ch, resumePg)
                                },
                                onToggleRead = {
                                    val curRead = work.chapterProgress[ch.url]?.read == true
                                    onlineRepository.setChapterReadStatus(work.workKey, ch.url, !curRead, repository)
                                    if (work.inShelf) onShelfChanged()
                                },
                                onDownloadCbz = { downloadChapter(ch) }
                            )
                        }
                    }

                    ReadifyVerticalScrollbar(
                        lazyListState = singleListState,
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp)
                    )
                }
            }
        }
    }

    // Add / Edit Shelf Dialog with Quick-Pick Existing Folder Chips!
    if (showShelfDialog) {
        val existingFolders = remember {
            (repository.loadSavedFolders() + repository.loadBooks().map { it.folderPath })
                .flatMap { FolderPaths.ancestorsAndSelf(it) }
                .distinct()
                .sortedWith(NaturalSort.COMPARATOR)
        }
        val existingTags = remember {
            repository.loadBooks().flatMap { it.tags }.distinct().sortedWith(NaturalSort.COMPARATOR)
        }

        ResponsiveModalDialog(
            title = if (work.inShelf) "編輯書架收藏設定" else "將「${work.title}」加入書架",
            onDismissRequest = { showShelfDialog = false },
            buttons = {
                TextButton(onClick = { showShelfDialog = false }) { Text("取消") }
                if (work.inShelf) {
                    OutlinedButton(
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
                        onClick = {
                            statusBanner = deletionProblem {
                                onlineRepository.setInShelf(work, inShelf = false, appRepository = repository)
                            }
                            onShelfChanged()
                            showShelfDialog = false
                        }
                    ) { Text("從書架移除") }
                }
                Button(onClick = {
                    val parsedTags = tagsInput.split(',', '，').map { it.trim() }.filter { it.isNotBlank() }
                    val normFolder = FolderPaths.normalize(folderInput)
                    if (normFolder.isNotEmpty()) repository.createFolder(normFolder)
                    scope.launch {
                        val coverBytes = if (!work.thumbnailUrl.isNullOrBlank()) {
                            extensionManager.fetchImageBytesForUrl(work.sourceId, work.thumbnailUrl)
                        } else null
                        onlineRepository.setInShelf(
                            work = work,
                            inShelf = true,
                            tags = parsedTags,
                            folderPath = normFolder,
                            coverBytes = coverBytes,
                            appRepository = repository
                        )
                        onShelfChanged()
                    }
                    showShelfDialog = false
                }) {
                    Text(if (work.inShelf) "儲存變更" else "確認加入書架")
                }
            }
        ) {
            OutlinedTextField(
                value = folderInput,
                onValueChange = { folderInput = it },
                label = { Text("存放資料夾路徑（留空代表書架根目錄，例：連載漫畫）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            // Quick-Pick Existing Folder Chips
            SettingChipSection("快速選擇現有書架資料夾") {
                val normCur = FolderPaths.normalize(folderInput)
                FilterChip(
                    selected = normCur.isEmpty(),
                    onClick = { folderInput = "" },
                    leadingIcon = { Icon(Icons.Default.Home, contentDescription = null, modifier = Modifier.size(14.dp)) },
                    label = { Text("書架根目錄", fontSize = 12.sp) },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                )
                existingFolders.forEach { folder ->
                    FilterChip(
                        selected = normCur == folder,
                        onClick = { folderInput = folder },
                        leadingIcon = { Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(14.dp)) },
                        label = { Text(folder, fontSize = 12.sp) },
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                    )
                }
            }

            OutlinedTextField(
                value = tagsInput,
                onValueChange = { tagsInput = it },
                label = { Text("自訂標籤（選填，以逗號分隔）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (existingTags.isNotEmpty()) {
                SettingChipSection("點擊快速加入現有標籤") {
                    existingTags.forEach { tag ->
                        AssistChip(
                            onClick = {
                                val list = tagsInput.split(',', '，').map { it.trim() }.filter { it.isNotBlank() }
                                if (tag !in list) tagsInput = (list + tag).joinToString(", ")
                            },
                            label = { Text("#$tag", fontSize = 12.sp) },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                        )
                    }
                }
            }
        }
    }
}

// ---------------- Work Hero & Chapter Row Subcomponents ----------------

@Composable
private fun WorkHeroMetadataBlock(
    work: OnlineWorkRecord,
    genrePills: List<String>,
    synopsisExpanded: Boolean,
    onToggleSynopsis: () -> Unit,
    onReadChapter: (OnlineWorkRecord, OnlineChapterRecord, Int) -> Unit,
    onOpenShelfDialog: () -> Unit,
    verticalCardStyle: Boolean,
    isUltraNarrow: Boolean
) {
    if (verticalCardStyle) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            WorkHeroCoverArtwork(
                work = work,
                modifier = Modifier
                    .width(if (isUltraNarrow) 130.dp else 186.dp)
                    .aspectRatio(0.72f)
                    .align(Alignment.CenterHorizontally)
            )
            WorkHeroDetailsAndCta(
                work = work,
                genrePills = genrePills,
                synopsisExpanded = synopsisExpanded,
                onToggleSynopsis = onToggleSynopsis,
                onReadChapter = onReadChapter,
                onOpenShelfDialog = onOpenShelfDialog,
                isUltraNarrow = isUltraNarrow,
                modifier = Modifier.fillMaxWidth()
            )
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            WorkHeroCoverArtwork(
                work = work,
                modifier = Modifier.width(160.dp).aspectRatio(0.72f)
            )
            WorkHeroDetailsAndCta(
                work = work,
                genrePills = genrePills,
                synopsisExpanded = synopsisExpanded,
                onToggleSynopsis = onToggleSynopsis,
                onReadChapter = onReadChapter,
                onOpenShelfDialog = onOpenShelfDialog,
                isUltraNarrow = isUltraNarrow,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun WorkHeroCoverArtwork(
    work: OnlineWorkRecord,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkMode.current
    ExtensionRemoteImage(
        sourceId = work.sourceId,
        imageUrl = work.thumbnailUrl,
        contentDescription = work.title,
        modifier = modifier.clip(RoundedCornerShape(if (eInk) 6.dp else 12.dp)),
        fallback = {
            ReadifyBookCoverFallback(
                title = work.title,
                author = work.author ?: work.sourceName,
                badgeLabel = work.sourceName.take(8),
                modifier = Modifier.fillMaxSize()
            )
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkHeroDetailsAndCta(
    work: OnlineWorkRecord,
    genrePills: List<String>,
    synopsisExpanded: Boolean,
    onToggleSynopsis: () -> Unit,
    onReadChapter: (OnlineWorkRecord, OnlineChapterRecord, Int) -> Unit,
    onOpenShelfDialog: () -> Unit,
    isUltraNarrow: Boolean,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    val nextCh = work.nextChapterToRead()
    val hasReadAny = work.chapterProgress.values.any { it.read || it.lastPageRead > 0 }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = work.title,
            style = if (isUltraNarrow) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = cs.onSurface
        )

        Text(
            text = buildString {
                append(work.author?.takeIf { it.isNotBlank() } ?: "未知作者")
                if (!work.artist.isNullOrBlank() && work.artist != work.author) {
                    append(" / 繪師：${work.artist}")
                }
                append(" · ${work.sourceName}")
            },
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant
        )

        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                enabled = nextCh != null,
                onClick = {
                    if (nextCh != null) {
                        val savedPage = work.chapterProgress[nextCh.url]?.takeIf { !it.read }?.lastPageRead ?: 0
                        onReadChapter(work, nextCh, savedPage)
                    }
                },
                modifier = Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                val ctaLabel = when {
                    nextCh == null -> "尚無可讀章節"
                    hasReadAny -> "繼續閱讀 · ${nextCh.name}"
                    else -> "開始閱讀 · ${nextCh.name}"
                }
                Text(ctaLabel, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
            }

            if (!work.inShelf) {
                FilledTonalButton(
                    onClick = onOpenShelfDialog,
                    modifier = Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Icon(Icons.Default.FavoriteBorder, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("加入書架收藏")
                }
            } else {
                OutlinedButton(
                    onClick = onOpenShelfDialog,
                    border = BorderStroke(1.dp, if (eInk) Color.Black else cs.primary),
                    modifier = Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Icon(Icons.Default.Favorite, contentDescription = null, tint = cs.primary, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (isUltraNarrow) "書架設定" else "已在書架（編輯資料夾／移除）")
                }
            }
        }

        if (genrePills.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                genrePills.forEach { g ->
                    Surface(
                        color = if (eInk) Color(0xFFEDEDED) else cs.secondaryContainer,
                        border = if (eInk) BorderStroke(0.8.dp, Color.Black) else null,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = g,
                            fontSize = 11.sp,
                            color = cs.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }

        val desc = work.description?.trim().orEmpty()
        if (desc.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurface.copy(alpha = 0.88f),
                    maxLines = if (synopsisExpanded) Int.MAX_VALUE else 4,
                    overflow = TextOverflow.Ellipsis
                )
                if (desc.length > 110 || desc.count { it == '\n' } >= 3) {
                    TextButton(
                        onClick = onToggleSynopsis,
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                        modifier = Modifier.height(26.dp).pointerHoverIcon(PointerIcon.Hand)
                    ) {
                        Text(if (synopsisExpanded) "收合簡介 ▲" else "展開完整簡介 ▼", fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChapterRowCard(
    work: OnlineWorkRecord,
    chapter: OnlineChapterRecord,
    isUltraNarrow: Boolean,
    isDownloading: Boolean,
    downloadDisabled: Boolean,
    onOpenChapter: () -> Unit,
    onToggleRead: () -> Unit,
    onDownloadCbz: () -> Unit
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    val prog = work.chapterProgress[chapter.url]
    val isRead = prog?.read == true
    var isHovered by remember { mutableStateOf(false) }

    val shape = RoundedCornerShape(if (eInk) 6.dp else 10.dp)
    val metaText = buildString {
        if (chapter.dateUpload > 0L) {
            append(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(chapter.dateUpload)))
        }
        if (!chapter.scanlator.isNullOrBlank()) {
            if (isNotEmpty()) append(" · ")
            append(chapter.scanlator)
        }
        if (isRead) {
            if (isNotEmpty()) append(" · ")
            append("✓ 已讀")
        } else if (prog != null && prog.lastPageRead > 0) {
            if (isNotEmpty()) append(" · ")
            append("讀至第 ${prog.lastPageRead + 1} 頁")
        }
    }

    Surface(
        shape = shape,
        color = if (eInk) Color.White else cs.surface,
        border = BorderStroke(
            width = if (eInk && isHovered) 1.75.dp else (if (isHovered) 1.4.dp else 1.dp),
            color = when {
                eInk -> Color.Black
                isHovered -> cs.primary
                else -> cs.outlineVariant
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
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
            .clickable(onClick = onOpenChapter)
    ) {
        if (isUltraNarrow) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = chapter.name,
                    fontWeight = if (isRead) FontWeight.Normal else FontWeight.SemiBold,
                    color = if (isRead) cs.onSurfaceVariant else cs.onSurface
                )
                if (metaText.isNotEmpty()) {
                    Text(metaText, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)
                ) {
                    TextButton(
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        onClick = onToggleRead
                    ) {
                        Text(if (isRead) "標為未讀" else "標為已讀", fontSize = 11.sp)
                    }
                    OutlinedButton(
                        enabled = !downloadDisabled,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        onClick = onDownloadCbz
                    ) {
                        Text(if (isDownloading) "下載中…" else "下載 CBZ", fontSize = 11.sp)
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = chapter.name,
                        fontWeight = if (isRead) FontWeight.Normal else FontWeight.SemiBold,
                        color = if (isRead) cs.onSurfaceVariant else cs.onSurface
                    )
                    if (metaText.isNotEmpty()) {
                        Text(metaText, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    }
                }

                TextButton(
                    onClick = onToggleRead,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Text(if (isRead) "標為未讀" else "標為已讀", fontSize = 12.sp)
                }

                OutlinedButton(
                    enabled = !downloadDisabled,
                    border = BorderStroke(1.dp, if (eInk) Color.Black else cs.outlineVariant),
                    onClick = onDownloadCbz,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                ) {
                    if (isDownloading) {
                        ReadifyLoadingIndicator(label = "下載中…", size = 14.dp)
                    } else {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("下載 CBZ", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
