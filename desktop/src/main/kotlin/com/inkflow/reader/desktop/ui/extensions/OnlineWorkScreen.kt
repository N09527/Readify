package com.inkflow.reader.desktop.ui.extensions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.desktop.ExtensionRemoteImage
import com.inkflow.reader.desktop.FileDialogs
import com.inkflow.reader.desktop.ui.ResponsiveModalDialog
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.extensions.OnlineChapterRecord
import com.inkflow.reader.extensions.OnlineLibraryRepository
import com.inkflow.reader.extensions.OnlineWorkRecord
import com.inkflow.reader.model.FolderPaths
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
    val scope = rememberCoroutineScope()
    val worksMap by onlineRepository.worksFlow.collectAsState()
    val work = worksMap[initialWork.workKey] ?: initialWork

    var isLoading by remember(work.workKey) { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var reverseChapterOrder by remember { mutableStateOf(false) }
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

    val displayedChapters = remember(work.chapters, reverseChapterOrder) {
        if (reverseChapterOrder) work.chapters.reversed() else work.chapters
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isNarrow = maxWidth < 560.dp
        val isUltraNarrow = maxWidth < 380.dp
        val sidePad = if (isUltraNarrow) 10.dp else 18.dp

        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            work.title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.Bold,
                            fontSize = if (isUltraNarrow) 16.sp else 19.sp
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    },
                    actions = {
                        if (isNarrow) {
                            IconButton(enabled = !isLoading, onClick = ::refreshDetails) {
                                Icon(Icons.Default.Refresh, contentDescription = "重新整理")
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    val webUrl = extensionManager.resolveMangaWebUrl(work)
                                    if (!webUrl.isNullOrBlank()) {
                                        FileDialogs.openSystemBrowser(webUrl)
                                    }
                                }
                            }) {
                                Icon(Icons.Default.OpenInBrowser, contentDescription = "開啟原網頁")
                            }
                        } else {
                            OutlinedButton(
                                enabled = !isLoading,
                                onClick = ::refreshDetails
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("重新整理")
                            }
                            Spacer(Modifier.width(6.dp))
                            OutlinedButton(onClick = {
                                scope.launch {
                                    val webUrl = extensionManager.resolveMangaWebUrl(work)
                                    if (!webUrl.isNullOrBlank()) {
                                        FileDialogs.openSystemBrowser(webUrl)
                                    }
                                }
                            }) {
                                Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("開啟原網頁")
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                    }
                )
            }
        ) { padding ->
            LazyColumn(
                contentPadding = PaddingValues(sidePad),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize().padding(padding)
            ) {
                if (!statusBanner.isNullOrBlank()) {
                    item {
                        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(statusBanner.orEmpty(), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                TextButton(onClick = { statusBanner = null }) { Text("關閉") }
                            }
                        }
                    }
                }

                // Header Card (Stacks cover vertically above metadata when window < 560dp!)
                item {
                    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                        @Composable
                        fun WorkMetaAndActions(modifier: Modifier = Modifier) {
                            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    work.title,
                                    style = if (isUltraNarrow) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    "${work.author?.takeIf { it.isNotBlank() } ?: "未知作者"} · 來源：${work.sourceName} · ${OnlineWorkRecord.statusLabel(work.status)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (!work.genre.isNullOrBlank()) {
                                    Text("分類：${work.genre}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                }
                                if (!work.description.isNullOrBlank()) {
                                    Text(
                                        work.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 5,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Spacer(Modifier.height(2.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    val nextCh = work.nextChapterToRead()
                                    Button(
                                        enabled = nextCh != null,
                                        onClick = {
                                            if (nextCh != null) {
                                                val savedPage = work.chapterProgress[nextCh.url]?.takeIf { !it.read }?.lastPageRead ?: 0
                                                onReadChapter(work, nextCh, savedPage)
                                            }
                                        }
                                    ) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            if (work.chapterProgress.isEmpty()) "開始閱讀" else "繼續閱讀：${nextCh?.name.orEmpty()}",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    if (!work.inShelf) {
                                        FilledTonalButton(
                                            onClick = {
                                                folderInput = work.folderPath.ifBlank { defaultShelfFolder }
                                                tagsInput = work.tags.joinToString(", ")
                                                showShelfDialog = true
                                            }
                                        ) {
                                            Icon(Icons.Default.FavoriteBorder, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("加入書架")
                                        }
                                    } else {
                                        OutlinedButton(onClick = {
                                            folderInput = work.folderPath
                                            tagsInput = work.tags.joinToString(", ")
                                            showShelfDialog = true
                                        }) {
                                            Icon(Icons.Default.Favorite, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text(if (isUltraNarrow) "書架設定" else "已在書架（編輯／移除）")
                                        }
                                    }
                                }
                            }
                        }

                        if (isNarrow) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                ExtensionRemoteImage(
                                    sourceId = work.sourceId,
                                    imageUrl = work.thumbnailUrl,
                                    contentDescription = work.title,
                                    modifier = Modifier
                                        .width(128.dp)
                                        .height(182.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .align(Alignment.CenterHorizontally),
                                    fallback = {
                                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                                            Text(work.sourceName, fontSize = 12.sp)
                                        }
                                    }
                                )
                                WorkMetaAndActions(modifier = Modifier.fillMaxWidth())
                            }
                        } else {
                            Row(
                                modifier = Modifier.padding(18.dp),
                                horizontalArrangement = Arrangement.spacedBy(20.dp)
                            ) {
                                ExtensionRemoteImage(
                                    sourceId = work.sourceId,
                                    imageUrl = work.thumbnailUrl,
                                    contentDescription = work.title,
                                    modifier = Modifier.width(155.dp).height(220.dp).clip(RoundedCornerShape(10.dp)),
                                    fallback = {
                                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                                            Text(work.sourceName, fontSize = 12.sp)
                                        }
                                    }
                                )
                                WorkMetaAndActions(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                if (isLoading) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("正在載入章節列表…")
                        }
                    }
                }

                if (errorMsg != null) {
                    item {
                        Text("載入錯誤：$errorMsg", color = MaterialTheme.colorScheme.error)
                    }
                }

                // Chapters Header
                item {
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
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (reverseChapterOrder) "舊 → 新" else "新 → 舊", fontSize = 12.sp)
                        }
                    }
                }

                items(displayedChapters, key = { it.url }) { ch ->
                    val prog = work.chapterProgress[ch.url]
                    val isRead = prog?.read == true
                    val isDownloading = downloadingChapterUrl == ch.url

                    OutlinedCard(
                        modifier = Modifier.fillMaxWidth().clickable {
                            val resumePg = if (prog != null && !prog.read) prog.lastPageRead else 0
                            onReadChapter(work, ch, resumePg)
                        }
                    ) {
                        val metaText = buildString {
                            if (ch.dateUpload > 0L) {
                                append(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ch.dateUpload)))
                            }
                            if (!ch.scanlator.isNullOrBlank()) {
                                if (isNotEmpty()) append(" · ")
                                append(ch.scanlator)
                            }
                            if (isRead) {
                                if (isNotEmpty()) append(" · ")
                                append("✓ 已讀")
                            } else if (prog != null && prog.lastPageRead > 0) {
                                if (isNotEmpty()) append(" · ")
                                append("讀至第 ${prog.lastPageRead + 1} 頁")
                            }
                        }

                        if (isUltraNarrow) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = ch.name,
                                    fontWeight = if (isRead) FontWeight.Normal else FontWeight.SemiBold,
                                    color = if (isRead) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                                )
                                if (metaText.isNotEmpty()) {
                                    Text(metaText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)
                                ) {
                                    TextButton(
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        onClick = {
                                            onlineRepository.setChapterReadStatus(work.workKey, ch.url, !isRead, repository)
                                            if (work.inShelf) onShelfChanged()
                                        }
                                    ) {
                                        Text(if (isRead) "標為未讀" else "標為已讀", fontSize = 11.sp)
                                    }
                                    OutlinedButton(
                                        enabled = downloadingChapterUrl == null,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        onClick = {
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
                                    ) {
                                        if (isDownloading) {
                                            CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp)
                                        } else {
                                            Text("下載 CBZ", fontSize = 11.sp)
                                        }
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
                                        text = ch.name,
                                        fontWeight = if (isRead) FontWeight.Normal else FontWeight.SemiBold,
                                        color = if (isRead) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                                    )
                                    if (metaText.isNotEmpty()) {
                                        Text(metaText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }

                                TextButton(
                                    onClick = {
                                        onlineRepository.setChapterReadStatus(work.workKey, ch.url, !isRead, repository)
                                        if (work.inShelf) onShelfChanged()
                                    }
                                ) {
                                    Text(if (isRead) "標為未讀" else "標為已讀", fontSize = 12.sp)
                                }

                                OutlinedButton(
                                    enabled = downloadingChapterUrl == null,
                                    onClick = {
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
                                ) {
                                    if (isDownloading) {
                                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                    } else {
                                        Text("下載 CBZ", fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showShelfDialog) {
        ResponsiveModalDialog(
            title = if (work.inShelf) "編輯書架收藏設定" else "將「${work.title}」加入書架",
            onDismissRequest = { showShelfDialog = false },
            buttons = {
                TextButton(onClick = { showShelfDialog = false }) { Text("取消") }
                if (work.inShelf) {
                    OutlinedButton(
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        onClick = {
                            onlineRepository.setInShelf(work, inShelf = false, appRepository = repository)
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
            OutlinedTextField(
                value = tagsInput,
                onValueChange = { tagsInput = it },
                label = { Text("自訂標籤（選填，預設空白不加來源標籤；多標籤以逗號分隔）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
