package com.inkflow.reader.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.engine.VisualPageCanvasView
import com.inkflow.reader.engine.VisualSpreadBitmaps
import com.inkflow.reader.model.AppThemeMode
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.model.ComicSpreadMath
import com.inkflow.reader.model.DualPageMode
import com.inkflow.reader.model.PageTurnAnimation
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.model.ReaderTheme
import com.inkflow.reader.parser.VisualBookSource
import com.inkflow.reader.parser.VisualBookSourceFactory
import com.inkflow.reader.ui.theme.LocalEInkMode
import com.inkflow.reader.ui.theme.ReadifyProgressIndicator
import com.inkflow.reader.ui.theme.ReadifyReaderTheme
import com.inkflow.reader.ui.theme.TapZoneGridEditor
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VisualReaderScreen(
    book: BookItem,
    repository: AppRepository,
    settings: ReaderSettings,
    volumeController: ReaderVolumeController,
    onSettingsChange: (ReaderSettings) -> Unit,
    onSwitchToPdfReflow: (() -> Unit)?,
    onExitReader: () -> Unit,
    syncStatusStrip: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()

    var source by remember(book.id) { mutableStateOf<VisualBookSource?>(null) }
    var isLoading by remember(book.id) { mutableStateOf(true) }
    var totalPages by remember(book.id) { mutableIntStateOf(0) }
    var currentPageIndex by remember(book.id) { mutableIntStateOf(0) }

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
    var isSpreadOffsetPlusOne by remember(book.id) { mutableStateOf(book.lastPageIndex % 2 == 1) }

    var bitmapCache by remember(book.id) { mutableStateOf<Map<Int, Bitmap>>(emptyMap()) }
    var cacheEpoch by remember(book.id) { mutableIntStateOf(0) }

    var showMenu by remember(book.id) { mutableStateOf(false) }
    var showQuickChips by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showTapZoneDialog by remember { mutableStateOf(false) }
    var toastMessage by remember { mutableStateOf<String?>(null) }

    var canvasViewRef by remember { mutableStateOf<VisualPageCanvasView?>(null) }
    val rootFocusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    var sessionBrightness by remember(book.id) { mutableStateOf<Float?>(null) }
    ApplySessionBrightnessEffect(brightness = sessionBrightness, eInkMode = settings.eInkMode)
    LaunchedEffect(showSettingsSheet) {
        if (!showSettingsSheet) {
            runCatching { rootFocusRequester.requestFocus() }
        }
    }

    var hasExited by remember(book.id) { mutableStateOf(false) }

    fun exitReaderSafely() {
        if (hasExited) return
        hasExited = true
        if (!isLoading && totalPages > 0) {
            val spreadEnd = ComicSpreadMath.spreadIndices(currentPageIndex, totalPages, isDualPage, isSpreadOffsetPlusOne)
                ?.let { (it.second ?: it.first) + 1 }
                ?: (currentPageIndex + 1)
            val reachedPageCount = spreadEnd.coerceIn(1, totalPages)
            val progressFraction = if (reachedPageCount >= totalPages) {
                1f
            } else {
                (reachedPageCount.toFloat() / totalPages.toFloat()).coerceIn(0f, 1f)
            }
            repository.updateVisualBookProgress(book.id, currentPageIndex, progressFraction)
        }
        onExitReader()
    }

    BackHandler {
        when {
            showTapZoneDialog -> showTapZoneDialog = false
            showSettingsSheet -> {
                showSettingsSheet = false
                showQuickChips = false
                showMenu = false
            }
            else -> exitReaderSafely()
        }
    }

    val isPdf = book.format == BookFormat.PDF
    val isRtlFlow = if (isPdf) false else settings.comicRtl

    LaunchedEffect(book.id) {
        isLoading = true
        val opened = VisualBookSourceFactory.open(context, book)
        source = opened
        totalPages = opened.pageCount
        val initialIdx = book.lastPageIndex.coerceIn(0, (opened.pageCount - 1).coerceAtLeast(0))
        isSpreadOffsetPlusOne = initialIdx % 2 == 1
        currentPageIndex = initialIdx
        isLoading = false
    }

    DisposableEffect(book.id) {
        onDispose {
            source?.close()
            bitmapCache.values.forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    LaunchedEffect(settings.pdfAutoCrop, isPdf) {
        if (isPdf) {
            bitmapCache.values.forEach { if (!it.isRecycled) it.recycle() }
            bitmapCache = emptyMap()
            cacheEpoch++
        }
    }

    LaunchedEffect(currentPageIndex, totalPages, isDualPage, isSpreadOffsetPlusOne) {
        if (totalPages > 0) {
            val spreadEnd = ComicSpreadMath.spreadIndices(currentPageIndex, totalPages, isDualPage, isSpreadOffsetPlusOne)
                ?.let { (it.second ?: it.first) + 1 }
                ?: (currentPageIndex + 1)
            val reachedPageCount = spreadEnd.coerceIn(1, totalPages)
            val progressFraction = if (reachedPageCount >= totalPages) {
                1f
            } else {
                (reachedPageCount.toFloat() / totalPages.toFloat()).coerceIn(0f, 1f)
            }
            withContext(Dispatchers.IO) {
                repository.updateVisualBookProgress(book.id, currentPageIndex, progressFraction)
            }
        }
    }

    LaunchedEffect(source, currentPageIndex, isDualPage, isSpreadOffsetPlusOne, viewportW, viewportH, cacheEpoch) {
        val src = source ?: return@LaunchedEffect
        if (totalPages <= 0 || viewportW <= 0 || viewportH <= 0) return@LaunchedEffect

        val targetMaxDim = if (isDualPage) {
            maxOf(viewportW / 2, viewportH).coerceIn(800, 2000)
        } else {
            maxOf(viewportW, viewportH).coerceIn(900, 2200)
        }

        val nextStart = ComicSpreadMath.nextStartIndex(currentPageIndex, totalPages, isDualPage, isSpreadOffsetPlusOne)
        val prevStart = ComicSpreadMath.prevStartIndex(currentPageIndex, totalPages, isDualPage, isSpreadOffsetPlusOne)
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
        }.filter { it in 0 until totalPages }.distinct()

        val working = bitmapCache.toMutableMap()
        var changed = false

        for (idx in neededIndices) {
            val existing = working[idx]
            if (existing == null || existing.isRecycled) {
                val rendered = src.renderPage(idx, targetMaxDim, autoCrop = isPdf && settings.pdfAutoCrop)
                if (rendered != null) {
                    working[idx] = rendered
                    changed = true
                    if (idx == currentPageIndex || (isDualPage && idx == currentPageIndex + 1)) {
                        bitmapCache = working.toMap()
                    }
                }
            }
        }

        val keepSet = neededIndices.toSet()
        val toEvict = working.keys.filter { it !in keepSet }
        for (ev in toEvict) {
            working.remove(ev)?.let { if (!it.isRecycled) it.recycle() }
            changed = true
        }

        if (changed) bitmapCache = working.toMap()
    }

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
            toastMessage = "已經是最後一頁了"
            false
        }
    }

    val onPrevAction by rememberUpdatedState {
        val prev = ComicSpreadMath.prevStartIndex(currentPageIndex, totalPages, isDualPage, isSpreadOffsetPlusOne)
        if (prev != null) {
            currentPageIndex = prev
            true
        } else {
            toastMessage = "已經是第一頁了"
            false
        }
    }

    val onBoundaryAction by rememberUpdatedState { isEnd: Boolean ->
        toastMessage = if (isEnd) {
            "已經是最後一頁了"
        } else if (isRtlFlow) {
            "已經是第一頁（漫畫右翻左模式：向右滑＝下一頁）"
        } else {
            "已經是第一頁了"
        }
    }

    val onToggleMenuAction by rememberUpdatedState { showMenu = !showMenu }

    DisposableEffect(settings.volumeKeyPageTurn, canvasViewRef) {
        val nextCb: () -> Unit = { canvasViewRef?.triggerTurnNextAnimated() }
        val prevCb: () -> Unit = { canvasViewRef?.triggerTurnPrevAnimated() }
        if (settings.volumeKeyPageTurn) {
            volumeController.onVolumeNext = nextCb
            volumeController.onVolumePrev = prevCb
        } else {
            if (volumeController.onVolumeNext === nextCb) volumeController.onVolumeNext = null
            if (volumeController.onVolumePrev === prevCb) volumeController.onVolumePrev = null
        }
        onDispose {
            if (volumeController.onVolumeNext === nextCb) volumeController.onVolumeNext = null
            if (volumeController.onVolumePrev === prevCb) volumeController.onVolumePrev = null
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
    val loadingBg = Color(resolvedTheme.bgColor)
    val loadingFg = Color(resolvedTheme.textColor)

    val progressPercent = remember(currentPageIndex, totalPages, isDualPage, isSpreadOffsetPlusOne) {
        if (totalPages <= 0) 0
        else {
            val spreadEnd = ComicSpreadMath.spreadIndices(currentPageIndex, totalPages, isDualPage, isSpreadOffsetPlusOne)
                ?.let { (it.second ?: it.first) + 1 }
                ?: (currentPageIndex + 1)
            val reached = spreadEnd.coerceIn(1, totalPages)
            ((reached.toFloat() / totalPages.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
        }
    }

    ReadifyReaderTheme(
        readerTheme = settings.theme,
        eInkMode = settings.eInkMode,
        systemDark = systemDark,
    ) {
        val scheme = MaterialTheme.colorScheme

        Box(
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(rootFocusRequester)
                .focusable()
        ) {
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
                        invertPdfColors = isPdf && settings.pdfNightInvert,
                        current = currentSpread,
                        next = nextSpread,
                        prev = prevSpread,
                    )
                },
            )

            val showLoadingOverlay = com.inkflow.reader.ui.theme.rememberDelayedLoading(isLoading)
            if (isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(loadingBg),
                    contentAlignment = Alignment.Center,
                ) {
                    if (showLoadingOverlay) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ReadifyProgressIndicator(eInkLabel = "載入中")
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = if (book.format == BookFormat.CBR) "正在解壓漫畫檔…" else "正在開啟頁面…",
                                color = loadingFg,
                            )
                        }
                    }
                }
            } else if (totalPages == 0) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(loadingBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                        Text(
                            text = "此檔案內找不到可顯示的圖片或頁面",
                            color = loadingFg,
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { exitReaderSafely() }) { Text("返回書架") }
                    }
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
                        .padding(horizontal = 20.dp, vertical = 104.dp),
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
                            IconButton(onClick = { exitReaderSafely() }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回書架", tint = barFg)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = book.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = barFg,
                                )
                                Text(
                                    text = "${book.format.label} · 第 ${currentPageIndex + 1} / $totalPages 頁 · $progressPercent%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = barSubFg,
                                )
                            }

                            if (isPdf && onSwitchToPdfReflow != null) {
                                VisualQuickChip(
                                    label = "文字重排",
                                    active = true,
                                    eInkMode = eInk,
                                    onClick = {
                                        showMenu = false
                                        onSwitchToPdfReflow()
                                    },
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                        }
                        syncStatusStrip?.invoke()
                    }
                }

                // ---------------- Bottom HUD Dock (max 640dp on tablets) ----------------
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
                                    if (isPdf) {
                                        item {
                                            VisualQuickChip(
                                                label = if (settings.pdfAutoCrop) "自動裁邊:開" else "自動裁邊",
                                                active = settings.pdfAutoCrop,
                                                eInkMode = eInk,
                                                onClick = { onSettingsChange(settings.copy(pdfAutoCrop = !settings.pdfAutoCrop)) },
                                            )
                                        }
                                        item {
                                            VisualQuickChip(
                                                label = "夜間反白",
                                                active = settings.pdfNightInvert,
                                                eInkMode = eInk,
                                                onClick = { onSettingsChange(settings.copy(pdfNightInvert = !settings.pdfNightInvert)) },
                                            )
                                        }
                                    } else {
                                        item {
                                            VisualQuickChip(
                                                label = if (settings.comicRtl) "右翻左(日漫)" else "左翻右",
                                                active = settings.comicRtl,
                                                eInkMode = eInk,
                                                onClick = { onSettingsChange(settings.copy(comicRtl = !settings.comicRtl)) },
                                            )
                                        }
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
                                val secondLbl = if (isDualPage && secondIdx != null) "–${secondIdx + 1}" else ""
                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = "第 ${currentPageIndex + 1}$secondLbl / $totalPages 頁",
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
                                    if (isRtlFlow) {
                                        Text(
                                            text = "← 右翻左日漫進度",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = barSubFg,
                                            modifier = Modifier.align(Alignment.CenterEnd),
                                        )
                                    }
                                }
                            }

                            if (totalPages > 1) {
                                val maxPageIdx = (totalPages - 1).coerceAtLeast(1)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (isRtlFlow) {
                                        TextButton(
                                            enabled = nextStartIdx != null,
                                            onClick = { nextStartIdx?.let { currentPageIndex = it } },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        ) { Text("← 下一頁") }
                                    } else {
                                        TextButton(
                                            enabled = prevStartIdx != null,
                                            onClick = { prevStartIdx?.let { currentPageIndex = it } },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        ) { Text("← 上一頁") }
                                    }

                                    CompositionLocalProvider(
                                        LocalLayoutDirection provides if (isRtlFlow) LayoutDirection.Rtl else LayoutDirection.Ltr
                                    ) {
                                        Slider(
                                            value = currentPageIndex.coerceIn(0, maxPageIdx).toFloat(),
                                            onValueChange = { v ->
                                                val raw = v.roundToInt().coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                                                currentPageIndex = ComicSpreadMath.alignIndex(raw, totalPages, isDualPage, isSpreadOffsetPlusOne)
                                            },
                                            valueRange = 0f..maxPageIdx.toFloat(),
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(horizontal = 4.dp),
                                        )
                                    }

                                    if (isRtlFlow) {
                                        TextButton(
                                            enabled = prevStartIdx != null,
                                            onClick = { prevStartIdx?.let { currentPageIndex = it } },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        ) { Text("上一頁 →") }
                                    } else {
                                        TextButton(
                                            enabled = nextStartIdx != null,
                                            onClick = { nextStartIdx?.let { currentPageIndex = it } },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        ) { Text("下一頁 →") }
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

                                VisualBottomButton(
                                    icon = Icons.Default.TouchApp,
                                    label = "九宮格",
                                    tint = barFg,
                                ) { showTapZoneDialog = true }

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

            if (showSettingsSheet) {
                ComicReaderSettingsSheet(
                    isPdf = isPdf,
                    settings = settings,
                    onSettingsChange = onSettingsChange,
                    onSwitchToPdfReflow = onSwitchToPdfReflow?.let { cb ->
                        {
                            showSettingsSheet = false
                            showQuickChips = false
                            showMenu = false
                            cb()
                        }
                    },
                    isVerticalScrollMode = null,
                    onToggleVerticalScrollMode = null,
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
                        canvasViewRef?.performOutsidePanelTap(offset.x, offset.y)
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ComicReaderSettingsSheet(
    isPdf: Boolean,
    settings: ReaderSettings,
    onSettingsChange: (ReaderSettings) -> Unit,
    onSwitchToPdfReflow: (() -> Unit)?,
    isVerticalScrollMode: Boolean?,
    onToggleVerticalScrollMode: ((Boolean) -> Unit)?,
    sessionBrightness: Float? = null,
    onSessionBrightnessChange: ((Float?) -> Unit)? = null,
    onDismiss: () -> Unit,
    onOutsideTap: ((Offset) -> Unit)? = null,
) {
    val systemDark = isSystemInDarkTheme()
    val panelFocusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    val layersState = remember { ReaderSettingsLayersState() }
    LaunchedEffect(Unit) {
        runCatching { panelFocusRequester.requestFocus() }
    }
    ReadifyReaderTheme(
        readerTheme = settings.theme,
        eInkMode = settings.eInkMode,
        systemDark = systemDark,
    ) {
        val scheme = MaterialTheme.colorScheme
        val eInk = LocalEInkMode.current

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

        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(settings.tapZones, onOutsideTap, onDismiss) {
                        detectTapGestures { offset ->
                            if (onOutsideTap != null) {
                                onOutsideTap(offset)
                            } else {
                                onDismiss()
                            }
                        }
                    }
            )
            Surface(
                color = if (eInk) Color.White else scheme.surfaceContainerLow,
                contentColor = scheme.onSurface,
                tonalElevation = if (eInk) 0.dp else 4.dp,
                shadowElevation = if (eInk) 0.dp else 14.dp,
                shape = RoundedCornerShape(topStart = if (eInk) 8.dp else 22.dp, topEnd = if (eInk) 8.dp else 22.dp),
                border = if (eInk) BorderStroke(1.5.dp, Color.Black) else BorderStroke(1.dp, scheme.outlineVariant),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .widthIn(max = 640.dp)
                    .heightIn(max = 480.dp)
                    .focusRequester(panelFocusRequester)
                    .focusable()
                    .onPreviewKeyEvent { evt ->
                        if (evt.type == KeyEventType.KeyDown && evt.key == Key.Escape) {
                            onDismiss()
                            true
                        } else false
                    }
                    .pointerInput(Unit) {
                        detectTapGestures { /* consume taps inside adjustment panel */ }
                    },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding(),
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(36.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(if (eInk) Color.Black else scheme.onSurfaceVariant.copy(alpha = 0.4f))
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = if (isPdf) "PDF 閱讀與外觀設定" else "漫畫閱讀與外觀設定",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "收起設定")
                        }
                    }

                    ReaderSettingsLayers(
                        state = layersState,
                        quickLayer = {
                            if (!eInk && onSessionBrightnessChange != null) {
                                SessionBrightnessControlRow(
                                    brightness = sessionBrightness,
                                    onBrightnessChange = onSessionBrightnessChange,
                                )
                            }

                            Text("背景與面板主題", style = MaterialTheme.typography.labelLarge)
                            ReaderThemeSwatchSelector(
                                currentTheme = settings.theme,
                                eInkMode = eInk,
                                systemDark = systemDark,
                                onSelectTheme = { chosen ->
                                    val nextAppTheme = when (chosen) {
                                        ReaderTheme.SYSTEM -> AppThemeMode.SYSTEM
                                        ReaderTheme.DAY -> AppThemeMode.LIGHT
                                        ReaderTheme.NIGHT -> AppThemeMode.DARK
                                        else -> settings.appThemeMode
                                    }
                                    onSettingsChange(
                                        settings.copy(
                                            theme = chosen,
                                            appThemeMode = nextAppTheme,
                                            eInkMode = chosen == ReaderTheme.EINK,
                                        )
                                    )
                                },
                            )
                        },
                        fullLayer = {
                            if (isVerticalScrollMode != null && onToggleVerticalScrollMode != null) {
                                Text("閱讀呈現模式", style = MaterialTheme.typography.labelLarge)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    ReaderLayerFilterChip(
                                        selected = !isVerticalScrollMode,
                                        onClick = { onToggleVerticalScrollMode(false) },
                                        label = { Text("分頁翻頁（支援雙頁／動畫）") },
                                        eInkMode = eInk,
                                    )
                                    ReaderLayerFilterChip(
                                        selected = isVerticalScrollMode,
                                        onClick = { onToggleVerticalScrollMode(true) },
                                        label = { Text("條漫上下捲動") },
                                        eInkMode = eInk,
                                    )
                                }
                            }

                            if (isPdf) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("PDF 自動裁切白邊", modifier = Modifier.weight(1f))
                                    Switch(checked = settings.pdfAutoCrop, onCheckedChange = { onSettingsChange(settings.copy(pdfAutoCrop = it)) })
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("PDF 夜間深色反白", modifier = Modifier.weight(1f))
                                    Switch(checked = settings.pdfNightInvert, onCheckedChange = { onSettingsChange(settings.copy(pdfNightInvert = it)) })
                                }
                                if (onSwitchToPdfReflow != null) {
                                    Button(
                                        onClick = onSwitchToPdfReflow,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text("切換至 PDF 文字重排模式（可調字體／直橫排）")
                                    }
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("日漫右翻左順序（右頁→左頁，向右滑下一頁）", modifier = Modifier.weight(1f))
                                    Switch(checked = settings.comicRtl, onCheckedChange = { onSettingsChange(settings.copy(comicRtl = it)) })
                                }
                            }

                            HorizontalDivider(color = if (eInk) Color.Black else scheme.outlineVariant)

                            Text(
                                text = if (settings.eInkMode) "翻頁動畫模式（電子紙模式已自動停用）" else "翻頁動畫模式",
                                style = MaterialTheme.typography.labelLarge,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                PageTurnAnimation.entries.forEach { anim ->
                                    ReaderLayerFilterChip(
                                        selected = settings.pageTurnAnimation == anim,
                                        onClick = { onSettingsChange(settings.copy(pageTurnAnimation = anim)) },
                                        label = { Text(anim.label) },
                                        eInkMode = eInk,
                                    )
                                }
                            }

                            Text("雙頁與橫向跨頁排版", style = MaterialTheme.typography.labelLarge)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                DualPageMode.entries.forEach { mode ->
                                    ReaderLayerFilterChip(
                                        selected = settings.dualPageMode == mode,
                                        onClick = { onSettingsChange(settings.copy(dualPageMode = mode)) },
                                        label = { Text(mode.label) },
                                        eInkMode = eInk,
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("雙頁中間仿真書脊陰影", modifier = Modifier.weight(1f))
                                Switch(checked = settings.showSpineShadow, onCheckedChange = { onSettingsChange(settings.copy(showSpineShadow = it)) })
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("電子紙（E-Ink）高對比模式（純黑白、零動畫）", modifier = Modifier.weight(1f))
                                Switch(checked = settings.eInkMode, onCheckedChange = { toggleEInkCleanly(it) })
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("實體音量鍵翻頁", modifier = Modifier.weight(1f))
                                Switch(checked = settings.volumeKeyPageTurn, onCheckedChange = { onSettingsChange(settings.copy(volumeKeyPageTurn = it)) })
                            }
                            Spacer(Modifier.height(10.dp))
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun ComicTapZoneDialog(
    settings: ReaderSettings,
    onSettingsChange: (ReaderSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    ReadifyReaderTheme(
        readerTheme = settings.theme,
        eInkMode = settings.eInkMode,
        systemDark = systemDark,
    ) {
        val scheme = MaterialTheme.colorScheme
        val eInk = LocalEInkMode.current
        AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = if (eInk) Color.White else scheme.surface,
            tonalElevation = if (eInk) 0.dp else 4.dp,
            title = { Text("自訂九宮格點擊區域", fontWeight = FontWeight.Bold) },
            text = {
                TapZoneGridEditor(
                    tapZones = settings.tapZones,
                    eInkMode = eInk,
                    leftPresetLabel = "左翻右預設",
                    rightPresetLabel = "日漫右翻左",
                    onUpdateZone = { index, nextAction ->
                        val updated = settings.tapZones.toMutableList()
                        if (index in updated.indices) {
                            updated[index] = nextAction
                            onSettingsChange(settings.copy(tapZones = updated))
                        }
                    },
                    onApplyHorizontalPreset = {
                        onSettingsChange(settings.copy(tapZones = ReaderSettings.defaultHorizontalTapZones()))
                    },
                    onApplyVerticalPreset = {
                        onSettingsChange(settings.copy(tapZones = ReaderSettings.defaultVerticalTapZones()))
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = onDismiss) { Text("完成") }
            },
        )
    }
}

@Composable
internal fun VisualQuickChip(
    label: String,
    active: Boolean,
    eInkMode: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = when {
            eInkMode && active -> Color.Black
            eInkMode -> Color.White
            active -> scheme.primary
            else -> scheme.surfaceVariant
        },
        border = if (eInkMode) BorderStroke(1.25.dp, Color.Black) else null,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            color = when {
                eInkMode && active -> Color.White
                eInkMode -> Color.Black
                active -> scheme.onPrimary
                else -> scheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
        )
    }
}

@Composable
internal fun VisualBottomButton(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(2.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = tint)
    }
}
