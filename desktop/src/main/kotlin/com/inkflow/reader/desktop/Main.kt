package com.inkflow.reader.desktop

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DriveFolderUpload
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowDecoration
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.deletionProblem
import com.inkflow.reader.data.ReadingProgressSaver
import com.inkflow.reader.data.StorageHealth
import com.inkflow.reader.desktop.ui.*
import com.inkflow.reader.desktop.ui.extensions.ExtensionsHubScreen
import com.inkflow.reader.desktop.ui.extensions.OnlineWorkScreen
import com.inkflow.reader.desktop.ui.extensions.SourceBrowseScreen
import com.inkflow.reader.extensions.*
import com.inkflow.reader.model.*
import com.inkflow.reader.sync.CloudLibraryModel
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.CloudSyncCoordinator
import com.inkflow.reader.sync.CloudSyncManager
import com.inkflow.reader.sync.OAuthPkceHelper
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
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent
import java.awt.dnd.DropTargetEvent
import java.io.File
import javax.swing.SwingUtilities
import javax.swing.UIManager

@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }

    val repository = AppRepository()
    val extensionManager = ExtensionManager.getInstance()
    val onlineRepository = OnlineLibraryRepository.getInstance()
    val syncCoordinator = CloudSyncCoordinator.getInstance(repository)
    val syncManager = syncCoordinator.syncManager
    // Covers closing the window, logging off and being told to quit: progress still queued is written first.
    Runtime.getRuntime().addShutdownHook(Thread { ReadingProgressSaver.flush() })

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
        val settingsHolder = remember {
            DesktopSettingsHolder(repository) {
                syncCoordinator.scheduleSettingsAutoSync()
            }
        }
        var settings by remember { mutableStateOf(settingsHolder.settings) }
        var lastWindowLandscape by remember { mutableStateOf<Boolean?>(null) }
        LaunchedEffect(windowState.size.width, windowState.size.height) {
            val w = windowState.size.width.value
            val h = windowState.size.height.value
            if (w > 0f && h > 0f && w != h) {
                val nowLandscape = w > h
                val prev = lastWindowLandscape
                if (prev != null && prev != nowLandscape) {
                    lastWindowLandscape = nowLandscape
                    if (settings.dualPageMode != DualPageMode.AUTO) {
                        settings = settingsHolder.saveDualPageModeResetKeepTimestamp()
                    }
                } else if (prev == null) {
                    lastWindowLandscape = nowLandscape
                }
            }
        }
        val onlineWorksMap by onlineRepository.worksFlow.collectAsState()

        var activeBook by remember { mutableStateOf<BookItem?>(null) }
        var showCloudSync by remember { mutableStateOf(false) }
        var showExtensionsHub by remember { mutableStateOf(false) }
        var activeBrowseSource by remember { mutableStateOf<DesktopCatalogueSource?>(null) }
        var activeOnlineWork by remember { mutableStateOf<OnlineWorkRecord?>(null) }
        var activeOnlineReader by remember { mutableStateOf<Triple<OnlineWorkRecord, OnlineChapterRecord, Int>?>(null) }
        var topTab by remember { mutableStateOf(DesktopTopTab.SHELF) }
        var studySubPage by remember { mutableStateOf<StudySubPage>(StudySubPage.Home) }
        var studyLaunchNonce by remember { mutableIntStateOf(0) }
        var studyLaunchRequest by remember { mutableStateOf<StudyLaunchRequest?>(null) }
        var shelfSource by remember { mutableStateOf(ShelfSource.ALL) }
        var syncConfig by remember { mutableStateOf(repository.loadCloudSyncConfig()) }
        val storageNotices by StorageHealth.notices.collectAsState()

        var isImporting by remember { mutableStateOf(false) }
        var statusBanner by remember { mutableStateOf<String?>(null) }
        var isDragHovering by remember { mutableStateOf(false) }

        fun reloadShelfState() {
            // Leaving a reader comes through here, and so does the sync that follows it.
            ReadingProgressSaver.flush()
            books = repository.loadBooks()
            savedFolders = repository.loadSavedFolders()
            syncConfig = repository.loadCloudSyncConfig()
        }

        fun refreshOpenReadersFromDisk() {
            activeBook?.let { cur ->
                repository.loadBooks().find { it.id == cur.id }?.let { fresh ->
                    activeBook = fresh
                }
            }
            activeOnlineReader?.let { cur ->
                val freshWork = onlineRepository.getWork(cur.first.workKey)
                if (freshWork != null) {
                    val freshPg = freshWork.chapterProgress[cur.second.url]?.lastPageRead ?: cur.third
                    activeOnlineReader = Triple(freshWork, cur.second, freshPg)
                }
            }
        }

        val bgSyncState by syncCoordinator.state.collectAsState()
        LaunchedEffect(bgSyncState.isSyncing) {
            syncConfig = repository.loadCloudSyncConfig()
        }
        var observedSyncCompletion by remember { mutableIntStateOf(bgSyncState.lastCompletedVersion) }
        LaunchedEffect(bgSyncState.lastCompletedVersion) {
            if (bgSyncState.lastCompletedVersion != observedSyncCompletion) {
                observedSyncCompletion = bgSyncState.lastCompletedVersion
                reloadShelfState()
                settings = settingsHolder.onSyncCompleted(bgSyncState.lastSettingsUpdatedFromRemote)
                activeOnlineWork?.let { cur ->
                    onlineRepository.getWork(cur.workKey)?.let { refreshed ->
                        activeOnlineWork = refreshed
                    }
                }
                if (!bgSyncState.lastTriggerWasSilentSettings &&
                    !isImporting && !showCloudSync && topTab != DesktopTopTab.STUDY &&
                    activeBook == null && activeOnlineReader == null
                ) {
                    val summary = bgSyncState.lastCompletedSummary
                    if (!summary.isNullOrBlank()) {
                        statusBanner = summary
                        delay(3500L)
                        if (statusBanner == summary) statusBanner = null
                    }
                }
            }
        }

        fun updateAndSaveSettings(next: ReaderSettings) {
            settingsHolder.updateAndSave(next)
            settings = settingsHolder.settings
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
                val baseSummary = formatBatchSummary(label, res)
                val autoSynced = res.importedCount > 0 && syncCoordinator.enqueueAutoSyncIfConfigured(fullBookFiles = true)
                statusBanner = if (autoSynced) "$baseSummary · 已於背景啟動雙向同步" else baseSummary
                isImporting = false
            }
        }

        fun triggerPostExitAutoSync() {
            if (syncCoordinator.enqueueAutoSyncIfConfigured(fullBookFiles = true) && !isImporting) {
                statusBanner = "正在背景自動同步閱讀進度至雲端…"
            }
        }

        fun openShelfBook(target: BookItem) {
            if (target.format == BookFormat.ONLINE) {
                if (target.isInProgress) {
                    repository.markBookOpened(target.id)
                    reloadShelfState()
                }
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
                    settings = settingsHolder.reload()
                    refreshedBook = repository.loadBooks().find { it.id == target.id } ?: target
                    statusBanner = null
                }
                refreshedBook = repository.refreshContentTypeIfNeeded(refreshedBook)
                refreshedBook = repository.markBookOpened(refreshedBook.id) ?: refreshedBook
                reloadShelfState()
                activeBook = refreshedBook
            }
        }

        val shelfCloudLibrary = remember(cloudLibraryIdentity(syncConfig)) {
            val onConfigUpdated: (CloudSyncConfig) -> Unit = { syncConfig = it }
            CloudLibraryModel(
                list = {
                    val config = repository.loadCloudSyncConfig()
                    if (config.isActiveProviderConfigured) {
                        syncManager.listCloudOnlyBooks(config, onConfigUpdated)
                    } else {
                        Result.failure(IllegalStateException("尚未完成 ${config.activeProvider.label} 連線設定"))
                    }
                },
                retrieve = { book ->
                    syncManager.retrieveCloudOnlyBook(repository.loadCloudSyncConfig(), book, onConfigUpdated).onSuccess {
                        reloadShelfState()
                        syncCoordinator.enqueueAutoSyncIfConfigured()
                    }
                },
                delete = { book ->
                    syncManager.deleteCloudOnlyBook(repository.loadCloudSyncConfig(), book, onConfigUpdated)
                },
            )
        }

        // Runs outside the shelf, so that leaving it does not interrupt a download or a deletion.
        fun runShelfCloudAction(startMessage: String, action: suspend CloudLibraryModel.() -> Unit) {
            val library = shelfCloudLibrary
            if (library.state.value.busy != null) return
            scope.launch {
                // Only the cloud tab shows the state of the library itself.
                val useBanner = shelfSource != ShelfSource.CLOUD
                if (useBanner) statusBanner = startMessage
                library.action()
                if (useBanner) statusBanner = library.state.value.message
            }
        }

        fun navigateBackGlobal(): Boolean {
            return when (
                resolveDesktopBackAction(
                    showCloudSync = showCloudSync,
                    hasActiveOnlineReader = activeOnlineReader != null,
                    hasActiveBook = activeBook != null,
                    hasActiveOnlineWork = activeOnlineWork != null,
                    hasActiveBrowseSource = activeBrowseSource != null,
                    showExtensionsHub = showExtensionsHub,
                    topTab = topTab,
                    // The cloud tab shows no folder, so there is none to go up from.
                    currentBookshelfFolder = if (shelfSource == ShelfSource.CLOUD) "" else currentBookshelfFolder,
                )
            ) {
                DesktopBackAction.CLOSE_CLOUD_SYNC -> {
                    val backSub = resolveStudyBackTarget(studySubPage)
                    if (backSub != null) {
                        if (studySubPage is StudySubPage.Provider) {
                            OAuthPkceHelper.cancelActiveSession()
                        }
                        studySubPage = backSub
                    } else {
                        OAuthPkceHelper.cancelActiveSession()
                        showCloudSync = false
                        reloadShelfState()
                        settings = settingsHolder.reload()
                        refreshOpenReadersFromDisk()
                    }
                    true
                }
                DesktopBackAction.CLOSE_ONLINE_READER -> {
                    activeOnlineReader = null
                    reloadShelfState()
                    triggerPostExitAutoSync()
                    true
                }
                DesktopBackAction.CLOSE_LOCAL_READER -> {
                    activeBook = null
                    reloadShelfState()
                    triggerPostExitAutoSync()
                    true
                }
                DesktopBackAction.CLOSE_ONLINE_WORK -> {
                    activeOnlineWork = null
                    reloadShelfState()
                    true
                }
                DesktopBackAction.CLOSE_BROWSE_SOURCE -> {
                    activeBrowseSource = null
                    true
                }
                DesktopBackAction.CLOSE_EXTENSIONS_HUB -> {
                    showExtensionsHub = false
                    reloadShelfState()
                    true
                }
                DesktopBackAction.RETURN_TO_SHELF_TAB -> {
                    if (topTab == DesktopTopTab.STUDY) {
                        val backSub = resolveStudyBackTarget(studySubPage)
                        if (backSub != null) {
                            if (studySubPage is StudySubPage.Provider) {
                                OAuthPkceHelper.cancelActiveSession()
                            }
                            studySubPage = backSub
                            return true
                        }
                        OAuthPkceHelper.cancelActiveSession()
                    }
                    resolveDesktopBackTargetOnRoot(topTab)?.let { target ->
                        topTab = target
                        reloadShelfState()
                        settings = settingsHolder.reload()
                    }
                    true
                }
                DesktopBackAction.NAVIGATE_FOLDER_UP -> {
                    currentBookshelfFolder = FolderPaths.parentOf(currentBookshelfFolder)
                    true
                }
                DesktopBackAction.NONE -> false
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

        val latestDropHandler by rememberUpdatedState(::handleDroppedOrPickedFiles)
        var showWindowSystemMenu by remember { mutableStateOf(false) }
        val modalGuard = remember { DesktopModalGuard() }
        val closeMainWindow: () -> Unit = {
            extensionManager.rpcClient.shutdown()
            exitApplication()
        }

        Window(
            onCloseRequest = closeMainWindow,
            state = windowState,
            title = "Readify v1.7.2 — 跨平台電子書與漫畫閱讀器",
            icon = appIconPainter,
            // Disable Compose's built-in 8dp undecorated resizer so only WindowResizeHandles exists
            // (and is fully disabled while maximized). Keep resizable=true for AWT maximize behavior.
            decoration = WindowDecoration.Undecorated(resizerThickness = 0.dp),
            resizable = true,
            onPreviewKeyEvent = { evt ->
                handleWindowPreviewKeyEvent(
                    event = evt,
                    onOpenSystemMenu = { showWindowSystemMenu = true },
                )
            },
            onKeyEvent = { evt ->
                handleWindowKeyEvent(
                    event = evt,
                    allowEscapeBack = showCloudSync || (activeBook == null && activeOnlineReader == null),
                    onNavigateBack = ::navigateBackGlobal,
                    isModalOpen = modalGuard.isAnyModalOpen || showWindowSystemMenu,
                )
            }
        ) {
            // Keep Frame.maximizedBounds aligned with taskbar/monitor changes across AWT lifecycle events.
            DisposableEffect(window) {
                val cleanup = installMaximizedWorkAreaListener(window)
                onDispose { cleanup() }
            }
            // Configure minimum window size (280x320) & native OS Drag-and-Drop
            LaunchedEffect(window) {
                window.minimumSize = Dimension(DESKTOP_MIN_WINDOW_WIDTH, DESKTOP_MIN_WINDOW_HEIGHT)
                window.dropTarget = DropTarget(
                    window,
                    DnDConstants.ACTION_COPY,
                    object : DropTargetAdapter() {
                        override fun dragEnter(dtde: DropTargetDragEvent) {
                            if (dtde.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                                dtde.acceptDrag(DnDConstants.ACTION_COPY)
                                SwingUtilities.invokeLater { isDragHovering = true }
                            } else {
                                dtde.rejectDrag()
                            }
                        }

                        override fun dragOver(dtde: DropTargetDragEvent) {
                            if (dtde.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                                dtde.acceptDrag(DnDConstants.ACTION_COPY)
                                if (!isDragHovering) {
                                    SwingUtilities.invokeLater { isDragHovering = true }
                                }
                            } else {
                                dtde.rejectDrag()
                            }
                        }

                        override fun dragExit(dte: DropTargetEvent) {
                            SwingUtilities.invokeLater { isDragHovering = false }
                        }

                        override fun drop(dtde: DropTargetDropEvent) {
                            SwingUtilities.invokeLater { isDragHovering = false }
                            runCatching {
                                dtde.acceptDrop(DnDConstants.ACTION_COPY)
                                val transferable = dtde.transferable
                                if (transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                                    @Suppress("UNCHECKED_CAST")
                                    val dropped = (transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<*>)
                                        ?.filterIsInstance<File>()
                                        .orEmpty()
                                    if (dropped.isNotEmpty()) {
                                        SwingUtilities.invokeLater {
                                            latestDropHandler(dropped, "拖放匯入")
                                        }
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
            val curOnlineReader = activeOnlineReader
            val curBook = activeBook
            val curOnlineWork = activeOnlineWork
            val curBrowseSource = activeBrowseSource

            val currentRoute: DesktopTopRoute = resolveDesktopRoute(
                showCloudSync = showCloudSync,
                activeOnlineReader = curOnlineReader,
                activeBook = curBook,
                settings = settings,
                activeOnlineWork = curOnlineWork,
                activeBrowseSource = curBrowseSource,
                showExtensionsHub = showExtensionsHub,
                topTab = topTab,
            )
            val showTopNavBar = isDesktopTopNavVisible(
                showCloudSync = showCloudSync,
                hasActiveOnlineReader = curOnlineReader != null,
                hasActiveOnlineWork = curOnlineWork != null,
                hasActiveBrowseSource = curBrowseSource != null,
                showExtensionsHub = showExtensionsHub,
                hasActiveBook = curBook != null,
            )
            val isReaderRoute = isDesktopReaderRoute(currentRoute)
            val latestUnfinishedBook = remember(books) { findLatestUnfinishedBook(books) }

            LaunchedEffect(currentRoute) {
                syncConfig = repository.loadCloudSyncConfig()
            }

            CompositionLocalProvider(LocalDesktopModalGuard provides modalGuard) {
            ReadifyAppTheme(settings = settings, systemDark = systemDark) {
                val isFloating = windowState.placement == WindowPlacement.Floating
                Box(modifier = Modifier.fillMaxSize()) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        val titleBarContent: @Composable () -> Unit = {
                            DesktopTitleBar(
                                window = window,
                                windowState = windowState,
                                appIconPainter = appIconPainter,
                                showSystemMenu = showWindowSystemMenu,
                                onShowSystemMenuChange = { showWindowSystemMenu = it },
                                onCloseRequest = closeMainWindow,
                            )
                        }
                        if (isReaderRoute) {
                            ReadifyReaderTheme(
                                resolvedTheme = settings.resolveReaderTheme(systemDark),
                                eInkMode = settings.eInkMode,
                                content = titleBarContent,
                            )
                        } else {
                            titleBarContent()
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.background,
                            modifier = Modifier.weight(1f).fillMaxWidth()
                        ) {
                            Box(modifier = Modifier.fillMaxSize()) {
                        val animationsEnabled = LocalAnimationsEnabled.current
                        val openSyncSettingsFromStrip: () -> Unit = {
                            syncConfig = repository.loadCloudSyncConfig()
                            studySubPage = StudySubPage.Home
                            studyLaunchNonce += 1
                            studyLaunchRequest = StudyLaunchRequest(
                                destination = StudyDestination.SYNC_SETTINGS,
                                nonce = studyLaunchNonce,
                            )
                            val inOverlay = hasActiveDesktopOverlay(
                                showCloudSync = false,
                                hasActiveOnlineReader = curOnlineReader != null,
                                hasActiveOnlineWork = curOnlineWork != null,
                                hasActiveBrowseSource = curBrowseSource != null,
                                showExtensionsHub = showExtensionsHub,
                                hasActiveBook = curBook != null,
                            )
                            if (inOverlay) {
                                // Overlay mode preserves the underlying reader / hub route so Back returns cleanly.
                                showCloudSync = true
                            } else {
                                showCloudSync = false
                                topTab = DesktopTopTab.STUDY
                            }
                        }
                        val handleToggleAutoSyncFromStrip: (Boolean) -> Unit = { enabled ->
                            val latest = repository.loadCloudSyncConfig()
                            val updated = latest.copy(autoSyncOnBookOpenClose = enabled)
                            repository.saveCloudSyncConfig(updated)
                            syncConfig = updated
                        }
                        val handleManualSyncFromStrip: () -> Unit = {
                            val latest = repository.loadCloudSyncConfig()
                            syncConfig = latest
                            syncCoordinator.startManualSync(latest)
                        }
                        val globalSyncStripWithSettings: @Composable () -> Unit = {
                            SyncStatusStrip(
                                syncState = bgSyncState,
                                config = syncConfig,
                                storageNotices = storageNotices,
                                onTriggerManualSync = handleManualSyncFromStrip,
                                onToggleAutoSync = handleToggleAutoSyncFromStrip,
                                onOpenSyncSettings = openSyncSettingsFromStrip,
                            )
                        }
                        val globalSyncStripNoSettings: @Composable () -> Unit = {
                            SyncStatusStrip(
                                syncState = bgSyncState,
                                config = syncConfig,
                                storageNotices = storageNotices,
                                onTriggerManualSync = handleManualSyncFromStrip,
                                onToggleAutoSync = handleToggleAutoSyncFromStrip,
                                onOpenSyncSettings = null,
                            )
                        }
                        val handleSelectTopTab: (DesktopTopTab) -> Unit = { selected ->
                            when (selected) {
                                DesktopTopTab.SHELF -> {
                                    topTab = DesktopTopTab.SHELF
                                }
                                DesktopTopTab.READING -> {
                                    val target = findLatestUnfinishedBook(books)
                                    if (target != null) {
                                        openShelfBook(target)
                                    } else {
                                        topTab = DesktopTopTab.READING
                                    }
                                }
                                DesktopTopTab.STUDY -> {
                                    syncConfig = repository.loadCloudSyncConfig()
                                    if (topTab != DesktopTopTab.STUDY) {
                                        studySubPage = StudySubPage.Home
                                    }
                                    topTab = DesktopTopTab.STUDY
                                }
                            }
                        }
                        val renderStudyScreen: @Composable (Boolean) -> Unit = { isOverlay ->
                            StudyScreen(
                                repository = repository,
                                syncManager = syncManager,
                                syncCoordinator = syncCoordinator,
                                syncConfig = syncConfig,
                                onConfigChanged = { syncConfig = it },
                                cloudLibrary = shelfCloudLibrary,
                                extensionManager = extensionManager,
                                settings = settings,
                                onUpdateSettings = ::updateAndSaveSettings,
                                onOpenExtensionsHub = {
                                    if (isOverlay) showCloudSync = false
                                    showExtensionsHub = true
                                },
                                onBack = {
                                    reloadShelfState()
                                    settings = settingsHolder.reload()
                                    studySubPage = StudySubPage.Home
                                    if (isOverlay) {
                                        showCloudSync = false
                                        refreshOpenReadersFromDisk()
                                    } else {
                                        topTab = DesktopTopTab.SHELF
                                    }
                                },
                                onDataRestoredOrSynced = {
                                    reloadShelfState()
                                    settings = settingsHolder.reload()
                                },
                                subPage = studySubPage,
                                onSubPageChange = { studySubPage = it },
                                launchRequest = studyLaunchRequest,
                                isSyncSettingsOverlay = isOverlay,
                            )
                        }
                        val renderDesktopRoute: @Composable (DesktopTopRoute) -> Unit = { route ->
                            when (route) {
                                is DesktopTopRoute.OnlineReader -> {
                                    val freshWork = onlineWorksMap[route.work.workKey] ?: route.work
                                    UnifiedComicReaderScreen(
                                        input = ComicFeedInput.OnlineChapter(freshWork, route.chapter, route.initialPage),
                                        settings = settings,
                                        onUpdateSettings = ::updateAndSaveSettings,
                                        onSaveOnlineProgress = { wk, chUrl, pg, count ->
                                            ReadingProgressSaver.submit {
                                                onlineRepository.saveChapterProgress(wk, chUrl, pg, count, repository)
                                            }
                                        },
                                        onSwitchOnlineChapter = { nextChapter ->
                                            val savedPg = freshWork.chapterProgress[nextChapter.url]?.takeIf { !it.read }?.lastPageRead ?: 0
                                            activeOnlineReader = Triple(freshWork, nextChapter, savedPg)
                                        },
                                        onBack = {
                                            activeOnlineReader = null
                                            reloadShelfState()
                                            triggerPostExitAutoSync()
                                        },
                                        syncStatusStrip = globalSyncStripWithSettings,
                                    )
                                }

                                is DesktopTopRoute.LocalVisualReader -> {
                                    val targetBook = route.book
                                    UnifiedComicReaderScreen(
                                        input = ComicFeedInput.LocalBook(targetBook),
                                        settings = settings,
                                        onUpdateSettings = ::updateAndSaveSettings,
                                        onSaveLocalProgress = { pg, frac ->
                                            ReadingProgressSaver.submit {
                                                repository.updateVisualBookProgress(targetBook.id, pg, frac)
                                            }
                                        },
                                        onSwitchPdfToReflow = if (targetBook.format == BookFormat.PDF) {
                                            { updateAndSaveSettings(settings.copy(pdfReflowMode = true)) }
                                        } else null,
                                        onBack = {
                                            activeBook = null
                                            reloadShelfState()
                                            triggerPostExitAutoSync()
                                        },
                                        syncStatusStrip = globalSyncStripWithSettings,
                                    )
                                }

                                is DesktopTopRoute.LocalTextReader -> {
                                    val targetBook = route.book
                                    ReaderScreen(
                                        book = targetBook,
                                        repository = repository,
                                        settings = settings,
                                        onUpdateSettings = ::updateAndSaveSettings,
                                        onSwitchPdfToVisual = if (targetBook.format == BookFormat.PDF) {
                                            { updateAndSaveSettings(settings.copy(pdfReflowMode = false)) }
                                        } else null,
                                        onBack = {
                                            activeBook = null
                                            reloadShelfState()
                                            triggerPostExitAutoSync()
                                        },
                                        syncStatusStrip = globalSyncStripWithSettings,
                                    )
                                }

                                is DesktopTopRoute.OnlineWorkDetail -> {
                                    OnlineWorkScreen(
                                        initialWork = route.work,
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

                                is DesktopTopRoute.BrowseSource -> {
                                    SourceBrowseScreen(
                                        source = route.source,
                                        extensionManager = extensionManager,
                                        onlineRepository = onlineRepository,
                                        onSelectWork = { w -> activeOnlineWork = w },
                                        onBack = { activeBrowseSource = null }
                                    )
                                }

                                DesktopTopRoute.ExtensionsHub -> {
                                    ExtensionsHubScreen(
                                        extensionManager = extensionManager,
                                        onOpenSource = { src -> activeBrowseSource = src },
                                        onBack = {
                                            showExtensionsHub = false
                                            reloadShelfState()
                                        }
                                    )
                                }

                                DesktopTopRoute.CloudSync -> renderStudyScreen(true)

                                DesktopTopRoute.Study -> renderStudyScreen(false)

                                DesktopTopRoute.ReadingEmpty -> {
                                    DesktopReadingEmptyTabScreen(
                                        onGoToShelf = { topTab = DesktopTopTab.SHELF },
                                    )
                                }

                                DesktopTopRoute.Bookshelf -> {
                                    // On entering the shelf, and after a sync, which can put listed books on the shelf.
                                    LaunchedEffect(shelfCloudLibrary, bgSyncState.lastCompletedVersion) {
                                        // A quiet refresh keeps the last message, so it would leave an old error standing.
                                        shelfCloudLibrary.refresh(quiet = !shelfCloudLibrary.state.value.isError)
                                    }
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
                                            val problem = deletionProblem { repository.deleteFolder(path, deleteBooks) }
                                            if (problem != null) {
                                                reloadShelfState()
                                                statusBanner = problem
                                                return@BookshelfScreen
                                            }
                                            if (FolderPaths.isInsideOrEqual(currentBookshelfFolder, path)) {
                                                currentBookshelfFolder = FolderPaths.parentOf(path)
                                            }
                                            reloadShelfState()
                                            val autoSynced = syncCoordinator.enqueueAutoSyncIfConfigured(fullBookFiles = true)
                                            val baseMsg = if (deleteBooks) {
                                                "已刪除資料夾「$path」及內部書籍"
                                            } else {
                                                "已解散資料夾「$path」，書籍已保留並移至上一層"
                                            }
                                            statusBanner = if (autoSynced) "$baseMsg · 已於背景啟動雲端同步" else baseMsg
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
                                            val problem = deletionProblem { repository.deleteBooks(ids) }
                                            if (problem != null) {
                                                reloadShelfState()
                                                statusBanner = problem
                                                return@BookshelfScreen
                                            }
                                            reloadShelfState()
                                            val autoSynced = syncCoordinator.enqueueAutoSyncIfConfigured(fullBookFiles = true)
                                            statusBanner = if (autoSynced) {
                                                "已刪除 ${ids.size} 本書 · 已於背景啟動雲端同步刪除"
                                            } else {
                                                "已刪除 ${ids.size} 本書"
                                            }
                                        },
                                        shelfSource = shelfSource,
                                        onShelfSourceChange = { shelfSource = it },
                                        cloudLibrary = shelfCloudLibrary,
                                        onRefreshCloudLibrary = { scope.launch { shelfCloudLibrary.refresh() } },
                                        onRetrieveCloudBook = { book ->
                                            runShelfCloudAction("正在取回「${book.title}」…") { retrieve(book) }
                                        },
                                        onConfirmCloudDelete = {
                                            shelfCloudLibrary.state.value.pendingDelete?.let { book ->
                                                runShelfCloudAction("正在刪除雲端的「${book.title}」…") { confirmDelete() }
                                            }
                                        }
                                    )
                                }
                            }
                        }

                        Column(modifier = Modifier.fillMaxSize()) {
                            if (showTopNavBar) {
                                DesktopTopNavBar(
                                    selectedTab = topTab,
                                    latestUnfinishedTitle = latestUnfinishedBook?.title,
                                    onSelectTab = handleSelectTopTab,
                                )
                            }
                            if (!isReaderRoute) {
                                if (currentRoute == DesktopTopRoute.CloudSync || currentRoute == DesktopTopRoute.Study) {
                                    globalSyncStripNoSettings()
                                } else {
                                    globalSyncStripWithSettings()
                                }
                            }
                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                if (animationsEnabled) {
                                    Crossfade(
                                        targetState = currentRoute,
                                        animationSpec = tween(durationMillis = ReadifyMotionTokens.ScreenCrossfadeMs),
                                        label = "DesktopScreenCrossfade"
                                    ) { route ->
                                        renderDesktopRoute(route)
                                    }
                                } else {
                                    renderDesktopRoute(currentRoute)
                                }

                                StorageNoticeBar(modifier = Modifier.align(Alignment.BottomCenter))
                            }
                        }

                        // Interactive Drag-and-Drop Overlay
                        if (isDragHovering) {
                            val eInk = settings.eInkMode
                            val targetFolderLabel = currentBookshelfFolder.ifEmpty { "書架根目錄" }
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        if (eInk) Color.White.copy(alpha = 0.94f)
                                        else MaterialTheme.colorScheme.scrim.copy(alpha = 0.42f)
                                    )
                                    .padding(20.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(if (eInk) 8.dp else 20.dp),
                                    color = if (eInk) Color.White else MaterialTheme.colorScheme.surface,
                                    tonalElevation = if (eInk) 0.dp else 8.dp,
                                    shadowElevation = if (eInk) 0.dp else 16.dp,
                                    border = BorderStroke(
                                        width = if (eInk) 2.dp else 2.dp,
                                        color = if (eInk) Color.Black else MaterialTheme.colorScheme.primary
                                    ),
                                    modifier = Modifier
                                        .widthIn(max = 540.dp)
                                        .fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 28.dp, vertical = 32.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.DriveFolderUpload,
                                            contentDescription = null,
                                            tint = if (eInk) Color.Black else MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(48.dp)
                                        )
                                        Text(
                                            text = "放開滑鼠以匯入書籍、漫畫資料夾或 .apk 擴充套件 · 目標：$targetFolderLabel",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            textAlign = TextAlign.Center
                                        )
                                        Text(
                                            text = "支援 EPUB · TXT · PDF · CBZ · CBR · ZIP · MOBI · AZW3 · 資料夾批次掃描",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }
                        }
                    }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .floatingWindowBorder(isFloating = isFloating, eInkMode = settings.eInkMode)
                    )
                    WindowResizeHandles(window = window, enabled = isFloating)
                }
            }
            }
        }
    }
}

/**
 * Tracks whether the UI's in-memory settings were loaded while reader_settings.json was paused or absent,
 * so a later recovery or cloud restore reloads disk state instead of letting stale defaults overwrite it.
 */
internal class DesktopSettingsHolder(
    private val repository: AppRepository,
    private val onSettingsSaved: () -> Unit = {},
) {
    var settings: ReaderSettings
        private set
    var loadedWhilePaused: Boolean
        private set
    var loadedWithoutFile: Boolean
        private set

    init {
        val loaded = repository.loadSettings()
        loadedWhilePaused = repository.isSettingsWritePaused()
        loadedWithoutFile = !repository.hasSettingsFile()
        settings = if (!loadedWhilePaused && loaded.dualPageMode != DualPageMode.AUTO) {
            val existingTs = repository.loadSettingsUpdatedAtMs()
            loaded.copy(dualPageMode = DualPageMode.AUTO).also {
                repository.saveSettingsWithTimestamp(it, existingTs)
            }
        } else loaded
    }

    fun reload(): ReaderSettings {
        val fresh = repository.loadSettings()
        val pausedNow = repository.isSettingsWritePaused()
        if (!pausedNow) {
            settings = fresh
        }
        loadedWhilePaused = pausedNow
        loadedWithoutFile = !repository.hasSettingsFile()
        return settings
    }

    fun onSyncCompleted(updatedFromRemote: Boolean): ReaderSettings {
        if (updatedFromRemote ||
            loadedWhilePaused ||
            repository.isSettingsWritePaused() ||
            (loadedWithoutFile && repository.hasSettingsFile())
        ) {
            reload()
        }
        return settings
    }

    fun updateAndSave(next: ReaderSettings): Boolean {
        if (next == settings) return false
        if (loadedWhilePaused ||
            repository.isSettingsWritePaused() ||
            (loadedWithoutFile && repository.hasSettingsFile())
        ) {
            reload()
            return false
        }
        settings = next
        repository.saveSettings(next)
        loadedWithoutFile = !repository.hasSettingsFile()
        onSettingsSaved()
        return true
    }

    fun saveDualPageModeResetKeepTimestamp(): ReaderSettings {
        if (settings.dualPageMode == DualPageMode.AUTO) return settings
        if (loadedWhilePaused || repository.isSettingsWritePaused()) {
            return reload()
        }
        val reset = settings.copy(dualPageMode = DualPageMode.AUTO)
        settings = reset
        repository.saveSettingsWithTimestamp(reset, repository.loadSettingsUpdatedAtMs())
        loadedWithoutFile = !repository.hasSettingsFile()
        return settings
    }
}
