package com.inkflow.reader.ui.extensions

import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.extensions.OnlineChapterRecord
import com.inkflow.reader.extensions.OnlineLibraryRepository
import com.inkflow.reader.extensions.OnlineWorkRecord
import eu.kanade.tachiyomi.network.CloudflareProtectedException
import eu.kanade.tachiyomi.source.online.HttpSource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnlineWorkScreen(
    initialWork: OnlineWorkRecord,
    appRepository: AppRepository,
    extensionManager: ExtensionManager,
    onlineRepository: OnlineLibraryRepository,
    eInkMode: Boolean,
    onStartReadingChapter: (OnlineWorkRecord, OnlineChapterRecord) -> Unit,
    onBookshelfChanged: () -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val worksMap by onlineRepository.worksFlow.collectAsState()
    var work by remember(initialWork.workKey) {
        mutableStateOf(worksMap[initialWork.workKey] ?: initialWork)
    }

    LaunchedEffect(worksMap[initialWork.workKey]) {
        worksMap[initialWork.workKey]?.let { work = it }
    }

    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var cloudflareUrl by remember { mutableStateOf<String?>(null) }
    var cloudflareUa by remember { mutableStateOf<String?>(null) }
    var activeWebViewUrl by remember { mutableStateOf<String?>(null) }
    var downloadingChapterUrl by remember { mutableStateOf<String?>(null) }
    var downloadProgressText by remember { mutableStateOf<String?>(null) }
    var reverseChapterOrder by remember { mutableStateOf(false) }

    BackHandler(onBack = onBack)

    fun refreshFromSource() {
        val source = extensionManager.findSourceById(work.sourceId)
        if (source == null) {
            errorMessage = "尚未安裝或信任來源「${work.sourceName}」的擴充套件"
            return
        }
        scope.launch {
            isLoading = true
            errorMessage = null
            cloudflareUrl = null
            cloudflareUa = null
            val res = runCatching {
                source.getMangaUpdate(
                    manga = work.toSManga(),
                    chapters = work.chapters.map { it.toSChapter() },
                    fetchDetails = true,
                    fetchChapters = true,
                )
            }
            res.fold(
                onSuccess = { update ->
                    val updated = work.mergedWithSManga(update.manga, update.chapters)
                    work = onlineRepository.upsertWork(updated, appRepository)
                    onBookshelfChanged()
                },
                onFailure = { err ->
                    val cf = (err as? CloudflareProtectedException)
                        ?: (err.cause as? CloudflareProtectedException)
                    if (cf != null) {
                        cloudflareUrl = cf.url
                        cloudflareUa = cf.userAgent
                    }
                    errorMessage = err.message ?: "更新作品資訊失敗"
                }
            )
            isLoading = false
        }
    }

    LaunchedEffect(initialWork.workKey) {
        if (extensionManager.installedFlow.value.isEmpty()) {
            extensionManager.reloadInstalledExtensions()
        }
        refreshFromSource()
    }

    val bgColor = if (eInkMode) Color.White else MaterialTheme.colorScheme.background
    val fgColor = if (eInkMode) Color.Black else MaterialTheme.colorScheme.onBackground
    val dateFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()) }

    val sourceWebUrl = remember(work) {
        val src = extensionManager.findSourceById(work.sourceId) as? HttpSource
        runCatching { src?.getMangaUrl(work.toSManga()) }.getOrNull()
            ?.takeIf { it.startsWith("http") }
            ?: src?.getHomeUrl()?.takeIf { it.startsWith("http") }
    }

    val displayedChapters = remember(work.chapters, reverseChapterOrder) {
        if (reverseChapterOrder) work.chapters.reversed() else work.chapters
    }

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
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Text(work.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                },
                actions = {
                    IconButton(enabled = !isLoading, onClick = { refreshFromSource() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "更新章節")
                    }
                    if (sourceWebUrl != null) {
                        IconButton(onClick = { activeWebViewUrl = sourceWebUrl }) {
                            Icon(Icons.Default.Public, contentDescription = "開啟網頁")
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(bottom = 28.dp),
        ) {
            item(key = "work_header") {
                Column(modifier = Modifier.padding(16.dp)) {
                    if (isLoading) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 10.dp)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                    ) {
                        ExtensionRemoteCoverImage(
                            extensionManager = extensionManager,
                            sourceId = work.sourceId,
                            imageUrl = work.thumbnailUrl,
                            titleFallback = work.title,
                            eInkMode = eInkMode,
                            modifier = Modifier
                                .width(112.dp)
                                .aspectRatio(0.7f),
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                work.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = fgColor,
                            )
                            if (!work.author.isNullOrBlank()) {
                                Text(
                                    work.author!!,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = fgColor.copy(alpha = 0.8f),
                                )
                            }
                            if (!work.artist.isNullOrBlank() && work.artist != work.author) {
                                Text(
                                    "繪者：${work.artist}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = fgColor.copy(alpha = 0.7f),
                                )
                            }
                            Text(
                                "${OnlineWorkRecord.statusLabel(work.status)} · ${work.sourceName}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            if (work.chapters.isNotEmpty()) {
                                Text(
                                    "共 ${work.chapters.size} 話 · 未讀 ${work.unreadChapterCount} 話",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = fgColor.copy(alpha = 0.65f),
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (work.inShelf) {
                            OutlinedButton(
                                onClick = {
                                    work = onlineRepository.setInShelf(
                                        work = work,
                                        inShelf = false,
                                        appRepository = appRepository,
                                    )
                                    onBookshelfChanged()
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Default.BookmarkAdded, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("已在書架（移除）")
                            }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        val coverBytes = work.thumbnailUrl?.let {
                                            extensionManager.fetchImageBytesForUrl(work.sourceId, it)
                                        }
                                        work = onlineRepository.setInShelf(
                                            work = work,
                                            inShelf = true,
                                            tags = listOf(work.sourceName),
                                            coverBytes = coverBytes,
                                            appRepository = appRepository,
                                        )
                                        onBookshelfChanged()
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Default.BookmarkBorder, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("加入書架")
                            }
                        }

                        val nextChapter = work.nextChapterToRead()
                        Button(
                            enabled = nextChapter != null,
                            onClick = {
                                if (nextChapter != null) {
                                    val saved = onlineRepository.upsertWork(work, appRepository)
                                    onStartReadingChapter(saved, nextChapter)
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (work.computedReadingProgress > 0f) "繼續閱讀" else "開始閱讀")
                        }
                    }

                    errorMessage?.let { err ->
                        Spacer(Modifier.height(10.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(err, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                                val verifyUrl = cloudflareUrl ?: sourceWebUrl
                                if (verifyUrl != null) {
                                    Spacer(Modifier.height(6.dp))
                                    TextButton(onClick = { activeWebViewUrl = verifyUrl }) {
                                        Text("開啟內建瀏覽器驗證或查看")
                                    }
                                }
                            }
                        }
                    }

                    downloadProgressText?.let { msg ->
                        Spacer(Modifier.height(8.dp))
                        Text(msg, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }

                    if (!work.genre.isNullOrBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            work.genre!!,
                            style = MaterialTheme.typography.labelSmall,
                            color = fgColor.copy(alpha = 0.7f),
                        )
                    }

                    if (!work.description.isNullOrBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            work.description!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = fgColor.copy(alpha = 0.85f),
                        )
                    }
                }
                HorizontalDivider()
            }

            item(key = "chapters_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "章節清單 (${work.chapters.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = fgColor,
                    )
                    TextButton(onClick = { reverseChapterOrder = !reverseChapterOrder }) {
                        Icon(Icons.Default.SwapVert, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (reverseChapterOrder) "舊→新" else "新→舊")
                    }
                }
            }

            items(displayedChapters, key = { it.url }) { ch ->
                val prog = work.chapterProgress[ch.url]
                val isRead = prog?.read == true
                val isDownloading = downloadingChapterUrl == ch.url

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            val saved = onlineRepository.upsertWork(work, appRepository)
                            onStartReadingChapter(saved, ch)
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = ch.name,
                            fontWeight = if (isRead) FontWeight.Normal else FontWeight.Medium,
                            color = if (isRead) fgColor.copy(alpha = 0.45f) else fgColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val metaParts = buildList {
                            if (ch.dateUpload > 0L) add(dateFmt.format(Date(ch.dateUpload)))
                            if (!ch.scanlator.isNullOrBlank()) add(ch.scanlator)
                            if (!isRead && (prog?.lastPageRead ?: 0) > 0) add("已讀至第 ${(prog?.lastPageRead ?: 0) + 1} 頁")
                            if (isRead) add("已讀")
                        }
                        if (metaParts.isNotEmpty()) {
                            Text(
                                metaParts.joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall,
                                color = fgColor.copy(alpha = 0.55f),
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            onlineRepository.upsertWork(work, appRepository)
                            onlineRepository.setChapterReadStatus(
                                workKey = work.workKey,
                                chapterUrl = ch.url,
                                read = !isRead,
                                appRepository = appRepository,
                            )?.let { work = it }
                            onBookshelfChanged()
                        }
                    ) {
                        Icon(
                            if (isRead) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                            contentDescription = if (isRead) "標記為未讀" else "標記為已讀",
                            tint = if (isRead) MaterialTheme.colorScheme.primary else fgColor.copy(alpha = 0.5f),
                        )
                    }

                    IconButton(
                        enabled = downloadingChapterUrl == null,
                        onClick = {
                            scope.launch {
                                downloadingChapterUrl = ch.url
                                downloadProgressText = "正在準備下載「${ch.name}」…"
                                val dlRes = extensionManager.downloadChapterAsLocalCbz(
                                    repository = appRepository,
                                    work = work,
                                    chapter = ch,
                                ) { cur, total ->
                                    downloadProgressText = "正在下載「${ch.name}」($cur / $total)…"
                                }
                                downloadingChapterUrl = null
                                dlRes.fold(
                                    onSuccess = {
                                        downloadProgressText = "已下載「${ch.name}」至本機書架 (.cbz)"
                                        onBookshelfChanged()
                                    },
                                    onFailure = {
                                        downloadProgressText = "下載失敗：${it.message}"
                                    }
                                )
                            }
                        }
                    ) {
                        if (isDownloading) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                Icons.Default.Download,
                                contentDescription = "下載章節為本機 CBZ",
                                tint = fgColor.copy(alpha = 0.7f),
                            )
                        }
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
        }
    }

    activeWebViewUrl?.let { url ->
        val fallbackUa = remember(work.sourceId, cloudflareUa) {
            cloudflareUa
                ?: (extensionManager.findSourceById(work.sourceId) as? HttpSource)
                    ?.let { runCatching { it.headers["User-Agent"] }.getOrNull() }
        }
        SourceWebViewDialog(
            initialUrl = url,
            title = work.title,
            userAgentOverride = fallbackUa,
            onDismissAndReload = {
                activeWebViewUrl = null
                refreshFromSource()
            }
        )
    }
}
