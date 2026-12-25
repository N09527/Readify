package com.inkflow.reader.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.ReadingProgressSaver
import com.inkflow.reader.data.FontManager
import com.inkflow.reader.desktop.FileDialogs
import com.inkflow.reader.engine.InteractivePageTurnBox
import com.inkflow.reader.engine.PageContent
import com.inkflow.reader.engine.ReaderLayoutMetrics
import com.inkflow.reader.engine.SpineFlipGeometry
import com.inkflow.reader.engine.TextPaginator
import com.inkflow.reader.engine.TextSpreadCanvas
import com.inkflow.reader.model.*
import com.inkflow.reader.parser.BookParser
import com.inkflow.reader.parser.ChineseConverter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

private enum class ReaderPanelTab(val label: String) {
    APPEARANCE("主題與翻頁"),
    LAYOUT("字體與排版"),
    SPACING("字級與間距")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ReaderScreen(
    book: BookItem,
    repository: AppRepository,
    settings: ReaderSettings,
    onUpdateSettings: (ReaderSettings) -> Unit,
    onSwitchPdfToVisual: (() -> Unit)? = null,
    onBack: () -> Unit,
    syncStatusStrip: (@Composable () -> Unit)? = null
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density
    val systemDark = isSystemInDarkTheme()
    val focusRequester = remember { FocusRequester() }
    val panelFocusRequester = remember { FocusRequester() }
    var sessionDimLevel by remember(book.id) { mutableFloatStateOf(1f) }

    var parsedBook by remember(book.id) { mutableStateOf<ParsedBook?>(null) }
    var isLoading by remember(book.id) { mutableStateOf(true) }

    var chapterIndex by remember(book.id) { mutableIntStateOf(book.lastChapterIndex.coerceAtLeast(0)) }
    var anchorCharOffset by remember(book.id) { mutableIntStateOf(book.lastCharOffset.coerceAtLeast(0)) }
    var pageStartIndex by remember { mutableIntStateOf(0) }

    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var pages by remember { mutableStateOf<List<PageContent>>(emptyList()) }

    var showMenuOverlay by remember { mutableStateOf(false) }
    var showRightInspector by remember { mutableStateOf(true) }
    var activePanelTab by remember { mutableStateOf(ReaderPanelTab.APPEARANCE) }
    var showTocDialog by remember { mutableStateOf(false) }
    var showBookmarksDialog by remember { mutableStateOf(false) }
    var showSearchDialog by remember { mutableStateOf(false) }
    var showFontsDialog by remember { mutableStateOf(false) }
    var showTapZonesDialog by remember { mutableStateOf(false) }

    var isCursorNearTopEdge by remember { mutableStateOf(false) }
    var bookmarks by remember(book.id) { mutableStateOf(repository.loadBookmarksForBook(book.id)) }
    var snackMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }
    LaunchedEffect(showMenuOverlay) {
        if (showMenuOverlay) {
            runCatching { panelFocusRequester.requestFocus() }
        } else {
            runCatching { focusRequester.requestFocus() }
        }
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

    var lastViewportLandscape by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(viewportSize) {
        if (viewportSize.width > 0 && viewportSize.height > 0 && viewportSize.width != viewportSize.height) {
            val nowLandscape = viewportSize.width > viewportSize.height
            val prev = lastViewportLandscape
            if (prev != null && prev != nowLandscape) {
                lastViewportLandscape = nowLandscape
                if (settings.dualPageMode != DualPageMode.AUTO) {
                    onUpdateSettings(settings.copy(dualPageMode = DualPageMode.AUTO))
                }
            } else if (prev == null) {
                lastViewportLandscape = nowLandscape
            }
        }
    }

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

    /** Off the UI thread: every save waits for the disk. */
    fun saveProgress(chapter: Int, charOffset: Int, fraction: Float) {
        ReadingProgressSaver.submit { repository.updateBookProgress(book.id, chapter, charOffset, fraction) }
    }

    fun persistProgress(chIdx: Int, pgIdx: Int, pageList: List<PageContent> = pages) {
        if (chapters.isEmpty()) return
        val curPage = pageList.getOrNull(pgIdx)
        val offset = curPage?.startOffset ?: 0
        anchorCharOffset = offset
        val chCount = chapters.size.coerceAtLeast(1)
        val withinCh = if (pageList.size <= 1) 1f else (pgIdx + (if (isDualPage) 2 else 1)).coerceAtMost(pageList.size).toFloat() / pageList.size.toFloat()
        val overall = ((chIdx.toFloat() + withinCh) / chCount.toFloat()).coerceIn(0f, 1f)
        saveProgress(chIdx, offset, overall)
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
            saveProgress(nextCh, 0, ((nextCh + 0.01f) / chapters.size).coerceIn(0f, 1f))
        } else {
            saveProgress(chapterIndex, anchorCharOffset, 1f)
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

    // Active bookmark matching current visible spread
    val currentSpreadBookmark = remember(bookmarks, chapterIndex, firstPage, secondPage) {
        val startOff = firstPage?.startOffset ?: return@remember null
        val endOff = (secondPage ?: firstPage).endOffset
        bookmarks.firstOrNull { bm ->
            bm.chapterIndex == chapterIndex && bm.charOffset in startOff..endOff
        }
    }

    fun toggleCurrentSpreadBookmark() {
        val existing = currentSpreadBookmark
        if (existing != null) {
            repository.deleteBookmark(existing.id)
            bookmarks = repository.loadBookmarksForBook(book.id)
            snackMessage = "已移除當前頁書籤"
        } else {
            val ch = activeChapter ?: return
            val snippet = firstPage?.lines?.joinToString("") { it.text }?.take(54).orEmpty()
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
    }

    ReadifyReaderTheme(resolvedTheme = resolvedTheme, eInkMode = settings.eInkMode) {
        val eInk = LocalEInkMode.current
        val cs = MaterialTheme.colorScheme

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(resolvedTheme.bgColor))
                .onSizeChanged { viewportSize = it }
                .focusRequester(focusRequester)
                .focusable()
                .pointerInput(eInk, density) {
                    if (eInk) {
                        isCursorNearTopEdge = false
                        return@pointerInput
                    }
                    awaitPointerEventScope {
                        while (true) {
                            val evt = awaitPointerEvent(PointerEventPass.Initial)
                            when (evt.type) {
                                PointerEventType.Move, PointerEventType.Enter -> {
                                    val pos = evt.changes.firstOrNull()?.position
                                    if (pos != null) {
                                        isCursorNearTopEdge = pos.y <= 40f * density
                                    }
                                }
                                PointerEventType.Exit -> {
                                    isCursorNearTopEdge = false
                                }
                            }
                        }
                    }
                }
                .onPreviewKeyEvent { evt ->
                    if (evt.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val isMod = evt.isCtrlPressed || evt.isMetaPressed
                    when {
                        isMod && evt.key == Key.F -> {
                            showSearchDialog = true
                            true
                        }
                        isMod && evt.key == Key.D -> {
                            toggleCurrentSpreadBookmark()
                            true
                        }
                        evt.key == Key.Escape -> {
                            if (showMenuOverlay) showMenuOverlay = false else onBack()
                            true
                        }
                        evt.key == Key.DirectionRight -> {
                            if (settings.writingMode == WritingMode.VERTICAL) goPrevSpread() else goNextSpread()
                            true
                        }
                        evt.key == Key.DirectionLeft -> {
                            if (settings.writingMode == WritingMode.VERTICAL) goNextSpread() else goPrevSpread()
                            true
                        }
                        evt.key == Key.PageDown || evt.key == Key.Spacebar -> {
                            goNextSpread()
                            true
                        }
                        evt.key == Key.PageUp -> {
                            goPrevSpread()
                            true
                        }
                        else -> false
                    }
                }
        ) {
            val winWidth = maxWidth
            val winHeight = maxHeight
            val isWideInspectorLayout = winWidth >= 700.dp
            val isCompactWindow = winWidth < 520.dp

            val showLoadingOverlay = rememberDelayedLoading(isLoading)
            if (isLoading) {
                if (showLoadingOverlay) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        ReadifyLoadingIndicator(label = "正在解析電子書內容…")
                    }
                }
            } else {
                val convBookTitle = remember(book.title, settings.chineseConvertMode) {
                    ChineseConverter.convert(book.title, settings.chineseConvertMode)
                }
                val convChapterTitle = remember(activeChapter?.title, settings.chineseConvertMode) {
                    ChineseConverter.convert(activeChapter?.title.orEmpty(), settings.chineseConvertMode)
                }

                val totalProgressPercent = remember(chapterIndex, pageStartIndex, pages.size, chapters.size, isDualPage) {
                    if (chapters.isEmpty()) 0
                    else {
                        val chCount = chapters.size.coerceAtLeast(1)
                        val withinCh = if (pages.size <= 1) 1f else {
                            (pageStartIndex + (if (isDualPage) 2 else 1)).coerceAtMost(pages.size).toFloat() / pages.size.toFloat()
                        }
                        val overall = ((chapterIndex.toFloat() + withinCh) / chCount.toFloat()).coerceIn(0f, 1f)
                        (overall * 100f).roundToInt().coerceIn(0, 100)
                    }
                }

                val spineFractionX = remember(viewportSize, density, settings.dualPageMode, settings.marginHorizontalDp, settings.marginVerticalDp) {
                    if (viewportSize.width > 0 && viewportSize.height > 0 && isDualPage) {
                        val metrics = ReaderLayoutMetrics.compute(viewportSize.width, viewportSize.height, density, settings)
                        (SpineFlipGeometry.computeGutterSpineX(metrics.leftRect.right, metrics.rightRect.left) / viewportSize.width.toFloat())
                            .coerceIn(0.05f, 0.95f)
                    } else 0.5f
                }

                InteractivePageTurnBox(
                    stateKey = "$chapterIndex:$pageStartIndex:${settings.writingMode}:${isDualPage}",
                    animationMode = settings.effectiveAnimation,
                    pageBackColor = Color(resolvedTheme.pageBackColor),
                    isRtlDirection = isRtlTurn,
                    tapZones = settings.tapZones,
                    isDualPage = isDualPage,
                    showSpineShadow = settings.effectiveSpineShadow,
                    spineFractionX = spineFractionX,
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
                        totalChapters = chapters.size.coerceAtLeast(1),
                        overallProgressPercent = totalProgressPercent
                    )
                }
            }

            // Subtle Top-Edge Mouse Hover Affordance (Mouse-only Desktop Ergonomics!)
            if (LocalAnimationsEnabled.current) {
                AnimatedVisibility(
                    visible = !eInk && !showMenuOverlay && isCursorNearTopEdge,
                    enter = fadeIn(androidx.compose.animation.core.tween(ReadifyMotionTokens.PanelToggleMs)),
                    exit = fadeOut(androidx.compose.animation.core.tween(ReadifyMotionTokens.PanelToggleMs)),
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = cs.surface,
                        tonalElevation = 4.dp,
                        shadowElevation = 6.dp,
                        border = BorderStroke(1.dp, cs.outlineVariant)
                    ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TextButton(
                            onClick = onBack,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(28.dp).pointerHoverIcon(PointerIcon.Hand)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("返回書架", fontSize = 12.sp)
                        }
                        VerticalDivider(modifier = Modifier.height(14.dp))
                        TextButton(
                            onClick = { showMenuOverlay = true },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(28.dp).pointerHoverIcon(PointerIcon.Hand)
                        ) {
                            Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("閱讀選單與排版", fontSize = 12.sp)
                        }
                    }
                }
            }
            } else if (!eInk && !showMenuOverlay && isCursorNearTopEdge) {
                Surface(
                    shape = CircleShape,
                    color = cs.surface,
                    tonalElevation = 4.dp,
                    shadowElevation = 6.dp,
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TextButton(
                            onClick = onBack,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(28.dp).pointerHoverIcon(PointerIcon.Hand)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("返回書架", fontSize = 12.sp)
                        }
                        VerticalDivider(modifier = Modifier.height(14.dp))
                        TextButton(
                            onClick = { showMenuOverlay = true },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(28.dp).pointerHoverIcon(PointerIcon.Hand)
                        ) {
                            Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("閱讀選單與排版", fontSize = 12.sp)
                        }
                    }
                }
            }

            // ---------------- Theme-Harmonized HUD & Live Inspector Overlay ----------------
            if (showMenuOverlay) {
                val overlayProgressPercent = if (chapters.isEmpty()) 0 else {
                    val chCount = chapters.size.coerceAtLeast(1)
                    val withinCh = if (pages.size <= 1) 1f else {
                        (pageStartIndex + (if (isDualPage) 2 else 1)).coerceAtMost(pages.size).toFloat() / pages.size.toFloat()
                    }
                    (((chapterIndex.toFloat() + withinCh) / chCount.toFloat()).coerceIn(0f, 1f) * 100f).roundToInt().coerceIn(0, 100)
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(settings.tapZones) {
                            detectTapGestures { pos ->
                                showMenuOverlay = false
                                val w = size.width.coerceAtLeast(1)
                                val h = size.height.coerceAtLeast(1)
                                val col = ((pos.x / w) * 3f).toInt().coerceIn(0, 2)
                                val row = ((pos.y / h) * 3f).toInt().coerceIn(0, 2)
                                when (settings.tapZones.getOrElse(row * 3 + col) { TapAction.TOGGLE_MENU }) {
                                    TapAction.PREV_PAGE -> goPrevSpread()
                                    TapAction.NEXT_PAGE -> goNextSpread()
                                    TapAction.TOGGLE_MENU -> Unit
                                }
                            }
                        }
                )

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .focusRequester(panelFocusRequester)
                        .focusable()
                ) {
                    // Top HUD Header Bar
                    Surface(
                        color = if (eInk) Color.White else cs.surface,
                        tonalElevation = if (eInk) 0.dp else 3.dp,
                        shadowElevation = if (eInk) 0.dp else 4.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(Unit) { detectTapGestures { /* consume taps inside top HUD */ } }
                    ) {
                        Column {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    ReadifyTooltipIconButton(
                                        tooltip = "返回書架 (Esc)",
                                        onClick = onBack,
                                        size = 36.dp
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回書架")
                                    }
                                    Spacer(Modifier.width(6.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            book.title,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = if (isCompactWindow) 14.sp else 16.sp,
                                            color = cs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            activeChapter?.title.orEmpty(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = cs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    if (isWideInspectorLayout) {
                                        FilterChip(
                                            selected = showRightInspector,
                                            onClick = { showRightInspector = !showRightInspector },
                                            leadingIcon = {
                                                Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(15.dp))
                                            },
                                            label = { Text("排版面板", fontSize = 12.sp) },
                                            modifier = Modifier.padding(end = 6.dp).pointerHoverIcon(PointerIcon.Hand)
                                        )
                                    }

                                    ReadifyTooltipIconButton(
                                        tooltip = "關閉選單 (Esc)",
                                        onClick = { showMenuOverlay = false },
                                        size = 36.dp
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "關閉選單")
                                    }
                                }

                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { showTocDialog = true },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        border = BorderStroke(1.dp, if (eInk) Color.Black else cs.outlineVariant),
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.FormatListBulleted, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("目錄", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = { showSearchDialog = true },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        border = BorderStroke(1.dp, if (eInk) Color.Black else cs.outlineVariant),
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    ) {
                                        Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("搜尋", fontSize = 12.sp)
                                    }

                                    val isBookmarked = currentSpreadBookmark != null
                                    if (isBookmarked) {
                                        FilledTonalButton(
                                            onClick = ::toggleCurrentSpreadBookmark,
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                        ) {
                                            Icon(
                                                Icons.Default.Bookmark,
                                                contentDescription = null,
                                                tint = if (eInk) Color.Black else cs.tertiary,
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text("已加書籤", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    } else {
                                        OutlinedButton(
                                            onClick = ::toggleCurrentSpreadBookmark,
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            border = BorderStroke(1.dp, if (eInk) Color.Black else cs.outlineVariant),
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                        ) {
                                            Icon(Icons.Default.BookmarkBorder, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("加書籤", fontSize = 12.sp)
                                        }
                                    }

                                    OutlinedButton(
                                        onClick = { showBookmarksDialog = true },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        border = BorderStroke(1.dp, if (eInk) Color.Black else cs.outlineVariant),
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    ) {
                                        Icon(Icons.Default.Bookmarks, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("書籤 (${bookmarks.size})", fontSize = 12.sp)
                                    }

                                    if (onSwitchPdfToVisual != null) {
                                        OutlinedButton(
                                            onClick = onSwitchPdfToVisual,
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            border = BorderStroke(1.dp, if (eInk) Color.Black else cs.outlineVariant),
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                        ) {
                                            Text("PDF 原版面", fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(
                                thickness = if (eInk) 1.25.dp else 1.dp,
                                color = if (eInk) Color.Black else cs.outlineVariant
                            )
                            syncStatusStrip?.invoke()
                        }
                    }

                    // Middle + Bottom Body: Wide Split (Floating Bottom Dock + Right Inspector) vs Compact Bottom Sheet
                    if (isWideInspectorLayout) {
                        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            // Left Reading Area Overlay (click to dismiss HUD; bottom holds Floating Progress Dock)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                            ) {
                                FloatingReaderProgressDock(
                                    pageStartIndex = pageStartIndex,
                                    totalPages = pages.size.coerceAtLeast(1),
                                    chapterIndex = chapterIndex,
                                    totalChapters = chapters.size.coerceAtLeast(1),
                                    totalProgressPercent = overlayProgressPercent,
                                    isRtlSlider = isRtlTurn,
                                    onScrubPage = { idx ->
                                        pageStartIndex = idx
                                        persistProgress(chapterIndex, idx)
                                    },
                                    onPrevChapter = {
                                        chapterIndex = (chapterIndex - 1).coerceAtLeast(0)
                                        anchorCharOffset = 0
                                        pageStartIndex = 0
                                    },
                                    onNextChapter = {
                                        chapterIndex = (chapterIndex + 1).coerceAtMost((chapters.size - 1).coerceAtLeast(0))
                                        anchorCharOffset = 0
                                        pageStartIndex = 0
                                    },
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(horizontal = 16.dp, vertical = 16.dp)
                                        .widthIn(max = 660.dp)
                                        .fillMaxWidth()
                                        .pointerInput(Unit) { detectTapGestures { /* consume taps inside dock */ } }
                                )
                            }

                            // Right-Side Live Inspector Drawer (340.dp)
                            if (showRightInspector) {
                                Surface(
                                    color = if (eInk) Color.White else cs.surface,
                                    tonalElevation = if (eInk) 0.dp else 4.dp,
                                    shadowElevation = if (eInk) 0.dp else 10.dp,
                                    modifier = Modifier
                                        .width(340.dp)
                                        .fillMaxHeight()
                                        .pointerInput(Unit) { detectTapGestures { /* consume taps inside inspector */ } }
                                ) {
                                    Row(modifier = Modifier.fillMaxSize()) {
                                        VerticalDivider(
                                            thickness = if (eInk) 1.25.dp else 1.dp,
                                            color = if (eInk) Color.Black else cs.outlineVariant
                                        )
                                        ReaderInspectorContent(
                                            settings = settings,
                                            activePanelTab = activePanelTab,
                                            onSelectTab = { activePanelTab = it },
                                            onUpdateSettings = onUpdateSettings,
                                            sessionDimLevel = sessionDimLevel,
                                            onSessionDimChange = { sessionDimLevel = it },
                                            onOpenFontsDialog = { showFontsDialog = true },
                                            onOpenTapZonesDialog = { showTapZonesDialog = true },
                                            onResetTypographyDefaults = {
                                                onUpdateSettings(
                                                    settings.copy(
                                                        fontSizeSp = 20f,
                                                        fontBold = false,
                                                        letterSpacingEm = 0.04f,
                                                        lineSpacingMultiplier = 1.65f,
                                                        paragraphSpacingEm = 0.45f,
                                                        paragraphIndentChars = 2,
                                                        marginHorizontalDp = 24f,
                                                        marginVerticalDp = 24f
                                                    )
                                                )
                                                snackMessage = "已重設字級與邊距預設值"
                                            },
                                            modifier = Modifier.weight(1f).fillMaxHeight()
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        // Compact Window (< 700dp down to 280dp): Spacer + Adaptive Bottom Sheet
                        Spacer(modifier = Modifier.weight(1f))
                        Surface(
                            color = if (eInk) Color.White else cs.surface,
                            tonalElevation = if (eInk) 0.dp else 6.dp,
                            shadowElevation = if (eInk) 0.dp else 10.dp,
                            shape = RoundedCornerShape(topStart = if (eInk) 6.dp else 16.dp, topEnd = if (eInk) 6.dp else 16.dp),
                            border = BorderStroke(
                                width = if (eInk) 1.5.dp else 1.dp,
                                color = if (eInk) Color.Black else cs.outlineVariant
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = (winHeight * 0.64f).coerceAtLeast(220.dp))
                                .pointerInput(Unit) { detectTapGestures { /* consume taps inside sheet */ } }
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 12.dp)) {
                                    ReaderProgressRowContent(
                                        pageStartIndex = pageStartIndex,
                                        totalPages = pages.size.coerceAtLeast(1),
                                        chapterIndex = chapterIndex,
                                        totalChapters = chapters.size.coerceAtLeast(1),
                                        totalProgressPercent = overlayProgressPercent,
                                        isRtlSlider = isRtlTurn,
                                        onScrubPage = { idx ->
                                            pageStartIndex = idx
                                            persistProgress(chapterIndex, idx)
                                        },
                                        onPrevChapter = {
                                            chapterIndex = (chapterIndex - 1).coerceAtLeast(0)
                                            anchorCharOffset = 0
                                            pageStartIndex = 0
                                        },
                                        onNextChapter = {
                                            chapterIndex = (chapterIndex + 1).coerceAtMost((chapters.size - 1).coerceAtLeast(0))
                                            anchorCharOffset = 0
                                            pageStartIndex = 0
                                        }
                                    )
                                }
                                HorizontalDivider(color = if (eInk) Color.Black else cs.outlineVariant)
                                ReaderInspectorContent(
                                    settings = settings,
                                    activePanelTab = activePanelTab,
                                    onSelectTab = { activePanelTab = it },
                                    onUpdateSettings = onUpdateSettings,
                                    sessionDimLevel = sessionDimLevel,
                                    onSessionDimChange = { sessionDimLevel = it },
                                    onOpenFontsDialog = { showFontsDialog = true },
                                    onOpenTapZonesDialog = { showTapZonesDialog = true },
                                    onResetTypographyDefaults = {
                                        onUpdateSettings(
                                            settings.copy(
                                                fontSizeSp = 20f,
                                                fontBold = false,
                                                letterSpacingEm = 0.04f,
                                                lineSpacingMultiplier = 1.65f,
                                                paragraphSpacingEm = 0.45f,
                                                paragraphIndentChars = 2,
                                                marginHorizontalDp = 24f,
                                                marginVerticalDp = 24f
                                            )
                                        )
                                        snackMessage = "已重設字級與邊距預設值"
                                    },
                                    modifier = Modifier.weight(1f, fill = false).fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }

            // Toast / Snackbar Pill
            snackMessage?.let { msg ->
                LaunchedEffect(msg) {
                    delay(2200)
                    if (snackMessage == msg) snackMessage = null
                }
                Surface(
                    color = if (eInk) Color.White else cs.inverseSurface,
                    border = if (eInk) BorderStroke(1.5.dp, Color.Black) else null,
                    shape = RoundedCornerShape(if (eInk) 6.dp else 20.dp),
                    shadowElevation = if (eInk) 0.dp else 6.dp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = if (showMenuOverlay) 96.dp else 24.dp)
                ) {
                    Text(
                        msg,
                        color = if (eInk) Color.Black else cs.inverseOnSurface,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            if (!eInk && sessionDimLevel < 0.999f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = (1f - sessionDimLevel) * 0.55f))
                )
            }
        }

        // ---------------- Theme-Harmonized Reader Dialogs ----------------

        // TOC Dialog with Auto-Scroll to Current Chapter + Quick Filter + Scrollbar
        if (showTocDialog) {
            var tocFilter by remember { mutableStateOf("") }
            val filteredChapters = remember(chapters, tocFilter, settings.chineseConvertMode) {
                val q = tocFilter.trim().lowercase()
                chapters.map { ch ->
                    ch to ChineseConverter.convert(ch.title, settings.chineseConvertMode)
                }.filter { (_, convTitle) ->
                    q.isEmpty() || convTitle.lowercase().contains(q)
                }
            }
            val tocListState = rememberLazyListState(
                initialFirstVisibleItemIndex = (chapterIndex - 2).coerceAtLeast(0)
            )
            LaunchedEffect(Unit) {
                if (chapters.isNotEmpty()) {
                    runCatching { tocListState.scrollToItem((chapterIndex - 2).coerceAtLeast(0)) }
                }
            }

            ResponsiveModalDialog(
                title = "章節目錄（共 ${chapters.size} 章）",
                onDismissRequest = { showTocDialog = false },
                scrollableBody = false,
                buttons = {
                    TextButton(onClick = { showTocDialog = false }) { Text("關閉") }
                }
            ) {
                if (chapters.size > 6) {
                    OutlinedTextField(
                        value = tocFilter,
                        onValueChange = { tocFilter = it },
                        placeholder = { Text("快速篩選章節名稱…", fontSize = 13.sp) },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(17.dp)) },
                        trailingIcon = if (tocFilter.isNotEmpty()) {
                            {
                                IconButton(onClick = { tocFilter = "" }, modifier = Modifier.size(26.dp)) {
                                    Icon(Icons.Default.Clear, contentDescription = "清除", modifier = Modifier.size(15.dp))
                                }
                            }
                        } else null,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = LocalTextStyle.current.copy(fontSize = 13.sp)
                    )
                }

                Box(modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    if (filteredChapters.isEmpty()) {
                        Text(
                            "沒有符合「$tocFilter」的章節",
                            color = cs.onSurfaceVariant,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 16.dp)
                        )
                    } else {
                        LazyColumn(
                            state = tocListState,
                            modifier = Modifier.fillMaxWidth().padding(end = 10.dp)
                        ) {
                            items(filteredChapters, key = { (ch, _) -> ch.index }) { (ch, titleConv) ->
                                val isActive = ch.index == chapterIndex
                                ListItem(
                                    headlineContent = {
                                        Text(
                                            titleConv,
                                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                                            color = if (isActive) cs.primary else cs.onSurface,
                                            fontSize = 13.sp
                                        )
                                    },
                                    trailingContent = if (isActive) {
                                        {
                                            Surface(
                                                color = if (eInk) Color(0xFFEDEDED) else cs.primaryContainer,
                                                border = if (eInk) BorderStroke(1.dp, Color.Black) else null,
                                                shape = RoundedCornerShape(4.dp)
                                            ) {
                                                Text(
                                                    "目前章節",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = cs.onPrimaryContainer,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    } else null,
                                    modifier = Modifier
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable {
                                            chapterIndex = ch.index
                                            anchorCharOffset = 0
                                            pageStartIndex = 0
                                            saveProgress(
                                                ch.index,
                                                0,
                                                ((ch.index + 0.01f) / chapters.size.coerceAtLeast(1)).coerceIn(0f, 1f)
                                            )
                                            showTocDialog = false
                                            showMenuOverlay = false
                                        }
                                )
                            }
                        }
                        ReadifyVerticalScrollbar(
                            lazyListState = tocListState,
                            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight()
                        )
                    }
                }
            }
        }

        // Bookmarks Dialog
        if (showBookmarksDialog) {
            val bmListState = rememberLazyListState()
            ResponsiveModalDialog(
                title = "本書書籤（${bookmarks.size}）",
                onDismissRequest = { showBookmarksDialog = false },
                scrollableBody = false,
                buttons = {
                    TextButton(onClick = { showBookmarksDialog = false }) { Text("關閉") }
                }
            ) {
                if (bookmarks.isEmpty()) {
                    Text(
                        "目前尚無書籤。您可在閱讀時按 Ctrl+D 或點擊上方「加書籤」記錄當前段落。",
                        fontSize = 13.sp,
                        color = cs.onSurfaceVariant
                    )
                } else {
                    Box(modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                        LazyColumn(
                            state = bmListState,
                            modifier = Modifier.fillMaxWidth().padding(end = 10.dp)
                        ) {
                            items(bookmarks, key = { it.id }) { bm ->
                                ListItem(
                                    leadingContent = {
                                        Icon(
                                            Icons.Default.Bookmark,
                                            contentDescription = null,
                                            tint = if (eInk) Color.Black else cs.tertiary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    headlineContent = { Text(bm.chapterTitle, fontWeight = FontWeight.SemiBold, fontSize = 13.sp) },
                                    supportingContent = { Text(bm.preview, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 12.sp) },
                                    trailingContent = {
                                        IconButton(
                                            onClick = {
                                                repository.deleteBookmark(bm.id)
                                                bookmarks = repository.loadBookmarksForBook(book.id)
                                            },
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                        ) {
                                            Icon(Icons.Default.Delete, contentDescription = "刪除書籤")
                                        }
                                    },
                                    modifier = Modifier
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable {
                                            chapterIndex = bm.chapterIndex.coerceIn(0, (chapters.size - 1).coerceAtLeast(0))
                                            anchorCharOffset = bm.charOffset
                                            showBookmarksDialog = false
                                            showMenuOverlay = false
                                        }
                                )
                            }
                        }
                        ReadifyVerticalScrollbar(
                            lazyListState = bmListState,
                            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight()
                        )
                    }
                }
            }
        }

        // Full-Text Search Dialog (Enter key support, Keyword Highlighting, Count & Empty State)
        if (showSearchDialog) {
            var keyword by remember { mutableStateOf("") }
            var committedKeyword by remember { mutableStateOf("") }
            var hits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
            var isSearching by remember { mutableStateOf(false) }
            val searchInputFocus = remember { FocusRequester() }
            val hitListState = rememberLazyListState()

            LaunchedEffect(Unit) {
                runCatching { searchInputFocus.requestFocus() }
            }

            fun executeSearch() {
                val q = keyword.trim()
                if (q.isEmpty() || isSearching) return
                committedKeyword = q
                scope.launch {
                    isSearching = true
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
                    isSearching = false
                }
            }

            ResponsiveModalDialog(
                title = "全書內容搜尋",
                onDismissRequest = { showSearchDialog = false },
                scrollableBody = false,
                buttons = {
                    TextButton(onClick = { showSearchDialog = false }) { Text("關閉") }
                    Button(
                        enabled = keyword.trim().isNotEmpty() && !isSearching,
                        onClick = ::executeSearch
                    ) { Text("搜尋") }
                }
            ) {
                OutlinedTextField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    label = { Text("輸入關鍵字（按 Enter 立即搜尋）") },
                    singleLine = true,
                    trailingIcon = {
                        IconButton(
                            enabled = keyword.trim().isNotEmpty() && !isSearching,
                            onClick = ::executeSearch,
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                        ) { Icon(Icons.Default.Search, contentDescription = "執行搜尋") }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(searchInputFocus)
                        .onPreviewKeyEvent { evt ->
                            if (evt.type == KeyEventType.KeyDown && (evt.key == Key.Enter || evt.key == Key.NumPadEnter)) {
                                executeSearch()
                                true
                            } else false
                        }
                )

                if (isSearching) {
                    ReadifyLoadingIndicator(label = "正在搜尋全書章節…")
                } else if (committedKeyword.isNotEmpty()) {
                    Text(
                        text = if (hits.size >= 150) "已顯示前 150 筆「$committedKeyword」符合結果" else "共找到 ${hits.size} 筆「$committedKeyword」符合結果",
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (hits.isEmpty()) {
                        Text(
                            text = "全書內找不到包含「$committedKeyword」的段落，請嘗試其他詞彙。",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 12.dp)
                        )
                    } else {
                        Box(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                            LazyColumn(
                                state = hitListState,
                                modifier = Modifier.fillMaxWidth().padding(end = 10.dp)
                            ) {
                                items(hits) { h ->
                                    val highlighted = remember(h.snippet, committedKeyword, eInk, cs.primary, cs.tertiaryContainer) {
                                        highlightSnippet(
                                            snippet = h.snippet,
                                            query = committedKeyword,
                                            highlightBg = if (eInk) Color(0xFFEDEDED) else cs.tertiaryContainer,
                                            highlightFg = if (eInk) Color.Black else cs.onTertiaryContainer,
                                            underline = eInk
                                        )
                                    }
                                    ListItem(
                                        headlineContent = { Text(h.chapterTitle, fontWeight = FontWeight.SemiBold, fontSize = 13.sp) },
                                        supportingContent = { Text(highlighted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                        modifier = Modifier
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .clickable {
                                                chapterIndex = h.chapterIndex
                                                anchorCharOffset = h.charOffset
                                                showSearchDialog = false
                                                showMenuOverlay = false
                                            }
                                    )
                                }
                            }
                            ReadifyVerticalScrollbar(
                                lazyListState = hitListState,
                                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight()
                            )
                        }
                    }
                }
            }
        }

        // Fonts Picker Dialog
        if (showFontsDialog) {
            var availableFonts by remember { mutableStateOf(FontManager.scanAvailableFonts(settings.customFontFolderUri)) }
            val fontListState = rememberLazyListState()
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
                Box(modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                    LazyColumn(
                        state = fontListState,
                        modifier = Modifier.fillMaxWidth().padding(end = 10.dp)
                    ) {
                        item {
                            val sysSelected = settings.customFontPath == null
                            ListItem(
                                headlineContent = {
                                    Text(
                                        "系統預設字型",
                                        fontWeight = if (sysSelected) FontWeight.Bold else FontWeight.Normal,
                                        fontSize = 13.sp
                                    )
                                },
                                trailingContent = if (sysSelected) {
                                    { Icon(Icons.Default.Check, contentDescription = null, tint = cs.primary) }
                                } else null,
                                modifier = Modifier
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable {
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
                                trailingContent = if (selected) {
                                    { Icon(Icons.Default.Check, contentDescription = null, tint = cs.primary) }
                                } else null,
                                modifier = Modifier
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable {
                                        onUpdateSettings(settings.copy(customFontPath = font.pathOrUri, customFontName = font.displayName))
                                        showFontsDialog = false
                                    }
                            )
                        }
                    }
                    ReadifyVerticalScrollbar(
                        lazyListState = fontListState,
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight()
                    )
                }
            }
        }

        // 9-Grid Tap Zones Customization Dialog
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
                Text(
                    "點擊任意格子可循環切換「← 上一頁 / ☰ 選單 / → 下一頁」：",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant
                )
                TapZoneGridEditor(
                    tapZones = settings.tapZones,
                    onUpdateZone = { idx, nextAction ->
                        val mutable = settings.tapZones.toMutableList()
                        while (mutable.size < 9) mutable.add(TapAction.TOGGLE_MENU)
                        mutable[idx] = nextAction
                        onUpdateSettings(settings.copy(tapZones = mutable))
                    }
                )
            }
        }
    }
}

// ---------------- Reader Floating Dock & Live Inspector Subcomponents ----------------

@Composable
private fun FloatingReaderProgressDock(
    pageStartIndex: Int,
    totalPages: Int,
    chapterIndex: Int,
    totalChapters: Int,
    totalProgressPercent: Int,
    isRtlSlider: Boolean,
    onScrubPage: (Int) -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme

    Surface(
        shape = RoundedCornerShape(if (eInk) 8.dp else 18.dp),
        color = if (eInk) Color.White else cs.surface,
        tonalElevation = if (eInk) 0.dp else 6.dp,
        shadowElevation = if (eInk) 0.dp else 10.dp,
        border = BorderStroke(
            width = if (eInk) 1.5.dp else 1.dp,
            color = if (eInk) Color.Black else cs.outlineVariant
        ),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            ReaderProgressRowContent(
                pageStartIndex = pageStartIndex,
                totalPages = totalPages,
                chapterIndex = chapterIndex,
                totalChapters = totalChapters,
                totalProgressPercent = totalProgressPercent,
                isRtlSlider = isRtlSlider,
                onScrubPage = onScrubPage,
                onPrevChapter = onPrevChapter,
                onNextChapter = onNextChapter
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderProgressRowContent(
    pageStartIndex: Int,
    totalPages: Int,
    chapterIndex: Int,
    totalChapters: Int,
    totalProgressPercent: Int,
    isRtlSlider: Boolean,
    onScrubPage: (Int) -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (isRtlSlider) {
                Text(
                    "← 進度",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant
                )
            }
            CompositionLocalProvider(
                LocalLayoutDirection provides if (isRtlSlider) LayoutDirection.Rtl else LayoutDirection.Ltr
            ) {
                Slider(
                    value = pageStartIndex.toFloat(),
                    onValueChange = { v ->
                        val idx = v.toInt().coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                        onScrubPage(idx)
                    },
                    valueRange = 0f..(totalPages - 1).coerceAtLeast(1).toFloat(),
                    modifier = Modifier.weight(1f).height(28.dp)
                )
            }
            Surface(
                color = if (eInk) Color(0xFFEDEDED) else cs.surfaceContainerHigh,
                border = if (eInk) BorderStroke(1.dp, Color.Black) else null,
                shape = RoundedCornerShape(6.dp)
            ) {
                Text(
                    text = "${pageStartIndex + 1} / $totalPages",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        Box(modifier = Modifier.fillMaxWidth().heightIn(min = 30.dp)) {
            OutlinedButton(
                enabled = chapterIndex > 0,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 3.dp),
                border = BorderStroke(1.dp, if (eInk) Color.Black else cs.outlineVariant),
                onClick = onPrevChapter,
                modifier = Modifier.height(30.dp).align(Alignment.CenterStart)
            ) { Text("上一章", fontSize = 12.sp) }

            Text(
                text = "第 ${chapterIndex + 1} / $totalChapters 章 · ${totalProgressPercent}%" +
                    if (isRtlSlider) " · 直排右翻左" else "",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                modifier = Modifier.align(Alignment.Center)
            )

            OutlinedButton(
                enabled = chapterIndex + 1 < totalChapters,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 3.dp),
                border = BorderStroke(1.dp, if (eInk) Color.Black else cs.outlineVariant),
                onClick = onNextChapter,
                modifier = Modifier.height(30.dp).align(Alignment.CenterEnd)
            ) { Text("下一章", fontSize = 12.sp) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderInspectorContent(
    settings: ReaderSettings,
    activePanelTab: ReaderPanelTab,
    onSelectTab: (ReaderPanelTab) -> Unit,
    onUpdateSettings: (ReaderSettings) -> Unit,
    sessionDimLevel: Float = 1f,
    onSessionDimChange: (Float) -> Unit = {},
    onOpenFontsDialog: () -> Unit,
    onOpenTapZonesDialog: () -> Unit,
    onResetTypographyDefaults: () -> Unit,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    val scrollState = rememberScrollState()

    Column(modifier = modifier) {
        // Segmented Category Tabs
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            ReaderPanelTab.entries.forEach { tab ->
                FilterChip(
                    selected = activePanelTab == tab,
                    onClick = { onSelectTab(tab) },
                    label = { Text(tab.label, fontSize = 12.sp) },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                )
            }
        }

        HorizontalDivider(color = if (eInk) Color.Black else cs.outlineVariant)

        Box(modifier = Modifier.weight(1f, fill = false).fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(start = 14.dp, end = 18.dp, top = 12.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                when (activePanelTab) {
                    ReaderPanelTab.APPEARANCE -> {
                        ReaderThemeSwatchSelector(
                            settings = settings,
                            onUpdateSettings = onUpdateSettings
                        )

                        if (!eInk) {
                            SettingStepperSliderRow(
                                label = "閱讀調光（離開還原）",
                                valueText = "${(sessionDimLevel * 100f).roundToInt()}%",
                                value = sessionDimLevel,
                                valueRange = 0.45f..1f,
                                stepDelta = 0.05f,
                                onValueChange = { onSessionDimChange(it.coerceIn(0.45f, 1f)) },
                                trailingHeader = {
                                    if (sessionDimLevel < 0.999f) {
                                        TextButton(
                                            onClick = { onSessionDimChange(1f) },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                            modifier = Modifier.height(24.dp).pointerHoverIcon(PointerIcon.Hand)
                                        ) { Text("100%", fontSize = 11.sp) }
                                    }
                                }
                            )
                        }

                        SettingChipSection("分頁模式（寬視窗自動支援雙頁書冊）") {
                            DualPageMode.entries.forEach { dm ->
                                FilterChip(
                                    selected = settings.dualPageMode == dm,
                                    onClick = { onUpdateSettings(settings.copy(dualPageMode = dm)) },
                                    label = { Text(dm.label, fontSize = 12.sp) },
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                )
                            }
                            FilterChip(
                                selected = settings.showSpineShadow,
                                onClick = { onUpdateSettings(settings.copy(showSpineShadow = !settings.showSpineShadow)) },
                                label = { Text("書脊陰影", fontSize = 12.sp) },
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                            )
                        }

                        SettingChipSection("翻頁過場動畫") {
                            PageTurnAnimation.entries.forEach { anim ->
                                FilterChip(
                                    selected = settings.pageTurnAnimation == anim,
                                    onClick = { onUpdateSettings(settings.copy(pageTurnAnimation = anim)) },
                                    label = { Text(anim.label, fontSize = 12.sp) },
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                )
                            }
                        }
                    }

                    ReaderPanelTab.LAYOUT -> {
                        SettingChipSection("書寫與翻頁方向") {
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
                                    label = { Text(wm.label, fontSize = 12.sp) },
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                )
                            }
                            if (settings.writingMode == WritingMode.VERTICAL) {
                                FilterChip(
                                    selected = settings.verticalNaturalSwipe,
                                    onClick = { onUpdateSettings(settings.copy(verticalNaturalSwipe = !settings.verticalNaturalSwipe)) },
                                    label = { Text("直排自然右翻左", fontSize = 12.sp) },
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                )
                            }
                        }

                        SettingChipSection("繁簡語系轉換") {
                            ChineseConvertMode.entries.forEach { cc ->
                                FilterChip(
                                    selected = settings.chineseConvertMode == cc,
                                    onClick = { onUpdateSettings(settings.copy(chineseConvertMode = cc)) },
                                    label = { Text(cc.label, fontSize = 12.sp) },
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                )
                            }
                        }

                        SettingChipSection("閱讀字型與點擊熱區") {
                            Button(
                                onClick = onOpenFontsDialog,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                            ) {
                                Text("字型：${settings.customFontName ?: "系統預設"}", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = onOpenTapZonesDialog,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                border = BorderStroke(1.dp, if (eInk) Color.Black else cs.outlineVariant),
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                            ) {
                                Text("自訂九宮格點擊", fontSize = 12.sp)
                            }
                        }
                    }

                    ReaderPanelTab.SPACING -> {
                        SettingStepperSliderRow(
                            label = "字級大小",
                            valueText = "${settings.fontSizeSp.toInt()} sp",
                            value = settings.fontSizeSp,
                            valueRange = 13f..38f,
                            stepDelta = 1f,
                            onValueChange = { onUpdateSettings(settings.copy(fontSizeSp = it)) },
                            trailingHeader = {
                                FilterChip(
                                    selected = settings.fontBold,
                                    onClick = { onUpdateSettings(settings.copy(fontBold = !settings.fontBold)) },
                                    label = { Text("加粗", fontSize = 11.sp) },
                                    modifier = Modifier.height(26.dp).pointerHoverIcon(PointerIcon.Hand)
                                )
                            }
                        )

                        SettingStepperSliderRow(
                            label = "行距倍率",
                            valueText = "%.2f".format(settings.lineSpacingMultiplier),
                            value = settings.lineSpacingMultiplier,
                            valueRange = 1.15f..2.6f,
                            stepDelta = 0.05f,
                            onValueChange = { onUpdateSettings(settings.copy(lineSpacingMultiplier = it)) }
                        )

                        SettingStepperSliderRow(
                            label = "字元間距",
                            valueText = "${"%.2f".format(settings.letterSpacingEm)} em",
                            value = settings.letterSpacingEm,
                            valueRange = 0f..0.35f,
                            stepDelta = 0.02f,
                            onValueChange = { onUpdateSettings(settings.copy(letterSpacingEm = it)) }
                        )

                        SettingStepperSliderRow(
                            label = "段落間距",
                            valueText = "${"%.2f".format(settings.paragraphSpacingEm)} em",
                            value = settings.paragraphSpacingEm,
                            valueRange = 0f..1.5f,
                            stepDelta = 0.1f,
                            onValueChange = { onUpdateSettings(settings.copy(paragraphSpacingEm = it)) }
                        )

                        SettingStepperSliderRow(
                            label = "段首縮排",
                            valueText = "${settings.paragraphIndentChars} 字",
                            value = settings.paragraphIndentChars.toFloat(),
                            valueRange = 0f..4f,
                            stepDelta = 1f,
                            steps = 3,
                            onValueChange = { onUpdateSettings(settings.copy(paragraphIndentChars = it.toInt())) }
                        )

                        SettingStepperSliderRow(
                            label = "左右邊距",
                            valueText = "${settings.marginHorizontalDp.toInt()} dp",
                            value = settings.marginHorizontalDp,
                            valueRange = 6f..72f,
                            stepDelta = 4f,
                            onValueChange = { onUpdateSettings(settings.copy(marginHorizontalDp = it)) }
                        )

                        SettingStepperSliderRow(
                            label = "上下邊距",
                            valueText = "${settings.marginVerticalDp.toInt()} dp",
                            value = settings.marginVerticalDp,
                            valueRange = 6f..64f,
                            stepDelta = 4f,
                            onValueChange = { onUpdateSettings(settings.copy(marginVerticalDp = it)) }
                        )

                        OutlinedButton(
                            onClick = onResetTypographyDefaults,
                            border = BorderStroke(1.dp, if (eInk) Color.Black else cs.outlineVariant),
                            modifier = Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("重設預設值", fontSize = 12.sp)
                        }
                    }
                }
            }

            ReadifyVerticalScrollbar(
                scrollState = scrollState,
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp)
            )
        }
    }
}

private fun highlightSnippet(
    snippet: String,
    query: String,
    highlightBg: Color,
    highlightFg: Color,
    underline: Boolean
): AnnotatedString {
    if (query.isEmpty()) return AnnotatedString(snippet)
    return buildAnnotatedString {
        var cursor = 0
        var idx = snippet.indexOf(query, startIndex = 0, ignoreCase = true)
        while (idx >= 0) {
            if (idx > cursor) {
                append(snippet.substring(cursor, idx))
            }
            val matchEnd = (idx + query.length).coerceAtMost(snippet.length)
            withStyle(
                SpanStyle(
                    background = highlightBg,
                    color = highlightFg,
                    fontWeight = FontWeight.Bold,
                    textDecoration = if (underline) TextDecoration.Underline else TextDecoration.None
                )
            ) {
                append(snippet.substring(idx, matchEnd))
            }
            cursor = matchEnd
            idx = snippet.indexOf(query, startIndex = cursor, ignoreCase = true)
        }
        if (cursor < snippet.length) {
            append(snippet.substring(cursor))
        }
    }
}
