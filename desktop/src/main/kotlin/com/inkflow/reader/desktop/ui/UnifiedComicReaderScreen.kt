package com.inkflow.reader.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkflow.reader.desktop.DesktopImageCache
import com.inkflow.reader.engine.InteractivePageTurnBox
import com.inkflow.reader.engine.ReaderLayoutMetrics
import com.inkflow.reader.engine.SpineShadowOverlay
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.extensions.HostPageDto
import com.inkflow.reader.extensions.OnlineChapterRecord
import com.inkflow.reader.extensions.OnlineWorkRecord
import com.inkflow.reader.model.*
import com.inkflow.reader.parser.VisualBookSource
import com.inkflow.reader.parser.VisualBookSourceFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

sealed interface ComicFeedInput {
    data class LocalBook(val book: BookItem) : ComicFeedInput
    data class OnlineChapter(
        val work: OnlineWorkRecord,
        val chapter: OnlineChapterRecord,
        val initialPage: Int = 0
    ) : ComicFeedInput
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UnifiedComicReaderScreen(
    input: ComicFeedInput,
    settings: ReaderSettings,
    onUpdateSettings: (ReaderSettings) -> Unit,
    onSaveLocalProgress: (pageIndex: Int, progressFraction: Float) -> Unit = { _, _ -> },
    onSaveOnlineProgress: (workKey: String, chapterUrl: String, pageIndex: Int, pageCount: Int) -> Unit = { _, _, _, _ -> },
    onSwitchOnlineChapter: ((OnlineChapterRecord) -> Unit)? = null,
    onSwitchPdfToReflow: (() -> Unit)? = null,
    onBack: () -> Unit,
    syncStatusStrip: (@Composable () -> Unit)? = null
) {
    val density = LocalDensity.current.density
    val systemDark = isSystemInDarkTheme()
    val focusRequester = remember { FocusRequester() }
    val panelFocusRequester = remember { FocusRequester() }
    var sessionDimLevel by remember(input) { mutableFloatStateOf(1f) }

    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var isLoading by remember(input) { mutableStateOf(true) }
    var loadError by remember(input) { mutableStateOf<String?>(null) }

    var localVisualSource by remember(input) { mutableStateOf<VisualBookSource?>(null) }
    var onlinePages by remember(input) { mutableStateOf<List<HostPageDto>>(emptyList()) }
    var totalPages by remember(input) { mutableIntStateOf(0) }

    val initialIdx = when (input) {
        is ComicFeedInput.LocalBook -> input.book.lastPageIndex.coerceAtLeast(0)
        is ComicFeedInput.OnlineChapter -> input.initialPage.coerceAtLeast(0)
    }
    var currentPageIdx by remember(input) { mutableIntStateOf(initialIdx) }
    var isSpreadOffsetPlusOne by remember(input) { mutableStateOf(initialIdx % 2 == 1) }
    var isWebtoonStripMode by remember { mutableStateOf(false) }

    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }

    var showMenuOverlay by remember { mutableStateOf(false) }
    var showRightInspector by remember { mutableStateOf(true) }
    val settingsLayers = remember(showMenuOverlay) { ReaderSettingsLayersState() }
    var showOnlineChapterDialog by remember { mutableStateOf(false) }
    var isCursorNearTopEdge by remember { mutableStateOf(false) }
    var snackMessage by remember { mutableStateOf<String?>(null) }

    val isPdf = (input as? ComicFeedInput.LocalBook)?.book?.format == BookFormat.PDF
    val effectiveRtl = if (isPdf) false else settings.comicRtl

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

    DisposableEffect(input) {
        onDispose {
            localVisualSource?.close()
            localVisualSource = null
        }
    }

    LaunchedEffect(input) {
        isLoading = true
        loadError = null
        zoomScale = 1f
        panOffset = Offset.Zero
        when (input) {
            is ComicFeedInput.LocalBook -> {
                runCatching {
                    val src = VisualBookSourceFactory.open(input.book)
                    localVisualSource = src
                    totalPages = src.pageCount
                    val startIdx = input.book.lastPageIndex.coerceIn(0, (src.pageCount - 1).coerceAtLeast(0))
                    isSpreadOffsetPlusOne = startIdx % 2 == 1
                    currentPageIdx = startIdx
                }.onFailure {
                    loadError = "開啟檔案失敗：${it.message}"
                }
            }
            is ComicFeedInput.OnlineChapter -> {
                val res = ExtensionManager.getInstance().fetchChapterPages(input.work.sourceId, input.chapter)
                res.onSuccess { list ->
                    onlinePages = list
                    totalPages = list.size
                    val startIdx = input.initialPage.coerceIn(0, (list.size - 1).coerceAtLeast(0))
                    isSpreadOffsetPlusOne = startIdx % 2 == 1
                    currentPageIdx = startIdx
                }.onFailure {
                    loadError = "載入章節頁面失敗：${it.message}"
                }
            }
        }
        isLoading = false
    }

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

    val isDualPage = remember(viewportSize, density, settings.dualPageMode, isWebtoonStripMode) {
        if (isWebtoonStripMode || viewportSize.width <= 0 || viewportSize.height <= 0) false
        else ReaderLayoutMetrics.computeDualPage(viewportSize.width, viewportSize.height, density, settings.dualPageMode)
    }

