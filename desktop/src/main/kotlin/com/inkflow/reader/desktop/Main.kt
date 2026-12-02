package com.inkflow.reader.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.desktop.ui.BookshelfScreen
import com.inkflow.reader.desktop.ui.CloudSyncScreen
import com.inkflow.reader.desktop.ui.ComicFeedInput
import com.inkflow.reader.desktop.ui.ReaderScreen
import com.inkflow.reader.desktop.ui.UnifiedComicReaderScreen
import com.inkflow.reader.desktop.ui.extensions.ExtensionsHubScreen
import com.inkflow.reader.desktop.ui.extensions.OnlineWorkScreen
import com.inkflow.reader.desktop.ui.extensions.SourceBrowseScreen
import com.inkflow.reader.extensions.*
import com.inkflow.reader.model.*
import com.inkflow.reader.sync.CloudSyncManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage
import java.awt.Dimension
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetAdapter
import java.awt.dnd.DropTargetDropEvent
import java.io.File
import javax.swing.UIManager

private val ReadifyLightScheme = lightColorScheme(
    primary = Color(0xFF1A5B92),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E6F7),
    onPrimaryContainer = Color(0xFF0A2742),
    secondary = Color(0xFF3E637A),
    secondaryContainer = Color(0xFFDCE8F2),
    onSecondaryContainer = Color(0xFF142A38),
    background = Color(0xFFF7F9FC),
    surface = Color.White
)

private val ReadifyDarkScheme = darkColorScheme(
    primary = Color(0xFF7CC0FF),
    onPrimary = Color(0xFF003258),
    primaryContainer = Color(0xFF14456E),
    onPrimaryContainer = Color(0xFFD6E8FF),
    secondary = Color(0xFFA2C9E4),
    secondaryContainer = Color(0xFF263E50),
    onSecondaryContainer = Color(0xFFD4E6F5),
    background = Color(0xFF111418),
    surface = Color(0xFF181C21)
)

private val ReadifyEInkScheme = lightColorScheme(
    primary = Color.Black,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEAEAEA),
    onPrimaryContainer = Color.Black,
    secondary = Color(0xFF222222),
    secondaryContainer = Color(0xFFF0F0F0),
    onSecondaryContainer = Color.Black,
    background = Color.White,
    surface = Color.White,
    onSurface = Color.Black,
    onBackground = Color.Black
)

