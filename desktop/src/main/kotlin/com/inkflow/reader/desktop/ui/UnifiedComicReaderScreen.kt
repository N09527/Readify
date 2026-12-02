package com.inkflow.reader.desktop.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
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
    onBack: () -> Unit
) {
    val density = LocalDensity.current.density
    val systemDark = isSystemInDarkTheme()
    val focusRequester = remember { FocusRequester() }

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
    var isWebtoonStripMode by remember { mutableStateOf(false) }

    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }

    var showMenuOverlay by remember { mutableStateOf(false) }
    var snackMessage by remember { mutableStateOf<String?>(null) }

    val isPdf = (input as? ComicFeedInput.LocalBook)?.book?.format == BookFormat.PDF
    val effectiveRtl = if (isPdf) false else settings.comicRtl

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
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
                    currentPageIdx = input.book.lastPageIndex.coerceIn(0, (src.pageCount - 1).coerceAtLeast(0))
                }.onFailure {
                    loadError = "開啟檔案失敗：${it.message}"
                }
            }
            is ComicFeedInput.OnlineChapter -> {
                val res = ExtensionManager.getInstance().fetchChapterPages(input.work.sourceId, input.chapter)
                res.onSuccess { list ->
                    onlinePages = list
                    totalPages = list.size
                    currentPageIdx = input.initialPage.coerceIn(0, (list.size - 1).coerceAtLeast(0))
                }.onFailure {
                    loadError = "載入章節頁面失敗：${it.message}"
                }
            }
        }
        isLoading = false
    }

    val isDualPage = remember(viewportSize, density, settings.dualPageMode, isWebtoonStripMode) {
        if (isWebtoonStripMode || viewportSize.width <= 0 || viewportSize.height <= 0) false
        else ReaderLayoutMetrics.computeDualPage(viewportSize.width, viewportSize.height, density, settings.dualPageMode)
    }

    fun reportProgress(newIdx: Int) {
        if (totalPages <= 0) return
        val clamped = newIdx.coerceIn(0, totalPages - 1)
        val viewedEnd = if (isDualPage) (clamped + 2).coerceAtMost(totalPages) else (clamped + 1).coerceAtMost(totalPages)
        val frac = (viewedEnd.toFloat() / totalPages.toFloat()).coerceIn(0f, 1f)
        when (input) {
            is ComicFeedInput.LocalBook -> onSaveLocalProgress(clamped, frac)
            is ComicFeedInput.OnlineChapter -> onSaveOnlineProgress(input.work.workKey, input.chapter.url, clamped, totalPages)
        }
    }

    LaunchedEffect(currentPageIdx, totalPages, isDualPage) {
        if (!isLoading && totalPages > 0) {
            reportProgress(currentPageIdx)
        }
    }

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
        val next = ComicSpreadMath.nextStartIndex(currentPageIdx, totalPages, isDualPage)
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
        val prev = ComicSpreadMath.prevStartIndex(currentPageIdx, totalPages, isDualPage)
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

    fun shiftSingle(delta: Int) {
        if (totalPages <= 0) return
        currentPageIdx = ComicSpreadMath.shiftSinglePage(currentPageIdx, totalPages, delta)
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

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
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
                    Key.DirectionLeft -> {
                        if (effectiveRtl) goNext() else goPrev()
                        true
                    }
                    Key.DirectionRight -> {
                        if (effectiveRtl) goPrev() else goNext()
                        true
                    }
                    Key.PageDown, Key.Spacebar -> {
                        goNext()
                        true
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
        val winHeight = maxHeight
        val isCompactWindow = maxWidth < 520.dp

        when {
            isLoading -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator()
                    Text("正在載入漫畫頁面…", color = Color(resolvedTheme.textColor))
                }
            }
            loadError != null -> {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(loadError.orEmpty(), color = MaterialTheme.colorScheme.error)
                    Button(onClick = onBack) { Text("返回") }
                }
            }
            totalPages == 0 -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("找不到可顯示的圖片頁面", color = Color(resolvedTheme.textColor))
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = onBack) { Text("返回") }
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
                        .graphicsLayer {
                            scaleX = zoomScale
                            scaleY = zoomScale
                            translationX = panOffset.x
                        }
                ) {
                    LazyColumn(
                        state = listState,
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxSize()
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
                                    Button(onClick = { onSwitchOnlineChapter(nextOnlineChapter) }) {
                                        Text("前往下一話：${nextOnlineChapter.name}")
                                    }
                                }
                            }
                        }
                    }
                }
            }
            else -> {
                val spread = ComicSpreadMath.spreadIndices(currentPageIdx, totalPages, isDualPage)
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

                    val pageBadge = if (isDualPage && secondIdx != null) {
                        "${firstIdx + 1}-${secondIdx + 1} / $totalPages"
                    } else {
                        "${firstIdx + 1} / $totalPages"
                    }
                    Surface(
                        color = Color.Black.copy(alpha = 0.52f),
                        shape = RoundedCornerShape(topStart = 8.dp),
                        modifier = Modifier.align(Alignment.BottomEnd)
                    ) {
                        Text(
                            text = pageBadge + if (zoomScale > 1.03f) " · ${(zoomScale * 100).roundToInt()}%" else "",
                            color = Color.White,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        // Responsive Top & Bottom Controls Overlay (Wraps & scrolls cleanly down to 280dp width!)
        if (showMenuOverlay) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null
                    ) { showMenuOverlay = false }
            ) {
                Surface(
                    tonalElevation = 6.dp,
                    shadowElevation = 6.dp,
                    modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter).clickable(enabled = false) {}
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                            }
                            Spacer(Modifier.width(4.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    titleText,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = if (isCompactWindow) 14.sp else 16.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    subtitleText,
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
                                onClick = {
                                    zoomScale = (zoomScale - 0.25f).coerceIn(1f, 4f)
                                    if (zoomScale <= 1.02f) panOffset = Offset.Zero
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) { Text("縮放 -", fontSize = 12.sp) }

                            OutlinedButton(
                                onClick = {
                                    zoomScale = 1f
                                    panOffset = Offset.Zero
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) { Text("${(zoomScale * 100).roundToInt()}%", fontSize = 12.sp) }

                            OutlinedButton(
                                onClick = { zoomScale = (zoomScale + 0.25f).coerceIn(1f, 4f) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) { Text("縮放 +", fontSize = 12.sp) }

                            FilterChip(
                                selected = isWebtoonStripMode,
                                onClick = {
                                    isWebtoonStripMode = !isWebtoonStripMode
                                    zoomScale = 1f
                                    panOffset = Offset.Zero
                                },
                                label = { Text(if (isWebtoonStripMode) "條漫捲動中" else "條漫捲動", fontSize = 12.sp) }
                            )

                            if (isPdf && onSwitchPdfToReflow != null) {
                                OutlinedButton(
                                    onClick = onSwitchPdfToReflow,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) { Text("PDF 文字重排", fontSize = 12.sp) }
                            }
                        }
                    }
                }

                Surface(
                    tonalElevation = 8.dp,
                    shadowElevation = 10.dp,
                    shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = (winHeight * 0.58f).coerceAtLeast(200.dp))
                        .align(Alignment.BottomCenter)
                        .clickable(enabled = false) {}
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = if (isCompactWindow) 12.dp else 20.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Full-width Page Slider
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Slider(
                                value = currentPageIdx.toFloat(),
                                onValueChange = { v ->
                                    currentPageIdx = v.roundToInt().coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                                },
                                valueRange = 0f..(totalPages - 1).coerceAtLeast(1).toFloat(),
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                "${currentPageIdx + 1}/${totalPages.coerceAtLeast(1)}",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }

                        // Chapter & Spread Shift Action Row (Wraps cleanly!)
                        if (onSwitchOnlineChapter != null || isDualPage) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (onSwitchOnlineChapter != null) {
                                    OutlinedButton(
                                        enabled = prevOnlineChapter != null,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        onClick = { prevOnlineChapter?.let(onSwitchOnlineChapter) }
                                    ) { Text("上一話", fontSize = 12.sp) }
                                }
                                if (isDualPage) {
                                    OutlinedButton(
                                        enabled = currentPageIdx > 0,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        onClick = { shiftSingle(-1) }
                                    ) { Text("跨頁-1頁", fontSize = 12.sp) }
                                    OutlinedButton(
                                        enabled = currentPageIdx + 1 < totalPages,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        onClick = { shiftSingle(+1) }
                                    ) { Text("跨頁+1頁", fontSize = 12.sp) }
                                }
                                if (onSwitchOnlineChapter != null) {
                                    OutlinedButton(
                                        enabled = nextOnlineChapter != null,
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        onClick = { nextOnlineChapter?.let(onSwitchOnlineChapter) }
                                    ) { Text("下一話", fontSize = 12.sp) }
                                }
                            }
                        }

                        HorizontalDivider()

                        // Scrollable Settings Body
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SettingChipSection("分頁與翻頁方向") {
                                DualPageMode.entries.forEach { dm ->
                                    FilterChip(
                                        selected = settings.dualPageMode == dm,
                                        onClick = { onUpdateSettings(settings.copy(dualPageMode = dm)) },
                                        label = { Text(dm.label, fontSize = 12.sp) }
                                    )
                                }
                                if (!isPdf) {
                                    FilterChip(
                                        selected = settings.comicRtl,
                                        onClick = { onUpdateSettings(settings.copy(comicRtl = true)) },
                                        label = { Text("右翻左（日漫）", fontSize = 12.sp) }
                                    )
                                    FilterChip(
                                        selected = !settings.comicRtl,
                                        onClick = { onUpdateSettings(settings.copy(comicRtl = false)) },
                                        label = { Text("左翻右", fontSize = 12.sp) }
                                    )
                                }
                            }

                            SettingChipSection("翻頁動畫與書脊") {
                                PageTurnAnimation.entries.forEach { anim ->
                                    FilterChip(
                                        selected = settings.pageTurnAnimation == anim,
                                        onClick = { onUpdateSettings(settings.copy(pageTurnAnimation = anim)) },
                                        label = { Text(anim.label, fontSize = 12.sp) }
                                    )
                                }
                                FilterChip(
                                    selected = settings.showSpineShadow,
                                    onClick = { onUpdateSettings(settings.copy(showSpineShadow = !settings.showSpineShadow)) },
                                    label = { Text("書脊陰影", fontSize = 12.sp) }
                                )
                            }

                            SettingChipSection(if (isPdf) "閱讀主題與 PDF 選項" else "閱讀主題") {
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
                                if (isPdf) {
                                    FilterChip(
                                        selected = settings.pdfAutoCrop,
                                        onClick = { onUpdateSettings(settings.copy(pdfAutoCrop = !settings.pdfAutoCrop)) },
                                        label = { Text("自動裁切白邊", fontSize = 12.sp) }
                                    )
                                    FilterChip(
                                        selected = settings.pdfNightInvert,
                                        onClick = { onUpdateSettings(settings.copy(pdfNightInvert = !settings.pdfNightInvert)) },
                                        label = { Text("PDF 夜間反相", fontSize = 12.sp) }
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
                kotlinx.coroutines.delay(2000)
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

    Box(modifier = modifier, contentAlignment = alignment) {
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
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("第 ${pageIndex + 1} 頁載入失敗", color = textColor, fontSize = 13.sp)
                    OutlinedButton(onClick = { retryTick++ }) { Text("重試") }
                }
            }
            else -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                    Text("第 ${pageIndex + 1} 頁", color = textColor.copy(alpha = 0.7f), fontSize = 12.sp)
                }
            }
        }
    }
}
