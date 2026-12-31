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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.foundation.focusable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.engine.VisualPageCanvasView
import com.inkflow.reader.engine.VisualSpreadBitmaps
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.extensions.OnlineChapterRecord
import com.inkflow.reader.extensions.OnlineLibraryRepository
import com.inkflow.reader.extensions.OnlineWorkRecord
import com.inkflow.reader.model.AppThemeMode
import com.inkflow.reader.model.ComicSpreadMath
import com.inkflow.reader.model.DualPageMode
import com.inkflow.reader.model.PageTurnAnimation
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.model.ReaderTheme
import com.inkflow.reader.ui.ComicReaderSettingsSheet
import com.inkflow.reader.ui.ComicTapZoneDialog
import com.inkflow.reader.ui.ReaderVolumeController
import com.inkflow.reader.ui.VisualBottomButton
import com.inkflow.reader.ui.VisualQuickChip
import com.inkflow.reader.ui.theme.ReadifyProgressIndicator
import com.inkflow.reader.ui.theme.ReadifyReaderTheme
import com.inkflow.reader.ui.theme.readerThemeBackground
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
    syncStatusStrip: (@Composable () -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val systemDark = isSystemInDarkTheme()
    var currentWork by remember(work.workKey) { mutableStateOf(work) }
    var currentChapter by remember(initialChapter.url) { mutableStateOf(initialChapter) }

    var pages by remember { mutableStateOf<List<Page>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showMenu by remember { mutableStateOf(false) }
    var showQuickChips by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showTapZoneDialog by remember { mutableStateOf(false) }
    var isVerticalScrollMode by remember { mutableStateOf(false) }
    var currentPageIndex by remember { mutableIntStateOf(0) }
    var toastMessage by remember { mutableStateOf<String?>(null) }

    var viewportW by remember { mutableIntStateOf(0) }
    var viewportH by remember { mutableIntStateOf(0) }
    var isDualPage by remember { mutableStateOf(false) }
    var lastViewportLandscape by remember { mutableStateOf<Boolean?>(null) }

    LaunchedEffect(viewportW, viewportH) {
        if (viewportW > 0 && viewportH > 0 && viewportW != viewportH) {
            val nowLandscape = viewportW > viewportH
            val prev = lastViewportLandscape
            if (prev != null && prev != nowLandscape) {
                lastViewportLandscape = nowLandscape
                if (settings.dualPageMode != DualPageMode.AUTO) {
                    onSettingsChange(settings.copy(dualPageMode = DualPageMode.AUTO))
                }
            } else if (prev == null) {
                lastViewportLandscape = nowLandscape
            }
        }
    }
    var isSpreadOffsetPlusOne by remember(currentChapter.url) { mutableStateOf(false) }
    var bitmapCache by remember { mutableStateOf<Map<Int, Bitmap>>(emptyMap()) }
    var canvasViewRef by remember { mutableStateOf<VisualPageCanvasView?>(null) }
    val rootFocusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    var sessionBrightness by remember(currentWork.workKey) { mutableStateOf<Float?>(null) }
    com.inkflow.reader.ui.ApplySessionBrightnessEffect(brightness = sessionBrightness, eInkMode = settings.eInkMode)
    LaunchedEffect(showSettingsSheet) {
        if (!showSettingsSheet) {
            runCatching { rootFocusRequester.requestFocus() }
        }
    }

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
            showSettingsSheet -> {
                showSettingsSheet = false
                showQuickChips = false
                showMenu = false
            }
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
                        isSpreadOffsetPlusOne = resumeIdx % 2 == 1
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
    LaunchedEffect(source, pages, currentPageIndex, isDualPage, isSpreadOffsetPlusOne, isVerticalScrollMode, viewportW, viewportH) {
        val src = source ?: return@LaunchedEffect
        if (isVerticalScrollMode || pages.isEmpty()) return@LaunchedEffect

        val total = pages.size
        val nextStart = ComicSpreadMath.nextStartIndex(currentPageIndex, total, isDualPage, isSpreadOffsetPlusOne)
        val prevStart = ComicSpreadMath.prevStartIndex(currentPageIndex, total, isDualPage, isSpreadOffsetPlusOne)
        val next2Start = nextStart?.let { ComicSpreadMath.nextStartIndex(it, total, isDualPage, isSpreadOffsetPlusOne) }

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
        val (firstIdx, secondIdx) = ComicSpreadMath.spreadIndices(startIdx, totalPages, isDualPage, isSpreadOffsetPlusOne) ?: return null
        return VisualSpreadBitmaps(
            firstPageIndex = firstIdx,
            secondPageIndex = secondIdx,
            firstBitmap = bitmapCache[firstIdx]?.takeUnless { it.isRecycled },
            secondBitmap = secondIdx?.let { bitmapCache[it]?.takeUnless { b -> b.isRecycled } },
            totalPages = totalPages,
        )
    }

    val nextStartIdx = ComicSpreadMath.nextStartIndex(currentPageIndex, totalPages, isDualPage, isSpreadOffsetPlusOne)
    val prevStartIdx = ComicSpreadMath.prevStartIndex(currentPageIndex, totalPages, isDualPage, isSpreadOffsetPlusOne)
    val currentSpread = buildSpread(currentPageIndex)
    val nextSpread = nextStartIdx?.let { buildSpread(it) }
    val prevSpread = prevStartIdx?.let { buildSpread(it) }

    val onNextAction by rememberUpdatedState {
        val next = ComicSpreadMath.nextStartIndex(currentPageIndex, totalPages, isDualPage, isSpreadOffsetPlusOne)
        if (next != null) {
            currentPageIndex = next
            true
        } else {
            toastMessage = if (nextStoryChapter != null) {
                "已是本話最後一頁（可點擊右下角膠囊前往下一話）"
            } else {
                "已經是最後一頁了"
            }
            false
        }
    }

    val onPrevAction by rememberUpdatedState {
        val prev = ComicSpreadMath.prevStartIndex(currentPageIndex, totalPages, isDualPage, isSpreadOffsetPlusOne)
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
            if (nextStoryChapter != null) "已是本話最後一頁（可點擊右下角膠囊前往下一話）" else "已經是最後一頁了"
        } else if (isRtlFlow) {
            "已是本話第一頁（漫畫右翻左模式：向右滑＝下一頁）"
        } else {
            "已經是第一頁了"
        }
    }

    val onToggleMenuAction by rememberUpdatedState { showMenu = !showMenu }

    DisposableEffect(settings.volumeKeyPageTurn, settings.eInkMode, pages.size, isVerticalScrollMode, canvasViewRef) {
        val prevCb: () -> Unit = {
            if (isVerticalScrollMode) {
                if (pages.isNotEmpty() && currentPageIndex > 0) {
                    val target = currentPageIndex - 1
                    scope.launch {
                        if (settings.eInkMode) {
                            verticalListState.scrollToItem(target)
                        } else {
                            verticalListState.animateScrollToItem(target)
                        }
                    }
                }
            } else {
                canvasViewRef?.triggerTurnPrevAnimated()
            }
        }
        val nextCb: () -> Unit = {
            if (isVerticalScrollMode) {
                if (pages.isNotEmpty() && currentPageIndex + 1 < pages.size) {
                    val target = currentPageIndex + 1
                    scope.launch {
                        if (settings.eInkMode) {
                            verticalListState.scrollToItem(target)
                        } else {
                            verticalListState.animateScrollToItem(target)
                        }
                    }
                }
            } else {
                canvasViewRef?.triggerTurnNextAnimated()
            }
        }

        if (settings.volumeKeyPageTurn) {
            volumeController.onVolumePrev = prevCb
            volumeController.onVolumeNext = nextCb
        } else {
            if (volumeController.onVolumePrev === prevCb) volumeController.onVolumePrev = null
            if (volumeController.onVolumeNext === nextCb) volumeController.onVolumeNext = null
        }
        onDispose {
            if (volumeController.onVolumePrev === prevCb) volumeController.onVolumePrev = null
            if (volumeController.onVolumeNext === nextCb) volumeController.onVolumeNext = null
        }
    }

    fun toggleEInkCleanly(enableEInk: Boolean) {
        val nextReaderTheme = when {
            enableEInk -> ReaderTheme.EINK
            settings.theme == ReaderTheme.EINK -> when (settings.appThemeMode) {
                AppThemeMode.LIGHT -> ReaderTheme.DAY
                AppThemeMode.DARK -> ReaderTheme.NIGHT
                AppThemeMode.SYSTEM -> ReaderTheme.SYSTEM
            }
            else -> settings.theme
        }
        onSettingsChange(settings.copy(eInkMode = enableEInk, theme = nextReaderTheme))
    }

    val resolvedTheme = settings.resolveReaderTheme(systemDark)
    val eInk = settings.eInkMode || resolvedTheme == ReaderTheme.EINK
    val canvasFg = Color(resolvedTheme.textColor)

    val progressPercent = remember(currentPageIndex, totalPages, isDualPage, isSpreadOffsetPlusOne, isVerticalScrollMode) {
        if (totalPages <= 0) 0
        else {
            val reached = if (!isVerticalScrollMode && isDualPage) {
                val endIdx = ComicSpreadMath.spreadIndices(currentPageIndex, totalPages, true, isSpreadOffsetPlusOne)
                    ?.let { (it.second ?: it.first) + 1 }
                    ?: (currentPageIndex + 1)
                endIdx.coerceIn(1, totalPages)
            } else {
                (currentPageIndex + 1).coerceIn(1, totalPages)
            }
            ((reached.toFloat() / totalPages.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
        }
    }

    val isAtLastPagedSpread = !isVerticalScrollMode &&
        !isLoading &&
        pages.isNotEmpty() &&
        nextStartIdx == null &&
        nextStoryChapter != null

    ReadifyReaderTheme(
        readerTheme = settings.theme,
        eInkMode = settings.eInkMode,
        systemDark = systemDark,
    ) {
        val scheme = MaterialTheme.colorScheme

        val showLoadingOverlay = com.inkflow.reader.ui.theme.rememberDelayedLoading(isLoading)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .readerThemeBackground(resolvedTheme)
                .focusRequester(rootFocusRequester)
                .focusable()
        ) {
            when {
                isLoading -> {
                    if (showLoadingOverlay) {
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            ReadifyProgressIndicator(eInkLabel = "載入中", color = canvasFg)
                            Spacer(Modifier.height(12.dp))
                            Text("正在載入章節頁面…", color = canvasFg)
                        }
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
                                    },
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
                                                Text("下一話：${nextStoryChapter.name} →")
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
                                        override fun onDismissMenu() {
                                            showSettingsSheet = false
                                            showQuickChips = false
                                            showMenu = false
                                        }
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
                            },
                        )
                    }
                }
            }

            // Floating "下一話 →" capsule pill when reaching the last spread of a paged chapter
            if (isAtLastPagedSpread && nextStoryChapter != null) {
                Surface(
                    onClick = {
                        persistProgress(currentPageIndex, pages.size, isDualPage)
                        currentChapter = nextStoryChapter
                    },
                    color = if (eInk) Color.Black else scheme.primary,
                    contentColor = if (eInk) Color.White else scheme.onPrimary,
                    shape = CircleShape,
                    border = if (eInk) BorderStroke(1.5.dp, Color.Black) else null,
                    shadowElevation = if (eInk) 0.dp else 6.dp,
                    modifier = Modifier
                        .align(if (isRtlFlow) Alignment.BottomStart else Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .padding(
                            horizontal = 18.dp,
                            vertical = if (showMenu) 172.dp else 22.dp,
                        ),
                ) {
                    Text(
                        text = if (isRtlFlow) "← 下一話" else "下一話 →",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    )
                }
            }

            toastMessage?.let { msg ->
                LaunchedEffect(msg) {
                    delay(2000)
                    toastMessage = null
                }
                Surface(
                    color = if (eInk) Color.White else scheme.inverseSurface,
                    border = if (eInk) BorderStroke(1.5.dp, Color.Black) else null,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 20.dp, vertical = 108.dp),
                ) {
                    Text(
                        text = msg,
                        color = if (eInk) Color.Black else scheme.inverseOnSurface,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }

            if (showMenu && !showSettingsSheet) {
                val barBg = if (eInk) Color.White else scheme.surface
                val barFg = if (eInk) Color.Black else scheme.onSurface
                val barSubFg = if (eInk) Color(0xFF222222) else scheme.onSurfaceVariant

                // ---------------- Top HUD ----------------
                Surface(
                    color = barBg,
                    tonalElevation = 0.dp,
                    shadowElevation = if (eInk) 0.dp else 4.dp,
                    border = if (eInk) BorderStroke(1.25.dp, Color.Black) else BorderStroke(0.5.dp, scheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .statusBarsPadding()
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
                                        "–${currentPageIndex + 2}"
                                    } else ""
                                    "${currentChapter.name} · 第 ${currentPageIndex + 1}$second / $totalPages 頁"
                                } else currentChapter.name
                                Text(
                                    pageDesc,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = barSubFg,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        syncStatusStrip?.invoke()
                    }
                }

                // ---------------- Bottom HUD Dock (max 640dp on tablets) ----------------
                val useRtlSlider = !isVerticalScrollMode && isRtlFlow
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Surface(
                        color = barBg,
                        shape = RoundedCornerShape(16.dp),
                        tonalElevation = 0.dp,
                        shadowElevation = if (eInk) 0.dp else 6.dp,
                        border = if (eInk) BorderStroke(1.5.dp, Color.Black) else BorderStroke(0.75.dp, scheme.outlineVariant),
                        modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (showQuickChips) {
                                LazyRow(
                                    contentPadding = PaddingValues(vertical = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    item {
                                        VisualQuickChip(
                                            label = if (isVerticalScrollMode) "條漫捲動" else "分頁翻頁",
                                            active = isVerticalScrollMode,
                                            eInkMode = eInk,
                                            onClick = { isVerticalScrollMode = !isVerticalScrollMode },
                                        )
                                    }

                                    if (!isVerticalScrollMode) {
                                        item {
                                            VisualQuickChip(
                                                label = if (settings.comicRtl) "右翻左(日漫)" else "左翻右",
                                                active = settings.comicRtl,
                                                eInkMode = eInk,
                                                onClick = { onSettingsChange(settings.copy(comicRtl = !settings.comicRtl)) },
                                            )
                                        }

                                        item {
                                            VisualQuickChip(
                                                label = settings.dualPageMode.label,
                                                active = settings.dualPageMode == DualPageMode.DUAL || isDualPage,
                                                eInkMode = eInk,
                                                onClick = {
                                                    val nextDual = when (settings.dualPageMode) {
                                                        DualPageMode.AUTO -> if (isDualPage) DualPageMode.SINGLE else DualPageMode.DUAL
                                                        DualPageMode.DUAL -> DualPageMode.SINGLE
                                                        DualPageMode.SINGLE -> DualPageMode.AUTO
                                                    }
                                                    onSettingsChange(settings.copy(dualPageMode = nextDual))
                                                },
                                            )
                                        }

                                        if (isDualPage && totalPages > 1) {
                                            item {
                                                VisualQuickChip(
                                                    label = if (isSpreadOffsetPlusOne) "原排列" else "加一",
                                                    active = isSpreadOffsetPlusOne,
                                                    eInkMode = eInk,
                                                    onClick = {
                                                        val nextOffset = !isSpreadOffsetPlusOne
                                                        isSpreadOffsetPlusOne = nextOffset
                                                        currentPageIndex = ComicSpreadMath.toggleOffsetPageIndex(
                                                            currentIdx = currentPageIndex,
                                                            totalPages = totalPages,
                                                            newOffsetPlusOne = nextOffset,
                                                        )
                                                    },
                                                )
                                            }
                                        }

                                        item {
                                            VisualQuickChip(
                                                label = settings.pageTurnAnimation.label,
                                                active = settings.pageTurnAnimation != PageTurnAnimation.NONE && !settings.eInkMode,
                                                eInkMode = eInk,
                                                onClick = {
                                                    val nextAnim = when (settings.pageTurnAnimation) {
                                                        PageTurnAnimation.SIMULATION -> PageTurnAnimation.SLIDE
                                                        PageTurnAnimation.SLIDE -> PageTurnAnimation.NONE
                                                        PageTurnAnimation.NONE -> PageTurnAnimation.SIMULATION
                                                    }
                                                    onSettingsChange(settings.copy(pageTurnAnimation = nextAnim))
                                                },
                                            )
                                        }
                                    }

                                    item {
                                        VisualQuickChip(
                                            label = "電子紙",
                                            active = settings.eInkMode,
                                            eInkMode = eInk,
                                            onClick = { toggleEInkCleanly(!settings.eInkMode) },
                                        )
                                    }
                                }
                                HorizontalDivider(color = if (eInk) Color.Black else scheme.outlineVariant)
                            }

                            if (totalPages > 0) {
                                val secondIdx = currentSpread?.secondPageIndex
                                val second = if (!isVerticalScrollMode && isDualPage && secondIdx != null) {
                                    "–${secondIdx + 1}"
                                } else ""
                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = "第 ${currentPageIndex + 1}$second / $totalPages 頁",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = barSubFg,
                                        modifier = Modifier.align(Alignment.CenterStart),
                                    )
                                    Text(
                                        text = "$progressPercent%",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = barFg,
                                        modifier = Modifier.align(Alignment.Center),
                                    )
                                    if (useRtlSlider) {
                                        Text(
                                            text = "← 右翻左日漫進度",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = barSubFg,
                                            modifier = Modifier.align(Alignment.CenterEnd),
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (useRtlSlider) {
                                    TextButton(
                                        enabled = nextStoryChapter != null,
                                        onClick = { nextStoryChapter?.let { currentChapter = it } },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    ) {
                                        Text(
                                            "← 下一話",
                                            color = if (nextStoryChapter != null) scheme.primary else barFg.copy(alpha = 0.38f),
                                        )
                                    }
                                } else {
                                    TextButton(
                                        enabled = prevStoryChapter != null,
                                        onClick = { prevStoryChapter?.let { currentChapter = it } },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    ) {
                                        Text(
                                            "← 上一話",
                                            color = if (prevStoryChapter != null) barFg else barFg.copy(alpha = 0.38f),
                                        )
                                    }
                                }

                                if (totalPages > 1) {
                                    val maxPageIdx = (totalPages - 1).coerceAtLeast(1)
                                    CompositionLocalProvider(
                                        LocalLayoutDirection provides if (useRtlSlider) LayoutDirection.Rtl else LayoutDirection.Ltr
                                    ) {
                                        Slider(
                                            value = currentPageIndex.coerceIn(0, maxPageIdx).toFloat(),
                                            onValueChange = { raw ->
                                                val rawInt = raw.roundToInt().coerceIn(0, maxPageIdx)
                                                val target = if (isVerticalScrollMode) {
                                                    rawInt
                                                } else {
                                                    ComicSpreadMath.alignIndex(rawInt, totalPages, isDualPage, isSpreadOffsetPlusOne)
                                                }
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
                                    }
                                } else {
                                    Spacer(Modifier.weight(1f))
                                }

                                if (useRtlSlider) {
                                    TextButton(
                                        enabled = prevStoryChapter != null,
                                        onClick = { prevStoryChapter?.let { currentChapter = it } },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    ) {
                                        Text(
                                            "上一話 →",
                                            color = if (prevStoryChapter != null) barFg else barFg.copy(alpha = 0.38f),
                                        )
                                    }
                                } else {
                                    TextButton(
                                        enabled = nextStoryChapter != null,
                                        onClick = { nextStoryChapter?.let { currentChapter = it } },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    ) {
                                        Text(
                                            "下一話 →",
                                            color = if (nextStoryChapter != null) scheme.primary else barFg.copy(alpha = 0.38f),
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceAround,
                            ) {
                                VisualBottomButton(
                                    icon = Icons.Default.Tune,
                                    label = "快速切換",
                                    tint = if (showQuickChips) scheme.primary else barFg,
                                ) { showQuickChips = !showQuickChips }

                                VisualBottomButton(
                                    icon = Icons.Default.TextFields,
                                    label = "版面與主題",
                                    tint = barFg,
                                ) { showSettingsSheet = true }

                                if (!isVerticalScrollMode) {
                                    VisualBottomButton(
                                        icon = Icons.Default.TouchApp,
                                        label = "九宮格",
                                        tint = barFg,
                                    ) { showTapZoneDialog = true }
                                }

                                VisualBottomButton(
                                    icon = Icons.Default.Close,
                                    label = "隱藏選單",
                                    tint = barFg,
                                ) { showMenu = false }
                            }
                        }
                    }
                }
            }

            if (isVerticalScrollMode && !showMenu && !showSettingsSheet && !isLoading && totalPages > 0) {
                Surface(
                    color = if (eInk) Color.White else Color.Black.copy(alpha = 0.56f),
                    border = if (eInk) BorderStroke(1.dp, Color.Black) else null,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 6.dp),
                ) {
                    Text(
                        text = "$progressPercent%",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (eInk) Color.Black else Color.White,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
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
                    sessionBrightness = sessionBrightness,
                    onSessionBrightnessChange = { sessionBrightness = it },
                    onDismiss = {
                        showSettingsSheet = false
                        showQuickChips = false
                        showMenu = false
                    },
                    onOutsideTap = { offset ->
                        showSettingsSheet = false
                        showQuickChips = false
                        showMenu = false
                        if (!isVerticalScrollMode) {
                            canvasViewRef?.performOutsidePanelTap(offset.x, offset.y)
                        }
                    },
                )
            }
        }

        if (showTapZoneDialog) {
            ComicTapZoneDialog(
                settings = settings,
                onSettingsChange = onSettingsChange,
                onDismiss = { showTapZoneDialog = false },
            )
        }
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
                    ReadifyProgressIndicator(
                        size = 26.dp,
                        strokeWidth = 2.dp,
                        eInkLabel = "載入中",
                        color = fg,
                    )
                    Text("第 ${page.number} 頁", color = fg.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
