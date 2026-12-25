package com.inkflow.reader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.FontManager
import com.inkflow.reader.engine.PageContent
import com.inkflow.reader.engine.ReaderCanvasView
import com.inkflow.reader.engine.ReaderLayoutMetrics
import com.inkflow.reader.engine.ReadingAnchor
import com.inkflow.reader.engine.SearchHitLocator
import com.inkflow.reader.engine.SpreadSnapshot
import com.inkflow.reader.engine.TextPaginator
import com.inkflow.reader.model.AppThemeMode
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.model.BookmarkItem
import com.inkflow.reader.model.Chapter
import com.inkflow.reader.model.ChineseConvertMode
import com.inkflow.reader.model.DualPageMode
import com.inkflow.reader.model.LocalFontItem
import com.inkflow.reader.model.PageTurnAnimation
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.model.ReaderTheme
import com.inkflow.reader.model.SearchHit
import com.inkflow.reader.model.WritingMode
import com.inkflow.reader.parser.BookParser
import com.inkflow.reader.parser.ChineseConverter
import com.inkflow.reader.ui.theme.LocalEInkMode
import com.inkflow.reader.ui.theme.ReadifyProgressIndicator
import com.inkflow.reader.ui.theme.ReadifyReaderTheme
import com.inkflow.reader.ui.theme.TapZoneGridEditor
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ReaderVolumeController {
    var onVolumeNext: (() -> Unit)? = null
    var onVolumePrev: (() -> Unit)? = null
}

