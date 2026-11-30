package com.inkflow.reader.ui.extensions

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.SwapVert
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
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.extensions.OnlineChapterRecord
import com.inkflow.reader.extensions.OnlineLibraryRepository
import com.inkflow.reader.extensions.OnlineWorkRecord
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.ui.ReaderVolumeController
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.Page
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun OnlineReaderScreen(
    work: OnlineWorkRecord,
    initialChapter: OnlineChapterRecord,
    appRepository: AppRepository,
    extensionManager: ExtensionManager,
    onlineRepository: OnlineLibraryRepository,
    settings: ReaderSettings,
    volumeController: ReaderVolumeController,
    onExitReader: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var currentWork by remember(work.workKey) { mutableStateOf(work) }
    var currentChapter by remember(initialChapter.url) { mutableStateOf(initialChapter) }

    var pages by remember { mutableStateOf<List<Page>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showMenu by remember { mutableStateOf(false) }
    var isVerticalScrollMode by remember { mutableStateOf(false) }
    var currentPageIndex by remember { mutableIntStateOf(0) }

    BackHandler(onBack = onExitReader)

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

    fun persistProgress(pageIdx: Int, totalPages: Int) {
        if (totalPages <= 0) return
        val clamped = pageIdx.coerceIn(0, totalPages - 1)
        onlineRepository.saveChapterProgress(
            workKey = currentWork.workKey,
            chapterUrl = currentChapter.url,
            pageIndex = clamped,
            pageCount = totalPages,
            appRepository = appRepository,
        )?.let { currentWork = it }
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
                        persistProgress(resumeIdx, fetched.size)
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

    val pagerState = rememberPagerState(
        initialPage = currentPageIndex,
        pageCount = { pages.size.coerceAtLeast(1) }
    )
    val verticalListState = rememberLazyListState()

    LaunchedEffect(pages, isVerticalScrollMode) {
        if (pages.isNotEmpty()) {
            val safeTarget = currentPageIndex.coerceIn(0, pages.lastIndex)
            if (isVerticalScrollMode) {
                verticalListState.scrollToItem(safeTarget)
            } else {
                pagerState.scrollToPage(safeTarget)
            }
        }
    }

    LaunchedEffect(pagerState.currentPage, pages.size, isVerticalScrollMode) {
        if (!isVerticalScrollMode && pages.isNotEmpty()) {
            val idx = pagerState.currentPage.coerceIn(0, pages.lastIndex)
            currentPageIndex = idx
            persistProgress(idx, pages.size)
        }
    }

    LaunchedEffect(verticalListState.firstVisibleItemIndex, pages.size, isVerticalScrollMode) {
        if (isVerticalScrollMode && pages.isNotEmpty()) {
            val idx = verticalListState.firstVisibleItemIndex.coerceIn(0, pages.lastIndex)
            currentPageIndex = idx
            persistProgress(idx, pages.size)
        }
    }

    DisposableEffect(settings.volumeKeyPageTurn, pages.size, isVerticalScrollMode) {
        if (settings.volumeKeyPageTurn) {
            volumeController.onVolumePrev = {
                if (pages.isNotEmpty() && currentPageIndex > 0) {
                    val target = currentPageIndex - 1
                    scope.launch {
                        if (isVerticalScrollMode) verticalListState.animateScrollToItem(target)
                        else pagerState.animateScrollToPage(target)
                    }
                }
            }
            volumeController.onVolumeNext = {
                if (pages.isNotEmpty() && currentPageIndex + 1 < pages.size) {
                    val target = currentPageIndex + 1
                    scope.launch {
                        if (isVerticalScrollMode) verticalListState.animateScrollToItem(target)
                        else pagerState.animateScrollToPage(target)
                    }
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

    val canvasBg = if (settings.eInkMode) Color.White else Color.Black
    val hudBg = if (settings.eInkMode) Color.White else Color(0xE014171A)
    val hudFg = if (settings.eInkMode) Color.Black else Color.White

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(canvasBg)
    ) {
        when {
            isLoading -> {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                    color = if (settings.eInkMode) Color.Black else Color.White,
                )
            }
            errorMessage != null -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(errorMessage!!, color = hudFg)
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
                                OnlinePageImageItem(
                                    source = source,
                                    page = page,
                                    extensionManager = extensionManager,
                                    eInkMode = settings.eInkMode,
                                    enableZoom = false,
                                    isCurrentPage = true,
                                    onZoomedChanged = {},
                                    onDoubleTapOverride = {
                                        if (stripScale > 1.05f) {
                                            stripScale = 1f
                                            stripOffset = Offset.Zero
                                        } else {
                                            stripScale = 2.0f
                                        }
                                    },
                                    onCenterTap = { showMenu = !showMenu },
                                    onLeftTap = {},
                                    onRightTap = {},
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .wrapContentHeight(),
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
                    var activePagerZoomed by remember(currentChapter.url, pagerState.currentPage) {
                        mutableStateOf(false)
                    }
                    HorizontalPager(
                        state = pagerState,
                        userScrollEnabled = !activePagerZoomed,
                        modifier = Modifier.fillMaxSize(),
                    ) { pageIdx ->
                        val isCurrent = pageIdx == pagerState.currentPage
                        OnlinePageImageItem(
                            source = source,
                            page = pages[pageIdx],
                            extensionManager = extensionManager,
                            eInkMode = settings.eInkMode,
                            enableZoom = true,
                            isCurrentPage = isCurrent,
                            onZoomedChanged = { zoomed ->
                                if (isCurrent) activePagerZoomed = zoomed
                            },
                            onDoubleTapOverride = null,
                            onCenterTap = { showMenu = !showMenu },
                            onLeftTap = {
                                if (pageIdx > 0) {
                                    scope.launch { pagerState.animateScrollToPage(pageIdx - 1) }
                                } else {
                                    showMenu = true
                                }
                            },
                            onRightTap = {
                                if (pageIdx + 1 < pages.size) {
                                    scope.launch { pagerState.animateScrollToPage(pageIdx + 1) }
                                } else {
                                    showMenu = true
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        if (showMenu) {
            Surface(
                color = hudBg,
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter),
            ) {
                Row(
                    modifier = Modifier
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onExitReader) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "離開閱讀", tint = hudFg)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            currentWork.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = hudFg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            currentChapter.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = hudFg.copy(alpha = 0.75f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(onClick = { isVerticalScrollMode = !isVerticalScrollMode }) {
                        Icon(Icons.Default.SwapVert, contentDescription = null, tint = hudFg, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (isVerticalScrollMode) "條漫捲動" else "左右翻頁", color = hudFg)
                    }
                }
            }

            Surface(
                color = hudBg,
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter),
            ) {
                Column(
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    if (pages.size > 1) {
                        Text(
                            "第 ${currentPageIndex + 1} / ${pages.size} 頁",
                            style = MaterialTheme.typography.labelMedium,
                            color = hudFg,
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        )
                        Slider(
                            value = currentPageIndex.toFloat(),
                            onValueChange = { raw ->
                                val target = raw.toInt().coerceIn(0, pages.lastIndex)
                                currentPageIndex = target
                                scope.launch {
                                    if (isVerticalScrollMode) verticalListState.scrollToItem(target)
                                    else pagerState.scrollToPage(target)
                                }
                            },
                            valueRange = 0f..(pages.lastIndex.coerceAtLeast(1)).toFloat(),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        OutlinedButton(
                            enabled = prevStoryChapter != null,
                            onClick = { prevStoryChapter?.let { currentChapter = it } },
                        ) {
                            Text("上一話", color = hudFg)
                        }
                        Button(
                            enabled = nextStoryChapter != null,
                            onClick = { nextStoryChapter?.let { currentChapter = it } },
                        ) {
                            Text("下一話")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OnlinePageImageItem(
    source: CatalogueSource,
    page: Page,
    extensionManager: ExtensionManager,
    eInkMode: Boolean,
    enableZoom: Boolean,
    isCurrentPage: Boolean,
    onZoomedChanged: (Boolean) -> Unit,
    onDoubleTapOverride: (() -> Unit)?,
    onCenterTap: () -> Unit,
    onLeftTap: () -> Unit,
    onRightTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var bitmap by remember(source.id, page.index, page.url) { mutableStateOf<Bitmap?>(null) }
    var pageError by remember(source.id, page.index, page.url) { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }

    var scale by remember(page.index) { mutableFloatStateOf(1f) }
    var offset by remember(page.index) { mutableStateOf(Offset.Zero) }
    val currentOnZoomedChanged = rememberUpdatedState(onZoomedChanged)

    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage && (scale != 1f || offset != Offset.Zero)) {
            scale = 1f
            offset = Offset.Zero
            currentOnZoomedChanged.value(false)
        }
    }

    LaunchedEffect(scale) {
        currentOnZoomedChanged.value(scale > 1.02f)
    }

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

    val fg = if (eInkMode) Color.Black else Color.White

    Box(
        modifier = modifier
            .pointerInput(enableZoom, onDoubleTapOverride) {
                detectTapGestures(
                    onDoubleTap = {
                        if (enableZoom) {
                            if (scale > 1.05f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = 2.2f
                            }
                        } else {
                            onDoubleTapOverride?.invoke()
                        }
                    },
                    onTap = { tapPos ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        when {
                            !enableZoom || scale > 1.02f -> onCenterTap()
                            tapPos.x < w * 0.3f -> onLeftTap()
                            tapPos.x > w * 0.7f -> onRightTap()
                            else -> onCenterTap()
                        }
                    }
                )
            }
            .then(
                if (enableZoom) {
                    Modifier.pointerInput(page.index) {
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
                                    val nextScale = (scale * zoom).coerceIn(1f, 4f)
                                    if (nextScale <= 1.02f) {
                                        scale = 1f
                                        offset = Offset.Zero
                                    } else {
                                        scale = nextScale
                                        val maxX = size.width * (nextScale - 1f) / 2f
                                        val maxY = size.height * (nextScale - 1f) / 2f
                                        offset = Offset(
                                            x = (offset.x + pan.x).coerceIn(-maxX, maxX),
                                            y = (offset.y + pan.y).coerceIn(-maxY, maxY),
                                        )
                                    }
                                    event.changes.forEach { it.consume() }
                                } else if (pressedCount == 1 && scale > 1.02f) {
                                    val pan = event.calculatePan()
                                    if (pan != Offset.Zero) {
                                        panAccum += pan
                                        if (panStarted || panAccum.getDistance() > touchSlop) {
                                            panStarted = true
                                            val maxX = size.width * (scale - 1f) / 2f
                                            val maxY = size.height * (scale - 1f) / 2f
                                            offset = Offset(
                                                x = (offset.x + pan.x).coerceIn(-maxX, maxX),
                                                y = (offset.y + pan.y).coerceIn(-maxY, maxY),
                                            )
                                            event.changes.forEach { it.consume() }
                                        }
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    }
                } else Modifier
            ),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        when {
            bmp != null -> {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "第 ${page.number} 頁",
                    contentScale = if (enableZoom) ContentScale.Fit else ContentScale.FillWidth,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (enableZoom) Modifier.fillMaxHeight() else Modifier.wrapContentHeight())
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        }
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
