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

private enum class ReaderPanelTab(val label: String) {
    LAYOUT("排版與分頁"),
    APPEARANCE("主題與字型"),
    SPACING("字級與邊距")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
    var activePanelTab by remember { mutableStateOf(ReaderPanelTab.LAYOUT) }
    var showTocDialog by remember { mutableStateOf(false) }
    var showBookmarksDialog by remember { mutableStateOf(false) }
    var showSearchDialog by remember { mutableStateOf(false) }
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
        if (viewportSize.width < 60 || viewportSize.height < 60) return@LaunchedEffect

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

    BoxWithConstraints(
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
        val winHeight = maxHeight
        val isCompactWindow = maxWidth < 520.dp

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

        // Responsive Top & Bottom Reader Control Overlay (100% usable even at 280dp window width!)
        if (showMenuOverlay) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null
                    ) { showMenuOverlay = false }
            ) {
                // Adaptive Top Header
                Surface(
                    tonalElevation = 6.dp,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .clickable(enabled = false) {}
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回書架")
                            }
                            Spacer(Modifier.width(4.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    book.title,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = if (isCompactWindow) 14.sp else 16.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    activeChapter?.title.orEmpty(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(onClick = { showMenuOverlay = false }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "關閉選單")
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp)
                        ) {
                            OutlinedButton(
                                onClick = { showTocDialog = true },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.FormatListBulleted, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("目錄", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = { showSearchDialog = true },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("搜尋", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = {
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
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Default.BookmarkAdd, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("加書籤", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = { showBookmarksDialog = true },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text("書籤 (${bookmarks.size})", fontSize = 12.sp)
                            }
                            if (onSwitchPdfToVisual != null) {
                                OutlinedButton(
                                    onClick = onSwitchPdfToVisual,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text("PDF 原版面", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }

                // Adaptive Bottom Sheet Control Panel (Scrollable, Wrapping, Tabbed)
                Surface(
                    tonalElevation = 8.dp,
                    shadowElevation = 10.dp,
                    shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = (winHeight * 0.62f).coerceAtLeast(220.dp))
                        .align(Alignment.BottomCenter)
                        .clickable(enabled = false) {}
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = if (isCompactWindow) 12.dp else 20.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Full-width Page Slider + Chapter Navigation Row
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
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
                                "${pageStartIndex + 1}/${pages.size.coerceAtLeast(1)}",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }

                        // Chapter Jump & Panel Category Selector (FlowRow so it never overflows!)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                enabled = chapterIndex > 0,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                onClick = {
                                    chapterIndex = (chapterIndex - 1).coerceAtLeast(0)
                                    anchorCharOffset = 0
                                    pageStartIndex = 0
                                }
                            ) { Text("上一章", fontSize = 12.sp) }

                            OutlinedButton(
                                enabled = chapterIndex + 1 < chapters.size,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                onClick = {
                                    chapterIndex = (chapterIndex + 1).coerceAtMost(chapters.lastIndex)
                                    anchorCharOffset = 0
                                    pageStartIndex = 0
                                }
                            ) { Text("下一章", fontSize = 12.sp) }

                            ReaderPanelTab.entries.forEach { tab ->
                                FilterChip(
                                    selected = activePanelTab == tab,
                                    onClick = { activePanelTab = tab },
                                    label = { Text(tab.label, fontSize = 12.sp) }
                                )
                            }
                        }

                        HorizontalDivider()

                        // Scrollable Tab Body (100% reachable even in tiny windows!)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            when (activePanelTab) {
                                ReaderPanelTab.LAYOUT -> {
                                    SettingChipSection("書寫方向") {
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
                                                label = { Text(wm.label, fontSize = 12.sp) }
                                            )
                                        }
                                    }

                                    SettingChipSection("分頁模式（視窗拉寬自動切換單／雙頁）") {
                                        DualPageMode.entries.forEach { dm ->
                                            FilterChip(
                                                selected = settings.dualPageMode == dm,
                                                onClick = { onUpdateSettings(settings.copy(dualPageMode = dm)) },
                                                label = { Text(dm.label, fontSize = 12.sp) }
                                            )
                                        }
                                        FilterChip(
                                            selected = settings.showSpineShadow,
                                            onClick = { onUpdateSettings(settings.copy(showSpineShadow = !settings.showSpineShadow)) },
                                            label = { Text("書脊陰影", fontSize = 12.sp) }
                                        )
                                    }

                                    SettingChipSection("翻頁動畫") {
                                        PageTurnAnimation.entries.forEach { anim ->
                                            FilterChip(
                                                selected = settings.pageTurnAnimation == anim,
                                                onClick = { onUpdateSettings(settings.copy(pageTurnAnimation = anim)) },
                                                label = { Text(anim.label, fontSize = 12.sp) }
                                            )
                                        }
                                    }

                                    SettingChipSection("繁簡轉換") {
                                        ChineseConvertMode.entries.forEach { cc ->
                                            FilterChip(
                                                selected = settings.chineseConvertMode == cc,
                                                onClick = { onUpdateSettings(settings.copy(chineseConvertMode = cc)) },
                                                label = { Text(cc.label, fontSize = 12.sp) }
                                            )
                                        }
                                    }
                                }

                                ReaderPanelTab.APPEARANCE -> {
                                    SettingChipSection("閱讀主題") {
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
                                                label = { Text(th.label, fontSize = 12.sp) }
                                            )
                                        }
                                    }

                                    SettingChipSection("字型與操作區域") {
                                        Button(
                                            onClick = { showFontsDialog = true },
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                        ) {
                                            Text("字型：${settings.customFontName ?: "系統預設"}", fontSize = 12.sp)
                                        }
                                        OutlinedButton(
                                            onClick = { showTapZonesDialog = true },
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                        ) {
                                            Text("自訂九宮格點擊", fontSize = 12.sp)
                                        }
                                    }
                                }

                                ReaderPanelTab.SPACING -> {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalArrangement = Arrangement.Center,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("字級大小：${settings.fontSizeSp.toInt()} sp", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Checkbox(
                                                checked = settings.fontBold,
                                                onCheckedChange = { onUpdateSettings(settings.copy(fontBold = it)) }
                                            )
                                            Text("文字加粗", fontSize = 12.sp)
                                        }
                                    }
                                    Slider(
                                        value = settings.fontSizeSp,
                                        onValueChange = { onUpdateSettings(settings.copy(fontSizeSp = it)) },
                                        valueRange = 13f..38f
                                    )

                                    Text("行距倍率：${"%.2f".format(settings.lineSpacingMultiplier)}", fontSize = 13.sp)
                                    Slider(
                                        value = settings.lineSpacingMultiplier,
                                        onValueChange = { onUpdateSettings(settings.copy(lineSpacingMultiplier = it)) },
                                        valueRange = 1.15f..2.6f
                                    )

                                    Text("字距：${"%.2f".format(settings.letterSpacingEm)} em", fontSize = 13.sp)
                                    Slider(
                                        value = settings.letterSpacingEm,
                                        onValueChange = { onUpdateSettings(settings.copy(letterSpacingEm = it)) },
                                        valueRange = 0f..0.35f
                                    )

                                    Text("段落間距：${"%.2f".format(settings.paragraphSpacingEm)} em", fontSize = 13.sp)
                                    Slider(
                                        value = settings.paragraphSpacingEm,
                                        onValueChange = { onUpdateSettings(settings.copy(paragraphSpacingEm = it)) },
                                        valueRange = 0f..1.5f
                                    )

                                    Text("段首縮排：${settings.paragraphIndentChars} 字", fontSize = 13.sp)
                                    Slider(
                                        value = settings.paragraphIndentChars.toFloat(),
                                        onValueChange = { onUpdateSettings(settings.copy(paragraphIndentChars = it.toInt())) },
                                        valueRange = 0f..4f,
                                        steps = 3
                                    )

                                    Text("左右邊距：${settings.marginHorizontalDp.toInt()} dp", fontSize = 13.sp)
                                    Slider(
                                        value = settings.marginHorizontalDp,
                                        onValueChange = { onUpdateSettings(settings.copy(marginHorizontalDp = it)) },
                                        valueRange = 6f..72f
                                    )

                                    Text("上下邊距：${settings.marginVerticalDp.toInt()} dp", fontSize = 13.sp)
                                    Slider(
                                        value = settings.marginVerticalDp,
                                        onValueChange = { onUpdateSettings(settings.copy(marginVerticalDp = it)) },
                                        valueRange = 6f..64f
                                    )
                                }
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
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)
            ) {
                Text(msg, color = Color.White, modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp), fontSize = 12.sp)
            }
        }
    }

    // TOC Dialog (Responsive)
    if (showTocDialog) {
        ResponsiveModalDialog(
            title = "章節目錄（共 ${chapters.size} 章）",
            onDismissRequest = { showTocDialog = false },
            scrollableBody = false,
            buttons = {
                TextButton(onClick = { showTocDialog = false }) { Text("關閉") }
            }
        ) {
            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                itemsIndexed(chapters) { idx, ch ->
                    val titleConv = ChineseConverter.convert(ch.title, settings.chineseConvertMode)
                    ListItem(
                        headlineContent = {
                            Text(
                                titleConv,
                                fontWeight = if (idx == chapterIndex) FontWeight.Bold else FontWeight.Normal,
                                color = if (idx == chapterIndex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                fontSize = 13.sp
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
        }
    }

    // Bookmarks Dialog (Responsive)
    if (showBookmarksDialog) {
        ResponsiveModalDialog(
            title = "本書書籤（${bookmarks.size}）",
            onDismissRequest = { showBookmarksDialog = false },
            scrollableBody = false,
            buttons = {
                TextButton(onClick = { showBookmarksDialog = false }) { Text("關閉") }
            }
        ) {
            if (bookmarks.isEmpty()) {
                Text("目前尚無書籤，點擊閱讀選單上方「加書籤」即可記錄位置。", fontSize = 13.sp)
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    items(bookmarks, key = { it.id }) { bm ->
                        ListItem(
                            headlineContent = { Text(bm.chapterTitle, fontWeight = FontWeight.SemiBold, fontSize = 13.sp) },
                            supportingContent = { Text(bm.preview, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 12.sp) },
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
        }
    }

    // Full-Text Search Dialog (Responsive)
    if (showSearchDialog) {
        var keyword by remember { mutableStateOf("") }
        var hits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
        ResponsiveModalDialog(
            title = "全書內容搜尋",
            onDismissRequest = { showSearchDialog = false },
            scrollableBody = false,
            buttons = {
                TextButton(onClick = { showSearchDialog = false }) { Text("關閉") }
            }
        ) {
            OutlinedTextField(
                value = keyword,
                onValueChange = { keyword = it },
                label = { Text("輸入關鍵字") },
                singleLine = true,
                trailingIcon = {
                    IconButton(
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
                                            val s0 = (idx - 16).coerceAtLeast(0)
                                            val s1 = (idx + q.length + 24).coerceAtMost(text.length)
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
                    ) { Icon(Icons.Default.Search, contentDescription = "執行搜尋") }
                },
                modifier = Modifier.fillMaxWidth()
            )
            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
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
    }

    // Fonts Picker Dialog (Responsive)
    if (showFontsDialog) {
        var availableFonts by remember { mutableStateOf(FontManager.scanAvailableFonts(settings.customFontFolderUri)) }
        ResponsiveModalDialog(
            title = "選擇閱讀字型",
            onDismissRequest = { showFontsDialog = false },
            scrollableBody = false,
            buttons = {
                TextButton(onClick = { showFontsDialog = false }) { Text("關閉") }
            }
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = {
                        scope.launch {
                            val f = FileDialogs.pickFontFile() ?: return@launch
                            runCatching { FontManager.importFontFile(f) }.onSuccess { item ->
                                availableFonts = FontManager.scanAvailableFonts(settings.customFontFolderUri)
                                onUpdateSettings(settings.copy(customFontPath = item.pathOrUri, customFontName = item.displayName))
                            }
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) { Text("匯入字型檔", fontSize = 12.sp) }

                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val dir = FileDialogs.pickDirectory(title = "選擇自訂字型掃描資料夾") ?: return@launch
                            onUpdateSettings(settings.copy(customFontFolderUri = dir.absolutePath))
                            availableFonts = FontManager.scanAvailableFonts(dir.absolutePath)
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) { Text("指定字型資料夾", fontSize = 12.sp) }
            }
            HorizontalDivider()
            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                item {
                    ListItem(
                        headlineContent = {
                            Text(
                                "系統預設字型",
                                fontWeight = if (settings.customFontPath == null) FontWeight.Bold else FontWeight.Normal,
                                fontSize = 13.sp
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
                            Text(font.displayName, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, fontSize = 13.sp)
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
    }

    // 9-Grid Tap Zones Customization Dialog (Responsive)
    if (showTapZonesDialog) {
        ResponsiveModalDialog(
            title = "自訂九宮格點擊區域",
            onDismissRequest = { showTapZonesDialog = false },
            buttons = {
                TextButton(onClick = {
                    onUpdateSettings(settings.copy(tapZones = ReaderSettings.defaultVerticalTapZones()))
                }) { Text("直排預設", fontSize = 12.sp) }
                TextButton(onClick = {
                    onUpdateSettings(settings.copy(tapZones = ReaderSettings.defaultHorizontalTapZones()))
                }) { Text("橫排預設", fontSize = 12.sp) }
                Button(onClick = { showTapZonesDialog = false }) { Text("完成") }
            }
        ) {
            Text("點擊格子可循環切換「上一頁 / 下一頁 / 選單」：", style = MaterialTheme.typography.bodySmall)
            for (r in 0 until 3) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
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
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f).height(48.dp)
                        ) {
                            Text(action.label, fontSize = 11.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}