    fun reportProgress(newIdx: Int) {
        if (totalPages <= 0) return
        val clamped = newIdx.coerceIn(0, totalPages - 1)
        val viewedEnd = if (isDualPage) {
            ComicSpreadMath.spreadIndices(clamped, totalPages, true, isSpreadOffsetPlusOne)
                ?.let { (it.second ?: it.first) + 1 }
                ?.coerceIn(1, totalPages)
                ?: (clamped + 1).coerceAtMost(totalPages)
        } else {
            (clamped + 1).coerceAtMost(totalPages)
        }
        val frac = (viewedEnd.toFloat() / totalPages.toFloat()).coerceIn(0f, 1f)
        when (input) {
            is ComicFeedInput.LocalBook -> onSaveLocalProgress(clamped, frac)
            is ComicFeedInput.OnlineChapter -> onSaveOnlineProgress(input.work.workKey, input.chapter.url, clamped, totalPages)
        }
    }

    LaunchedEffect(currentPageIdx, totalPages, isDualPage, isSpreadOffsetPlusOne) {
        if (!isLoading && totalPages > 0) {
            reportProgress(currentPageIdx)
        }
    }

    val onlineInput = input as? ComicFeedInput.OnlineChapter
    val prevOnlineChapter: OnlineChapterRecord? = remember(input) {
        val oc = input as? ComicFeedInput.OnlineChapter ?: return@remember null
        val list = oc.work.chapters
        val idx = list.indexOfFirst { it.url == oc.chapter.url }
        if (idx >= 0 && idx + 1 < list.size) list[idx + 1] else null
    }
    val nextOnlineChapter: OnlineChapterRecord? = remember(input) {
        val oc = input as? ComicFeedInput.OnlineChapter ?: return@remember null
        val list = oc.work.chapters
        val idx = list.indexOfFirst { it.url == oc.chapter.url }
        if (idx > 0) list[idx - 1] else null
    }

    fun goNext() {
        val next = ComicSpreadMath.nextStartIndex(currentPageIdx, totalPages, isDualPage, isSpreadOffsetPlusOne)
        if (next != null) {
            zoomScale = 1f
            panOffset = Offset.Zero
            currentPageIdx = next
        } else if (nextOnlineChapter != null && onSwitchOnlineChapter != null) {
            onSwitchOnlineChapter(nextOnlineChapter)
        } else {
            snackMessage = "已到達最後一頁"
        }
    }

    fun goPrev() {
        val prev = ComicSpreadMath.prevStartIndex(currentPageIdx, totalPages, isDualPage, isSpreadOffsetPlusOne)
        if (prev != null) {
            zoomScale = 1f
            panOffset = Offset.Zero
            currentPageIdx = prev
        } else if (prevOnlineChapter != null && onSwitchOnlineChapter != null) {
            onSwitchOnlineChapter(prevOnlineChapter)
        } else {
            snackMessage = "已是第一頁"
        }
    }

    fun toggleSpreadOffset() {
        if (totalPages <= 1) return
        val nextOffset = !isSpreadOffsetPlusOne
        isSpreadOffsetPlusOne = nextOffset
        currentPageIdx = ComicSpreadMath.toggleOffsetPageIndex(currentPageIdx, totalPages, nextOffset)
    }

