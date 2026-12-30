package com.inkflow.reader

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.deletionProblem
import com.inkflow.reader.data.StorageHealth
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.extensions.OnlineChapterRecord
import com.inkflow.reader.extensions.OnlineKeys
import com.inkflow.reader.extensions.OnlineLibraryRepository
import com.inkflow.reader.extensions.OnlineWorkRecord
import com.inkflow.reader.model.AppThemeMode
import com.inkflow.reader.model.BatchImportResult
import com.inkflow.reader.model.BookContentType
import com.inkflow.reader.model.BookFormat
import com.inkflow.reader.model.BookItem
import com.inkflow.reader.model.DualPageMode
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.sync.CloudLibraryModel
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.CloudSyncCoordinator
import com.inkflow.reader.sync.CloudSyncManager
import com.inkflow.reader.sync.OAuthPkceHelper
import com.inkflow.reader.ui.BookshelfScreen
import com.inkflow.reader.ui.ReaderScreen
import com.inkflow.reader.ui.ReaderVolumeController
import com.inkflow.reader.ui.ReadifyBottomNavBar
import com.inkflow.reader.ui.ReadingEmptyTabScreen
import com.inkflow.reader.ui.ShelfSource
import com.inkflow.reader.ui.StorageNoticeBar
import com.inkflow.reader.ui.StudyDestination
import com.inkflow.reader.ui.StudyLaunchRequest
import com.inkflow.reader.ui.StudyScreen
import com.inkflow.reader.ui.SyncStatusStrip
import com.inkflow.reader.ui.TopTab
import com.inkflow.reader.ui.VisualReaderScreen
import com.inkflow.reader.ui.applyAppThemeChangeToSettings
import com.inkflow.reader.ui.extensions.ExtensionsHubScreen
import com.inkflow.reader.ui.extensions.OnlineReaderScreen
import com.inkflow.reader.ui.extensions.OnlineWorkScreen
import com.inkflow.reader.ui.extensions.SourceBrowseScreen
import com.inkflow.reader.ui.cloudLibraryIdentity
import com.inkflow.reader.ui.continueReadingPosition
import com.inkflow.reader.ui.findLatestUnfinishedBook
import com.inkflow.reader.ui.hasActiveOverlay
import com.inkflow.reader.ui.resolveActiveRoute
import com.inkflow.reader.ui.resolveBackTargetOnRoot
import com.inkflow.reader.ui.theme.LocalAnimationsEnabled
import com.inkflow.reader.ui.theme.ReadifyMotionTokens
import com.inkflow.reader.ui.theme.ReadifyProgressIndicator
import com.inkflow.reader.ui.theme.ReadifyTheme
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import eu.kanade.tachiyomi.source.CatalogueSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class MainActivity : ComponentActivity() {

    private val volumeController = ReaderVolumeController()
    private var isReaderActive = false
    private val fontScanVersion = mutableIntStateOf(0)
    private val pendingAddRepoUrlState = mutableStateOf<String?>(null)

    override fun onResume() {
        super.onResume()
        fontScanVersion.intValue += 1
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.data?.let { uri ->
            handleIncomingUri(uri)
        }
    }

    private fun handleIncomingUri(uri: Uri) {
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        if ((scheme == "tachiyomi" || scheme == "mihon") && host == "add-repo") {
            val repoUrl = uri.getQueryParameter("url")
            if (!repoUrl.isNullOrBlank()) {
                pendingAddRepoUrlState.value = repoUrl
            }
            return
        }
        OAuthPkceHelper.handleRedirectUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        intent?.data?.let { uri -> handleIncomingUri(uri) }

        runCatching { PDFBoxResourceLoader.init(applicationContext) }

        val repository = AppRepository(applicationContext)
        val extensionManager = ExtensionManager.getInstance(applicationContext)
        val onlineRepository = OnlineLibraryRepository.getInstance(applicationContext)
        val syncCoordinator = CloudSyncCoordinator.getInstance(applicationContext)
        val syncManager = CloudSyncManager(repository)

        setContent {
            val scope = rememberCoroutineScope()
            var books by remember { mutableStateOf(repository.loadBooks()) }
            var savedFolders by remember { mutableStateOf(repository.loadSavedFolders()) }
            var currentBookshelfFolder by remember { mutableStateOf("") }
            var settings by remember {
                val loaded = repository.loadSettings()
                val normalized = if (loaded.dualPageMode != DualPageMode.AUTO) {
                    val existingTs = repository.loadSettingsUpdatedAtMs()
                    loaded.copy(dualPageMode = DualPageMode.AUTO).also {
                        repository.saveSettingsWithTimestamp(it, existingTs)
                    }
                } else loaded
                mutableStateOf(normalized)
            }
            val currentOrientation = LocalConfiguration.current.orientation
            var lastConfigOrientation by remember { mutableIntStateOf(currentOrientation) }
            LaunchedEffect(currentOrientation) {
                if (currentOrientation != lastConfigOrientation) {
                    lastConfigOrientation = currentOrientation
                    if (settings.dualPageMode != DualPageMode.AUTO) {
                        val reset = settings.copy(dualPageMode = DualPageMode.AUTO)
                        settings = reset
                        repository.saveSettingsWithTimestamp(reset, repository.loadSettingsUpdatedAtMs())
                    }
                }
            }
            var activeBook by remember { mutableStateOf<BookItem?>(null) }
            var showCloudSync by remember { mutableStateOf(false) }

            var showExtensionsHub by remember { mutableStateOf(false) }
            var activeBrowseSource by remember { mutableStateOf<CatalogueSource?>(null) }
            var activeOnlineWork by remember { mutableStateOf<OnlineWorkRecord?>(null) }
            var activeOnlineReader by remember { mutableStateOf<Pair<OnlineWorkRecord, OnlineChapterRecord>?>(null) }
            var topTab by remember { mutableStateOf(TopTab.SHELF) }
            var shelfSource by remember { mutableStateOf(ShelfSource.ALL) }
            var studyLaunchRequest by remember { mutableStateOf<StudyLaunchRequest?>(null) }
            var studyRequestCounter by remember { mutableIntStateOf(0) }

            val hasOverlay = hasActiveOverlay(
                showCloudSync = showCloudSync,
                hasActiveOnlineReader = activeOnlineReader != null,
                hasActiveOnlineWork = activeOnlineWork != null,
                hasActiveBrowseSource = activeBrowseSource != null,
                showExtensionsHub = showExtensionsHub,
                hasActiveBook = activeBook != null,
            )
            val showBottomNav = !hasOverlay
            val isCloudSyncVisible = showCloudSync || (!hasOverlay && topTab == TopTab.STUDY)

            var syncConfig by remember { mutableStateOf(repository.loadCloudSyncConfig()) }
            var externalConfigVersion by remember { mutableIntStateOf(0) }
            val storageNotices by StorageHealth.notices.collectAsState()

            DisposableEffect(this@MainActivity) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        val latest = repository.loadCloudSyncConfig()
                        if (latest != syncConfig) {
                            syncConfig = latest
                        }
                    }
                }
                lifecycle.addObserver(observer)
                onDispose {
                    lifecycle.removeObserver(observer)
                }
            }

            var isOpeningBook by remember { mutableStateOf(false) }
            var isImporting by remember { mutableStateOf(false) }
            var importStatus by remember { mutableStateOf<String?>(null) }

            fun reloadShelfState() {
                books = repository.loadBooks()
                savedFolders = repository.loadSavedFolders()
            }

            fun applyUserSettingsChange(updated: ReaderSettings) {
                if (updated == settings) return
                settings = updated
                repository.saveSettings(updated)
                syncCoordinator.scheduleSettingsAutoSync()
            }

            val notificationPermLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { _ -> }

            fun requestSyncNotificationPermissionOnceIfNeeded() {
                val granted = ContextCompat.checkSelfPermission(
                    applicationContext,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) {
                    val prefs = getSharedPreferences("readify_runtime_prefs", Context.MODE_PRIVATE)
                    if (!prefs.getBoolean("asked_sync_notif_perm_v1", false)) {
                        prefs.edit().putBoolean("asked_sync_notif_perm_v1", true).apply()
                        runCatching { notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                    }
                }
            }

            LaunchedEffect(isCloudSyncVisible) {
                if (isCloudSyncVisible || repository.loadCloudSyncConfig().isActiveProviderConfigured) {
                    requestSyncNotificationPermissionOnceIfNeeded()
                }
            }

            val bgSyncState by syncCoordinator.state.collectAsState()
            var observedSyncCompletion by remember { mutableIntStateOf(bgSyncState.lastCompletedVersion) }
            LaunchedEffect(bgSyncState.lastCompletedVersion) {
                if (bgSyncState.lastCompletedVersion != observedSyncCompletion) {
                    observedSyncCompletion = bgSyncState.lastCompletedVersion
                    syncConfig = repository.loadCloudSyncConfig()
                    reloadShelfState()
                    if (bgSyncState.lastSettingsUpdatedFromRemote) {
                        settings = repository.loadSettings()
                    }
                    activeOnlineWork?.let { cur ->
                        onlineRepository.getWork(cur.workKey)?.let { refreshed ->
                            activeOnlineWork = refreshed
                        }
                    }
                    if (!bgSyncState.lastTriggerWasSilentSettings &&
                        !isImporting && !isCloudSyncVisible && activeBook == null && activeOnlineReader == null
                    ) {
                        val summary = bgSyncState.lastCompletedSummary
                        if (!summary.isNullOrBlank()) {
                            importStatus = summary
                            delay(3_500L)
                            if (importStatus == summary) {
                                importStatus = null
                            }
                        }
                    }
                }
            }

            val pendingRepoUrl = pendingAddRepoUrlState.value
            LaunchedEffect(pendingRepoUrl) {
                if (!pendingRepoUrl.isNullOrBlank()) {
                    activeBook = null
                    activeOnlineReader = null
                    activeOnlineWork = null
                    activeBrowseSource = null
                    showCloudSync = false
                    showExtensionsHub = true
                }
            }

            LaunchedEffect(Unit) {
                extensionManager.reloadInstalledExtensions()
                onlineRepository.reconcileAllWithBookshelf(repository)
                reloadShelfState()
                if (repository.repairMissingMobiCovers()) {
                    reloadShelfState()
                }
            }

            LaunchedEffect(activeBook, activeOnlineReader, showCloudSync) {
                isReaderActive = (activeBook != null || activeOnlineReader != null) && !showCloudSync
                setImmersiveMode(isReaderActive)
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

            val importFilesLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenMultipleDocuments()
            ) { uris ->
                if (uris.isNotEmpty() && !isImporting) {
                    val targetFolder = currentBookshelfFolder
                    scope.launch {
                        isImporting = true
                        importStatus = "正在準備匯入 ${uris.size} 個檔案…"
                        val res = repository.importBooksFromUris(uris, targetFolder) { cur, total, name ->
                            withContext(Dispatchers.Main) {
                                importStatus = "正在匯入 ($cur / $total)：$name"
                                if (cur % 3 == 0) reloadShelfState()
                            }
                        }
                        reloadShelfState()
                        val baseSummary = formatBatchSummary("檔案匯入", res)
                        val autoSynced = res.importedCount > 0 && syncCoordinator.enqueueAutoSyncIfConfigured(fullBookFiles = true)
                        importStatus = if (autoSynced) "$baseSummary · 已於背景啟動雙向同步" else baseSummary
                        isImporting = false
                    }
                }
            }

            val importFolderLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocumentTree()
            ) { treeUri ->
                if (treeUri != null && !isImporting) {
                    val parentFolder = currentBookshelfFolder
                    scope.launch {
                        isImporting = true
                        importStatus = "正在掃描資料夾內的電子書與漫畫…"
                        val res = repository.importBooksFromFolderUri(treeUri, parentFolder) { cur, total, name ->
                            withContext(Dispatchers.Main) {
                                importStatus = "正在匯入資料夾 ($cur / $total)：$name"
                                if (cur % 3 == 0) reloadShelfState()
                            }
                        }
                        reloadShelfState()
                        val baseSummary = formatBatchSummary("資料夾匯入", res)
                        val autoSynced = res.importedCount > 0 && syncCoordinator.enqueueAutoSyncIfConfigured(fullBookFiles = true)
                        importStatus = if (autoSynced) "$baseSummary · 已於背景啟動雙向同步" else baseSummary
                        isImporting = false
                    }
                }
            }

            val pickFontsFolderLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocumentTree()
            ) { treeUri ->
                if (treeUri != null) {
                    runCatching {
                        contentResolver.takePersistableUriPermission(
                            treeUri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    }
                    val updated = settings.copy(customFontFolderUri = treeUri.toString())
                    applyUserSettingsChange(updated)
                    fontScanVersion.intValue += 1
                }
            }

            fun triggerPostExitAutoSync() {
                if (syncCoordinator.enqueueAutoSyncIfConfigured(fullBookFiles = true) && !isImporting) {
                    importStatus = "正在背景自動同步閱讀進度至雲端…"
                }
            }

            val handleExitReader: () -> Unit = {
                if (activeBook != null) {
                    reloadShelfState()
                    activeBook = null
                    triggerPostExitAutoSync()
                }
            }

            val handleExitOnlineReader: () -> Unit = {
                val prevPair = activeOnlineReader
                if (prevPair != null) {
                    activeOnlineReader = null
                    onlineRepository.getWork(prevPair.first.workKey)?.let { refreshed ->
                        activeOnlineWork = refreshed
                    }
                    reloadShelfState()
                    triggerPostExitAutoSync()
                }
            }

            val openBookItem: (BookItem) -> Unit = { book ->
                if (!isOpeningBook) {
                    scope.launch {
                        val syncCfg = repository.loadCloudSyncConfig()
                        var targetBook = book
                        if (syncCfg.shouldAutoSync) {
                            isOpeningBook = true
                            val syncJob = scope.async {
                                syncManager.syncNow(
                                    config = syncCfg,
                                    syncBookFilesOverride = false,
                                    onConfigUpdated = {},
                                    onProgress = {}
                                )
                            }
                            withTimeoutOrNull(8_000L) {
                                syncJob.await()
                            }
                            reloadShelfState()
                            syncConfig = repository.loadCloudSyncConfig()
                            val latestBooks = repository.loadBooks()
                            settings = repository.loadSettings()
                            targetBook = latestBooks.firstOrNull { it.id == book.id }
                                ?: latestBooks.firstOrNull { book.contentHash.isNotBlank() && it.contentHash == book.contentHash }
                                ?: latestBooks.firstOrNull { it.localPath == book.localPath }
                                ?: book
                            isOpeningBook = false
                        }
                        if (targetBook.format == BookFormat.ONLINE) {
                            if (targetBook.isInProgress) {
                                repository.markBookOpened(targetBook.id)
                                reloadShelfState()
                            }
                            val resolvedOnline = onlineRepository.getWorkByBookId(targetBook.id)
                                ?: OnlineKeys.parseWorkKey(targetBook.localPath)?.let { (sid, wUrl) ->
                                    OnlineWorkRecord(
                                        sourceId = sid,
                                        sourceName = targetBook.author,
                                        workUrl = wUrl,
                                        title = targetBook.title,
                                        inShelf = true,
                                        tags = targetBook.tags,
                                        folderPath = targetBook.folderPath,
                                        addedTime = targetBook.addedTime,
                                        lastReadTime = targetBook.lastReadTime,
                                    )
                                }
                            if (resolvedOnline != null) {
                                activeOnlineWork = resolvedOnline
                            }
                        } else {
                            val resolved = repository.refreshContentTypeIfNeeded(targetBook)
                            val opened = repository.markBookOpened(resolved.id) ?: resolved
                            reloadShelfState()
                            activeBook = opened
                        }
                    }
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
                    if (useBanner) importStatus = startMessage
                    library.action()
                    if (useBanner) importStatus = library.state.value.message
                }
            }

            val openSyncSettingsFromStrip: () -> Unit = {
                if (activeBook != null || activeOnlineReader != null || activeOnlineWork != null || activeBrowseSource != null || showExtensionsHub) {
                    showCloudSync = true
                } else {
                    syncConfig = repository.loadCloudSyncConfig()
                    studyRequestCounter += 1
                    studyLaunchRequest = StudyLaunchRequest(StudyDestination.SYNC_SETTINGS, studyRequestCounter)
                    topTab = TopTab.STUDY
                }
            }

            val handleToggleAutoSyncFromStrip: (Boolean) -> Unit = { enabled ->
                val latest = repository.loadCloudSyncConfig()
                val updated = latest.copy(autoSyncOnBookOpenClose = enabled)
                repository.saveCloudSyncConfig(updated)
                syncConfig = updated
                externalConfigVersion += 1
            }

            val handleManualSyncFromStrip: () -> Unit = {
                val latest = repository.loadCloudSyncConfig()
                syncConfig = latest
                syncCoordinator.startManualSync(latest)
            }

            BackHandler(enabled = !hasOverlay && topTab != TopTab.SHELF) {
                resolveBackTargetOnRoot(topTab)?.let { target ->
                    topTab = target
                }
            }

            val systemDark = isSystemInDarkTheme()
            val useDarkTheme = settings.isEffectiveDarkTheme(systemDark)
            SideEffect {
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !useDarkTheme
                controller.isAppearanceLightNavigationBars = !useDarkTheme
            }

            ReadifyTheme(darkTheme = useDarkTheme, eInkMode = settings.eInkMode) {
                val activeRoute = resolveActiveRoute(
                    showCloudSync = showCloudSync,
                    hasActiveOnlineReader = activeOnlineReader != null,
                    hasActiveOnlineWork = activeOnlineWork != null,
                    hasActiveBrowseSource = activeBrowseSource != null,
                    showExtensionsHub = showExtensionsHub,
                    hasActiveBook = activeBook != null,
                    topTab = topTab,
                )

                LaunchedEffect(activeRoute) {
                    val latest = repository.loadCloudSyncConfig()
                    if (latest != syncConfig) {
                        syncConfig = latest
                    }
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

                val globalSyncStripOnCloudSync: @Composable () -> Unit = {
                    SyncStatusStrip(
                        syncState = bgSyncState,
                        config = syncConfig,
                        storageNotices = storageNotices,
                        onTriggerManualSync = handleManualSyncFromStrip,
                        onToggleAutoSync = handleToggleAutoSyncFromStrip,
                        onOpenSyncSettings = null,
                    )
                }

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                val handleAppThemeChange: (AppThemeMode, Boolean) -> Unit = { newMode, newEInk ->
                    applyUserSettingsChange(
                        applyAppThemeChangeToSettings(settings, newMode, newEInk)
                    )
                }

                val renderStudy: @Composable (Boolean) -> Unit = { overlayMode ->
                    StudyScreen(
                        repository = repository,
                        extensionManager = extensionManager,
                        settings = settings,
                        fontScanVersion = fontScanVersion.intValue,
                        onSettingsChange = { updated ->
                            applyUserSettingsChange(updated)
                        },
                        onAppThemeChange = handleAppThemeChange,
                        onRequestAllFilesAccess = { openAllFilesAccessSettings() },
                        onPickFontsFolder = { pickFontsFolderLauncher.launch(null) },
                        onSyncCompleted = {
                            reloadShelfState()
                            settings = repository.loadSettings()
                        },
                        onOpenExtensions = { showExtensionsHub = true },
                        onBack = {
                            reloadShelfState()
                            settings = repository.loadSettings()
                            syncConfig = repository.loadCloudSyncConfig()
                            if (overlayMode) {
                                showCloudSync = false
                            } else {
                                topTab = TopTab.SHELF
                            }
                        },
                        syncStatusStrip = if (overlayMode) globalSyncStripOnCloudSync else globalSyncStripWithSettings,
                        syncStatusStripNoSettings = globalSyncStripOnCloudSync,
                        onConfigChanged = { syncConfig = it },
                        externalConfigVersion = externalConfigVersion,
                        launchRequest = if (overlayMode) null else studyLaunchRequest,
                        isSyncSettingsOverlay = overlayMode,
                    )
                }

                val renderBookshelf: @Composable () -> Unit = {
                    // On entering the shelf, and after a sync, which can put listed books on the shelf.
                    LaunchedEffect(shelfCloudLibrary, bgSyncState.lastCompletedVersion) {
                        // A quiet refresh keeps the last message, so it would leave an old error standing.
                        shelfCloudLibrary.refresh(quiet = !shelfCloudLibrary.state.value.isError)
                    }
                    BookshelfScreen(
                        books = books,
                        savedFolders = savedFolders,
                        currentFolderPath = currentBookshelfFolder,
                        onCurrentFolderChange = { currentBookshelfFolder = it },
                        appThemeMode = settings.appThemeMode,
                        eInkMode = settings.eInkMode,
                        sortField = settings.shelfSortField,
                        sortAscending = settings.shelfSortAscending,
                        coverSize = settings.shelfCoverSize,
                        isImporting = isImporting,
                        importStatusMessage = importStatus,
                        onDismissStatus = { importStatus = null },
                        onImportFilesClick = { importFilesLauncher.launch(arrayOf("*/*")) },
                        onImportFolderClick = { importFolderLauncher.launch(null) },
                        onOpenExtensions = { showExtensionsHub = true },
                        onOpenBook = openBookItem,
                        onDeleteBook = { book ->
                            val problem = deletionProblem { repository.deleteBook(book.id) }
                            if (problem != null) {
                                reloadShelfState()
                                importStatus = problem
                                return@BookshelfScreen
                            }
                            reloadShelfState()
                            val autoSynced = syncCoordinator.enqueueAutoSyncIfConfigured(fullBookFiles = true)
                            importStatus = if (autoSynced) {
                                "已刪除「${book.title}」· 已於背景啟動雲端同步刪除"
                            } else {
                                "已刪除「${book.title}」"
                            }
                        },
                        onBatchDeleteBooks = { ids ->
                            val problem = deletionProblem { repository.deleteBooks(ids) }
                            if (problem != null) {
                                reloadShelfState()
                                importStatus = problem
                                return@BookshelfScreen
                            }
                            reloadShelfState()
                            val autoSynced = syncCoordinator.enqueueAutoSyncIfConfigured(fullBookFiles = true)
                            importStatus = if (autoSynced) {
                                "已刪除 ${ids.size} 本書 · 已於背景啟動雲端同步刪除"
                            } else {
                                "已刪除 ${ids.size} 本書"
                            }
                        },
                        onUpdateBookTags = { book, tags ->
                            repository.updateBookTags(book.id, tags)
                            reloadShelfState()
                        },
                        onBatchAddTags = { ids, tags ->
                            repository.addTagsToBooks(ids, tags)
                            reloadShelfState()
                            val tagLabel = tags.joinToString(" ") { "#$it" }
                            importStatus = "已為 ${ids.size} 本書加入標籤：$tagLabel"
                        },
                        onBatchRemoveTags = { ids, tags ->
                            repository.removeTagsFromBooks(ids, tags)
                            reloadShelfState()
                            val tagLabel = tags.joinToString(" ") { "#$it" }
                            importStatus = "已從 ${ids.size} 本書移除標籤：$tagLabel"
                        },
                        onCreateFolder = { path ->
                            val created = repository.createFolder(path)
                            reloadShelfState()
                            if (created.isNotEmpty()) {
                                importStatus = "已建立資料夾「📁 $created」"
                            }
                        },
                        onMoveBooksToFolder = { ids, dest ->
                            repository.moveBooksToFolder(ids, dest)
                            reloadShelfState()
                            importStatus = if (dest.isBlank()) {
                                "已將 ${ids.size} 本書移回書架根目錄"
                            } else {
                                "已將 ${ids.size} 本書移至「📁 $dest」"
                            }
                        },
                        onRenameFolder = { oldPath, newName ->
                            val renamed = repository.renameFolder(oldPath, newName)
                            reloadShelfState()
                            importStatus = "已將資料夾重新命名為「📁 $renamed」"
                        },
                        onMoveFolder = { oldPath, newParent ->
                            val moved = repository.moveFolder(oldPath, newParent)
                            reloadShelfState()
                            importStatus = if (moved != oldPath) {
                                "已移動資料夾至「📁 $moved」"
                            } else {
                                "資料夾位置未變更"
                            }
                        },
                        onDeleteFolder = { path, deleteBooksInside ->
                            val problem = deletionProblem { repository.deleteFolder(path, deleteBooksInside) }
                            if (problem != null) {
                                reloadShelfState()
                                importStatus = problem
                                return@BookshelfScreen
                            }
                            reloadShelfState()
                            val autoSynced = syncCoordinator.enqueueAutoSyncIfConfigured(fullBookFiles = true)
                            val baseMsg = if (deleteBooksInside) {
                                "已刪除資料夾「$path」及內部書籍"
                            } else {
                                "已解散資料夾「$path」，書籍已保留並移至上一層"
                            }
                            importStatus = if (autoSynced) "$baseMsg · 已於背景啟動雲端同步" else baseMsg
                        },
                        onSetBookReadStatus = { book, isRead ->
                            repository.setBookReadStatus(book.id, isRead)
                            reloadShelfState()
                        },
                        onBatchSetReadStatus = { ids, isRead ->
                            repository.setBooksReadStatus(ids, isRead)
                            reloadShelfState()
                            importStatus = if (isRead) {
                                "已將 ${ids.size} 本書標記為已讀"
                            } else {
                                "已將 ${ids.size} 本書標記為未讀"
                            }
                        },
                        onUpdateBookContentType = { book, newType ->
                            repository.updateBookContentType(book.id, newType)
                            reloadShelfState()
                        },
                        onSortChange = { field, ascending ->
                            applyUserSettingsChange(
                                settings.copy(
                                    shelfSortField = field,
                                    shelfSortAscending = ascending
                                )
                            )
                        },
                        onCoverSizeChange = { newSize ->
                            if (settings.shelfCoverSize != newSize) {
                                applyUserSettingsChange(settings.copy(shelfCoverSize = newSize))
                            }
                        },
                        onAppThemeChange = handleAppThemeChange,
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
                        },
                        continueReadingPosition = { book ->
                            continueReadingPosition(
                                book = book,
                                pdfReflowMode = settings.pdfReflowMode,
                                onlineChapterName = if (book.format == BookFormat.ONLINE) {
                                    onlineRepository.getWorkByBookId(book.id)?.nextChapterToRead()?.name
                                } else null,
                            )
                        },
                        syncStatusStrip = globalSyncStripWithSettings,
                    )
                }

                val animationsEnabled = LocalAnimationsEnabled.current
                val renderRoute: @Composable (String) -> Unit = { route ->
                        val currentReaderPair = activeOnlineReader
                        val currentWorkDetail = activeOnlineWork
                        val currentBrowseSource = activeBrowseSource
                        val currentLocalBook = activeBook

                        when {
                            route == "cloud_sync" && showCloudSync -> {
                                renderStudy(true)
                            }

                            route == "study" -> renderStudy(false)

                            route == "reading_empty" -> {
                        ReadingEmptyTabScreen(
                            eInkMode = settings.eInkMode,
                            onGoToShelf = { topTab = TopTab.SHELF },
                            syncStatusStrip = globalSyncStripWithSettings,
                        )
                    }

                            route == "online_reader" && currentReaderPair != null -> {
                        OnlineReaderScreen(
                            work = currentReaderPair.first,
                            initialChapter = currentReaderPair.second,
                            appRepository = repository,
                            extensionManager = extensionManager,
                            onlineRepository = onlineRepository,
                            settings = settings,
                            volumeController = volumeController,
                            onSettingsChange = { updated ->
                                applyUserSettingsChange(updated)
                            },
                            onExitReader = handleExitOnlineReader,
                            syncStatusStrip = globalSyncStripWithSettings,
                        )
                    }

                            route == "online_work" && currentWorkDetail != null -> {
                        OnlineWorkScreen(
                            initialWork = currentWorkDetail,
                            appRepository = repository,
                            extensionManager = extensionManager,
                            onlineRepository = onlineRepository,
                            eInkMode = settings.eInkMode,
                            onStartReadingChapter = { targetWork, targetChapter ->
                                scope.launch {
                                    val syncCfg = repository.loadCloudSyncConfig()
                                    var effectiveWork = targetWork
                                    if (syncCfg.shouldAutoSync) {
                                        isOpeningBook = true
                                        val syncJob = scope.async {
                                            syncManager.syncNow(
                                                config = syncCfg,
                                                syncBookFilesOverride = false,
                                                onConfigUpdated = {},
                                                onProgress = {}
                                            )
                                        }
                                        withTimeoutOrNull(8_000L) { syncJob.await() }
                                        reloadShelfState()
                                        settings = repository.loadSettings()
                                        effectiveWork = onlineRepository.getWork(targetWork.workKey) ?: targetWork
                                        isOpeningBook = false
                                    }
                                    activeOnlineWork = effectiveWork
                                    activeOnlineReader = effectiveWork to targetChapter
                                }
                            },
                            onBookshelfChanged = {
                                reloadShelfState()
                            },
                            onBack = {
                                reloadShelfState()
                                activeOnlineWork = null
                            }
                        )
                    }

                            route == "source_browse" && currentBrowseSource != null -> {
                        SourceBrowseScreen(
                            source = currentBrowseSource,
                            extensionManager = extensionManager,
                            onlineRepository = onlineRepository,
                            eInkMode = settings.eInkMode,
                            coverSize = settings.shelfCoverSize,
                            onCoverSizeChange = { newSize ->
                                if (settings.shelfCoverSize != newSize) {
                                    applyUserSettingsChange(settings.copy(shelfCoverSize = newSize))
                                }
                            },
                            onOpenWork = { work ->
                                activeOnlineWork = work
                            },
                            onBack = {
                                activeBrowseSource = null
                            }
                        )
                    }

                            route == "extensions_hub" && showExtensionsHub -> {
                        ExtensionsHubScreen(
                            extensionManager = extensionManager,
                            eInkMode = settings.eInkMode,
                            initialRepoUrlToAdd = pendingRepoUrl,
                            onConsumeInitialRepoUrl = {
                                pendingAddRepoUrlState.value = null
                            },
                            onOpenSource = { src ->
                                activeBrowseSource = src
                            },
                            onBack = {
                                reloadShelfState()
                                showExtensionsHub = false
                            }
                        )
                    }

                            route == "bookshelf" -> renderBookshelf()

                    currentLocalBook != null -> {
                        val useVisualReader = when (currentLocalBook.contentType) {
                            BookContentType.COMIC -> true
                            BookContentType.PDF -> !settings.pdfReflowMode
                            BookContentType.TEXT -> false
                        }

                        key(currentLocalBook.id) {
                            if (useVisualReader) {
                                VisualReaderScreen(
                                    book = currentLocalBook,
                                    repository = repository,
                                    settings = settings,
                                    volumeController = volumeController,
                                    onSettingsChange = { updated ->
                                        applyUserSettingsChange(updated)
                                    },
                                    onSwitchToPdfReflow = if (currentLocalBook.format == BookFormat.PDF) {
                                        {
                                            applyUserSettingsChange(settings.copy(pdfReflowMode = true))
                                        }
                                    } else null,
                                    onExitReader = handleExitReader,
                                    syncStatusStrip = globalSyncStripWithSettings,
                                )
                            } else {
                                ReaderScreen(
                                    book = currentLocalBook,
                                    repository = repository,
                                    settings = settings,
                                    fontScanVersion = fontScanVersion.intValue,
                                    volumeController = volumeController,
                                    onSettingsChange = { updated ->
                                        applyUserSettingsChange(updated)
                                    },
                                    onRequestAllFilesAccess = { openAllFilesAccessSettings() },
                                    onPickFontsFolder = { pickFontsFolderLauncher.launch(null) },
                                    onSwitchBackToPdfOriginal = if (currentLocalBook.format == BookFormat.PDF) {
                                        {
                                            applyUserSettingsChange(settings.copy(pdfReflowMode = false))
                                        }
                                    } else null,
                                    onExitReader = handleExitReader,
                                    syncStatusStrip = globalSyncStripWithSettings,
                                )
                            }
                        }
                    }

                    topTab == TopTab.STUDY -> renderStudy(false)

                    topTab == TopTab.READING -> {
                        ReadingEmptyTabScreen(
                            eInkMode = settings.eInkMode,
                            onGoToShelf = { topTab = TopTab.SHELF },
                            syncStatusStrip = globalSyncStripWithSettings,
                        )
                    }

                    else -> renderBookshelf()
                    }
                }
                Column(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .then(
                                if (showBottomNav) {
                                    Modifier.consumeWindowInsets(WindowInsets.navigationBars)
                                } else {
                                    Modifier
                                }
                            ),
                    ) {
                        if (animationsEnabled) {
                            Crossfade(
                                targetState = activeRoute,
                                animationSpec = tween(durationMillis = ReadifyMotionTokens.ScreenCrossfadeMs),
                                label = "readify_root_transition",
                            ) { route ->
                                renderRoute(route)
                            }
                        } else {
                            renderRoute(activeRoute)
                        }

                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                            StorageNoticeBar(
                                modifier = if (showBottomNav) Modifier else Modifier.navigationBarsPadding()
                            )
                        }
                    }

                    if (showBottomNav) {
                        ReadifyBottomNavBar(
                            selectedTab = topTab,
                            eInkMode = settings.eInkMode,
                            onSelectTab = { selected ->
                                when (selected) {
                                    TopTab.SHELF -> {
                                        topTab = TopTab.SHELF
                                    }
                                    TopTab.READING -> {
                                        val target = findLatestUnfinishedBook(books)
                                        if (target != null) {
                                            openBookItem(target)
                                        } else {
                                            topTab = TopTab.READING
                                        }
                                    }
                                    TopTab.STUDY -> {
                                        syncConfig = repository.loadCloudSyncConfig()
                                        topTab = TopTab.STUDY
                                    }
                                }
                            },
                        )
                    }
                }
                }

                if (isOpeningBook) {
                    Dialog(
                        onDismissRequest = {},
                        properties = DialogProperties(
                            dismissOnBackPress = false,
                            dismissOnClickOutside = false
                        )
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (settings.eInkMode) Color.White else MaterialTheme.colorScheme.surface,
                            border = if (settings.eInkMode) BorderStroke(1.5.dp, Color.Black) else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            tonalElevation = if (settings.eInkMode) 0.dp else 4.dp
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                ReadifyProgressIndicator(
                                    size = 22.dp,
                                    strokeWidth = 2.5.dp,
                                    eInkLabel = "同步中"
                                )
                                Text(
                                    text = "正在同步雲端最新閱讀進度…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (settings.eInkMode) Color.Black else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun openAllFilesAccessSettings() {
        runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }.onFailure {
            startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
    }

    private fun setImmersiveMode(enabled: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (enabled) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (isReaderActive) {
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    volumeController.onVolumeNext?.let {
                        it.invoke()
                        return true
                    }
                }
                KeyEvent.KEYCODE_VOLUME_UP -> {
                    volumeController.onVolumePrev?.let {
                        it.invoke()
                        return true
                    }
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }
}
