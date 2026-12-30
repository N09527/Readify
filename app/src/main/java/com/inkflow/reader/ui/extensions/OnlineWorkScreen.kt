package com.inkflow.reader.ui.extensions

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BookmarkAdded
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.deletionProblem
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.extensions.OnlineChapterRecord
import com.inkflow.reader.extensions.OnlineLibraryRepository
import com.inkflow.reader.extensions.OnlineWorkRecord
import com.inkflow.reader.ui.theme.ReadifyLinearProgress
import com.inkflow.reader.ui.theme.ReadifyProgressIndicator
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
    val scheme = MaterialTheme.colorScheme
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
    var downloadProgressFraction by remember { mutableStateOf<Float?>(null) }
    var downloadProgressText by remember { mutableStateOf<String?>(null) }
    var reverseChapterOrder by remember { mutableStateOf(false) }
    var isSynopsisExpanded by remember(initialWork.workKey) { mutableStateOf(false) }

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
                },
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

    val bgColor = if (eInkMode) Color.White else scheme.background
    val fgColor = if (eInkMode) Color.Black else scheme.onBackground
    val subFgColor = if (eInkMode) Color(0xFF222222) else scheme.onSurfaceVariant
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

    val genreTags = remember(work.genre) {
        work.genre
            ?.split(',', '，', '、', '/', '·', ';')
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?.distinct()
            .orEmpty()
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
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (isLoading) {
                ReadifyLinearProgress(modifier = Modifier.fillMaxWidth())
            }

            // Sticky visible download progress banner
            downloadProgressText?.let { msg ->
                Surface(
                    color = if (eInkMode) Color(0xFFF2F2F2) else scheme.secondaryContainer,
                    border = if (eInkMode) BorderStroke(1.25.dp, Color.Black) else null,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = if (eInkMode) Color.Black else scheme.onSecondaryContainer,
                                modifier = Modifier.weight(1f),
                            )
                            if (downloadingChapterUrl == null) {
                                IconButton(
                                    onClick = { downloadProgressText = null },
                                    modifier = Modifier.size(26.dp),
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = "關閉", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                        if (downloadingChapterUrl != null) {
                            Spacer(Modifier.height(6.dp))
                            ReadifyLinearProgress(
                                progress = downloadProgressFraction,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 28.dp),
            ) {
                item(key = "work_header") {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // Editorial Work Hero Card
                        OutlinedCard(
                            colors = CardDefaults.outlinedCardColors(
                                containerColor = if (eInkMode) Color.White else scheme.surface,
                            ),
                            border = BorderStroke(
                                if (eInkMode) 1.25.dp else 1.dp,
                                if (eInkMode) Color.Black else scheme.outlineVariant,
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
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
                                            .width(108.dp)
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
                                                color = fgColor.copy(alpha = 0.85f),
                                            )
                                        }
                                        if (!work.artist.isNullOrBlank() && work.artist != work.author) {
                                            Text(
                                                "繪者：${work.artist}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = subFgColor,
                                            )
                                        }
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            ExtensionPillBadge(
                                                text = OnlineWorkRecord.statusLabel(work.status),
                                                eInkMode = eInkMode,
                                            )
                                            Text(
                                                text = work.sourceName,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = scheme.primary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (work.chapters.isNotEmpty()) {
                                            Text(
                                                "共 ${work.chapters.size} 話 · 未讀 ${work.unreadChapterCount} 話",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = subFgColor,
                                            )
                                        }
                                    }
                                }

                                // Primary Action Buttons: Shelf Toggle + Explicit Chapter Resume CTA
                                val nextChapter = work.nextChapterToRead()
                                val hasProgress = work.computedReadingProgress > 0f
                                val readButtonLabel = when {
                                    nextChapter == null -> "暫無章節"
                                    hasProgress -> "繼續閱讀 · ${nextChapter.name}"
                                    else -> "開始閱讀 · ${nextChapter.name}"
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (work.inShelf) {
                                        OutlinedButton(
                                            onClick = {
                                                // The screen follows worksFlow, so only a problem is left to show.
                                                errorMessage = deletionProblem {
                                                    onlineRepository.setInShelf(
                                                        work = work,
                                                        inShelf = false,
                                                        appRepository = appRepository,
                                                    )
                                                }
                                                onBookshelfChanged()
                                            },
                                            border = BorderStroke(1.dp, if (eInkMode) Color.Black else scheme.outline),
                                            modifier = Modifier.weight(0.95f),
                                        ) {
                                            Icon(Icons.Default.BookmarkAdded, contentDescription = null, modifier = Modifier.size(17.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("已在書架", maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                                                        tags = work.tags,
                                                        coverBytes = coverBytes,
                                                        appRepository = appRepository,
                                                    )
                                                    onBookshelfChanged()
                                                }
                                            },
                                            border = BorderStroke(1.dp, if (eInkMode) Color.Black else scheme.outline),
                                            modifier = Modifier.weight(0.95f),
                                        ) {
                                            Icon(Icons.Default.BookmarkBorder, contentDescription = null, modifier = Modifier.size(17.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("加入書架", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }

                                    Button(
                                        enabled = nextChapter != null,
                                        onClick = {
                                            if (nextChapter != null) {
                                                val saved = onlineRepository.upsertWork(work, appRepository)
                                                onStartReadingChapter(saved, nextChapter)
                                            }
                                        },
                                        modifier = Modifier.weight(1.35f),
                                    ) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = readButtonLabel,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }

                                // Horizontal Genre Capsule Pills
                                if (genreTags.isNotEmpty()) {
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        items(genreTags) { g ->
                                            Surface(
                                                color = if (eInkMode) Color(0xFFEDEDED) else scheme.surfaceContainerHigh,
                                                border = if (eInkMode) BorderStroke(1.dp, Color.Black) else null,
                                                shape = RoundedCornerShape(14.dp),
                                            ) {
                                                Text(
                                                    text = g,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (eInkMode) Color.Black else scheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                    }
                                }

                                // Expandable / Collapsible 3-line Synopsis
                                val desc = work.description?.trim().orEmpty()
                                if (desc.isNotEmpty()) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { isSynopsisExpanded = !isSynopsisExpanded },
                                    ) {
                                        Text(
                                            text = desc,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = fgColor.copy(alpha = 0.88f),
                                            maxLines = if (isSynopsisExpanded) Int.MAX_VALUE else 3,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (desc.length > 72 || desc.contains('\n')) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.padding(top = 4.dp),
                                            ) {
                                                Text(
                                                    text = if (isSynopsisExpanded) "收合" else "展開簡介",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = scheme.primary,
                                                )
                                                Icon(
                                                    imageVector = if (isSynopsisExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                                    contentDescription = null,
                                                    tint = scheme.primary,
                                                    modifier = Modifier.size(16.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        errorMessage?.let { err ->
                            Surface(
                                color = if (eInkMode) Color(0xFFEDEDED) else scheme.errorContainer,
                                border = if (eInkMode) BorderStroke(1.25.dp, Color.Black) else null,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        err,
                                        color = if (eInkMode) Color.Black else scheme.onErrorContainer,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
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
                    }
                }

                item(key = "chapters_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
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
                            Text(if (reverseChapterOrder) "舊 → 新" else "新 → 舊")
                        }
                    }
                    HorizontalDivider(
                        color = if (eInkMode) Color.Black else scheme.outlineVariant,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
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
                                color = if (isRead) subFgColor.copy(alpha = 0.65f) else fgColor,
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
                                    color = subFgColor,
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
                                tint = if (isRead) scheme.primary else subFgColor,
                            )
                        }

                        IconButton(
                            enabled = downloadingChapterUrl == null,
                            onClick = {
                                scope.launch {
                                    downloadingChapterUrl = ch.url
                                    downloadProgressFraction = null
                                    downloadProgressText = "正在準備下載「${ch.name}」…"
                                    val dlRes = extensionManager.downloadChapterAsLocalCbz(
                                        repository = appRepository,
                                        work = work,
                                        chapter = ch,
                                    ) { cur, total ->
                                        downloadProgressFraction = if (total > 0) cur.toFloat() / total.toFloat() else null
                                        downloadProgressText = "正在下載「${ch.name}」($cur / $total)…"
                                    }
                                    downloadingChapterUrl = null
                                    downloadProgressFraction = null
                                    dlRes.fold(
                                        onSuccess = {
                                            downloadProgressText = "已下載「${ch.name}」至本機書架 (.cbz)"
                                            onBookshelfChanged()
                                        },
                                        onFailure = {
                                            downloadProgressText = "下載失敗：${it.message}"
                                        },
                                    )
                                }
                            },
                        ) {
                            if (isDownloading) {
                                ReadifyProgressIndicator(size = 18.dp, strokeWidth = 2.dp, eInkLabel = "下載")
                            } else {
                                Icon(
                                    Icons.Default.Download,
                                    contentDescription = "下載章節為本機 CBZ",
                                    tint = subFgColor,
                                )
                            }
                        }
                    }
                    HorizontalDivider(
                        color = if (eInkMode) Color.Black else scheme.outlineVariant,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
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
            },
        )
    }
}
