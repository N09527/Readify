package com.inkflow.reader.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.FontManager
import com.inkflow.reader.desktop.FileDialogs
import com.inkflow.reader.engine.InteractivePageTurnBox
import com.inkflow.reader.engine.PageContent
import com.inkflow.reader.engine.ReaderLayoutMetrics
import com.inkflow.reader.engine.TextPaginator
import com.inkflow.reader.engine.TextSpreadCanvas
import com.inkflow.reader.model.*
import com.inkflow.reader.parser.BookParser
import com.inkflow.reader.parser.ChineseConverter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    book: BookItem,
    repository: AppRepository,
    settings: ReaderSettings,
    onUpdateSettings: (ReaderSettings) -> Unit,
    onSwitchPdfToVisual: (() -> Unit)? = null,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density
    val systemDark = isSystemInDarkTheme()
    val focusRequester = remember { FocusRequester() }

    var parsedBook by remember(book.id) { mutableStateOf<ParsedBook?>(null) }
    var isLoading by remember(book.id) { mutableStateOf(true) }

    var chapterIndex by remember(book.id) { mutableIntStateOf(book.lastChapterIndex.coerceAtLeast(0)) }
    var anchorCharOffset by remember(book.id) { mutableIntStateOf(book.lastCharOffset.coerceAtLeast(0)) }
    var pageStartIndex by remember { mutableIntStateOf(0) }

    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var pages by remember { mutableStateOf<List<PageContent>>(emptyList()) }

    var showMenuOverlay by remember { mutableStateOf(false) }
    var showTocDialog by remember { mutableStateOf(false) }
    var showBookmarksDialog by remember { mutableStateOf(false) }
    var showSearchDialog by remember { mutableStateOf(false) }
    var showTypographyDialog by remember { mutableStateOf(false) }
    var showFontsDialog by remember { mutableStateOf(false) }
    var showTapZonesDialog by remember { mutableStateOf(false) }

    var bookmarks by remember(book.id) { mutableStateOf(repository.loadBookmarksForBook(book.id)) }
    var snackMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    LaunchedEffect(book.id, book.localPath) {
        isLoading = true
        val loaded = withContext(Dispatchers.IO) {
            BookParser.parseFullBook(File(book.localPath), book.format, book.title)
        }
        parsedBook = loaded
        chapterIndex = book.lastChapterIndex.coerceIn(0, (loaded.chapters.size - 1).coerceAtLeast(0))
        anchorCharOffset = book.lastCharOffset.coerceAtLeast(0)
        isLoading = false
    }

    val chapters = parsedBook?.chapters.orEmpty()
    val activeChapter = chapters.getOrNull(chapterIndex)

    val isDualPage = remember(viewportSize, density, settings.dualPageMode) {
        if (viewportSize.width <= 0 || viewportSize.height <= 0) false
        else ReaderLayoutMetrics.computeDualPage(viewportSize.width, viewportSize.height, density, settings.dualPageMode)
    }

    // Re-paginate whenever chapter, viewport size, or typography settings change
    LaunchedEffect(
        activeChapter?.index,
        activeChapter?.content,
        viewportSize,
        density,
        settings.writingMode,
        settings.dualPageMode,
        settings.fontSizeSp,
        settings.fontBold,
        settings.customFontPath,
        settings.lineSpacingMultiplier,
        settings.letterSpacingEm,
        settings.paragraphSpacingEm,
        settings.paragraphIndentChars,
        settings.marginHorizontalDp,
        settings.marginVerticalDp,
        settings.chineseConvertMode
    ) {
        val ch = activeChapter ?: return@LaunchedEffect
        if (viewportSize.width < 80 || viewportSize.height < 80) return@LaunchedEffect

        val computed = withContext(Dispatchers.Default) {
            val metrics = ReaderLayoutMetrics.compute(viewportSize.width, viewportSize.height, density, settings)
            val convTitle = ChineseConverter.convert(ch.title, settings.chineseConvertMode)
            val convBody = ChineseConverter.convert(ch.content, settings.chineseConvertMode)
            TextPaginator.paginate(
                chapterTitle = convTitle,
                chapterContent = convBody,
                writingMode = settings.writingMode,
                contentWidthPx = metrics.contentWidthPx,
                contentHeightPx = metrics.contentHeightPx,
                fontSizePx = settings.fontSizeSp * density,
                fontBold = settings.fontBold,
                customFontPath = settings.customFontPath,
                lineSpacingMultiplier = settings.lineSpacingMultiplier,
                letterSpacingEm = settings.letterSpacingEm,
                paragraphSpacingEm = settings.paragraphSpacingEm,
                paragraphIndentChars = settings.paragraphIndentChars
            )
        }
        pages = computed
        if (computed.isNotEmpty()) {
            val matchedIdx = computed.indexOfFirst { anchorCharOffset in it.startOffset..it.endOffset }
                .takeIf { it >= 0 }
                ?: computed.indexOfLast { it.startOffset <= anchorCharOffset }.coerceAtLeast(0)
            pageStartIndex = matchedIdx.coerceIn(0, computed.lastIndex)
        } else {
            pageStartIndex = 0
        }
    }

    fun persistProgress(chIdx: Int, pgIdx: Int, pageList: List<PageContent> = pages) {
        if (chapters.isEmpty()) return
        val curPage = pageList.getOrNull(pgIdx)
        val offset = curPage?.startOffset ?: 0
        anchorCharOffset = offset
        val chCount = chapters.size.coerceAtLeast(1)
        val withinCh = if (pageList.size <= 1) 1f else (pgIdx + (if (isDualPage) 2 else 1)).coerceAtMost(pageList.size).toFloat() / pageList.size.toFloat()
        val overall = ((chIdx.toFloat() + withinCh) / chCount.toFloat()).coerceIn(0f, 1f)
        repository.updateBookProgress(book.id, chIdx, offset, overall)
    }

    fun goNextSpread() {
        if (pages.isEmpty()) return
        val step = if (isDualPage) 2 else 1
        if (pageStartIndex + step < pages.size) {
            val nextIdx = pageStartIndex + step
            pageStartIndex = nextIdx
            persistProgress(chapterIndex, nextIdx)
        } else if (chapterIndex + 1 < chapters.size) {
            val nextCh = chapterIndex + 1
            chapterIndex = nextCh
            anchorCharOffset = 0
            pageStartIndex = 0
            repository.updateBookProgress(book.id, nextCh, 0, ((nextCh + 0.01f) / chapters.size).coerceIn(0f, 1f))
        } else {
            repository.updateBookProgress(book.id, chapterIndex, anchorCharOffset, 1f)
            snackMessage = "已到達本書最後一頁"
        }
    }

    fun goPrevSpread() {
        if (pages.isEmpty()) return
        val step = if (isDualPage) 2 else 1
        if (pageStartIndex > 0) {
            val prevIdx = (pageStartIndex - step).coerceAtLeast(0)
            pageStartIndex = prevIdx
            persistProgress(chapterIndex, prevIdx)
        } else if (chapterIndex > 0) {
            val prevCh = chapterIndex - 1
            chapterIndex = prevCh
            anchorCharOffset = Int.MAX_VALUE / 2
        } else {
            snackMessage = "已是第一頁"
        }
    }

    val resolvedTheme = settings.resolveReaderTheme(systemDark)
    val firstPage = pages.getOrNull(pageStartIndex)
    val secondPage = if (isDualPage) pages.getOrNull(pageStartIndex + 1) else null
    val isRtlTurn = settings.writingMode == WritingMode.VERTICAL && settings.verticalNaturalSwipe

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(resolvedTheme.bgColor))
            .onSizeChanged { viewportSize = it }
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { evt ->
                if (evt.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (evt.key) {
                    Key.Escape -> {
                        if (showMenuOverlay) showMenuOverlay = false else onBack()
                        true
                    }
                    Key.DirectionRight -> {
                        if (settings.writingMode == WritingMode.VERTICAL) goPrevSpread() else goNextSpread()
                        true
                    }
                    Key.DirectionLeft -> {
                        if (settings.writingMode == WritingMode.VERTICAL) goNextSpread() else goPrevSpread()
                        true
                    }
                    Key.PageDown, Key.Spacebar -> {
                        goNextSpread()
                        true
                    }
                    Key.PageUp -> {
                        goPrevSpread()
                        true
                    }
                    else -> false
                }
            }
    ) {
        if (isLoading) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CircularProgressIndicator()
                Text("正在解析電子書內容…", color = Color(resolvedTheme.textColor))
            }
        } else {
            val convBookTitle = remember(book.title, settings.chineseConvertMode) {
                ChineseConverter.convert(book.title, settings.chineseConvertMode)
            }
            val convChapterTitle = remember(activeChapter?.title, settings.chineseConvertMode) {
                ChineseConverter.convert(activeChapter?.title.orEmpty(), settings.chineseConvertMode)
            }

            InteractivePageTurnBox(
                stateKey = "$chapterIndex:$pageStartIndex:${settings.writingMode}:${isDualPage}",
                animationMode = settings.effectiveAnimation,
                pageBackColor = Color(resolvedTheme.pageBackColor),
                isRtlDirection = isRtlTurn,
                tapZones = settings.tapZones,
                gestureEnabled = !showMenuOverlay,
                enableWheelTurn = !showMenuOverlay,
                onPrevPage = ::goPrevSpread,
                onNextPage = ::goNextSpread,
                onToggleMenu = { showMenuOverlay = !showMenuOverlay }
            ) {
                TextSpreadCanvas(
                    settings = settings,
                    systemDark = systemDark,
                    bookTitle = convBookTitle,
                    chapterTitle = convChapterTitle,
                    firstPage = firstPage,
                    secondPage = secondPage,
                    totalPagesInChapter = pages.size.coerceAtLeast(1),
                    chapterIndex = chapterIndex,
                    totalChapters = chapters.size.coerceAtLeast(1)
                )
            }
        }

        // Top & Bottom Reader Control Overlay
        if (showMenuOverlay) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null
                    ) { showMenuOverlay = false }
            ) {
                // Top Bar
                Surface(
                    tonalElevation = 6.dp,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .clickable(enabled = false) {}
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回書架")
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(book.title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                activeChapter?.title.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (onSwitchPdfToVisual != null) {
                            OutlinedButton(onClick = onSwitchPdfToVisual) {
                                Text("切回 PDF 原版面")
                            }
                        }
                        OutlinedButton(onClick = { showTocDialog = true }) {
                            Icon(Icons.AutoMirrored.Filled.FormatListBulleted, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("目錄")
                        }
                        OutlinedButton(onClick = { showSearchDialog = true }) {
                            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("全文搜尋")
                        }
                        OutlinedButton(onClick = {
                            val ch = activeChapter
                            if (ch != null) {
                                val snippet = firstPage?.lines?.joinToString("") { it.text }?.take(48).orEmpty()
                                val bm = BookmarkItem(
                                    id = UUID.randomUUID().toString(),
                                    bookId = book.id,
                                    chapterIndex = chapterIndex,
                                    chapterTitle = ch.title,
                                    charOffset = firstPage?.startOffset ?: 0,
                                    preview = snippet
                                )
                                repository.addBookmark(bm)
                                bookmarks = repository.loadBookmarksForBook(book.id)
                                snackMessage = "已加入書籤"
                            }
                        }) {
                            Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("加書籤")
                        }
                        OutlinedButton(onClick = { showBookmarksDialog = true }) {
                            Text("書籤 (${bookmarks.size})")
                        }
                    }
                }

                // Bottom Control Panel
                Surface(
                    tonalElevation = 8.dp,
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .clickable(enabled = false) {}
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Page Slider within chapter + Chapter buttons
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                enabled = chapterIndex > 0,
                                onClick = {
                                    chapterIndex = (chapterIndex - 1).coerceAtLeast(0)
                                    anchorCharOffset = 0
                                    pageStartIndex = 0
                                }
                            ) { Text("上一章") }

                            Slider(
                                value = pageStartIndex.toFloat(),
                                onValueChange = { v ->
                                    val idx = v.toInt().coerceIn(0, (pages.size - 1).coerceAtLeast(0))
                                    pageStartIndex = idx
                                    persistProgress(chapterIndex, idx)
                                },
                                valueRange = 0f..(pages.size - 1).coerceAtLeast(1).toFloat(),
                                modifier = Modifier.weight(1f)
                            )

                            Text(
                                "${pageStartIndex + 1} / ${pages.size.coerceAtLeast(1)}",
                                style = MaterialTheme.typography.labelMedium
                            )

                            OutlinedButton(
                                enabled = chapterIndex + 1 < chapters.size,
                                onClick = {
                                    chapterIndex = (chapterIndex + 1).coerceAtMost(chapters.lastIndex)
                                    anchorCharOffset = 0
                                    pageStartIndex = 0
                                }
                            ) { Text("下一章") }
                        }

                        // Quick Row: WritingMode, DualPage, Animation, SpineShadow, OpenCC, Theme
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            WritingMode.entries.forEach { wm ->
                                FilterChip(
                                    selected = settings.writingMode == wm,
                                    onClick = {
                                        val nextZones = if (wm == WritingMode.VERTICAL) {
                                            ReaderSettings.defaultVerticalTapZones()
                                        } else {
                                            ReaderSettings.defaultHorizontalTapZones()
                                        }
                                        onUpdateSettings(settings.copy(writingMode = wm, tapZones = nextZones))
                                    },
                                    label = { Text(wm.label) }
                                )
                            }
                            VerticalDivider(modifier = Modifier.height(22.dp))
                            DualPageMode.entries.forEach { dm ->
                                FilterChip(
                                    selected = settings.dualPageMode == dm,
                                    onClick = { onUpdateSettings(settings.copy(dualPageMode = dm)) },
                                    label = { Text(dm.label) }
                                )
                            }
                            VerticalDivider(modifier = Modifier.height(22.dp))
                            PageTurnAnimation.entries.forEach { anim ->
                                FilterChip(
                                    selected = settings.pageTurnAnimation == anim,
                                    onClick = { onUpdateSettings(settings.copy(pageTurnAnimation = anim)) },
                                    label = { Text(anim.label) }
                                )
                            }
                            FilterChip(
                                selected = settings.showSpineShadow,
                                onClick = { onUpdateSettings(settings.copy(showSpineShadow = !settings.showSpineShadow)) },
                                label = { Text("書脊陰影") }
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ReaderTheme.entries.forEach { th ->
                                FilterChip(
                                    selected = if (th == ReaderTheme.EINK) settings.eInkMode else (!settings.eInkMode && settings.theme == th),
                                    onClick = {
                                        if (th == ReaderTheme.EINK) {
                                            onUpdateSettings(settings.copy(eInkMode = !settings.eInkMode))
                                        } else {
                                            onUpdateSettings(settings.copy(eInkMode = false, theme = th))
                                        }
                                    },
                                    label = { Text(th.label) }
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            ChineseConvertMode.entries.forEach { cc ->
                                FilterChip(
                                    selected = settings.chineseConvertMode == cc,
                                    onClick = { onUpdateSettings(settings.copy(chineseConvertMode = cc)) },
                                    label = { Text(cc.label) }
                                )
                            }
                            Button(onClick = { showTypographyDialog = true }) {
                                Text("字級與版面細節")
                            }
                            OutlinedButton(onClick = { showFontsDialog = true }) {
                                Text("字型：${settings.customFontName ?: "系統預設"}")
                            }
                            OutlinedButton(onClick = { showTapZonesDialog = true }) {
                                Text("九宮格點擊")
                            }
                        }
                    }
                }
            }
        }

        snackMessage?.let { msg ->
            LaunchedEffect(msg) {
                kotlinx.coroutines.delay(2200)
                if (snackMessage == msg) snackMessage = null
            }
            Surface(
                color = Color.Black.copy(alpha = 0.78f),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp)
            ) {
                Text(msg, color = Color.White, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), fontSize = 13.sp)
            }
        }
    }

    // TOC Dialog
    if (showTocDialog) {
        AlertDialog(
            onDismissRequest = { showTocDialog = false },
            title = { Text("章節目錄（共 ${chapters.size} 章）") },
            text = {
                LazyColumn(modifier = Modifier.width(480.dp).heightIn(max = 440.dp)) {
                    itemsIndexed(chapters) { idx, ch ->
                        val titleConv = ChineseConverter.convert(ch.title, settings.chineseConvertMode)
                        ListItem(
                            headlineContent = {
                                Text(
                                    titleConv,
                                    fontWeight = if (idx == chapterIndex) FontWeight.Bold else FontWeight.Normal,
                                    color = if (idx == chapterIndex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                            },
                            modifier = Modifier.clickable {
                                chapterIndex = idx
                                anchorCharOffset = 0
                                pageStartIndex = 0
                                repository.updateBookProgress(book.id, idx, 0, ((idx + 0.01f) / chapters.size.coerceAtLeast(1)).coerceIn(0f, 1f))
                                showTocDialog = false
                                showMenuOverlay = false
                            }
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showTocDialog = false }) { Text("關閉") } }
        )
    }

    // Bookmarks Dialog
    if (showBookmarksDialog) {
        AlertDialog(
            onDismissRequest = { showBookmarksDialog = false },
            title = { Text("本書書籤（${bookmarks.size}）") },
            text = {
                if (bookmarks.isEmpty()) {
                    Text("目前尚無書籤，點擊閱讀選單右上角「加書籤」即可記錄位置。")
                } else {
                    LazyColumn(modifier = Modifier.width(480.dp).heightIn(max = 400.dp)) {
                        items(bookmarks, key = { it.id }) { bm ->
                            ListItem(
                                headlineContent = { Text(bm.chapterTitle, fontWeight = FontWeight.SemiBold) },
                                supportingContent = { Text(bm.preview, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                trailingContent = {
                                    IconButton(onClick = {
                                        repository.deleteBookmark(bm.id)
                                        bookmarks = repository.loadBookmarksForBook(book.id)
                                    }) {
                                        Icon(Icons.Default.Delete, contentDescription = "刪除書籤")
                                    }
                                },
                                modifier = Modifier.clickable {
                                    chapterIndex = bm.chapterIndex.coerceIn(0, (chapters.size - 1).coerceAtLeast(0))
                                    anchorCharOffset = bm.charOffset
                                    showBookmarksDialog = false
                                    showMenuOverlay = false
                                }
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showBookmarksDialog = false }) { Text("關閉") } }
        )
    }

    // Full-Text Search Dialog
    if (showSearchDialog) {
        var keyword by remember { mutableStateOf("") }
        var hits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
        AlertDialog(
            onDismissRequest = { showSearchDialog = false },
            title = { Text("全書內容搜尋") },
            text = {
                Column(modifier = Modifier.width(500.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = keyword,
                            onValueChange = { keyword = it },
                            label = { Text("輸入搜尋關鍵字") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            enabled = keyword.trim().isNotEmpty(),
                            onClick = {
                                val q = keyword.trim()
                                scope.launch {
                                    val found = withContext(Dispatchers.Default) {
                                        val res = mutableListOf<SearchHit>()
                                        for (ch in chapters) {
                                            val text = ChineseConverter.convert(ch.content, settings.chineseConvertMode)
                                            var idx = text.indexOf(q, ignoreCase = true)
                                            while (idx >= 0 && res.size < 150) {
                                                val s0 = (idx - 18).coerceAtLeast(0)
                                                val s1 = (idx + q.length + 28).coerceAtMost(text.length)
                                                res.add(
                                                    SearchHit(
                                                        chapterIndex = ch.index,
                                                        chapterTitle = ChineseConverter.convert(ch.title, settings.chineseConvertMode),
                                                        charOffset = idx,
                                                        snippet = text.substring(s0, s1).replace('\n', ' ')
                                                    )
                                                )
                                                idx = text.indexOf(q, idx + q.length, ignoreCase = true)
                                            }
                                            if (res.size >= 150) break
                                        }
                                        res
                                    }
                                    hits = found
                                }
                            }
                        ) { Text("搜尋") }
                    }
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        items(hits) { h ->
                            ListItem(
                                headlineContent = { Text(h.chapterTitle, fontWeight = FontWeight.SemiBold, fontSize = 13.sp) },
                                supportingContent = { Text(h.snippet, fontSize = 12.sp) },
                                modifier = Modifier.clickable {
                                    chapterIndex = h.chapterIndex
                                    anchorCharOffset = h.charOffset
                                    showSearchDialog = false
                                    showMenuOverlay = false
                                }
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSearchDialog = false }) { Text("關閉") } }
        )
    }

    // Typography & Margins Dialog
    if (showTypographyDialog) {
        AlertDialog(
            onDismissRequest = { showTypographyDialog = false },
            title = { Text("字級、行距與頁邊距微調") },
            text = {
                Column(
                    modifier = Modifier.width(460.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("字級大小：${settings.fontSizeSp.toInt()} sp")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = settings.fontBold, onCheckedChange = { onUpdateSettings(settings.copy(fontBold = it)) })
                            Text("文字加粗")
                        }
                    }
                    Slider(
                        value = settings.fontSizeSp,
                        onValueChange = { onUpdateSettings(settings.copy(fontSizeSp = it)) },
                        valueRange = 13f..38f
                    )

                    Text("行距倍率：${"%.2f".format(settings.lineSpacingMultiplier)}")
                    Slider(
                        value = settings.lineSpacingMultiplier,
                        onValueChange = { onUpdateSettings(settings.copy(lineSpacingMultiplier = it)) },
                        valueRange = 1.15f..2.6f
                    )

                    Text("字距：${"%.2f".format(settings.letterSpacingEm)} em")
                    Slider(
                        value = settings.letterSpacingEm,
                        onValueChange = { onUpdateSettings(settings.copy(letterSpacingEm = it)) },
                        valueRange = 0f..0.35f
                    )

                    Text("段落間距：${"%.2f".format(settings.paragraphSpacingEm)} em")
                    Slider(
                        value = settings.paragraphSpacingEm,
                        onValueChange = { onUpdateSettings(settings.copy(paragraphSpacingEm = it)) },
                        valueRange = 0f..1.5f
                    )

                    Text("段首縮排：${settings.paragraphIndentChars} 字")
                    Slider(
                        value = settings.paragraphIndentChars.toFloat(),
                        onValueChange = { onUpdateSettings(settings.copy(paragraphIndentChars = it.toInt())) },
                        valueRange = 0f..4f,
                        steps = 3
                    )

                    Text("左右邊距：${settings.marginHorizontalDp.toInt()} dp")
                    Slider(
                        value = settings.marginHorizontalDp,
                        onValueChange = { onUpdateSettings(settings.copy(marginHorizontalDp = it)) },
                        valueRange = 8f..72f
                    )

                    Text("上下邊距：${settings.marginVerticalDp.toInt()} dp")
                    Slider(
                        value = settings.marginVerticalDp,
                        onValueChange = { onUpdateSettings(settings.copy(marginVerticalDp = it)) },
                        valueRange = 8f..64f
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showTypographyDialog = false }) { Text("完成") } }
        )
    }

    // Fonts Picker Dialog
    if (showFontsDialog) {
        var availableFonts by remember { mutableStateOf(FontManager.scanAvailableFonts(settings.customFontFolderUri)) }
        AlertDialog(
            onDismissRequest = { showFontsDialog = false },
            title = { Text("選擇閱讀字型") },
            text = {
                Column(modifier = Modifier.width(460.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            scope.launch {
                                val f = FileDialogs.pickFontFile() ?: return@launch
                                runCatching { FontManager.importFontFile(f) }.onSuccess { item ->
                                    availableFonts = FontManager.scanAvailableFonts(settings.customFontFolderUri)
                                    onUpdateSettings(settings.copy(customFontPath = item.pathOrUri, customFontName = item.displayName))
                                }
                            }
                        }) { Text("匯入字型檔 (.ttf/.otf/.ttc)") }

                        OutlinedButton(onClick = {
                            scope.launch {
                                val dir = FileDialogs.pickDirectory(title = "選擇自訂字型掃描資料夾") ?: return@launch
                                onUpdateSettings(settings.copy(customFontFolderUri = dir.absolutePath))
                                availableFonts = FontManager.scanAvailableFonts(dir.absolutePath)
                            }
                        }) { Text("指定字型資料夾") }
                    }
                    HorizontalDivider()
                    LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                        item {
                            ListItem(
                                headlineContent = {
                                    Text(
                                        "系統預設字型",
                                        fontWeight = if (settings.customFontPath == null) FontWeight.Bold else FontWeight.Normal
                                    )
                                },
                                modifier = Modifier.clickable {
                                    onUpdateSettings(settings.copy(customFontPath = null, customFontName = null))
                                    showFontsDialog = false
                                }
                            )
                        }
                        items(availableFonts) { font ->
                            val selected = settings.customFontPath == font.pathOrUri
                            ListItem(
                                headlineContent = {
                                    Text(font.displayName, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                                },
                                supportingContent = { Text(font.sourceLabel, fontSize = 11.sp) },
                                modifier = Modifier.clickable {
                                    onUpdateSettings(settings.copy(customFontPath = font.pathOrUri, customFontName = font.displayName))
                                    showFontsDialog = false
                                }
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showFontsDialog = false }) { Text("關閉") } }
        )
    }

    // 9-Grid Tap Zones Customization Dialog
    if (showTapZonesDialog) {
        AlertDialog(
            onDismissRequest = { showTapZonesDialog = false },
            title = { Text("自訂九宮格滑鼠點擊翻頁區域") },
            text = {
                Column(modifier = Modifier.width(380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("點擊格子可循環切換「上一頁 / 下一頁 / 選單」：", style = MaterialTheme.typography.bodySmall)
                    for (r in 0 until 3) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            for (c in 0 until 3) {
                                val idx = r * 3 + c
                                val action = settings.tapZones.getOrElse(idx) { TapAction.TOGGLE_MENU }
                                OutlinedButton(
                                    onClick = {
                                        val nextAction = when (action) {
                                            TapAction.PREV_PAGE -> TapAction.TOGGLE_MENU
                                            TapAction.TOGGLE_MENU -> TapAction.NEXT_PAGE
                                            TapAction.NEXT_PAGE -> TapAction.PREV_PAGE
                                        }
                                        val mutable = settings.tapZones.toMutableList()
                                        while (mutable.size < 9) mutable.add(TapAction.TOGGLE_MENU)
                                        mutable[idx] = nextAction
                                        onUpdateSettings(settings.copy(tapZones = mutable))
                                    },
                                    modifier = Modifier.weight(1f).height(56.dp)
                                ) {
                                    Text(action.label, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            onUpdateSettings(settings.copy(tapZones = ReaderSettings.defaultVerticalTapZones()))
                        }) { Text("重設為直排預設") }
                        TextButton(onClick = {
                            onUpdateSettings(settings.copy(tapZones = ReaderSettings.defaultHorizontalTapZones()))
                        }) { Text("重設為橫排預設") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showTapZonesDialog = false }) { Text("完成") } }
        )
    }
}
