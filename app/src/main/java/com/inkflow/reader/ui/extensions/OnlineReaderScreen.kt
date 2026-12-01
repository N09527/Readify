package com.inkflow.reader.ui.extensions

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.engine.VisualPageCanvasView
import com.inkflow.reader.engine.VisualSpreadBitmaps
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.extensions.OnlineChapterRecord
import com.inkflow.reader.extensions.OnlineLibraryRepository
import com.inkflow.reader.extensions.OnlineWorkRecord
import com.inkflow.reader.model.ComicSpreadMath
import com.inkflow.reader.model.DualPageMode
import com.inkflow.reader.model.PageTurnAnimation
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.ui.ComicReaderSettingsSheet
import com.inkflow.reader.ui.ComicTapZoneDialog
import com.inkflow.reader.ui.ReaderVolumeController
import com.inkflow.reader.ui.VisualBottomButton
import com.inkflow.reader.ui.VisualQuickChip
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.Page
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnlineReaderScreen(
    work: OnlineWorkRecord,
    initialChapter: OnlineChapterRecord,
    appRepository: AppRepository,
    extensionManager: ExtensionManager,
    onlineRepository: OnlineLibraryRepository,
    settings: ReaderSettings,
    volumeController: ReaderVolumeController,
    onSettingsChange: (ReaderSettings) -> Unit,
    onExitReader: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var currentWork by remember(work.workKey) { mutableStateOf(work) }
    var currentChapter by remember(initialChapter.url) { mutableStateOf(initialChapter) }

    var pages by remember { mutableStateOf<List<Page>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showMenu by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showTapZoneDialog by remember { mutableStateOf(false) }
    var isVerticalScrollMode by remember { mutableStateOf(false) }
    var currentPageIndex by remember { mutableIntStateOf(0) }
    var toastMessage by remember { mutableStateOf<String?>(null) }

    var viewportW by remember { mutableIntStateOf(0) }
    var viewportH by remember { mutableIntStateOf(0) }
    var isDualPage by remember { mutableStateOf(false) }
    var bitmapCache by remember { mutableStateOf<Map<Int, Bitmap>>(emptyMap()) }
    var canvasViewRef by remember { mutableStateOf<VisualPageCanvasView?>(null) }

    val verticalListState = rememberLazyListState()

    val source: CatalogueSource? = remember(currentWork.sourceId) {
        extensionManager.findSourceById(currentWork.sourceId)
    }

    // Chapters in Tachiyomi are ordered newest-first: previous story chapter is idx + 1, next story chapter is idx - 1
    val chapterPos = remember(currentWork.chapters, currentChapter.url) {
        currentWork.chapters.indexOfFirst { it.url == currentChapter.url }
    }
    val prevStoryChapter = remember(currentWork.chapters, chapterPos) {
        if (chapterPos >= 0 && chapterPos + 1 < currentWork.chapters.size) currentWork.chapters[chapterPos + 1] else null
    }
    val nextStoryChapter = remember(currentWork.chapters, chapterPos) {
        if (chapterPos > 0) currentWork.chapters[chapterPos - 1] else null
    }

    fun persistProgress(pageIdx: Int, totalPages: Int, dualActive: Boolean) {
        if (totalPages <= 0) return
        val clamped = pageIdx.coerceIn(0, totalPages - 1)
        val effectiveIdx = if (dualActive && clamped + 1 >= totalPages - 1) {
            totalPages - 1
        } else {
            clamped
        }
        onlineRepository.saveChapterProgress(
            workKey = currentWork.workKey,
            chapterUrl = currentChapter.url,
            pageIndex = effectiveIdx,
            pageCount = totalPages,
            appRepository = appRepository,
        )?.let { currentWork = it }
    }

    BackHandler {
        when {
            showTapZoneDialog -> showTapZoneDialog = false
            showSettingsSheet -> showSettingsSheet = false
            else -> {
                if (!isLoading && pages.isNotEmpty()) {
                    persistProgress(currentPageIndex, pages.size, !isVerticalScrollMode && isDualPage)
                }
                onExitReader()
            }
        }
    }

    fun loadCurrentChapter() {
        val src = source
        if (src == null) {
            errorMessage = "找不到來源「${currentWork.sourceName}」，請先安裝並信任對應擴充套件"
            isLoading = false
            return
        }
        scope.launch {
            isLoading = true
            errorMessage = null
            pages = emptyList()
            bitmapCache = emptyMap()
            val res = runCatching { src.getPageList(currentChapter.toSChapter()) }
            res.fold(
                onSuccess = { fetched ->
                    if (fetched.isEmpty()) {
                        errorMessage = "此章節沒有頁面內容"
                    } else {
                        val savedProg = currentWork.chapterProgress[currentChapter.url]
                        val resumeIdx = if (savedProg != null && !savedProg.read && savedProg.lastPageRead in fetched.indices) {
                            savedProg.lastPageRead
                        } else 0
                        pages = fetched
                        currentPageIndex = resumeIdx
                        persistProgress(resumeIdx, fetched.size, !isVerticalScrollMode && isDualPage)
                    }
                },
                onFailure = { err ->
                    errorMessage = err.message ?: "載入章節頁面失敗"
                }
            )
            isLoading = false
        }
    }

    LaunchedEffect(currentChapter.url) {
        loadCurrentChapter()
    }

    LaunchedEffect(pages, isVerticalScrollMode) {
        if (isVerticalScrollMode && pages.isNotEmpty()) {
            verticalListState.scrollToItem(currentPageIndex.coerceIn(0, pages.lastIndex))
        }
    }

    LaunchedEffect(currentPageIndex, pages.size, isDualPage, isVerticalScrollMode) {
        if (!isVerticalScrollMode && pages.isNotEmpty()) {
            persistProgress(currentPageIndex, pages.size, isDualPage)
        }
    }

    LaunchedEffect(verticalListState.firstVisibleItemIndex, pages.size, isVerticalScrollMode) {
        if (isVerticalScrollMode && pages.isNotEmpty()) {
            val idx = verticalListState.firstVisibleItemIndex.coerceIn(0, pages.lastIndex)
            currentPageIndex = idx
            persistProgress(idx, pages.size, false)
        }
    }

    // Prefetch page bitmaps for VisualPageCanvasView (current spread + neighbor spreads)
    LaunchedEffect(source, pages, currentPageIndex, isDualPage, isVerticalScrollMode, viewportW, viewportH) {
        val src = source ?: return@LaunchedEffect
        if (isVerticalScrollMode || pages.isEmpty()) return@LaunchedEffect

        val total = pages.size
        val nextStart = ComicSpreadMath.nextStartIndex(currentPageIndex, total, isDualPage)
        val prevStart = ComicSpreadMath.prevStartIndex(currentPageIndex, total, isDualPage)
        val next2Start = nextStart?.let { ComicSpreadMath.nextStartIndex(it, total, isDualPage) }

        val neededIndices = buildList {
            add(currentPageIndex)
            if (isDualPage) add(currentPageIndex + 1)
            if (nextStart != null) {
                add(nextStart)
                if (isDualPage) add(nextStart + 1)
            }
            if (prevStart != null) {
                add(prevStart)
                if (isDualPage) add(prevStart + 1)
            }
            if (next2Start != null) {
                add(next2Start)
                if (isDualPage) add(next2Start + 1)
            }
        }.filter { it in 0 until total }.distinct()

        val maxDim = if (viewportW > 0 && viewportH > 0) {
            if (isDualPage) maxOf(viewportW / 2, viewportH).coerceIn(900, 2200)
            else maxOf(viewportW, viewportH).coerceIn(1000, 2400)
        } else 2000

        for (idx in neededIndices) {
            val existing = bitmapCache[idx]
            if (existing == null || existing.isRecycled) {
                launch {
                    val bmp = runCatching {
                        extensionManager.fetchPageBitmap(src, pages[idx], maxDimensionPx = maxDim)
                    }.getOrNull()
                    if (bmp != null && !bmp.isRecycled) {
                        bitmapCache = bitmapCache + (idx to bmp)
                    }
                }
            }
        }

        val keepWindow = (neededIndices + ((currentPageIndex - 4)..(currentPageIndex + 6))).toSet()
        if (bitmapCache.keys.any { it !in keepWindow }) {
            bitmapCache = bitmapCache.filterKeys { it in keepWindow }
        }
    }

    val totalPages = pages.size
    val isRtlFlow = settings.comicRtl

    fun buildSpread(startIdx: Int): VisualSpreadBitmaps? {
        val (firstIdx, secondIdx) = ComicSpreadMath.spreadIndices(startIdx, totalPages, isDualPage) ?: return null
        return VisualSpreadBitmaps(
            firstPageIndex = firstIdx,
            secondPageIndex = secondIdx,
            firstBitmap = bitmapCache[firstIdx]?.takeUnless { it.isRecycled },
            secondBitmap = secondIdx?.let { bitmapCache[it]?.takeUnless { b -> b.isRecycled } },
            totalPages = totalPages,
        )
    }

    val nextStartIdx = ComicSpreadMath.nextStartIndex(currentPageIndex, totalPages, isDualPage)
    val prevStartIdx = ComicSpreadMath.prevStartIndex(currentPageIndex, totalPages, isDualPage)
    val currentSpread = buildSpread(currentPageIndex)
    val nextSpread = nextStartIdx?.let { buildSpread(it) }
    val prevSpread = prevStartIdx?.let { buildSpread(it) }

    val onNextAction by rememberUpdatedState {
        val next = ComicSpreadMath.nextStartIndex(currentPageIndex, totalPages, isDualPage)
        if (next != null) {
            currentPageIndex = next
            true
        } else {
            toastMessage = if (nextStoryChapter != null) {
                "已是本話最後一頁（可點選單切換下一話）"
            } else {
                "已經是最後一頁了"
            }
            false
        }
    }

    val onPrevAction by rememberUpdatedState {
        val prev = ComicSpreadMath.prevStartIndex(currentPageIndex, totalPages, isDualPage)
        if (prev != null) {
            currentPageIndex = prev
            true
        } else {
            toastMessage = if (prevStoryChapter != null) {
                "已是本話第一頁（可點選單切換上一話）"
            } else {
                "已經是第一頁了"
            }
            false
        }
    }

    val onBoundaryAction by rememberUpdatedState { isEnd: Boolean ->
        toastMessage = if (isEnd) {
            if (nextStoryChapter != null) "已是本話最後一頁（可點選單切換下一話）" else "已經是最後一頁了"
        } else if (isRtlFlow) {
            "已是本話第一頁（漫畫右翻左模式：向右滑＝下一頁）"
        } else {
            "已經是第一頁了"
        }
    }

    val onToggleMenuAction by rememberUpdatedState { showMenu = !showMenu }

    DisposableEffect(settings.volumeKeyPageTurn, pages.size, isVerticalScrollMode, canvasViewRef) {
        if (settings.volumeKeyPageTurn) {
            volumeController.onVolumePrev = {
                if (isVerticalScrollMode) {
                    if (pages.isNotEmpty() && currentPageIndex > 0) {
                        scope.launch { verticalListState.animateScrollToItem(currentPageIndex - 1) }
                    }
                } else {
                    canvasViewRef?.triggerTurnPrevAnimated()
                }
            }
            volumeController.onVolumeNext = {
                if (isVerticalScrollMode) {
                    if (pages.isNotEmpty() && currentPageIndex + 1 < pages.size) {
                        scope.launch { verticalListState.animateScrollToItem(currentPageIndex + 1) }
                    }
                } else {
                    canvasViewRef?.triggerTurnNextAnimated()
                }
            }
        } else {
            volumeController.onVolumePrev = null
            volumeController.onVolumeNext = null
        }
        onDispose {
            volumeController.onVolumePrev = null
            volumeController.onVolumeNext = null
        }
    }

    val systemDark = isSystemInDarkTheme()
    val useDarkCanvas = settings.isEffectiveDarkTheme(systemDark)
    val canvasBg = when {
        settings.eInkMode -> Color.White
        useDarkCanvas -> Color(0xFF14171A)
        else -> Color(0xFFF4F5F7)
    }
    val canvasFg = when {
        settings.eInkMode -> Color.Black
        useDarkCanvas -> Color.White
        else -> Color(0xFF1F2328)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(canvasBg)
    ) {
        when {
            isLoading -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(color = canvasFg)
                    Spacer(Modifier.height(12.dp))
                    Text("正在載入章節頁面…", color = canvasFg)
                }
            }
            errorMessage != null -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(errorMessage!!, color = canvasFg)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = onExitReader) { Text("返回") }
                        Button(onClick = { loadCurrentChapter() }) { Text("重試") }
                    }
                }
            }
            pages.isNotEmpty() && source != null -> {
                if (isVerticalScrollMode) {
                    var stripScale by remember(currentChapter.url) { mutableFloatStateOf(1f) }
                    var stripOffset by remember(currentChapter.url) { mutableStateOf(Offset.Zero) }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(currentChapter.url) {
                                val touchSlop = viewConfiguration.touchSlop
                                awaitEachGesture {
                                    var panStarted = false
                                    var panAccum = Offset.Zero
                                    do {
                                        val event = awaitPointerEvent()
                                        val pressedCount = event.changes.count { it.pressed }
                                        if (pressedCount >= 2) {
                                            val zoom = event.calculateZoom()
                                            val pan = event.calculatePan()
                                            val nextScale = (stripScale * zoom).coerceIn(1f, 4f)
                                            if (nextScale <= 1.02f) {
                                                stripScale = 1f
                                                stripOffset = Offset.Zero
                                            } else {
                                                stripScale = nextScale
                                                val maxX = size.width * (nextScale - 1f) / 2f
                                                val maxY = size.height * (nextScale - 1f) / 2f
                                                val consumedList = verticalListState.dispatchRawDelta(-pan.y / nextScale)
                                                val leftoverY = pan.y + consumedList * nextScale
                                                stripOffset = Offset(
                                                    x = (stripOffset.x + pan.x).coerceIn(-maxX, maxX),
                                                    y = (stripOffset.y + leftoverY).coerceIn(-maxY, maxY),
                                                )
                                            }
                                            event.changes.forEach { it.consume() }
                                        } else if (pressedCount == 1 && stripScale > 1.02f) {
                                            val pan = event.calculatePan()
                                            if (pan != Offset.Zero) {
                                                panAccum += pan
                                                if (panStarted || panAccum.getDistance() > touchSlop) {
                                                    panStarted = true
                                                    val maxX = size.width * (stripScale - 1f) / 2f
                                                    val maxY = size.height * (stripScale - 1f) / 2f
                                                    val consumedList = verticalListState.dispatchRawDelta(-pan.y / stripScale)
                                                    val leftoverY = pan.y + consumedList * stripScale
                                                    stripOffset = Offset(
                                                        x = (stripOffset.x + pan.x).coerceIn(-maxX, maxX),
                                                        y = (stripOffset.y + leftoverY).coerceIn(-maxY, maxY),
                                                    )
                                                    event.changes.forEach { it.consume() }
                                                }
                                            }
                                        }
                                    } while (event.changes.any { it.pressed })
                                }
                            }
                    ) {
                        LazyColumn(
                            state = verticalListState,
                            userScrollEnabled = stripScale <= 1.02f,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = stripScale
                                    scaleY = stripScale
                                    translationX = stripOffset.x
                                    translationY = stripOffset.y
                                }
                                .pointerInput(Unit) {
                                    detectTapGestures(
                                        onDoubleTap = {
                                            if (stripScale > 1.05f) {
                                                stripScale = 1f
                                                stripOffset = Offset.Zero
                                            } else {
                                                stripScale = 2.0f
                                            }
                                        },
                                        onTap = { showMenu = !showMenu },
                                    )
                                }
                        ) {
                            itemsIndexed(pages, key = { idx, _ -> idx }) { _, page ->
                                OnlineStripPageItem(
                                    source = source,
                                    page = page,
                                    extensionManager = extensionManager,
                                    fg = canvasFg,
                                    onDoubleTap = {
                                        if (stripScale > 1.05f) {
                                            stripScale = 1f
                                            stripOffset = Offset.Zero
                                        } else {
                                            stripScale = 2.0f
                                        }
                                    },
                                    onTap = { showMenu = !showMenu },
                                )
                            }
                            if (nextStoryChapter != null) {
                                item(key = "next_ch_footer") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(24.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Button(onClick = { currentChapter = nextStoryChapter }) {
                                            Text("下一話：${nextStoryChapter.name}")
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            VisualPageCanvasView(ctx).also { view ->
                                canvasViewRef = view
                                view.listener = object : VisualPageCanvasView.Listener {
                                    override fun onRequestNextSpread(): Boolean = onNextAction()
                                    override fun onRequestPrevSpread(): Boolean = onPrevAction()
                                    override fun onToggleMenu() = onToggleMenuAction()
                                    override fun onBoundaryReached(isEnd: Boolean) = onBoundaryAction(isEnd)
                                    override fun onViewportReady(w: Int, h: Int, dual: Boolean) {
                                        viewportW = w
                                        viewportH = h
                                        isDualPage = dual
                                    }
                                }
                            }
                        },
                        update = { view ->
                            view.updateState(
                                newSettings = settings,
                                rtlFlow = isRtlFlow,
                                invertPdfColors = false,
                                current = currentSpread,
                                next = nextSpread,
                                prev = prevSpread,
                            )
                        }
                    )
                }
            }
        }

        toastMessage?.let { msg ->
            LaunchedEffect(msg) {
                delay(2000)
                toastMessage = null
            }
            Surface(
                color = Color.Black.copy(alpha = 0.82f),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 20.dp, vertical = 104.dp)
            ) {
                Text(
                    text = msg,
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }

        if (showMenu) {
            val barBg = if (settings.eInkMode) Color.White else MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)
            val barFg = if (settings.eInkMode) Color.Black else MaterialTheme.colorScheme.onSurface

            Surface(
                color = barBg,
                tonalElevation = if (settings.eInkMode) 0.dp else 4.dp,
                shadowElevation = if (settings.eInkMode) 0.dp else 4.dp,
                border = if (settings.eInkMode) BorderStroke(1.dp, Color.Black) else null,
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter),
            ) {
                Column(Modifier.statusBarsPadding()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = {
                            if (!isLoading && pages.isNotEmpty()) {
                                persistProgress(currentPageIndex, pages.size, !isVerticalScrollMode && isDualPage)
                            }
                            onExitReader()
                        }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "離開閱讀", tint = barFg)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                currentWork.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = barFg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val pageDesc = if (totalPages > 0) {
                                val second = if (!isVerticalScrollMode && isDualPage && currentPageIndex + 1 < totalPages) {
                                    "-${currentPageIndex + 2}"
                                } else ""
                                "${currentChapter.name} · 第 ${currentPageIndex + 1}$second / $totalPages 頁"
                            } else currentChapter.name
                            Text(
                                pageDesc,
                                style = MaterialTheme.typography.labelSmall,
                                color = barFg.copy(alpha = 0.72f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item {
                            VisualQuickChip(
                                label = if (isVerticalScrollMode) "條漫捲動" else "分頁翻頁",
                                active = isVerticalScrollMode,
                                eInkMode = settings.eInkMode,
                                onClick = { isVerticalScrollMode = !isVerticalScrollMode }
                            )
                        }

                        if (!isVerticalScrollMode) {
                            item {
                                VisualQuickChip(
                                    label = if (settings.comicRtl) "右翻左(日漫)" else "左翻右",
                                    active = settings.comicRtl,
                                    eInkMode = settings.eInkMode,
                                    onClick = { onSettingsChange(settings.copy(comicRtl = !settings.comicRtl)) }
                                )
                            }

                            item {
                                VisualQuickChip(
                                    label = settings.dualPageMode.label,
                                    active = settings.dualPageMode == DualPageMode.DUAL || isDualPage,
                                    eInkMode = settings.eInkMode,
                                    onClick = {
                                        val nextDual = when (settings.dualPageMode) {
                                            DualPageMode.AUTO -> DualPageMode.DUAL
                                            DualPageMode.DUAL -> DualPageMode.SINGLE
                                            DualPageMode.SINGLE -> DualPageMode.AUTO
                                        }
                                        onSettingsChange(settings.copy(dualPageMode = nextDual))
                                    }
                                )
                            }

                            if (isDualPage && totalPages > 1) {
                                if (currentPageIndex + 1 < totalPages) {
                                    item {
                                        VisualQuickChip(
                                            label = "跨頁+1頁",
                                            active = false,
                                            eInkMode = settings.eInkMode,
                                            onClick = {
                                                currentPageIndex = ComicSpreadMath.shiftSinglePage(currentPageIndex, totalPages, 1)
                                            }
                                        )
                                    }
                                }
                                if (currentPageIndex > 0) {
                                    item {
                                        VisualQuickChip(
                                            label = "跨頁-1頁",
                                            active = false,
                                            eInkMode = settings.eInkMode,
                                            onClick = {
                                                currentPageIndex = ComicSpreadMath.shiftSinglePage(currentPageIndex, totalPages, -1)
                                            }
                                        )
                                    }
                                }
                            }

                            item {
                                VisualQuickChip(
                                    label = settings.pageTurnAnimation.label,
                                    active = settings.pageTurnAnimation != PageTurnAnimation.NONE && !settings.eInkMode,
                                    eInkMode = settings.eInkMode,
                                    onClick = {
                                        val nextAnim = when (settings.pageTurnAnimation) {
                                            PageTurnAnimation.SIMULATION -> PageTurnAnimation.SLIDE
                                            PageTurnAnimation.SLIDE -> PageTurnAnimation.NONE
                                            PageTurnAnimation.NONE -> PageTurnAnimation.SIMULATION
                                        }
                                        onSettingsChange(settings.copy(pageTurnAnimation = nextAnim))
                                    }
                                )
                            }
                        }

                        item {
                            VisualQuickChip(
                                label = "電子紙",
                                active = settings.eInkMode,
                                eInkMode = settings.eInkMode,
                                onClick = { onSettingsChange(settings.copy(eInkMode = !settings.eInkMode)) }
                            )
                        }
                    }
                }
            }

            Surface(
                color = barBg,
                tonalElevation = if (settings.eInkMode) 0.dp else 4.dp,
                shadowElevation = if (settings.eInkMode) 0.dp else 4.dp,
                border = if (settings.eInkMode) BorderStroke(1.dp, Color.Black) else null,
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter),
            ) {
                Column(
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            enabled = prevStoryChapter != null,
                            onClick = { prevStoryChapter?.let { currentChapter = it } },
                        ) {
                            Text("上一話", color = if (prevStoryChapter != null) barFg else barFg.copy(alpha = 0.38f))
                        }

                        if (totalPages > 1) {
                            val maxPageIdx = (totalPages - 1).coerceAtLeast(1)
                            Slider(
                                value = currentPageIndex.coerceIn(0, maxPageIdx).toFloat(),
                                onValueChange = { raw ->
                                    val target = raw.roundToInt().coerceIn(0, maxPageIdx)
                                    currentPageIndex = target
                                    if (isVerticalScrollMode) {
                                        scope.launch { verticalListState.scrollToItem(target) }
                                    }
                                },
                                valueRange = 0f..maxPageIdx.toFloat(),
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 4.dp),
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }

                        TextButton(
                            enabled = nextStoryChapter != null,
                            onClick = { nextStoryChapter?.let { currentChapter = it } },
                        ) {
                            Text("下一話", color = if (nextStoryChapter != null) MaterialTheme.colorScheme.primary else barFg.copy(alpha = 0.38f))
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceAround,
                    ) {
                        VisualBottomButton(Icons.Default.Tune, "閱讀設定", barFg) { showSettingsSheet = true }
                        if (!isVerticalScrollMode) {
                            VisualBottomButton(Icons.Default.TouchApp, "點擊區域", barFg) { showTapZoneDialog = true }
                        }
                        VisualBottomButton(Icons.Default.Close, "隱藏選單", barFg) { showMenu = false }
                    }
                }
            }
        }
    }

    if (showSettingsSheet) {
        ComicReaderSettingsSheet(
            isPdf = false,
            settings = settings,
            onSettingsChange = onSettingsChange,
            onSwitchToPdfReflow = null,
            isVerticalScrollMode = isVerticalScrollMode,
            onToggleVerticalScrollMode = { isVerticalScrollMode = it },
            onDismiss = { showSettingsSheet = false },
        )
    }

    if (showTapZoneDialog) {
        ComicTapZoneDialog(
            settings = settings,
            onSettingsChange = onSettingsChange,
            onDismiss = { showTapZoneDialog = false },
        )
    }
}