fun main(args: Array<String>) {
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }

    val repository = AppRepository()
    val extensionManager = ExtensionManager.getInstance()
    val onlineRepository = OnlineLibraryRepository.getInstance()
    val syncManager = CloudSyncManager(repository)

    val initialCliFiles = args.map { File(it) }.filter { it.exists() }

    application {
        val windowState = rememberWindowState(
            size = DpSize(1280.dp, 840.dp),
            position = WindowPosition(Alignment.Center)
        )

        val appIconPainter = remember {
            runCatching {
                val stream = Thread.currentThread().contextClassLoader.getResourceAsStream("icon.png")
                val bytes = stream?.use { it.readBytes() }
                if (bytes != null && bytes.isNotEmpty()) {
                    BitmapPainter(SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap())
                } else null
            }.getOrNull()
        }

        val scope = rememberCoroutineScope()
        var books by remember { mutableStateOf(repository.loadBooks()) }
        var savedFolders by remember { mutableStateOf(repository.loadSavedFolders()) }
        var currentBookshelfFolder by remember { mutableStateOf("") }
        var settings by remember { mutableStateOf(repository.loadSettings()) }
        val onlineWorksMap by onlineRepository.worksFlow.collectAsState()

        var activeBook by remember { mutableStateOf<BookItem?>(null) }
        var showCloudSync by remember { mutableStateOf(false) }
        var showExtensionsHub by remember { mutableStateOf(false) }
        var activeBrowseSource by remember { mutableStateOf<DesktopCatalogueSource?>(null) }
        var activeOnlineWork by remember { mutableStateOf<OnlineWorkRecord?>(null) }
        var activeOnlineReader by remember { mutableStateOf<Triple<OnlineWorkRecord, OnlineChapterRecord, Int>?>(null) }

        var isImporting by remember { mutableStateOf(false) }
        var statusBanner by remember { mutableStateOf<String?>(null) }

        fun reloadShelfState() {
            books = repository.loadBooks()
            savedFolders = repository.loadSavedFolders()
        }

        fun updateAndSaveSettings(next: ReaderSettings) {
            settings = next
            repository.saveSettings(next)
        }

        fun formatBatchSummary(prefix: String, res: BatchImportResult): String {
            if (res.importedCount == 0 && res.skippedDuplicateCount == 0 && res.unsupportedCount == 0 && res.failedCount == 0) {
                return "${prefix}內找不到支援的電子書或漫畫檔案"
            }
            if (res.importedCount == 1 && res.skippedDuplicateCount == 0 && res.unsupportedCount == 0 && res.failedCount == 0 && res.lastImportedTitle != null) {
                return "已成功匯入「${res.lastImportedTitle}」"
            }
            val parts = mutableListOf<String>()
            parts.add("成功 ${res.importedCount} 本")
            if (res.skippedDuplicateCount > 0) parts.add("略過重複 ${res.skippedDuplicateCount} 本")
            if (res.unsupportedCount > 0) parts.add("不支援格式 ${res.unsupportedCount} 個")
            if (res.failedCount > 0) parts.add("失敗 ${res.failedCount} 個")
            return "${prefix}完成：${parts.joinToString("、")}"
        }

        fun handleDroppedOrPickedFiles(files: List<File>, label: String) {
            if (files.isEmpty() || isImporting) return
            // Special case: single .apk extension package
            if (files.size == 1 && files[0].isFile && files[0].extension.equals("apk", ignoreCase = true)) {
                val apkFile = files[0]
                scope.launch {
                    isImporting = true
                    statusBanner = "正在安裝擴充套件：${apkFile.name}…"
                    val res = extensionManager.installLocalApkFile(apkFile)
                    statusBanner = res.fold(
                        onSuccess = {
                            showExtensionsHub = true
                            "已安裝並啟用擴充套件「${it.name}」！"
                        },
                        onFailure = { "安裝擴充套件失敗：${it.message}" }
                    )
                    isImporting = false
                }
                return
            }

            val targetFolder = currentBookshelfFolder
            scope.launch {
                isImporting = true
                statusBanner = "正在準備${label}…"
                val res = repository.importBooksFromFiles(files, targetFolder) { cur, total, name ->
                    withContext(Dispatchers.Main) {
                        statusBanner = "正在匯入 ($cur / $total)：$name"
                        if (cur % 3 == 0) reloadShelfState()
                    }
                }
                reloadShelfState()
                statusBanner = formatBatchSummary(label, res)
                isImporting = false
            }
        }

        fun triggerPostExitAutoSync() {
            val syncCfg = repository.loadCloudSyncConfig()
            if (syncCfg.shouldAutoSync) {
                scope.launch {
                    if (!isImporting) statusBanner = "正在自動同步閱讀進度至雲端…"
                    val res = syncManager.syncNow(
                        config = syncCfg,
                        onConfigUpdated = {},
                        onProgress = {}
                    )
                    reloadShelfState()
                    settings = repository.loadSettings()
                    if (!isImporting) {
                        val doneMsg = res.fold(
                            onSuccess = { "已自動同步閱讀進度（${syncCfg.activeProvider.label}）" },
                            onFailure = { "自動同步暫時略過：${it.message}" }
                        )
                        statusBanner = doneMsg
                        delay(3500L)
                        if (statusBanner == doneMsg) statusBanner = null
                    }
                }
            }
        }

        fun openShelfBook(target: BookItem) {
            if (target.format == BookFormat.ONLINE) {
                val existingWork = onlineRepository.getWork(target.localPath)
                    ?: onlineRepository.getWorkByBookId(target.id)
                if (existingWork != null) {
                    activeOnlineWork = existingWork
                } else {
                    val parsed = OnlineKeys.parseWorkKey(target.localPath)
                    if (parsed != null) {
                        val stub = OnlineWorkRecord(
                            sourceId = parsed.first,
                            sourceName = target.author,
                            workUrl = parsed.second,
                            title = target.title,
                            inShelf = true,
                            tags = target.tags,
                            folderPath = target.folderPath
                        )
                        onlineRepository.upsertWork(stub, repository)
                        activeOnlineWork = stub
                    }
                }
                return
            }

            scope.launch {
                val syncCfg = repository.loadCloudSyncConfig()
                var refreshedBook = target
                if (syncCfg.shouldAutoSync) {
                    statusBanner = "正在同步最新雲端進度…"
                    syncManager.syncNow(syncCfg, syncBookFilesOverride = false, onConfigUpdated = {}, onProgress = {})
                    reloadShelfState()
                    settings = repository.loadSettings()
                    refreshedBook = repository.loadBooks().find { it.id == target.id } ?: target
                    statusBanner = null
                }
                refreshedBook = repository.refreshContentTypeIfNeeded(refreshedBook)
                reloadShelfState()
                activeBook = refreshedBook
            }
        }

        fun navigateBackGlobal(): Boolean {
            return when {
                activeOnlineReader != null -> {
                    activeOnlineReader = null
                    reloadShelfState()
                    triggerPostExitAutoSync()
                    true
                }
                activeBook != null -> {
                    activeBook = null
                    reloadShelfState()
                    triggerPostExitAutoSync()
                    true
                }
                activeOnlineWork != null -> {
                    activeOnlineWork = null
                    reloadShelfState()
                    true
                }
                activeBrowseSource != null -> {
                    activeBrowseSource = null
                    true
                }
                showExtensionsHub -> {
                    showExtensionsHub = false
                    reloadShelfState()
                    true
                }
                showCloudSync -> {
                    showCloudSync = false
                    reloadShelfState()
                    true
                }
                currentBookshelfFolder.isNotEmpty() -> {
                    currentBookshelfFolder = FolderPaths.parentOf(currentBookshelfFolder)
                    true
                }
                else -> false
            }
        }

        LaunchedEffect(Unit) {
            onlineRepository.reconcileAllWithBookshelf(repository)
            reloadShelfState()
            if (initialCliFiles.isNotEmpty()) {
                handleDroppedOrPickedFiles(initialCliFiles, "啟動參數檔案匯入")
            }
            launch(Dispatchers.IO) {
                extensionManager.reloadAllState()
            }
        }

        Window(
            onCloseRequest = {
                extensionManager.rpcClient.shutdown()
                exitApplication()
            },
            state = windowState,
            title = "Readify v1.4.0.1 — 跨平台電子書與漫畫閱讀器",
            icon = appIconPainter,
            onKeyEvent = { evt ->
                if (evt.type == KeyEventType.KeyDown && evt.key == Key.DirectionLeft && evt.isAltPressed) {
                    navigateBackGlobal()
                } else if (evt.type == KeyEventType.KeyDown && evt.key == Key.Escape &&
                    activeBook == null && activeOnlineReader == null
                ) {
                    navigateBackGlobal()
                } else false
            }
        ) {
            // Configure minimum window size (1/3 of previous 860 width -> 280) & native OS Drag-and-Drop target once
            LaunchedEffect(window) {
                window.minimumSize = Dimension(280, 320)
                window.dropTarget = DropTarget(
                    window,
                    DnDConstants.ACTION_COPY,
                    object : DropTargetAdapter() {
                        override fun drop(dtde: DropTargetDropEvent) {
                            runCatching {
                                dtde.acceptDrop(DnDConstants.ACTION_COPY)
                                val transferable = dtde.transferable
                                if (transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                                    @Suppress("UNCHECKED_CAST")
                                    val dropped = (transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<*>)
                                        ?.filterIsInstance<File>()
                                        .orEmpty()
                                    if (dropped.isNotEmpty()) {
                                        handleDroppedOrPickedFiles(dropped, "拖放匯入")
                                    }
                                    dtde.dropComplete(true)
                                } else {
                                    dtde.dropComplete(false)
                                }
                            }.onFailure {
                                runCatching { dtde.dropComplete(false) }
                            }
                        }
                    },
                    true
                )
            }

            val systemDark = isSystemInDarkTheme()
            val colorScheme = when {
                settings.eInkMode -> ReadifyEInkScheme
                settings.isEffectiveDarkTheme(systemDark) -> ReadifyDarkScheme
                else -> ReadifyLightScheme
            }

            MaterialTheme(colorScheme = colorScheme) {
                Surface(modifier = Modifier) {
                    val curOnlineReader = activeOnlineReader
                    val curBook = activeBook
                    val curOnlineWork = activeOnlineWork
                    val curBrowseSource = activeBrowseSource

                    when {
                        curOnlineReader != null -> {
                            val (work, ch, initPg) = curOnlineReader
                            val freshWork = onlineWorksMap[work.workKey] ?: work
                            UnifiedComicReaderScreen(
                                input = ComicFeedInput.OnlineChapter(freshWork, ch, initPg),
                                settings = settings,
                                onUpdateSettings = ::updateAndSaveSettings,
                                onSaveOnlineProgress = { wk, chUrl, pg, count ->
                                    onlineRepository.saveChapterProgress(wk, chUrl, pg, count, repository)
                                },
                                onSwitchOnlineChapter = { nextChapter ->
                                    val savedPg = freshWork.chapterProgress[nextChapter.url]?.takeIf { !it.read }?.lastPageRead ?: 0
                                    activeOnlineReader = Triple(freshWork, nextChapter, savedPg)
                                },
                                onBack = {
                                    activeOnlineReader = null
                                    reloadShelfState()
                                    triggerPostExitAutoSync()
                                }
                            )
                        }

                        curBook != null -> {
                            val isVisualComicOrPdf = when (curBook.format) {
                                BookFormat.CBZ, BookFormat.CBR, BookFormat.ZIP -> true
                                BookFormat.PDF -> !settings.pdfReflowMode
                                BookFormat.EPUB, BookFormat.MOBI, BookFormat.AZW3 -> curBook.contentType == BookContentType.COMIC
                                else -> false
                            }
                            if (isVisualComicOrPdf) {
                                UnifiedComicReaderScreen(
                                    input = ComicFeedInput.LocalBook(curBook),
                                    settings = settings,
                                    onUpdateSettings = ::updateAndSaveSettings,
                                    onSaveLocalProgress = { pg, frac ->
                                        repository.updateVisualBookProgress(curBook.id, pg, frac)
                                    },
                                    onSwitchPdfToReflow = if (curBook.format == BookFormat.PDF) {
                                        { updateAndSaveSettings(settings.copy(pdfReflowMode = true)) }
                                    } else null,
                                    onBack = {
                                        activeBook = null
                                        reloadShelfState()
                                        triggerPostExitAutoSync()
                                    }
                                )
                            } else {
                                ReaderScreen(
                                    book = curBook,
                                    repository = repository,
                                    settings = settings,
                                    onUpdateSettings = ::updateAndSaveSettings,
                                    onSwitchPdfToVisual = if (curBook.format == BookFormat.PDF) {
                                        { updateAndSaveSettings(settings.copy(pdfReflowMode = false)) }
                                    } else null,
                                    onBack = {
                                        activeBook = null
                                        reloadShelfState()
                                        triggerPostExitAutoSync()
                                    }
                                )
                            }
                        }

                        curOnlineWork != null -> {
                            OnlineWorkScreen(
                                initialWork = curOnlineWork,
                                repository = repository,
                                extensionManager = extensionManager,
                                onlineRepository = onlineRepository,
                                defaultShelfFolder = currentBookshelfFolder,
                                onReadChapter = { w, c, pg -> activeOnlineReader = Triple(w, c, pg) },
                                onShelfChanged = ::reloadShelfState,
                                onBack = {
                                    activeOnlineWork = null
                                    reloadShelfState()
                                }
                            )
                        }

                        curBrowseSource != null -> {
                            SourceBrowseScreen(
                                source = curBrowseSource,
                                extensionManager = extensionManager,
                                onlineRepository = onlineRepository,
                                onSelectWork = { w -> activeOnlineWork = w },
                                onBack = { activeBrowseSource = null }
                            )
                        }

                        showExtensionsHub -> {
                            ExtensionsHubScreen(
                                extensionManager = extensionManager,
                                onOpenSource = { src -> activeBrowseSource = src },
                                onBack = {
                                    showExtensionsHub = false
                                    reloadShelfState()
                                }
                            )
                        }

                        showCloudSync -> {
                            CloudSyncScreen(
                                repository = repository,
                                syncManager = syncManager,
                                onBack = {
                                    showCloudSync = false
                                    reloadShelfState()
                                    settings = repository.loadSettings()
                                },
                                onDataRestoredOrSynced = {
                                    reloadShelfState()
                                    settings = repository.loadSettings()
                                }
                            )
                        }

                        else -> {
                            BookshelfScreen(
                                books = books,
                                onlineWorksMap = onlineWorksMap,
                                savedFolders = savedFolders,
                                currentFolder = currentBookshelfFolder,
                                onNavigateFolder = { currentBookshelfFolder = FolderPaths.normalize(it) },
                                settings = settings,
                                isImporting = isImporting,
                                statusBanner = statusBanner,
                                onDismissBanner = { statusBanner = null },
                                onImportFilesClick = {
                                    scope.launch {
                                        val picked = FileDialogs.pickBookFiles(window)
                                        if (picked.isNotEmpty()) handleDroppedOrPickedFiles(picked, "檔案匯入")
                                    }
                                },
                                onImportFolderClick = {
                                    scope.launch {
                                        val dir = FileDialogs.pickDirectory(window, "選擇要匯入的書籍或漫畫資料夾")
                                        if (dir != null) handleDroppedOrPickedFiles(listOf(dir), "資料夾匯入")
                                    }
                                },
                                onOpenBook = ::openShelfBook,
                                onOpenExtensionsHub = { showExtensionsHub = true },
                                onOpenCloudSync = { showCloudSync = true },
                                onUpdateSettings = ::updateAndSaveSettings,
                                onCreateFolder = { path ->
                                    repository.createFolder(path)
                                    reloadShelfState()
                                },
                                onRenameFolder = { oldPath, newName ->
                                    val renamed = repository.renameFolder(oldPath, newName)
                                    if (currentBookshelfFolder == oldPath) currentBookshelfFolder = renamed
                                    reloadShelfState()
                                },
                                onMoveFolder = { oldPath, newParent ->
                                    repository.moveFolder(oldPath, newParent)
                                    reloadShelfState()
                                },
                                onDeleteFolder = { path, deleteBooks ->
                                    repository.deleteFolder(path, deleteBooks)
                                    if (FolderPaths.isInsideOrEqual(currentBookshelfFolder, path)) {
                                        currentBookshelfFolder = FolderPaths.parentOf(path)
                                    }
                                    reloadShelfState()
                                },
                                onMoveBooksToFolder = { ids, dest ->
                                    repository.moveBooksToFolder(ids, dest)
                                    reloadShelfState()
                                },
                                onSetBooksReadStatus = { ids, isRead ->
                                    repository.setBooksReadStatus(ids, isRead)
                                    reloadShelfState()
                                },
                                onUpdateBookTags = { id, tags ->
                                    repository.updateBookTags(id, tags)
                                    reloadShelfState()
                                },
                                onAddBatchTags = { ids, tags ->
                                    repository.addTagsToBooks(ids, tags)
                                    reloadShelfState()
                                },
                                onToggleBookContentType = { b ->
                                    val nextType = if (b.contentType == BookContentType.COMIC) BookContentType.TEXT else BookContentType.COMIC
                                    repository.updateBookContentType(b.id, nextType)
                                    reloadShelfState()
                                },
                                onDeleteBooks = { ids ->
                                    repository.deleteBooks(ids)
                                    reloadShelfState()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