private data class PaginatedChapterData(
    val title: String,
    val pages: List<PageContent>,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ReaderScreen(
    book: BookItem,
    repository: AppRepository,
    settings: ReaderSettings,
    fontScanVersion: Int,
    volumeController: ReaderVolumeController,
    onSettingsChange: (ReaderSettings) -> Unit,
    onRequestAllFilesAccess: () -> Unit,
    onPickFontsFolder: () -> Unit,
    onSwitchBackToPdfOriginal: (() -> Unit)? = null,
    onExitReader: () -> Unit,
    syncStatusStrip: (@Composable () -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val systemDark = isSystemInDarkTheme()
    val resolvedReaderTheme = settings.resolveReaderTheme(systemDark)

    var isLoading by remember(book.id) { mutableStateOf(true) }
    var rawChapters by remember(book.id) { mutableStateOf<List<Chapter>>(emptyList()) }
    var currentChapterIndex by remember(book.id) { mutableIntStateOf(0) }
    var targetCharOffset by remember(book.id) { mutableIntStateOf(0) }
    // A search hit whose page is not known yet; targetCharOffset takes over once it is.
    var pendingSearchHit by remember(book.id) { mutableStateOf<SearchHit?>(null) }

    var viewportWidthPx by remember { mutableIntStateOf(0) }
    var viewportHeightPx by remember { mutableIntStateOf(0) }
    var viewportDensity by remember { mutableFloatStateOf(1f) }
    var lastViewportLandscape by remember { mutableStateOf<Boolean?>(null) }

    LaunchedEffect(viewportWidthPx, viewportHeightPx) {
        if (viewportWidthPx > 0 && viewportHeightPx > 0 && viewportWidthPx != viewportHeightPx) {
            val nowLandscape = viewportWidthPx > viewportHeightPx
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

    val layoutMetrics = remember(
        viewportWidthPx,
        viewportHeightPx,
        viewportDensity,
        settings.dualPageMode,
        settings.marginHorizontalDp,
        settings.marginVerticalDp,
    ) {
        if (viewportWidthPx > 0 && viewportHeightPx > 0) {
            ReaderLayoutMetrics.compute(viewportWidthPx, viewportHeightPx, viewportDensity, settings)
        } else null
    }

    val isDualPage = layoutMetrics?.isDualPage ?: false
    val contentWidthPx = layoutMetrics?.contentWidthPx ?: 0f
    val contentHeightPx = layoutMetrics?.contentHeightPx ?: 0f

    var chapterCache by remember(book.id) { mutableStateOf<Map<Int, PaginatedChapterData>>(emptyMap()) }
    var currentPageIndex by remember(book.id) { mutableIntStateOf(0) }

    var showMenu by remember(book.id) { mutableStateOf(false) }
    var showQuickSwitchRow by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showTocAndBookmarks by remember { mutableStateOf(false) }
    var showSearchDialog by remember { mutableStateOf(false) }
    var showTapZoneDialog by remember { mutableStateOf(false) }
    var bookmarks by remember(book.id) { mutableStateOf(repository.loadBookmarksForBook(book.id)) }
    var toastMessage by remember { mutableStateOf<String?>(null) }

    var availableFonts by remember { mutableStateOf<List<LocalFontItem>>(emptyList()) }
    var isScanningFonts by remember { mutableStateOf(false) }
    var hasAllFilesPermission by remember { mutableStateOf(FontManager.hasAllFilesAccess()) }

    var canvasViewRef by remember { mutableStateOf<ReaderCanvasView?>(null) }
    val rootFocusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    val panelFocusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    var sessionBrightness by remember(book.id) { mutableStateOf<Float?>(null) }
    ApplySessionBrightnessEffect(brightness = sessionBrightness, eInkMode = settings.eInkMode)
    LaunchedEffect(showSettingsSheet) {
        if (showSettingsSheet) {
            runCatching { panelFocusRequester.requestFocus() }
        } else {
            runCatching { rootFocusRequester.requestFocus() }
        }
    }

    LaunchedEffect(showSettingsSheet, settings.customFontFolderUri, fontScanVersion) {
        hasAllFilesPermission = FontManager.hasAllFilesAccess()
        if (showSettingsSheet || availableFonts.isEmpty()) {
            isScanningFonts = true
            availableFonts = repository.scanLocalFonts(settings.customFontFolderUri)
            isScanningFonts = false
        }
    }

    LaunchedEffect(book.id) {
        isLoading = true
        val parsed = withContext(Dispatchers.IO) {
            BookParser.parseFullBook(File(book.localPath), book.format, book.title)
        }
        val safeCh = book.lastChapterIndex.coerceIn(0, (parsed.chapters.size - 1).coerceAtLeast(0))
        val safeOff = book.lastCharOffset.coerceAtLeast(0)
        rawChapters = parsed.chapters
        currentChapterIndex = safeCh
        targetCharOffset = safeOff
        isLoading = false
    }

    /** Page to open in the current chapter, for a pending search hit or else [targetCharOffset]. */
    fun resolveTargetPage(chapterPages: List<PageContent>): Int {
        pendingSearchHit?.let { hit ->
            if (hit.chapterIndex == currentChapterIndex) {
                targetCharOffset = SearchHitLocator.anchorFor(chapterPages, hit.charOffset)
            }
            pendingSearchHit = null
        }
        return ReadingAnchor.pageIndexFor(chapterPages, targetCharOffset, isDualPage)
    }

    suspend fun paginateChapterIndex(index: Int): PaginatedChapterData? {
        val raw = rawChapters.getOrNull(index) ?: return null
        val view = canvasViewRef ?: return null
        if (contentWidthPx <= 0f || contentHeightPx <= 0f) return null
        val paint = view.getTextPaintForPagination(settings)
        return withContext(Dispatchers.Default) {
            val convTitle = ChineseConverter.convert(raw.title, settings.chineseConvertMode)
            val convContent = ChineseConverter.convert(raw.content, settings.chineseConvertMode)
            val pages = TextPaginator.paginate(
                chapterTitle = convTitle,
                chapterContent = convContent,
                writingMode = settings.writingMode,
                contentWidthPx = contentWidthPx,
                contentHeightPx = contentHeightPx,
                textPaint = paint,
                lineSpacingMultiplier = settings.lineSpacingMultiplier,
                letterSpacingEm = settings.letterSpacingEm,
                paragraphSpacingEm = settings.paragraphSpacingEm,
                paragraphIndentChars = settings.paragraphIndentChars,
            )
            PaginatedChapterData(title = convTitle, pages = pages)
        }
    }

    LaunchedEffect(
        rawChapters,
        contentWidthPx,
        contentHeightPx,
        isDualPage,
        settings.writingMode,
        settings.fontSizeSp,
        settings.fontBold,
        settings.letterSpacingEm,
        settings.lineSpacingMultiplier,
        settings.paragraphSpacingEm,
        settings.paragraphIndentChars,
        settings.customFontPath,
        settings.chineseConvertMode,
    ) {
        if (rawChapters.isEmpty() || contentWidthPx <= 0f || contentHeightPx <= 0f) return@LaunchedEffect
        val curData = paginateChapterIndex(currentChapterIndex) ?: return@LaunchedEffect
        // Publish the page index together with the pages it refers to; pairing it with the previous layout's
        // pages would move targetCharOffset to an unrelated position.
        chapterCache = chapterCache + (currentChapterIndex to curData)
        currentPageIndex = resolveTargetPage(curData.pages)

        val nextData = if (currentChapterIndex + 1 in rawChapters.indices) paginateChapterIndex(currentChapterIndex + 1) else null
        val prevData = if (currentChapterIndex - 1 in rawChapters.indices) paginateChapterIndex(currentChapterIndex - 1) else null

        val newMap = mutableMapOf(currentChapterIndex to curData)
        if (nextData != null) newMap[currentChapterIndex + 1] = nextData
        if (prevData != null) newMap[currentChapterIndex - 1] = prevData
        chapterCache = newMap
    }

    LaunchedEffect(currentChapterIndex) {
        if (rawChapters.isEmpty() || contentWidthPx <= 0f || contentHeightPx <= 0f) return@LaunchedEffect
        val updated = chapterCache.toMutableMap()
        if (!updated.containsKey(currentChapterIndex)) {
            paginateChapterIndex(currentChapterIndex)?.let { updated[currentChapterIndex] = it }
        }
        val curPages = updated[currentChapterIndex]?.pages.orEmpty()
        if (curPages.isNotEmpty()) {
            currentPageIndex = resolveTargetPage(curPages)
        }
        if (currentChapterIndex + 1 in rawChapters.indices && !updated.containsKey(currentChapterIndex + 1)) {
            paginateChapterIndex(currentChapterIndex + 1)?.let { updated[currentChapterIndex + 1] = it }
        }
        if (currentChapterIndex - 1 in rawChapters.indices && !updated.containsKey(currentChapterIndex - 1)) {
            paginateChapterIndex(currentChapterIndex - 1)?.let { updated[currentChapterIndex - 1] = it }
        }
        chapterCache = updated.filterKeys { abs(it - currentChapterIndex) <= 2 }
    }

    val currentChapterData = chapterCache[currentChapterIndex]
    val pages = currentChapterData?.pages.orEmpty()

    /** Bookmark and search jumps. Staying in the chapter restarts no pagination effect, so the page is set here. */
    fun jumpTo(chapterIndex: Int, charOffset: Int, searchHit: SearchHit? = null) {
        val sameChapter = chapterIndex == currentChapterIndex
        currentChapterIndex = chapterIndex
        targetCharOffset = charOffset
        pendingSearchHit = searchHit
        if (sameChapter && pages.isNotEmpty()) currentPageIndex = resolveTargetPage(pages)
    }

    val chapterPrefixChars = remember(rawChapters) {
        val prefix = LongArray(rawChapters.size + 1)
        for (i in rawChapters.indices) {
            prefix[i + 1] = prefix[i] + rawChapters[i].content.length.coerceAtLeast(1)
        }
        prefix
    }

    fun computeCurrentProgress(): Pair<Int, Float>? {
        if (rawChapters.isEmpty()) return null
        val page = pages.getOrNull(currentPageIndex) ?: return null
        val totalBookChars = chapterPrefixChars.lastOrNull()?.coerceAtLeast(1L) ?: 1L
        val step = if (isDualPage) 2 else 1
        val isAtFinalSpread = rawChapters.isNotEmpty() &&
            currentChapterIndex >= rawChapters.lastIndex &&
            (currentPageIndex + step) >= pages.size

        val progressFraction = if (isAtFinalSpread) {
            1f
        } else {
            val prevChars = chapterPrefixChars.getOrElse(currentChapterIndex) { 0L }
            val curChChars = rawChapters.getOrNull(currentChapterIndex)?.content?.length?.coerceAtLeast(1) ?: 1
            val chPageRatio = (currentPageIndex + step).coerceAtMost(pages.size).toFloat() /
                pages.size.coerceAtLeast(1).toFloat()
            ((prevChars + curChChars * chPageRatio) / totalBookChars.toFloat()).coerceIn(0f, 1f)
        }
        return page.startOffset to progressFraction
    }

    fun computeProgressPercentFor(chIdx: Int, pgIdx: Int, chPageCount: Int): Int {
        if (rawChapters.isEmpty() || chPageCount <= 0) return 0
        val totalBookChars = chapterPrefixChars.lastOrNull()?.coerceAtLeast(1L) ?: 1L
        val step = if (isDualPage) 2 else 1
        val isAtFinal = chIdx >= rawChapters.lastIndex && (pgIdx + step) >= chPageCount
        val frac = if (isAtFinal) {
            1f
        } else {
            val prevChars = chapterPrefixChars.getOrElse(chIdx) { 0L }
            val curChChars = rawChapters.getOrNull(chIdx)?.content?.length?.coerceAtLeast(1) ?: 1
            val chPageRatio = (pgIdx + step).coerceAtMost(chPageCount).toFloat() /
                chPageCount.coerceAtLeast(1).toFloat()
            ((prevChars + curChChars * chPageRatio) / totalBookChars.toFloat()).coerceIn(0f, 1f)
        }
        return (frac * 100f).roundToInt().coerceIn(0, 100)
    }

    var hasExited by remember(book.id) { mutableStateOf(false) }

    fun exitReaderSafely() {
        if (hasExited) return
        hasExited = true
        if (!isLoading) {
            computeCurrentProgress()?.let { (charOffset, progressFraction) ->
                repository.updateBookProgress(book.id, currentChapterIndex, charOffset, progressFraction)
            }
        }
        onExitReader()
    }

    BackHandler {
        when {
            showTapZoneDialog -> showTapZoneDialog = false
            showSearchDialog -> showSearchDialog = false
            showSettingsSheet -> {
                showSettingsSheet = false
                showQuickSwitchRow = false
                showMenu = false
            }
            showTocAndBookmarks -> showTocAndBookmarks = false
            else -> exitReaderSafely()
        }
    }

    LaunchedEffect(currentChapterIndex, currentPageIndex, pages, isDualPage, chapterPrefixChars) {
        val (charOffset, progressFraction) = computeCurrentProgress() ?: return@LaunchedEffect
        targetCharOffset = ReadingAnchor.retain(
            anchor = targetCharOffset,
            first = pages[currentPageIndex],
            second = if (isDualPage) pages.getOrNull(currentPageIndex + 1) else null,
        )

        withContext(Dispatchers.IO) {
            repository.updateBookProgress(book.id, currentChapterIndex, charOffset, progressFraction)
        }
    }

    val currentSpread = remember(currentChapterIndex, currentChapterData, currentPageIndex, isDualPage, rawChapters, chapterPrefixChars) {
        if (rawChapters.isEmpty()) {
            null
        } else {
            currentChapterData?.let { data ->
                val totalPgs = data.pages.size.coerceAtLeast(1)
                SpreadSnapshot(
                    chapterIndex = currentChapterIndex,
                    chapterTitle = data.title,
                    firstPage = data.pages.getOrNull(currentPageIndex),
                    secondPage = if (isDualPage) data.pages.getOrNull(currentPageIndex + 1) else null,
                    totalPagesInChapter = totalPgs,
                    overallProgressPercent = computeProgressPercentFor(currentChapterIndex, currentPageIndex, totalPgs),
                )
            }
        }
    }

    val nextSpread = remember(currentChapterIndex, chapterCache, currentPageIndex, isDualPage, rawChapters, chapterPrefixChars) {
        if (rawChapters.isEmpty()) {
            null
        } else {
            val step = if (isDualPage) 2 else 1
            val cur = chapterCache[currentChapterIndex]
            val nextChIdx = currentChapterIndex + 1
            if (cur != null && currentPageIndex + step in cur.pages.indices) {
                val totalPgs = cur.pages.size.coerceAtLeast(1)
                SpreadSnapshot(
                    chapterIndex = currentChapterIndex,
                    chapterTitle = cur.title,
                    firstPage = cur.pages.getOrNull(currentPageIndex + step),
                    secondPage = if (isDualPage) cur.pages.getOrNull(currentPageIndex + step + 1) else null,
                    totalPagesInChapter = totalPgs,
                    overallProgressPercent = computeProgressPercentFor(currentChapterIndex, currentPageIndex + step, totalPgs),
                )
            } else if (nextChIdx in rawChapters.indices) {
                val nxt = chapterCache[nextChIdx]
                if (nxt != null) {
                    val totalPgs = nxt.pages.size.coerceAtLeast(1)
                    SpreadSnapshot(
                        chapterIndex = nextChIdx,
                        chapterTitle = nxt.title,
                        firstPage = nxt.pages.getOrNull(0),
                        secondPage = if (isDualPage) nxt.pages.getOrNull(1) else null,
                        totalPagesInChapter = totalPgs,
                        overallProgressPercent = computeProgressPercentFor(nextChIdx, 0, totalPgs),
                    )
                } else {
                    SpreadSnapshot(
                        chapterIndex = nextChIdx,
                        chapterTitle = rawChapters.getOrNull(nextChIdx)?.title.orEmpty(),
                        firstPage = null,
                        secondPage = null,
                        totalPagesInChapter = 1,
                        overallProgressPercent = computeProgressPercentFor(nextChIdx, 0, 1),
                    )
                }
            } else null
        }
    }

    val prevSpread = remember(currentChapterIndex, chapterCache, currentPageIndex, isDualPage, rawChapters, chapterPrefixChars) {
        if (rawChapters.isEmpty()) {
            null
        } else {
            val step = if (isDualPage) 2 else 1
            val cur = chapterCache[currentChapterIndex]
            val prevChIdx = currentChapterIndex - 1
            if (cur != null && currentPageIndex - step in cur.pages.indices) {
                val totalPgs = cur.pages.size.coerceAtLeast(1)
                SpreadSnapshot(
                    chapterIndex = currentChapterIndex,
                    chapterTitle = cur.title,
                    firstPage = cur.pages.getOrNull(currentPageIndex - step),
                    secondPage = if (isDualPage) cur.pages.getOrNull(currentPageIndex - step + 1) else null,
                    totalPagesInChapter = totalPgs,
                    overallProgressPercent = computeProgressPercentFor(currentChapterIndex, currentPageIndex - step, totalPgs),
                )
            } else if (prevChIdx in rawChapters.indices) {
                val prv = chapterCache[prevChIdx]
                if (prv != null && prv.pages.isNotEmpty()) {
                    val totalPgs = prv.pages.size.coerceAtLeast(1)
                    val lastStart = if (isDualPage) ((prv.pages.size - 1) / 2) * 2 else prv.pages.size - 1
                    SpreadSnapshot(
                        chapterIndex = prevChIdx,
                        chapterTitle = prv.title,
                        firstPage = prv.pages.getOrNull(lastStart),
                        secondPage = if (isDualPage) prv.pages.getOrNull(lastStart + 1) else null,
                        totalPagesInChapter = totalPgs,
                        overallProgressPercent = computeProgressPercentFor(prevChIdx, lastStart, totalPgs),
                    )
                } else {
                    SpreadSnapshot(
                        chapterIndex = prevChIdx,
                        chapterTitle = rawChapters.getOrNull(prevChIdx)?.title.orEmpty(),
                        firstPage = null,
                        secondPage = null,
                        totalPagesInChapter = 1,
                        overallProgressPercent = computeProgressPercentFor(prevChIdx, 0, 1),
                    )
                }
            } else null
        }
    }

    val onNextSpreadAction by rememberUpdatedState {
        val step = if (isDualPage) 2 else 1
        if (pages.isEmpty()) {
            false
        } else if (currentPageIndex + step < pages.size) {
            currentPageIndex += step
            true
        } else if (currentChapterIndex + 1 < rawChapters.size) {
            currentChapterIndex += 1
            targetCharOffset = 0
            currentPageIndex = 0
            true
        } else {
            toastMessage = "已經是最後一頁了"
            false
        }
    }

    val onPrevSpreadAction by rememberUpdatedState {
        val step = if (isDualPage) 2 else 1
        if (pages.isEmpty()) {
            false
        } else if (currentPageIndex - step >= 0) {
            currentPageIndex -= step
            true
        } else if (currentChapterIndex - 1 >= 0) {
            val prevIdx = currentChapterIndex - 1
            val prevPages = chapterCache[prevIdx]?.pages
            currentChapterIndex = prevIdx
            if (prevPages != null && prevPages.isNotEmpty()) {
                val lastStart = if (isDualPage) ((prevPages.size - 1) / 2) * 2 else prevPages.size - 1
                currentPageIndex = lastStart
                targetCharOffset = prevPages[lastStart].startOffset
            } else {
                targetCharOffset = Int.MAX_VALUE
            }
            true
        } else {
            toastMessage = "已經是第一頁了"
            false
        }
    }

    val onBoundaryAction by rememberUpdatedState { isEnd: Boolean ->
        toastMessage = if (isEnd) {
            "已經是最後一頁了"
        } else if (settings.writingMode == WritingMode.VERTICAL && settings.verticalNaturalSwipe) {
            "已經是第一頁（直排模式向右滑為下一頁，可在設定切換方向）"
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

    // Active bookmarks matching the currently visible spread
    val activePageBookmarks = remember(bookmarks, currentChapterIndex, currentPageIndex, pages, isDualPage) {
        val p1 = pages.getOrNull(currentPageIndex)
        val p2 = if (isDualPage) pages.getOrNull(currentPageIndex + 1) else null
        if (p1 == null) {
            emptyList()
        } else {
            val endOff = p2?.endOffset ?: p1.endOffset
            bookmarks.filter { bm ->
                bm.chapterIndex == currentChapterIndex && bm.charOffset in p1.startOffset..endOff
            }
        }
    }
    val hasBookmarkOnCurrentSpread = activePageBookmarks.isNotEmpty()

    val currentProgressPercent = remember(currentChapterIndex, currentPageIndex, pages, isDualPage, chapterPrefixChars) {
        val frac = computeCurrentProgress()?.second ?: 0f
        (frac * 100f).roundToInt().coerceIn(0, 100)
    }

    val isRtlSlider = settings.writingMode == WritingMode.VERTICAL && settings.verticalNaturalSwipe

    ReadifyReaderTheme(
        readerTheme = settings.theme,
        eInkMode = settings.eInkMode,
        systemDark = systemDark,
    ) {
        val scheme = MaterialTheme.colorScheme
        val eInk = settings.eInkMode || resolvedReaderTheme == ReaderTheme.EINK

        Box(
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(rootFocusRequester)
                .focusable()
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    ReaderCanvasView(ctx).also { view ->
                        canvasViewRef = view
                        view.listener = object : ReaderCanvasView.Listener {
                            override fun onRequestNextSpread(): Boolean = onNextSpreadAction()
                            override fun onRequestPrevSpread(): Boolean = onPrevSpreadAction()
                            override fun onToggleMenu() = onToggleMenuAction()
                            override fun onDismissMenu() {
                                showSettingsSheet = false
                                showQuickSwitchRow = false
                                showMenu = false
                            }
                            override fun onBoundaryReached(isEnd: Boolean) = onBoundaryAction(isEnd)
                            override fun onViewportReady(w: Int, h: Int, density: Float) {
                                viewportWidthPx = w
                                viewportHeightPx = h
                                viewportDensity = density
                            }
                        }
                    }
                },
                update = { view ->
                    view.updateState(
                        newSettings = settings,
                        bookTitle = ChineseConverter.convert(book.title, settings.chineseConvertMode),
                        totalChapters = rawChapters.size.coerceAtLeast(1),
                        currentSpread = currentSpread,
                        nextSpread = nextSpread,
                        prevSpread = prevSpread,
                    )
                },
            )

            val showLoadingOverlay = com.inkflow.reader.ui.theme.rememberDelayedLoading(isLoading)
            if (isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(resolvedReaderTheme.bgColor)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (showLoadingOverlay) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ReadifyProgressIndicator(eInkLabel = "解析中")
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = if (book.format == BookFormat.PDF) "正在擷取 PDF 文字重排…" else "正在解析電子書…",
                                color = Color(resolvedReaderTheme.textColor),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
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
                                    text = ChineseConverter.convert(book.title, settings.chineseConvertMode),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = barFg,
                                )
                                Text(
                                    text = currentChapterData?.title?.ifBlank { "第 ${currentChapterIndex + 1} 章" }
                                        ?: "第 ${currentChapterIndex + 1} / ${rawChapters.size.coerceAtLeast(1)} 章",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = barSubFg,
                                )
                            }

                            if (onSwitchBackToPdfOriginal != null) {
                                QuickToggleChip(
                                    label = "原版 PDF",
                                    active = true,
                                    eInkMode = eInk,
                                    onClick = {
                                        showMenu = false
                                        onSwitchBackToPdfOriginal()
                                    },
                                )
                                Spacer(Modifier.width(4.dp))
                            }

                            IconButton(onClick = { showSearchDialog = true }) {
                                Icon(Icons.Default.Search, contentDescription = "全書搜尋", tint = barFg)
                            }

                            IconButton(
                                onClick = {
                                    if (hasBookmarkOnCurrentSpread) {
                                        activePageBookmarks.forEach { bm -> repository.deleteBookmark(bm.id) }
                                        bookmarks = repository.loadBookmarksForBook(book.id)
                                        toastMessage = "已移除本頁書籤"
                                    } else {
                                        val title = currentChapterData?.title
                                        val pg = pages.getOrNull(currentPageIndex)
                                        if (title != null && pg != null) {
                                            val preview = pg.lines.joinToString("") { it.text }.trim().take(50)
                                            val bm = BookmarkItem(
                                            id = UUID.randomUUID().toString(),
                                            bookId = book.id,
                                            chapterIndex = currentChapterIndex,
                                            chapterTitle = title,
                                            charOffset = pg.startOffset,
                                            preview = preview.ifBlank { title },
                                        )
                                        repository.addBookmark(bm)
                                        bookmarks = repository.loadBookmarksForBook(book.id)
                                        toastMessage = "已加入書籤"
                                    }
                                }
                            }
                        ) {
                                Icon(
                                    imageVector = if (hasBookmarkOnCurrentSpread) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                                    contentDescription = if (hasBookmarkOnCurrentSpread) "移除書籤" else "加入書籤",
                                    tint = when {
                                        eInk -> Color.Black
                                        hasBookmarkOnCurrentSpread -> scheme.tertiary
                                        else -> barFg
                                    },
                                )
                            }
                        }
                        syncStatusStrip?.invoke()
                    }
                }

                // ---------------- Bottom HUD Dock (max 640dp on tablets/landscape) ----------------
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
                            // Quick-toggle strip (expandable via "快速切換")
                            if (showQuickSwitchRow) {
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    contentPadding = PaddingValues(vertical = 2.dp),
                                ) {
                                    item {
                                        QuickToggleChip(
                                            label = if (settings.writingMode == WritingMode.VERTICAL) "直排閱讀" else "橫排閱讀",
                                            active = settings.writingMode == WritingMode.VERTICAL,
                                            eInkMode = eInk,
                                            onClick = {
                                                val nextMode = if (settings.writingMode == WritingMode.VERTICAL) {
                                                    WritingMode.HORIZONTAL
                                                } else {
                                                    WritingMode.VERTICAL
                                                }
                                                onSettingsChange(settings.copy(writingMode = nextMode))
                                            },
                                        )
                                    }
                                    item {
                                        QuickToggleChip(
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
                                    item {
                                        QuickToggleChip(
                                            label = settings.chineseConvertMode.label,
                                            active = settings.chineseConvertMode != ChineseConvertMode.ORIGINAL,
                                            eInkMode = eInk,
                                            onClick = {
                                                val nextConv = when (settings.chineseConvertMode) {
                                                    ChineseConvertMode.ORIGINAL -> ChineseConvertMode.TO_TRADITIONAL_TW
                                                    ChineseConvertMode.TO_TRADITIONAL_TW -> ChineseConvertMode.TO_SIMPLIFIED
                                                    ChineseConvertMode.TO_SIMPLIFIED -> ChineseConvertMode.ORIGINAL
                                                }
                                                onSettingsChange(settings.copy(chineseConvertMode = nextConv))
                                            },
                                        )
                                    }
                                    item {
                                        QuickToggleChip(
                                            label = "電子紙",
                                            active = settings.eInkMode,
                                            eInkMode = eInk,
                                            onClick = { toggleEInkCleanly(!settings.eInkMode) },
                                        )
                                    }
                                }
                                HorizontalDivider(color = if (eInk) Color.Black else scheme.outlineVariant)
                            }

                            // Page & Book Progress Readout
                            val totalChPages = pages.size.coerceAtLeast(1)
                            val displayEndPage = if (isDualPage && currentPageIndex + 1 < totalChPages) {
                                "${currentPageIndex + 1}–${currentPageIndex + 2}"
                            } else {
                                "${(currentPageIndex + 1).coerceAtMost(totalChPages)}"
                            }
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "第 $displayEndPage / $totalChPages 頁",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = barSubFg,
                                    modifier = Modifier.align(Alignment.CenterStart),
                                )
                                Text(
                                    text = "${currentProgressPercent}%",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = barFg,
                                    modifier = Modifier.align(Alignment.Center),
                                )
                                if (isRtlSlider) {
                                    Text(
                                        text = "← 右翻左進度",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = barSubFg,
                                        modifier = Modifier.align(Alignment.CenterEnd),
                                    )
                                }
                            }

                            // Chapter Buttons + RTL-aware Slider
                            if (pages.size > 1 || rawChapters.size > 1) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (isRtlSlider) {
                                        TextButton(
                                            enabled = currentChapterIndex < rawChapters.lastIndex,
                                            onClick = {
                                                currentChapterIndex = (currentChapterIndex + 1).coerceAtMost(rawChapters.lastIndex)
                                                targetCharOffset = 0
                                                currentPageIndex = 0
                                            },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        ) { Text("← 下一章") }
                                    } else {
                                        TextButton(
                                            enabled = currentChapterIndex > 0,
                                            onClick = {
                                                currentChapterIndex = (currentChapterIndex - 1).coerceAtLeast(0)
                                                targetCharOffset = 0
                                                currentPageIndex = 0
                                            },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        ) { Text("← 上一章") }
                                    }

                                    if (pages.size > 1) {
                                        val maxPageIdx = (pages.size - 1).coerceAtLeast(1)
                                        CompositionLocalProvider(
                                            LocalLayoutDirection provides if (isRtlSlider) LayoutDirection.Rtl else LayoutDirection.Ltr
                                        ) {
                                            Slider(
                                                value = currentPageIndex.coerceIn(0, maxPageIdx).toFloat(),
                                                onValueChange = { v ->
                                                    val snapped = if (isDualPage) (v.toInt() / 2) * 2 else v.toInt()
                                                    currentPageIndex = snapped.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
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

                                    if (isRtlSlider) {
                                        TextButton(
                                            enabled = currentChapterIndex > 0,
                                            onClick = {
                                                currentChapterIndex = (currentChapterIndex - 1).coerceAtLeast(0)
                                                targetCharOffset = 0
                                                currentPageIndex = 0
                                            },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        ) { Text("上一章 →") }
                                    } else {
                                        TextButton(
                                            enabled = currentChapterIndex < rawChapters.lastIndex,
                                            onClick = {
                                                currentChapterIndex = (currentChapterIndex + 1).coerceAtMost(rawChapters.lastIndex)
                                                targetCharOffset = 0
                                                currentPageIndex = 0
                                            },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        ) { Text("下一章 →") }
                                    }
                                }
                            }

                            // 4-Item Bottom Action Dock
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceAround,
                            ) {
                                BottomMenuButton(
                                    icon = Icons.AutoMirrored.Filled.List,
                                    label = "目錄/書籤",
                                    tint = barFg,
                                ) { showTocAndBookmarks = true }

                                BottomMenuButton(
                                    icon = Icons.Default.Tune,
                                    label = "快速切換",
                                    tint = if (showQuickSwitchRow) scheme.primary else barFg,
                                ) { showQuickSwitchRow = !showQuickSwitchRow }

                                BottomMenuButton(
                                    icon = Icons.Default.TextFields,
                                    label = "版面與主題",
                                    tint = barFg,
                                ) { showSettingsSheet = true }

                                BottomMenuButton(
                                    icon = Icons.Default.TouchApp,
                                    label = "九宮格",
                                    tint = barFg,
                                ) { showTapZoneDialog = true }
                            }
                        }
                    }
                }
            }

            // ---------------- In-Hierarchy Settings Panel (Outside Tap Collapses & Executes Touch Command) ----------------
            if (showSettingsSheet) {
                var settingsTab by remember { mutableStateOf(ReaderSettingsTab.THEME_AND_TURN) }
                val layersState = remember { ReaderSettingsLayersState() }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(settings.tapZones) {
                            detectTapGestures { offset ->
                                showSettingsSheet = false
                                showQuickSwitchRow = false
                                showMenu = false
                                canvasViewRef?.performOutsidePanelTap(offset.x, offset.y)
                            }
                        },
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
                        .heightIn(max = 540.dp)
                        .focusRequester(panelFocusRequester)
                        .focusable()
                        .onPreviewKeyEvent { evt ->
                            if (evt.type == KeyEventType.KeyDown && evt.key == Key.Escape) {
                                showSettingsSheet = false
                                showQuickSwitchRow = false
                                showMenu = false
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp, bottom = 2.dp),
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 20.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "版面、字體與閱讀主題",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            IconButton(
                                onClick = {
                                    showSettingsSheet = false
                                    showQuickSwitchRow = false
                                    showMenu = false
                                }
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "收起設定")
                            }
                        }

                        ReaderSettingsLayers(
                            state = layersState,
                            quickLayer = {
                                NumericSliderControl(
                                    label = "字體大小",
                                    unit = "sp",
                                    value = settings.fontSizeSp,
                                    valueRange = 12f..48f,
                                    decimals = 0,
                                    onValueChange = { onSettingsChange(settings.copy(fontSizeSp = it)) },
                                )

                                if (!eInk) {
                                    SessionBrightnessControlRow(
                                        brightness = sessionBrightness,
                                        onBrightnessChange = { sessionBrightness = it },
                                    )
                                }

                                val activeFontLabel = settings.customFontName ?: "系統預設明體（Serif）"
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "字型：$activeFontLabel",
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = {
                                            settingsTab = ReaderSettingsTab.TYPOGRAPHY
                                            layersState.expand(ReaderSettingsAnchor.FONT_LIST)
                                        },
                                    ) { Text("全部字體") }
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    ReaderLayerFilterChip(
                                        selected = settings.customFontPath == null,
                                        onClick = { onSettingsChange(settings.copy(customFontPath = null, customFontName = null)) },
                                        label = { Text("系統預設明體") },
                                        eInkMode = eInk,
                                    )
                                    quickFontChoices(availableFonts, settings.customFontPath).forEach { font ->
                                        ReaderLayerFilterChip(
                                            selected = settings.customFontPath == font.pathOrUri,
                                            onClick = {
                                                onSettingsChange(
                                                    settings.copy(customFontPath = font.pathOrUri, customFontName = font.displayName)
                                                )
                                            },
                                            label = {
                                                Text(
                                                    text = font.displayName,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.widthIn(max = 140.dp),
                                                )
                                            },
                                            eInkMode = eInk,
                                        )
                                    }
                                }

                                Text("閱讀紙張與主題色卡", style = MaterialTheme.typography.labelLarge)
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
                                ReaderLayerTabRow(
                                    selectedTab = settingsTab,
                                    onSelectTab = { settingsTab = it },
                                    eInkMode = eInk,
                                )

                                when (settingsTab) {
                                    ReaderSettingsTab.THEME_AND_TURN -> {
                                        Text(
                                            text = if (settings.eInkMode) "翻頁動畫（電子紙模式已自動停用）" else "翻頁動畫模式",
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

                                        SettingSwitchRow(
                                            title = "雙頁中間仿真書脊陰影",
                                            checked = settings.showSpineShadow,
                                            onCheckedChange = { onSettingsChange(settings.copy(showSpineShadow = it)) },
                                        )

                                        SettingSwitchRow(
                                            title = "電子紙（E-Ink）高對比模式（純黑白、零動畫）",
                                            checked = settings.eInkMode,
                                            onCheckedChange = { toggleEInkCleanly(it) },
                                        )

                                        SettingSwitchRow(
                                            title = "實體音量鍵翻頁",
                                            checked = settings.volumeKeyPageTurn,
                                            onCheckedChange = { onSettingsChange(settings.copy(volumeKeyPageTurn = it)) },
                                        )

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text("點按分區自訂（九宮格）", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                            OutlinedButton(
                                                border = BorderStroke(if (eInk) 1.25.dp else 1.dp, if (eInk) Color.Black else scheme.outline),
                                                onClick = { showTapZoneDialog = true },
                                            ) { Text("自訂") }
                                        }
                                    }

                                    ReaderSettingsTab.LAYOUT -> {
                                        Text("排版方向", style = MaterialTheme.typography.labelLarge)
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            WritingMode.entries.forEach { wm ->
                                                ReaderLayerFilterChip(
                                                    selected = settings.writingMode == wm,
                                                    onClick = { onSettingsChange(settings.copy(writingMode = wm)) },
                                                    label = { Text("${wm.label}閱讀") },
                                                    eInkMode = eInk,
                                                )
                                            }
                                        }

                                        if (settings.writingMode == WritingMode.VERTICAL) {
                                            SettingSwitchRow(
                                                title = "直排依實體書右翻左滑動（向右滑＝下一頁）",
                                                checked = settings.verticalNaturalSwipe,
                                                onCheckedChange = { onSettingsChange(settings.copy(verticalNaturalSwipe = it)) },
                                            )
                                        }

                                        Text("雙頁跨頁顯示", style = MaterialTheme.typography.labelLarge)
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

                                        HorizontalDivider(color = if (eInk) Color.Black else scheme.outlineVariant)

                                        NumericSliderControl(
                                            label = "每頁左右邊界",
                                            unit = "dp",
                                            value = settings.marginHorizontalDp,
                                            valueRange = 0f..80f,
                                            decimals = 0,
                                            onValueChange = { onSettingsChange(settings.copy(marginHorizontalDp = it)) },
                                        )

                                        NumericSliderControl(
                                            label = "每頁上下邊界",
                                            unit = "dp",
                                            value = settings.marginVerticalDp,
                                            valueRange = 0f..96f,
                                            decimals = 0,
                                            onValueChange = { onSettingsChange(settings.copy(marginVerticalDp = it)) },
                                        )

                                        HorizontalDivider(color = if (eInk) Color.Black else scheme.outlineVariant)

                                        Text("繁簡文字轉換", style = MaterialTheme.typography.labelLarge)
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            ChineseConvertMode.entries.forEach { cm ->
                                                ReaderLayerFilterChip(
                                                    selected = settings.chineseConvertMode == cm,
                                                    onClick = { onSettingsChange(settings.copy(chineseConvertMode = cm)) },
                                                    label = { Text(cm.label) },
                                                    eInkMode = eInk,
                                                )
                                            }
                                        }
                                    }

                                    ReaderSettingsTab.TYPOGRAPHY -> {
                                        SettingSwitchRow(
                                            title = "字體加粗（粗體渲染，適用所有內建與自訂字體）",
                                            checked = settings.fontBold,
                                            onCheckedChange = { onSettingsChange(settings.copy(fontBold = it)) },
                                        )

                                        NumericSliderControl(
                                            label = "字距",
                                            unit = "em",
                                            value = settings.letterSpacingEm,
                                            valueRange = 0f..0.50f,
                                            decimals = 2,
                                            onValueChange = { onSettingsChange(settings.copy(letterSpacingEm = it)) },
                                        )

                                        NumericSliderControl(
                                            label = "行距倍率",
                                            unit = "x",
                                            value = settings.lineSpacingMultiplier,
                                            valueRange = 1.10f..3.00f,
                                            decimals = 2,
                                            onValueChange = { onSettingsChange(settings.copy(lineSpacingMultiplier = it)) },
                                        )

                                        NumericSliderControl(
                                            label = "段落間距",
                                            unit = "倍行高",
                                            value = settings.paragraphSpacingEm,
                                            valueRange = 0f..3.00f,
                                            decimals = 2,
                                            onValueChange = { onSettingsChange(settings.copy(paragraphSpacingEm = it)) },
                                        )

                                        Text("段首縮排（每段開頭空幾字）", style = MaterialTheme.typography.labelLarge)
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            listOf(0, 1, 2, 3, 4).forEach { chars ->
                                                ReaderLayerFilterChip(
                                                    selected = settings.paragraphIndentChars == chars,
                                                    onClick = { onSettingsChange(settings.copy(paragraphIndentChars = chars)) },
                                                    label = { Text(if (chars == 0) "不縮排" else "${chars}字") },
                                                    eInkMode = eInk,
                                                )
                                            }
                                        }

                                        HorizontalDivider(color = if (eInk) Color.Black else scheme.outlineVariant)

                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .settingsAnchor(layersState, ReaderSettingsAnchor.FONT_LIST),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                val activeFontLabel = settings.customFontName ?: "系統預設明體（Serif）"
                                                Text("書籍字體（支援本機 /Fonts）", style = MaterialTheme.typography.labelLarge)
                                                Text(
                                                    text = "目前：$activeFontLabel",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = scheme.primary,
                                                )
                                            }
                                            IconButton(onClick = {
                                                scope.launch {
                                                    hasAllFilesPermission = FontManager.hasAllFilesAccess()
                                                    isScanningFonts = true
                                                    availableFonts = repository.scanLocalFonts(settings.customFontFolderUri)
                                                    isScanningFonts = false
                                                }
                                            }) {
                                                Icon(Icons.Default.Refresh, contentDescription = "重新掃描字體")
                                            }
                                        }

                                        if (!hasAllFilesPermission) {
                                            Surface(
                                                color = if (eInk) Color.White else scheme.secondaryContainer,
                                                shape = RoundedCornerShape(10.dp),
                                                border = if (eInk) BorderStroke(1.25.dp, Color.Black) else null,
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Column(
                                                    modifier = Modifier.padding(12.dp),
                                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                                ) {
                                                    Text(
                                                        text = "授權「所有檔案存取權」即可自動掃描本機 /Fonts 資料夾，或直接指定字體資料夾。",
                                                        style = MaterialTheme.typography.bodySmall,
                                                    )
                                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                        Button(
                                                            onClick = onRequestAllFilesAccess,
                                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                                        ) { Text("授權讀取 Fonts", style = MaterialTheme.typography.labelMedium) }
                                                        OutlinedButton(
                                                            border = BorderStroke(if (eInk) 1.25.dp else 1.dp, if (eInk) Color.Black else scheme.outline),
                                                            onClick = onPickFontsFolder,
                                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                                        ) { Text("指定資料夾", style = MaterialTheme.typography.labelMedium) }
                                                    }
                                                }
                                            }
                                        } else {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Text(
                                                    text = if (isScanningFonts) "正在掃描字體…" else "已掃描本機字體（共 ${availableFonts.size} 套）",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = scheme.onSurfaceVariant,
                                                )
                                                TextButton(onClick = onPickFontsFolder) { Text("指定資料夾") }
                                            }
                                        }

                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            ReaderLayerFilterChip(
                                                selected = settings.customFontPath == null,
                                                onClick = { onSettingsChange(settings.copy(customFontPath = null, customFontName = null)) },
                                                label = { Text("系統預設明體") },
                                                eInkMode = eInk,
                                            )
                                            availableFonts.forEach { font ->
                                                ReaderLayerFilterChip(
                                                    selected = settings.customFontPath == font.pathOrUri,
                                                    onClick = {
                                                        onSettingsChange(
                                                            settings.copy(customFontPath = font.pathOrUri, customFontName = font.displayName)
                                                        )
                                                    },
                                                    label = { Text(font.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                                    eInkMode = eInk,
                                                )
                                            }
                                        }
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }

        // ---------------- TOC (Auto-Scroll to Current Chapter) & Bookmarks Sheet ----------------
        if (showTocAndBookmarks) {
            var selectedTab by remember { mutableIntStateOf(0) }
            val tocListState = rememberLazyListState()

            LaunchedEffect(selectedTab, currentChapterIndex, rawChapters.size) {
                if (selectedTab == 0 && currentChapterIndex in rawChapters.indices) {
                    tocListState.scrollToItem((currentChapterIndex - 2).coerceAtLeast(0))
                }
            }

            ModalBottomSheet(
                onDismissRequest = { showTocAndBookmarks = false },
                containerColor = if (eInk) Color.White else scheme.surfaceContainerLow,
                contentColor = scheme.onSurface,
                tonalElevation = 0.dp,
                scrimColor = if (eInk) Color.Black.copy(alpha = 0.25f) else BottomSheetDefaults.ScrimColor,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 540.dp)
                        .navigationBarsPadding(),
                ) {
                    TabRow(
                        selectedTabIndex = selectedTab,
                        containerColor = Color.Transparent,
                        contentColor = scheme.onSurface,
                    ) {
                        Tab(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            text = { Text("目錄 (${rawChapters.size})") },
                        )
                        Tab(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            text = { Text("書籤 (${bookmarks.size})") },
                        )
                    }

                    if (selectedTab == 0) {
                        LazyColumn(
                            state = tocListState,
                            contentPadding = PaddingValues(12.dp),
                        ) {
                            items(rawChapters, key = { it.index }) { ch ->
                                val isCurrent = ch.index == currentChapterIndex
                                Surface(
                                    color = when {
                                        isCurrent && eInk -> Color(0xFFEDEDED)
                                        isCurrent -> scheme.primaryContainer.copy(alpha = 0.6f)
                                        else -> Color.Transparent
                                    },
                                    border = if (isCurrent && eInk) BorderStroke(1.25.dp, Color.Black) else null,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            currentChapterIndex = ch.index
                                            targetCharOffset = 0
                                            currentPageIndex = 0
                                            showTocAndBookmarks = false
                                            showMenu = false
                                        },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(vertical = 11.dp, horizontal = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "%02d".format(ch.index + 1),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (isCurrent) scheme.primary else scheme.onSurfaceVariant,
                                            modifier = Modifier.width(34.dp),
                                        )
                                        Text(
                                            text = ChineseConverter.convert(ch.title, settings.chineseConvertMode),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                            color = if (isCurrent) scheme.primary else scheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (isCurrent) {
                                            Spacer(Modifier.width(8.dp))
                                            Surface(
                                                color = if (eInk) Color.Black else scheme.primary,
                                                shape = RoundedCornerShape(12.dp),
                                            ) {
                                                Text(
                                                    text = "閱讀中",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (eInk) Color.White else scheme.onPrimary,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                                if (!isCurrent) {
                                    HorizontalDivider(
                                        color = scheme.outlineVariant.copy(alpha = 0.6f),
                                        modifier = Modifier.padding(horizontal = 10.dp),
                                    )
                                }
                            }
                        }
                    } else {
                        if (bookmarks.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(40.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "尚未加入任何書籤\n點擊閱讀器右上角書籤圖示即可收藏當前段落",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        } else {
                            LazyColumn(contentPadding = PaddingValues(12.dp)) {
                                items(bookmarks, key = { it.id }) { bm ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                if (rawChapters.isNotEmpty()) {
                                                    jumpTo(bm.chapterIndex.coerceIn(0, rawChapters.lastIndex), bm.charOffset.coerceAtLeast(0))
                                                }
                                                showTocAndBookmarks = false
                                                showMenu = false
                                            }
                                            .padding(vertical = 10.dp, horizontal = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            Icons.Default.Bookmark,
                                            contentDescription = null,
                                            tint = if (eInk) Color.Black else scheme.tertiary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                text = bm.chapterTitle,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = scheme.primary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = bm.preview,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = scheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        IconButton(onClick = {
                                            repository.deleteBookmark(bm.id)
                                            bookmarks = repository.loadBookmarksForBook(book.id)
                                        }) {
                                            Icon(Icons.Default.Delete, contentDescription = "刪除書籤")
                                        }
                                    }
                                    HorizontalDivider(color = scheme.outlineVariant)
                                }
                            }
                        }
                    }
                }
            }
        }

        // ---------------- Async Full-Book Search with ChineseConverter & Highlighting ----------------
        if (showSearchDialog) {
            var query by remember { mutableStateOf("") }
            var results by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
            var isSearching by remember { mutableStateOf(false) }
            var effectiveMatchKeyword by remember { mutableStateOf("") }

            LaunchedEffect(query, rawChapters, settings.chineseConvertMode) {
                val rawQ = query.trim()
                if (rawQ.isEmpty()) {
                    results = emptyList()
                    effectiveMatchKeyword = ""
                    isSearching = false
                    return@LaunchedEffect
                }
                isSearching = true
                delay(160) // light debounce while typing
                val (computedHits, convertedKeyword) = withContext(Dispatchers.Default) {
                    val convQ = ChineseConverter.convert(rawQ, settings.chineseConvertMode).ifBlank { rawQ }
                    val hits = mutableListOf<SearchHit>()
                    for (ch in rawChapters) {
                        val convTitle = ChineseConverter.convert(ch.title, settings.chineseConvertMode)
                        val convBody = ChineseConverter.convert(ch.content, settings.chineseConvertMode)
                        var idx = convBody.indexOf(convQ, ignoreCase = true)
                        while (idx >= 0 && hits.size < 100) {
                            val s = (idx - 18).coerceAtLeast(0)
                            val e = (idx + convQ.length + 28).coerceAtMost(convBody.length)
                            hits.add(
                                SearchHit(
                                    chapterIndex = ch.index,
                                    chapterTitle = convTitle,
                                    charOffset = SearchHitLocator.paginatedOffset(convTitle, convBody, idx, settings.paragraphIndentChars),
                                    snippet = convBody.substring(s, e).replace("\n", " "),
                                )
                            )
                            idx = convBody.indexOf(convQ, idx + convQ.length.coerceAtLeast(1), ignoreCase = true)
                        }
                        if (hits.size >= 100) break
                    }
                    hits to convQ
                }
                results = computedHits
                effectiveMatchKeyword = convertedKeyword
                isSearching = false
            }

            AlertDialog(
                onDismissRequest = { showSearchDialog = false },
                containerColor = if (eInk) Color.White else scheme.surface,
                tonalElevation = if (eInk) 0.dp else 4.dp,
                title = { Text("全書文字搜尋", fontWeight = FontWeight.Bold) },
                text = {
                    Column(modifier = Modifier.heightIn(max = 440.dp)) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            label = { Text("輸入關鍵字（自動支援繁簡比對）") },
                            trailingIcon = {
                                if (query.isNotEmpty()) {
                                    IconButton(onClick = { query = "" }) {
                                        Icon(Icons.Default.Close, contentDescription = "清除")
                                    }
                                }
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        if (query.trim().isNotEmpty()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(bottom = 6.dp),
                            ) {
                                if (isSearching) {
                                    ReadifyProgressIndicator(size = 16.dp, strokeWidth = 2.dp, eInkLabel = "搜尋中")
                                    Text("正在搜尋全書章節…", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                                } else {
                                    val countSuffix = if (results.size >= 100) "100+" else "${results.size}"
                                    Text(
                                        text = "共找到 $countSuffix 處相符段落",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = scheme.primary,
                                    )
                                }
                            }
                        }

                        LazyColumn {
                            items(results) { hit ->
                                val highlightedSnippet = remember(hit.snippet, effectiveMatchKeyword, eInk, scheme.primaryContainer, scheme.onPrimaryContainer) {
                                    buildHighlightedSnippet(
                                        snippet = "…${hit.snippet}…",
                                        keyword = effectiveMatchKeyword,
                                        highlightBg = if (eInk) Color.Black else scheme.primaryContainer,
                                        highlightFg = if (eInk) Color.White else scheme.onPrimaryContainer,
                                    )
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            jumpTo(hit.chapterIndex, hit.charOffset, searchHit = hit)
                                            showSearchDialog = false
                                            showMenu = false
                                        }
                                        .padding(vertical = 8.dp, horizontal = 4.dp),
                                ) {
                                    Text(
                                        text = hit.chapterTitle,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = scheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = highlightedSnippet,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = scheme.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                HorizontalDivider(color = scheme.outlineVariant)
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showSearchDialog = false }) { Text("關閉") }
                },
            )
        }

        // ---------------- 3×3 Tap-Zone Grid Editor ----------------
        if (showTapZoneDialog) {
            AlertDialog(
                onDismissRequest = { showTapZoneDialog = false },
                containerColor = if (eInk) Color.White else scheme.surface,
                tonalElevation = if (eInk) 0.dp else 4.dp,
                title = { Text("自訂九宮格點擊區域", fontWeight = FontWeight.Bold) },
                text = {
                    TapZoneGridEditor(
                        tapZones = settings.tapZones,
                        eInkMode = eInk,
                        leftPresetLabel = "套用橫書預設",
                        rightPresetLabel = "套用直書預設",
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
                    TextButton(onClick = { showTapZoneDialog = false }) { Text("完成") }
                },
            )
        }
    }
}

private fun buildHighlightedSnippet(
    snippet: String,
    keyword: String,
    highlightBg: Color,
    highlightFg: Color,
): AnnotatedString {
    if (keyword.isBlank()) return AnnotatedString(snippet)
    return buildAnnotatedString {
        var cursor = 0
        var matchIdx = snippet.indexOf(keyword, startIndex = cursor, ignoreCase = true)
        while (matchIdx >= 0) {
            if (matchIdx > cursor) {
                append(snippet.substring(cursor, matchIdx))
            }
            val endIdx = (matchIdx + keyword.length).coerceAtMost(snippet.length)
            withStyle(
                SpanStyle(
                    background = highlightBg,
                    color = highlightFg,
                    fontWeight = FontWeight.Bold,
                )
            ) {
                append(snippet.substring(matchIdx, endIdx))
            }
            cursor = endIdx
            matchIdx = snippet.indexOf(keyword, startIndex = cursor, ignoreCase = true)
        }
        if (cursor < snippet.length) {
            append(snippet.substring(cursor))
        }
    }
}

/**
 * Visual color-swatch selector for System / Day / Sepia / Night / E-Ink themes.
 * Shared across text and comic/PDF reader settings sheets.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderThemeSwatchSelector(
    currentTheme: ReaderTheme,
    eInkMode: Boolean,
    systemDark: Boolean,
    onSelectTheme: (ReaderTheme) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ReaderTheme.entries.forEach { theme ->
            val isSelected = if (theme == ReaderTheme.EINK) {
                eInkMode || currentTheme == ReaderTheme.EINK
            } else {
                !eInkMode && currentTheme == theme
            }
            val (swatchBg, swatchFg) = when (theme) {
                ReaderTheme.SYSTEM -> if (systemDark) Color(0xFF181C1E) to Color(0xFFE3E6E5) else Color(0xFFFAF8F5) to Color(0xFF1B1F1E)
                ReaderTheme.DAY -> Color(0xFFFAF8F5) to Color(0xFF1B1F1E)
                ReaderTheme.SEPIA -> Color(0xFFF5EFE0) to Color(0xFF3B2F23)
                ReaderTheme.NIGHT -> Color(0xFF181C1E) to Color(0xFFE3E6E5)
                ReaderTheme.EINK -> Color(0xFFFFFFFF) to Color(0xFF000000)
            }
            val shortLabel = when (theme) {
                ReaderTheme.SYSTEM -> "跟隨系統"
                ReaderTheme.DAY -> "淺色宣紙"
                ReaderTheme.SEPIA -> "護眼米黃"
                ReaderTheme.NIGHT -> "深色玄墨"
                ReaderTheme.EINK -> "電子紙"
            }

            Surface(
                onClick = { onSelectTheme(theme) },
                color = swatchBg,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(
                    width = when {
                        isSelected -> 2.dp
                        eInkMode -> 1.25.dp
                        else -> 1.dp
                    },
                    color = when {
                        eInkMode -> Color.Black
                        isSelected -> scheme.primary
                        theme == ReaderTheme.EINK -> Color.Black
                        else -> Color(0xFF8A918F).copy(alpha = 0.55f)
                    },
                ),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .then(
                                if (eInkMode) {
                                    Modifier.border(1.dp, swatchFg, CircleShape)
                                } else {
                                    Modifier.background(swatchFg.copy(alpha = 0.12f))
                                }
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isSelected) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = null,
                                tint = swatchFg,
                                modifier = Modifier.size(13.dp),
                            )
                        } else {
                            Text(
                                text = "文",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Serif),
                                fontWeight = FontWeight.Bold,
                                color = swatchFg,
                            )
                        }
                    }
                    Text(
                        text = shortLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = swatchFg,
                    )
                }
            }
        }
    }
}

/**
 * Combined Slider + Compact Direct Numeric Input (BasicTextField so text is never clipped).
 */
@Composable
private fun NumericSliderControl(
    label: String,
    unit: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    decimals: Int,
    onValueChange: (Float) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val scheme = MaterialTheme.colorScheme
    val eInk = LocalEInkMode.current
    fun formatVal(v: Float): String = if (decimals == 0) v.toInt().toString() else "%.${decimals}f".format(v)

    var textValue by remember { mutableStateOf(formatVal(value)) }
    var isFocused by remember { mutableStateOf(false) }

    LaunchedEffect(value, isFocused) {
        if (!isFocused) {
            textValue = formatVal(value)
        }
    }

    fun commitText() {
        val parsed = textValue.trim().toFloatOrNull()
        if (parsed != null) {
            val clamped = parsed.coerceIn(valueRange.start, valueRange.endInclusive)
            onValueChange(clamped)
            textValue = formatVal(clamped)
        } else {
            textValue = formatVal(value)
        }
    }

    val borderColor = if (eInk) Color.Black else if (isFocused) scheme.primary else scheme.outline
    val borderWidth = if (eInk) (if (isFocused) 1.5.dp else 1.25.dp) else 1.dp
    val fieldBg = if (eInk) Color.White else scheme.surfaceVariant.copy(alpha = 0.5f)
    val textColor = if (eInk) Color.Black else scheme.onSurface

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .width(74.dp)
                        .height(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(fieldBg)
                        .border(borderWidth, borderColor, RoundedCornerShape(8.dp))
                        .padding(horizontal = 6.dp),
                ) {
                    BasicTextField(
                        value = textValue,
                        onValueChange = { input ->
                            val filtered = input.filter { it.isDigit() || (decimals > 0 && it == '.') }
                            if (filtered.count { it == '.' } <= 1) {
                                textValue = filtered
                                filtered.toFloatOrNull()?.let { parsed ->
                                    if (parsed in valueRange.start..valueRange.endInclusive) {
                                        onValueChange(parsed)
                                    }
                                }
                            }
                        },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = textColor,
                            textAlign = TextAlign.Center,
                            fontWeight = FontWeight.Medium,
                        ),
                        cursorBrush = SolidColor(scheme.primary),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = if (decimals > 0) KeyboardType.Decimal else KeyboardType.Number,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                commitText()
                                focusManager.clearFocus()
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { state ->
                                if (isFocused && !state.isFocused) {
                                    commitText()
                                }
                                isFocused = state.isFocused
                            },
                    )
                }
                Text(
                    text = unit,
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                )
            }
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = { v ->
                isFocused = false
                onValueChange(v)
            },
            valueRange = valueRange,
        )
    }
}

@Composable
private fun QuickToggleChip(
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
private fun BottomMenuButton(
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

@Composable
private fun SettingSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