    val totalProgressPercent = remember(currentPageIdx, totalPages, isDualPage, isSpreadOffsetPlusOne, isWebtoonStripMode) {
        if (totalPages <= 0) 0
        else {
            val end = if (!isWebtoonStripMode && isDualPage) {
                ComicSpreadMath.spreadIndices(currentPageIdx, totalPages, true, isSpreadOffsetPlusOne)
                    ?.let { (it.second ?: it.first) + 1 }
                    ?.coerceIn(1, totalPages)
                    ?: (currentPageIdx + 1).coerceIn(1, totalPages)
            } else {
                (currentPageIdx + 1).coerceIn(1, totalPages)
            }
            ((end.toFloat() / totalPages.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
        }
    }

    suspend fun loadPageBitmap(pageIndex: Int): ImageBitmap? {
        if (pageIndex !in 0 until totalPages) return null
        return when (input) {
            is ComicFeedInput.LocalBook -> {
                val cacheKey = "visual:${input.book.id}:$pageIndex:${settings.pdfAutoCrop}:${settings.pdfNightInvert}"
                DesktopImageCache.get(cacheKey)?.let { return it }
                val bmp = localVisualSource?.renderPage(
                    pageIndex = pageIndex,
                    targetMaxDim = 2200,
                    autoCrop = settings.pdfAutoCrop,
                    nightInvert = isPdf && settings.pdfNightInvert
                )
                if (bmp != null) DesktopImageCache.put(cacheKey, bmp)
                bmp
            }
            is ComicFeedInput.OnlineChapter -> {
                val pDto = onlinePages.getOrNull(pageIndex) ?: return null
                val cacheKey = "online_pg:${input.work.sourceId}:${input.chapter.url}:$pageIndex"
                DesktopImageCache.get(cacheKey)?.let { return it }
                val bmp = withContext(Dispatchers.IO) {
                    val bytes = ExtensionManager.getInstance().fetchPageImageBytes(input.work.sourceId, pDto)
                    if (bytes != null && bytes.isNotEmpty()) {
                        VisualBookSourceFactory.decodeImageBytes(bytes, 2400)
                    } else null
                }
                if (bmp != null) DesktopImageCache.put(cacheKey, bmp)
                bmp
            }
        }
    }

    val resolvedTheme = settings.resolveReaderTheme(systemDark)
    val bgColor = Color(resolvedTheme.bgColor)
    val titleText = when (input) {
        is ComicFeedInput.LocalBook -> input.book.title
        is ComicFeedInput.OnlineChapter -> input.work.title
    }
    val subtitleText = when (input) {
        is ComicFeedInput.LocalBook -> input.book.format.label
        is ComicFeedInput.OnlineChapter -> input.chapter.name
    }

    val activeTapZones = remember(effectiveRtl) {
        if (effectiveRtl) ReaderSettings.defaultVerticalTapZones() else ReaderSettings.defaultHorizontalTapZones()
    }

    ReadifyReaderTheme(resolvedTheme = resolvedTheme, eInkMode = settings.eInkMode) {
        val eInk = LocalEInkMode.current
        val cs = MaterialTheme.colorScheme

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .readerThemeBackground(resolvedTheme)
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
                    if (evt.type != KeyEventType.KeyDown || evt.isAltPressed) return@onPreviewKeyEvent false
                    when (evt.key) {
                        Key.Escape -> {
                            if (showMenuOverlay) showMenuOverlay = false else onBack()
                            true
                        }
                        Key.DirectionLeft -> {
                            if (effectiveRtl) goNext() else goPrev()
                            true
                        }
                        Key.DirectionRight -> {
                            if (effectiveRtl) goPrev() else goNext()
                            true
                        }
                        Key.PageDown -> {
                            goNext()
                            true
                        }
                        Key.Spacebar -> if (shouldTurnPageOnSpace(evt)) {
                            goNext()
                            true
                        } else {
                            false
                        }
                        Key.PageUp -> {
                            goPrev()
                            true
                        }
                        Key.Equals, Key.NumPadAdd -> {
                            zoomScale = (zoomScale + 0.25f).coerceIn(1f, 4f)
                            true
                        }
                        Key.Minus, Key.NumPadSubtract -> {
                            zoomScale = (zoomScale - 0.25f).coerceIn(1f, 4f)
                            if (zoomScale <= 1.02f) panOffset = Offset.Zero
                            true
                        }
                        Key.Zero, Key.NumPad0 -> {
                            zoomScale = 1f
                            panOffset = Offset.Zero
                            true
                        }
                        else -> false
                    }
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val evt = awaitPointerEvent(PointerEventPass.Initial)
                            if (evt.type == PointerEventType.Scroll && evt.keyboardModifiers.isCtrlPressed) {
                                val ch = evt.changes.firstOrNull() ?: continue
                                val dy = ch.scrollDelta.y
                                if (abs(dy) > 0.05f) {
                                    val nextZoom = (zoomScale * (if (dy < 0f) 1.15f else 0.87f)).coerceIn(1f, 4f)
                                    zoomScale = nextZoom
                                    if (nextZoom <= 1.02f) panOffset = Offset.Zero
                                    ch.consume()
                                }
                            }
                        }
                    }
                }
        ) {
            val winWidth = maxWidth
            val winHeight = maxHeight
            val isWideInspectorLayout = winWidth >= 700.dp
            val isCompactWindow = winWidth < 520.dp

            val showLoadingOverlay = rememberDelayedLoading(isLoading)
            when {
                isLoading -> {
                    if (showLoadingOverlay) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            ReadifyLoadingIndicator(label = "正在載入漫畫頁面…")
                        }
                    }
                }
                loadError != null -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(loadError.orEmpty(), color = cs.error, fontWeight = FontWeight.Medium)
                        Button(onClick = onBack, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text("返回") }
                    }
                }
                totalPages == 0 -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("找不到可顯示的圖片頁面", color = Color(resolvedTheme.textColor))
                        Button(onClick = onBack, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text("返回") }
                    }
                }
                isWebtoonStripMode -> {
                    val listState = rememberLazyListState(initialFirstVisibleItemIndex = currentPageIdx)
                    LaunchedEffect(listState.firstVisibleItemIndex) {
                        currentPageIdx = listState.firstVisibleItemIndex.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBounds()
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onDoubleTap = {
                                        if (zoomScale > 1.05f) {
                                            zoomScale = 1f
                                            panOffset = Offset.Zero
                                        } else {
                                            zoomScale = 2f
                                        }
                                    },
                                    onTap = { showMenuOverlay = !showMenuOverlay }
                                )
                            }
                            .pointerInput(zoomScale) {
                                if (zoomScale > 1.02f) {
                                    detectHorizontalDragGestures { change, dragAmount ->
                                        change.consume()
                                        val maxPanX = size.width * (zoomScale - 1f) * 0.5f
                                        panOffset = Offset(
                                            (panOffset.x + dragAmount).coerceIn(-maxPanX, maxPanX),
                                            0f
                                        )
                                    }
                                }
                            }
                    ) {
                        LazyColumn(
                            state = listState,
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(end = 10.dp)
                                .graphicsLayer {
                                    scaleX = zoomScale
                                    scaleY = zoomScale
                                    translationX = panOffset.x
                                }
                        ) {
                            itemsIndexed((0 until totalPages).toList(), key = { _, idx -> idx }) { _, pgIdx ->
                                ComicSinglePageLoader(
                                    pageIndex = pgIdx,
                                    loadBitmap = ::loadPageBitmap,
                                    textColor = Color(resolvedTheme.textColor),
                                    contentScale = ContentScale.FillWidth,
                                    modifier = Modifier.fillMaxWidth().widthIn(max = 980.dp)
                                )
                            }
                            if (nextOnlineChapter != null && onSwitchOnlineChapter != null) {
                                item {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Button(
                                            onClick = { onSwitchOnlineChapter(nextOnlineChapter) },
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                        ) {
                                            Text("前往下一話：${nextOnlineChapter.name}")
                                        }
                                    }
                                }
                            }
                        }

                        ReadifyVerticalScrollbar(
                            lazyListState = listState,
                            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp)
                        )

                        if (!showMenuOverlay) {
                            ComicCornerPagePill(
                                label = "${totalProgressPercent}%",
                                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp)
                            )
                            ComicCornerPagePill(
                                label = "${currentPageIdx + 1} / $totalPages" +
                                    if (zoomScale > 1.03f) " · ${(zoomScale * 100).roundToInt()}%" else "",
                                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 6.dp)
                            )
                        }
                    }
                }
                else -> {
                    val spread = ComicSpreadMath.spreadIndices(currentPageIdx, totalPages, isDualPage, isSpreadOffsetPlusOne)
                    val firstIdx = spread?.first ?: currentPageIdx
                    val secondIdx = spread?.second

                    LaunchedEffect(firstIdx, totalPages) {
                        for (ahead in 1..3) {
                            val candidate = firstIdx + ahead
                            if (candidate in 0 until totalPages) {
                                loadPageBitmap(candidate)
                            }
                        }
                    }

                    val isZoomed = zoomScale > 1.02f

                    InteractivePageTurnBox(
                        stateKey = "$firstIdx:$secondIdx:$isDualPage:$effectiveRtl",
                        animationMode = settings.effectiveAnimation,
                        pageBackColor = Color(resolvedTheme.pageBackColor),
                        isRtlDirection = effectiveRtl,
                        tapZones = activeTapZones,
                        isDualPage = isDualPage && secondIdx != null,
                        showSpineShadow = settings.effectiveSpineShadow,
                        spineFractionX = 0.5f,
                        gestureEnabled = !showMenuOverlay && !isZoomed,
                        enableWheelTurn = !showMenuOverlay && !isZoomed,
                        onPrevPage = ::goPrev,
                        onNextPage = ::goNext,
                        onToggleMenu = { showMenuOverlay = !showMenuOverlay },
                        onDoubleTap = {
                            if (zoomScale > 1.05f) {
                                zoomScale = 1f
                                panOffset = Offset.Zero
                            } else {
                                zoomScale = 2.2f
                            }
                        },
                        modifier = if (isZoomed) {
                            Modifier.pointerInput(isZoomed) {
                                detectTapGestures(
                                    onDoubleTap = {
                                        zoomScale = 1f
                                        panOffset = Offset.Zero
                                    },
                                    onTap = { showMenuOverlay = !showMenuOverlay }
                                )
                            }.pointerInput(isZoomed, zoomScale) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    val maxPanX = size.width * (zoomScale - 1f) * 0.5f
                                    val maxPanY = size.height * (zoomScale - 1f) * 0.5f
                                    panOffset = Offset(
                                        (panOffset.x + dragAmount.x).coerceIn(-maxPanX, maxPanX),
                                        (panOffset.y + dragAmount.y).coerceIn(-maxPanY, maxPanY)
                                    )
                                }
                            }
                        } else Modifier
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = zoomScale
                                    scaleY = zoomScale
                                    translationX = panOffset.x
                                    translationY = panOffset.y
                                }
                        ) {
                            if (!isDualPage || secondIdx == null) {
                                ComicSinglePageLoader(
                                    pageIndex = firstIdx,
                                    loadBitmap = ::loadPageBitmap,
                                    textColor = Color(resolvedTheme.textColor),
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                val leftPageIdx = if (effectiveRtl) secondIdx else firstIdx
                                val rightPageIdx = if (effectiveRtl) firstIdx else secondIdx
                                Row(modifier = Modifier.fillMaxSize()) {
                                    ComicSinglePageLoader(
                                        pageIndex = leftPageIdx,
                                        loadBitmap = ::loadPageBitmap,
                                        textColor = Color(resolvedTheme.textColor),
                                        contentScale = ContentScale.Fit,
                                        alignment = Alignment.CenterEnd,
                                        modifier = Modifier.weight(1f).fillMaxHeight()
                                    )
                                    ComicSinglePageLoader(
                                        pageIndex = rightPageIdx,
                                        loadBitmap = ::loadPageBitmap,
                                        textColor = Color(resolvedTheme.textColor),
                                        contentScale = ContentScale.Fit,
                                        alignment = Alignment.CenterStart,
                                        modifier = Modifier.weight(1f).fillMaxHeight()
                                    )
                                }
                                SpineShadowOverlay(
                                    showSpineShadow = settings.effectiveSpineShadow,
                                    eInkMode = settings.eInkMode,
                                    backgroundColor = bgColor
                                )
                            }
                        }

                        // Hide corner page pill when showMenuOverlay is open!
                        if (!showMenuOverlay) {
                            ComicCornerPagePill(
                                label = "${totalProgressPercent}%",
                                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)
                            )
                            val pageBadge = if (isDualPage && secondIdx != null) {
                                "${firstIdx + 1}-${secondIdx + 1} / $totalPages"
                            } else {
                                "${firstIdx + 1} / $totalPages"
                            }
                            ComicCornerPagePill(
                                label = pageBadge + if (zoomScale > 1.03f) " · ${(zoomScale * 100).roundToInt()}%" else "",
                                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)
                            )
                        }
                    }
                }
            }

            // Subtle Top-Edge Mouse Hover Affordance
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
                            Text("返回", fontSize = 12.sp)
                        }
                        VerticalDivider(modifier = Modifier.height(14.dp))
                        TextButton(
                            onClick = { showMenuOverlay = true },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(28.dp).pointerHoverIcon(PointerIcon.Hand)
                        ) {
                            Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("漫畫閱讀選單", fontSize = 12.sp)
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
                            Text("返回", fontSize = 12.sp)
                        }
                        VerticalDivider(modifier = Modifier.height(14.dp))
                        TextButton(
                            onClick = { showMenuOverlay = true },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(28.dp).pointerHoverIcon(PointerIcon.Hand)
                        ) {
                            Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("漫畫閱讀選單", fontSize = 12.sp)
                        }
                    }
                }
            }

            // ---------------- Theme-Harmonized HUD & Live Inspector Overlay ----------------
            if (showMenuOverlay) {
                val isRtlSlider = effectiveRtl && !isWebtoonStripMode
                val isZoomedOverlay = zoomScale > 1.02f

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(activeTapZones, isWebtoonStripMode, isZoomedOverlay) {
                            detectTapGestures { pos ->
                                showMenuOverlay = false
                                if (!isWebtoonStripMode && !isZoomedOverlay) {
                                    val w = size.width.coerceAtLeast(1)
                                    val h = size.height.coerceAtLeast(1)
                                    val col = ((pos.x / w) * 3f).toInt().coerceIn(0, 2)
                                    val row = ((pos.y / h) * 3f).toInt().coerceIn(0, 2)
                                    when (activeTapZones.getOrElse(row * 3 + col) { TapAction.TOGGLE_MENU }) {
                                        TapAction.PREV_PAGE -> goPrev()
                                        TapAction.NEXT_PAGE -> goNext()
                                        TapAction.TOGGLE_MENU -> Unit
                                    }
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
                    // Top HUD Header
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
                                        tooltip = "返回 (Esc)",
                                        onClick = onBack,
                                        size = 36.dp
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                                    }
                                    Spacer(Modifier.width(6.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            titleText,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = if (isCompactWindow) 14.sp else 16.sp,
                                            color = cs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            subtitleText,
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
                                            label = { Text("檢視設定", fontSize = 12.sp) },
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
                                    if (onlineInput != null && onSwitchOnlineChapter != null && onlineInput.work.chapters.isNotEmpty()) {
                                        OutlinedButton(
                                            onClick = { showOnlineChapterDialog = true },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            border = BorderStroke(1.dp, if (eInk) Color.Black else cs.outlineVariant),
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                        ) {
                                            Icon(Icons.AutoMirrored.Filled.FormatListBulleted, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("章節 (${onlineInput.work.chapters.size})", fontSize = 12.sp)
                                        }
                                    }

                                    FilterChip(
                                        selected = isWebtoonStripMode,
                                        onClick = {
                                            isWebtoonStripMode = !isWebtoonStripMode
                                            zoomScale = 1f
                                            panOffset = Offset.Zero
                                        },
                                        label = { Text(if (isWebtoonStripMode) "條漫捲動中" else "條漫捲動", fontSize = 12.sp) },
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    )

                                    OutlinedButton(
                                        onClick = {
                                            zoomScale = (zoomScale - 0.25f).coerceIn(1f, 4f)
                                            if (zoomScale <= 1.02f) panOffset = Offset.Zero
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        border = BorderStroke(1.dp, if (eInk) Color.Black else cs.outlineVariant),
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    ) { Text("縮放 -", fontSize = 12.sp) }

                                    OutlinedButton(
                                        onClick = {
                                            zoomScale = 1f
                                            panOffset = Offset.Zero
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        border = BorderStroke(1.dp, if (eInk) Color.Black else cs.outlineVariant),
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    ) { Text("${(zoomScale * 100).roundToInt()}%", fontSize = 12.sp) }

                                    OutlinedButton(
                                        onClick = { zoomScale = (zoomScale + 0.25f).coerceIn(1f, 4f) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        border = BorderStroke(1.dp, if (eInk) Color.Black else cs.outlineVariant),
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    ) { Text("縮放 +", fontSize = 12.sp) }

                                    if (isPdf && onSwitchPdfToReflow != null) {
                                        OutlinedButton(
                                            onClick = onSwitchPdfToReflow,
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            border = BorderStroke(1.dp, if (eInk) Color.Black else cs.outlineVariant),
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                        ) { Text("PDF 文字重排", fontSize = 12.sp) }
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

                    // Body: Wide Split (Floating Bottom Scrubber Dock + Right Inspector) vs Compact Bottom Sheet
                    if (isWideInspectorLayout) {
                        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                Surface(
                                    shape = RoundedCornerShape(if (eInk) 8.dp else 18.dp),
                                    color = if (eInk) Color.White else cs.surface,
                                    tonalElevation = if (eInk) 0.dp else 6.dp,
                                    shadowElevation = if (eInk) 0.dp else 10.dp,
                                    border = BorderStroke(
                                        width = if (eInk) 1.5.dp else 1.dp,
                                        color = if (eInk) Color.Black else cs.outlineVariant
                                    ),
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(16.dp)
                                        .widthIn(max = 660.dp)
                                        .fillMaxWidth()
                                        .pointerInput(Unit) { detectTapGestures { /* consume taps inside dock */ } }
                                ) {
                                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                                        ComicProgressScrubberContent(
                                            currentPageIdx = currentPageIdx,
                                            totalPages = totalPages.coerceAtLeast(1),
                                            totalProgressPercent = totalProgressPercent,
                                            isDualPage = isDualPage,
                                            isSpreadOffsetPlusOne = isSpreadOffsetPlusOne,
                                            isRtlSlider = isRtlSlider,
                                            prevOnlineChapter = prevOnlineChapter,
                                            nextOnlineChapter = nextOnlineChapter,
                                            onSwitchOnlineChapter = onSwitchOnlineChapter,
                                            onScrubPage = { raw ->
                                                currentPageIdx = if (isWebtoonStripMode) {
                                                    raw
                                                } else {
                                                    ComicSpreadMath.alignIndex(raw, totalPages.coerceAtLeast(1), isDualPage, isSpreadOffsetPlusOne)
                                                }
                                            },
                                            onToggleSpreadOffset = ::toggleSpreadOffset
                                        )
                                    }
                                }
                            }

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
                                        ComicInspectorContent(
                                            settings = settings,
                                            layersState = settingsLayers,
                                            isPdf = isPdf,
                                            isWebtoonStripMode = isWebtoonStripMode,
                                            zoomScale = zoomScale,
                                            sessionDimLevel = sessionDimLevel,
                                            onSessionDimChange = { sessionDimLevel = it },
                                            onToggleWebtoon = {
                                                isWebtoonStripMode = !isWebtoonStripMode
                                                zoomScale = 1f
                                                panOffset = Offset.Zero
                                            },
                                            onZoomChange = { nextZ ->
                                                zoomScale = nextZ
                                                if (nextZ <= 1.02f) panOffset = Offset.Zero
                                            },
                                            onUpdateSettings = onUpdateSettings,
                                            onResetDefaults = {
                                                zoomScale = 1f
                                                panOffset = Offset.Zero
                                                isWebtoonStripMode = false
                                                onUpdateSettings(
                                                    settings.copy(
                                                        dualPageMode = DualPageMode.AUTO,
                                                        comicRtl = true,
                                                        showSpineShadow = true,
                                                        pdfAutoCrop = false,
                                                        pdfNightInvert = false
                                                    )
                                                )
                                                snackMessage = "已重設漫畫與頁面預設值"
                                            },
                                            modifier = Modifier.weight(1f).fillMaxHeight()
                                        )
                                    }
                                }
                            }
                        }
                    } else {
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
                                .heightIn(max = (winHeight * 0.62f).coerceAtLeast(210.dp))
                                .pointerInput(Unit) { detectTapGestures { /* consume taps inside sheet */ } }
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 12.dp)) {
                                    ComicProgressScrubberContent(
                                        currentPageIdx = currentPageIdx,
                                        totalPages = totalPages.coerceAtLeast(1),
                                        totalProgressPercent = totalProgressPercent,
                                        isDualPage = isDualPage,
                                        isSpreadOffsetPlusOne = isSpreadOffsetPlusOne,
                                        isRtlSlider = isRtlSlider,
                                        prevOnlineChapter = prevOnlineChapter,
                                        nextOnlineChapter = nextOnlineChapter,
                                        onSwitchOnlineChapter = onSwitchOnlineChapter,
                                        onScrubPage = { raw ->
                                            currentPageIdx = if (isWebtoonStripMode) {
                                                raw
                                            } else {
                                                ComicSpreadMath.alignIndex(raw, totalPages.coerceAtLeast(1), isDualPage, isSpreadOffsetPlusOne)
                                            }
                                        },
                                        onToggleSpreadOffset = ::toggleSpreadOffset
                                    )
                                }
                                HorizontalDivider(color = if (eInk) Color.Black else cs.outlineVariant)
                                ComicInspectorContent(
                                    settings = settings,
                                    layersState = settingsLayers,
                                    isPdf = isPdf,
                                    isWebtoonStripMode = isWebtoonStripMode,
                                    zoomScale = zoomScale,
                                    sessionDimLevel = sessionDimLevel,
                                    onSessionDimChange = { sessionDimLevel = it },
                                    onToggleWebtoon = {
                                        isWebtoonStripMode = !isWebtoonStripMode
                                        zoomScale = 1f
                                        panOffset = Offset.Zero
                                    },
                                    onZoomChange = { nextZ ->
                                        zoomScale = nextZ
                                        if (nextZ <= 1.02f) panOffset = Offset.Zero
                                    },
                                    onUpdateSettings = onUpdateSettings,
                                    onResetDefaults = {
                                        zoomScale = 1f
                                        panOffset = Offset.Zero
                                        isWebtoonStripMode = false
                                        onUpdateSettings(
                                            settings.copy(
                                                dualPageMode = DualPageMode.AUTO,
                                                comicRtl = true,
                                                showSpineShadow = true,
                                                pdfAutoCrop = false,
                                                pdfNightInvert = false
                                            )
                                        )
                                        snackMessage = "已重設漫畫與頁面預設值"
                                    },
                                    modifier = Modifier.weight(1f, fill = false).fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }

            snackMessage?.let { msg ->
                LaunchedEffect(msg) {
                    delay(2000)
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

        // Quick Chapter Picker Dialog when reading an OnlineChapter
        if (showOnlineChapterDialog && onlineInput != null && onSwitchOnlineChapter != null) {
            var chQuery by remember { mutableStateOf("") }
            val allChapters = onlineInput.work.chapters
            val filteredChs = remember(allChapters, chQuery) {
                val q = chQuery.trim().lowercase()
                if (q.isEmpty()) allChapters else allChapters.filter { it.name.lowercase().contains(q) }
            }
            val activeIdx = remember(allChapters, onlineInput.chapter.url) {
                allChapters.indexOfFirst { it.url == onlineInput.chapter.url }.coerceAtLeast(0)
            }
            val chListState = rememberLazyListState(
                initialFirstVisibleItemIndex = (activeIdx - 2).coerceAtLeast(0)
            )
            LaunchedEffect(Unit) {
                if (allChapters.isNotEmpty()) {
                    runCatching { chListState.scrollToItem((activeIdx - 2).coerceAtLeast(0)) }
                }
            }

            ResponsiveModalDialog(
                title = "快速切換話數（共 ${allChapters.size} 話）",
                onDismissRequest = { showOnlineChapterDialog = false },
                scrollableBody = false,
                buttons = {
                    TextButton(onClick = { showOnlineChapterDialog = false }) { Text("關閉") }
                }
            ) {
                if (allChapters.size > 6) {
                    OutlinedTextField(
                        value = chQuery,
                        onValueChange = { chQuery = it },
                        placeholder = { Text("搜尋話數名稱…", fontSize = 13.sp) },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(17.dp)) },
                        trailingIcon = if (chQuery.isNotEmpty()) {
                            {
                                IconButton(onClick = { chQuery = "" }, modifier = Modifier.size(26.dp)) {
                                    Icon(Icons.Default.Clear, contentDescription = "清除", modifier = Modifier.size(15.dp))
                                }
                            }
                        } else null,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = LocalTextStyle.current.copy(fontSize = 13.sp)
                    )
                }
                Box(modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    LazyColumn(
                        state = chListState,
                        modifier = Modifier.fillMaxWidth().padding(end = 10.dp)
                    ) {
                        items(filteredChs, key = { it.url }) { ch ->
                            val isCurrent = ch.url == onlineInput.chapter.url
                            val prog = onlineInput.work.chapterProgress[ch.url]
                            val isRead = prog?.read == true
                            ListItem(
                                headlineContent = {
                                    Text(
                                        ch.name,
                                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                        color = when {
                                            isCurrent -> cs.primary
                                            isRead -> cs.onSurfaceVariant
                                            else -> cs.onSurface
                                        },
                                        fontSize = 13.sp
                                    )
                                },
                                trailingContent = {
                                    when {
                                        isCurrent -> {
                                            Surface(
                                                color = if (eInk) Color(0xFFEDEDED) else cs.primaryContainer,
                                                border = if (eInk) BorderStroke(1.dp, Color.Black) else null,
                                                shape = RoundedCornerShape(4.dp)
                                            ) {
                                                Text(
                                                    "目前閱讀",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = cs.onPrimaryContainer,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                        isRead -> {
                                            Text("✓ 已讀", fontSize = 11.sp, color = cs.onSurfaceVariant)
                                        }
                                        prog != null && prog.lastPageRead > 0 -> {
                                            Text("第 ${prog.lastPageRead + 1} 頁", fontSize = 11.sp, color = cs.primary)
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable {
                                        showOnlineChapterDialog = false
                                        showMenuOverlay = false
                                        if (!isCurrent) onSwitchOnlineChapter(ch)
                                    }
                            )
                        }
                    }
                    ReadifyVerticalScrollbar(
                        lazyListState = chListState,
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight()
                    )
                }
            }
        }
    }
}

// ---------------- Comic HUD & Inspector Subcomponents ----------------

@Composable
private fun ComicCornerPagePill(
    label: String,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkMode.current
    Surface(
        color = if (eInk) Color.White else Color.Black.copy(alpha = 0.62f),
        border = if (eInk) BorderStroke(1.25.dp, Color.Black) else null,
        shape = RoundedCornerShape(if (eInk) 4.dp else 8.dp),
        modifier = modifier
    ) {
        Text(
            text = label,
            color = if (eInk) Color.Black else Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ComicProgressScrubberContent(
    currentPageIdx: Int,
    totalPages: Int,
    totalProgressPercent: Int,
    isDualPage: Boolean,
    isSpreadOffsetPlusOne: Boolean,
    isRtlSlider: Boolean,
    prevOnlineChapter: OnlineChapterRecord?,
    nextOnlineChapter: OnlineChapterRecord?,
    onSwitchOnlineChapter: ((OnlineChapterRecord) -> Unit)?,
    onScrubPage: (Int) -> Unit,
    onToggleSpreadOffset: () -> Unit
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
                Text("← 日漫進度", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
            CompositionLocalProvider(
                LocalLayoutDirection provides if (isRtlSlider) LayoutDirection.Rtl else LayoutDirection.Ltr
            ) {
                Slider(
                    value = currentPageIdx.toFloat(),
                    onValueChange = { v ->
                        onScrubPage(v.roundToInt().coerceIn(0, (totalPages - 1).coerceAtLeast(0)))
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
                    "${currentPageIdx + 1} / $totalPages",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        Box(modifier = Modifier.fillMaxWidth().heightIn(min = 28.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.align(Alignment.CenterStart)
            ) {
                if (onSwitchOnlineChapter != null) {
                    OutlinedButton(
                        enabled = prevOnlineChapter != null,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 3.dp),
                        border = BorderStroke(1.dp, if (eInk) Color.Black else cs.outlineVariant),
                        onClick = { prevOnlineChapter?.let(onSwitchOnlineChapter) },
                        modifier = Modifier.height(30.dp)
                    ) { Text("上一話", fontSize = 12.sp) }
                }
            }

            Text(
                text = "${totalProgressPercent}%",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                modifier = Modifier.align(Alignment.Center)
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.align(Alignment.CenterEnd)
            ) {
                if (isDualPage && totalPages > 1) {
                    FilterChip(
                        selected = isSpreadOffsetPlusOne,
                        onClick = onToggleSpreadOffset,
                        label = { Text(if (isSpreadOffsetPlusOne) "原排列" else "加一", fontSize = 12.sp) },
                        modifier = Modifier.height(30.dp)
                    )
                }
                if (onSwitchOnlineChapter != null) {
                    OutlinedButton(
                        enabled = nextOnlineChapter != null,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 3.dp),
                        border = BorderStroke(1.dp, if (eInk) Color.Black else cs.outlineVariant),
                        onClick = { nextOnlineChapter?.let(onSwitchOnlineChapter) },
                        modifier = Modifier.height(30.dp)
                    ) { Text("下一話", fontSize = 12.sp) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ComicInspectorContent(
    settings: ReaderSettings,
    layersState: ReaderSettingsLayersState,
    isPdf: Boolean,
    isWebtoonStripMode: Boolean,
    zoomScale: Float,
    sessionDimLevel: Float = 1f,
    onSessionDimChange: (Float) -> Unit = {},
    onToggleWebtoon: () -> Unit,
    onZoomChange: (Float) -> Unit,
    onUpdateSettings: (ReaderSettings) -> Unit,
    onResetDefaults: () -> Unit,
    modifier: Modifier = Modifier
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme

    val renderItem: @Composable (ComicPanelItem) -> Unit = { item ->
        when (item) {
            ComicPanelItem.DIMMING -> SettingStepperSliderRow(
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

            ComicPanelItem.THEME_SWATCHES -> ReaderThemeSwatchSelector(
                settings = settings,
                onUpdateSettings = onUpdateSettings
            )

            ComicPanelItem.ZOOM -> SettingStepperSliderRow(
                label = "畫面縮放比例",
                valueText = "${(zoomScale * 100).roundToInt()}%",
                value = zoomScale,
                valueRange = 1f..4f,
                stepDelta = 0.25f,
                onValueChange = onZoomChange,
                trailingHeader = {
                    if (zoomScale > 1.02f) {
                        TextButton(
                            onClick = { onZoomChange(1f) },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier.height(24.dp).pointerHoverIcon(PointerIcon.Hand)
                        ) { Text("100%", fontSize = 11.sp) }
                    }
                }
            )

            ComicPanelItem.PAGE_MODE_AND_STRIP -> SettingChipSection("分頁模式") {
                DualPageMode.entries.forEach { dm ->
                    ReaderLayerFilterChip(
                        selected = !isWebtoonStripMode && settings.dualPageMode == dm,
                        onClick = {
                            if (isWebtoonStripMode) onToggleWebtoon()
                            onUpdateSettings(settings.copy(dualPageMode = dm))
                        },
                        label = { Text(dm.label, fontSize = 12.sp) },
                        eInkMode = eInk,
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                    )
                }
                ReaderLayerFilterChip(
                    selected = isWebtoonStripMode,
                    onClick = onToggleWebtoon,
                    label = { Text("條漫捲動", fontSize = 12.sp) },
                    eInkMode = eInk,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                )
            }

            ComicPanelItem.COMIC_DIRECTION -> SettingChipSection("翻頁方向") {
                ReaderLayerFilterChip(
                    selected = settings.comicRtl,
                    onClick = { onUpdateSettings(settings.copy(comicRtl = true)) },
                    label = { Text("右翻左（日漫）", fontSize = 12.sp) },
                    eInkMode = eInk,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                )
                ReaderLayerFilterChip(
                    selected = !settings.comicRtl,
                    onClick = { onUpdateSettings(settings.copy(comicRtl = false)) },
                    label = { Text("左翻右", fontSize = 12.sp) },
                    eInkMode = eInk,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                )
            }

            ComicPanelItem.PAGE_TURN_AND_SPINE -> SettingChipSection("翻頁動畫與書脊") {
                PageTurnAnimation.entries.forEach { anim ->
                    ReaderLayerFilterChip(
                        selected = settings.pageTurnAnimation == anim,
                        onClick = { onUpdateSettings(settings.copy(pageTurnAnimation = anim)) },
                        label = { Text(anim.label, fontSize = 12.sp) },
                        eInkMode = eInk,
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                    )
                }
                ReaderLayerFilterChip(
                    selected = settings.showSpineShadow,
                    onClick = { onUpdateSettings(settings.copy(showSpineShadow = !settings.showSpineShadow)) },
                    label = { Text("書脊陰影", fontSize = 12.sp) },
                    eInkMode = eInk,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                )
            }

            ComicPanelItem.PDF_ENHANCEMENTS -> SettingChipSection("PDF 檢視增強") {
                ReaderLayerFilterChip(
                    selected = settings.pdfAutoCrop,
                    onClick = { onUpdateSettings(settings.copy(pdfAutoCrop = !settings.pdfAutoCrop)) },
                    label = { Text("自動裁切白邊", fontSize = 12.sp) },
                    eInkMode = eInk,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                )
                ReaderLayerFilterChip(
                    selected = settings.pdfNightInvert,
                    onClick = { onUpdateSettings(settings.copy(pdfNightInvert = !settings.pdfNightInvert)) },
                    label = { Text("PDF 夜間反相", fontSize = 12.sp) },
                    eInkMode = eInk,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                )
            }

            ComicPanelItem.RESET -> OutlinedButton(
                onClick = onResetDefaults,
                border = BorderStroke(if (eInk) 1.25.dp else 1.dp, if (eInk) Color.Black else cs.outlineVariant),
                modifier = Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand)
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("重設預設值", fontSize = 12.sp)
            }
        }
    }

    ReaderSettingsLayers(
        state = layersState,
        modifier = modifier,
        quickLayer = {
            ComicPanelItem.visible(quick = true, eInk = eInk, isPdf = isPdf, isStripMode = isWebtoonStripMode)
                .forEach { renderItem(it) }
        },
        fullLayer = {
            ComicPanelItem.visible(quick = false, eInk = eInk, isPdf = isPdf, isStripMode = isWebtoonStripMode)
                .forEach { renderItem(it) }
        }
    )
}

@Composable
private fun ComicSinglePageLoader(
    pageIndex: Int,
    loadBitmap: suspend (Int) -> ImageBitmap?,
    textColor: Color,
    contentScale: ContentScale,
    alignment: Alignment = Alignment.Center,
    modifier: Modifier = Modifier
) {
    var bitmap by remember(pageIndex) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(pageIndex) { mutableStateOf(false) }
    var retryTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(pageIndex, retryTick) {
        failed = false
        val loaded = loadBitmap(pageIndex)
        if (loaded != null) {
            bitmap = loaded
        } else {
            failed = true
        }
    }

    Box(
        modifier = modifier.defaultMinSize(minHeight = 200.dp),
        contentAlignment = alignment
    ) {
        val current = bitmap
        when {
            current != null -> {
                Image(
                    bitmap = current,
                    contentDescription = "第 ${pageIndex + 1} 頁",
                    contentScale = contentScale,
                    alignment = alignment,
                    modifier = Modifier.fillMaxSize()
                )
            }
            failed -> {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("第 ${pageIndex + 1} 頁載入失敗", color = textColor, fontSize = 13.sp)
                    OutlinedButton(
                        onClick = { retryTick++ },
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                    ) { Text("重試") }
                }
            }
            else -> {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ReadifyLoadingIndicator(label = "第 ${pageIndex + 1} 頁")
                }
            }
        }
    }
}