@Composable
private fun OnlineStripPageItem(
    source: CatalogueSource,
    page: Page,
    extensionManager: ExtensionManager,
    fg: Color,
    onDoubleTap: () -> Unit,
    onTap: () -> Unit,
) {
    var bitmap by remember(source.id, page.index, page.url) { mutableStateOf<Bitmap?>(null) }
    var pageError by remember(source.id, page.index, page.url) { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(source.id, page.index, page.url, reloadTick) {
        pageError = null
        runCatching { extensionManager.fetchPageBitmap(source, page) }
            .onSuccess { bmp ->
                if (bmp != null) bitmap = bmp else pageError = "圖片解碼失敗"
            }
            .onFailure { err ->
                pageError = err.message ?: "圖片載入失敗"
            }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .wrapContentHeight()
            .pointerInput(onDoubleTap, onTap) {
                detectTapGestures(
                    onDoubleTap = { onDoubleTap() },
                    onTap = { onTap() },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        when {
            bmp != null -> {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "第 ${page.number} 頁",
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier
                        .fillMaxWidth()
                        .wrapContentHeight(),
                )
            }
            pageError != null -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(24.dp),
                ) {
                    Text("第 ${page.number} 頁：$pageError", color = fg, style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { reloadTick++ }) {
                        Text("重新載入此頁")
                    }
                }
            }
            else -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(32.dp),
                ) {
                    CircularProgressIndicator(color = fg, modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                    Text("第 ${page.number} 頁", color = fg.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
