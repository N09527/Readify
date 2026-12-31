package com.inkflow.reader.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.RestorePage
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.inkflow.reader.BuildConfig
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.model.AppThemeMode
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.model.ReaderTheme
import com.inkflow.reader.sync.CloudLibraryModel
import com.inkflow.reader.sync.CloudProviderType
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.CloudSyncCoordinator
import com.inkflow.reader.sync.CloudSyncManager
import com.inkflow.reader.sync.OAuthFlowState
import com.inkflow.reader.sync.OAuthPkceHelper
import com.inkflow.reader.sync.RemoteFileEntry
import com.inkflow.reader.ui.theme.LocalAnimationsEnabled
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Navigation sub-pages inside [StudyScreen] (WP3).
 */
sealed interface StudySubPage {
    data object Home : StudySubPage
    data object CloudLibrary : StudySubPage
    data class Provider(val provider: CloudProviderType) : StudySubPage
    data object ReadingPreferences : StudySubPage
    data object AppearanceAndFont : StudySubPage
}

enum class StudyDestination {
    HOME,
    SYNC_SETTINGS,
}

data class StudyLaunchRequest(
    val destination: StudyDestination,
    val nonce: Int,
)

data class ProviderStatusSummary(
    val isConfigured: Boolean,
    val statusLabel: String,
    val remoteFolder: String,
)

/** Index of each top-level section in [StudyScreen] Home LazyColumn. */
object StudyHomeSections {
    const val OVERVIEW_INDEX = 0
    const val CLOUD_INDEX = 1
    const val SYNC_SETTINGS_INDEX = 2
    const val BACKUP_INDEX = 3
    const val PREFERENCES_INDEX = 4
    const val EXTENSIONS_INDEX = 5
}

fun resolveStudyHomeItemIndex(destination: StudyDestination): Int = when (destination) {
    StudyDestination.HOME -> StudyHomeSections.OVERVIEW_INDEX
    StudyDestination.SYNC_SETTINGS -> StudyHomeSections.SYNC_SETTINGS_INDEX
}

fun resolveStudyBackTarget(current: StudySubPage): StudySubPage? = when (current) {
    StudySubPage.Home -> null
    StudySubPage.CloudLibrary,
    is StudySubPage.Provider,
    StudySubPage.ReadingPreferences,
    StudySubPage.AppearanceAndFont,
    -> StudySubPage.Home
}

fun resolveActiveRemoteFolder(config: CloudSyncConfig): String = when (config.activeProvider) {
    CloudProviderType.WEBDAV -> config.webDav.remoteFolder
    CloudProviderType.GOOGLE_DRIVE -> config.googleDrive.remoteFolder
    CloudProviderType.ONEDRIVE -> config.oneDrive.remoteFolder
}.ifBlank { "Readify" }

fun resolveProviderStatusSummary(
    config: CloudSyncConfig,
    provider: CloudProviderType,
): ProviderStatusSummary = when (provider) {
    CloudProviderType.WEBDAV -> ProviderStatusSummary(
        isConfigured = config.webDav.isConfigured,
        statusLabel = if (config.webDav.isConfigured) "已設定伺服器" else "尚未設定",
        remoteFolder = config.webDav.remoteFolder.ifBlank { "Readify" },
    )
    CloudProviderType.GOOGLE_DRIVE -> ProviderStatusSummary(
        isConfigured = config.googleDrive.isAuthorized,
        statusLabel = when {
            config.googleDrive.refreshToken.isNotBlank() -> "已授權（含長期權杖）"
            config.googleDrive.accessToken.isNotBlank() -> "已授權（暫時權杖，建議重新授權）"
            else -> "尚未授權登入"
        },
        remoteFolder = config.googleDrive.remoteFolder.ifBlank { "Readify" },
    )
    CloudProviderType.ONEDRIVE -> ProviderStatusSummary(
        isConfigured = config.oneDrive.isAuthorized,
        statusLabel = when {
            config.oneDrive.refreshToken.isNotBlank() -> "已授權（含長期權杖）"
            config.oneDrive.accessToken.isNotBlank() -> "已授權（暫時權杖，建議重新授權）"
            else -> "尚未授權登入"
        },
        remoteFolder = config.oneDrive.remoteFolder.ifBlank { "Readify" },
    )
}

fun resolveStudySyncOverviewBadge(isProviderReady: Boolean): String =
    if (isProviderReady) "● 已連線" else "○ 尚未授權"

fun formatStudyExtensionsSummary(enabledSources: Int, enabledRepos: Int): String = when {
    enabledRepos > 0 -> "已啟用來源：$enabledSources 個 · $enabledRepos 個儲存庫"
    else -> "已啟用來源：$enabledSources 個 · 管理儲存庫與擴充套件"
}

fun buildStudyReadingPrefsSummary(settings: ReaderSettings): String {
    val anim = if (settings.eInkMode) "無動畫（E-Ink）" else settings.pageTurnAnimation.label
    val volume = if (settings.volumeKeyPageTurn) " · 音量鍵翻頁" else ""
    return "${settings.writingMode.label} · $anim · ${settings.fontSizeSp.toInt()}sp$volume"
}

fun buildStudyAppearanceSummary(settings: ReaderSettings): String {
    val themeLabel = if (settings.eInkMode) "電子紙模式" else settings.appThemeMode.label
    val fontLabel = settings.customFontName ?: "系統預設明體"
    return "$themeLabel · ${settings.shelfCoverSize.label}書封 · $fontLabel"
}

/**
 * Shared theme / E-ink transition rule reused by both BookshelfScreen and StudyScreen
 * so both entry points edit the single [ReaderSettings] state consistently.
 */
fun applyAppThemeChangeToSettings(
    current: ReaderSettings,
    newMode: AppThemeMode,
    newEInk: Boolean,
): ReaderSettings {
    val onlyToggledEInkOff = current.eInkMode && !newEInk && newMode == current.appThemeMode
    val syncedReaderTheme = when {
        newEInk -> ReaderTheme.EINK
        onlyToggledEInkOff && (current.theme == ReaderTheme.SEPIA || current.theme == ReaderTheme.PAPER) -> current.theme
        newMode == AppThemeMode.SYSTEM -> ReaderTheme.SYSTEM
        newMode == AppThemeMode.LIGHT -> ReaderTheme.DAY
        newMode == AppThemeMode.DARK -> ReaderTheme.NIGHT
        else -> ReaderTheme.SYSTEM
    }
    return current.copy(
        appThemeMode = newMode,
        eInkMode = newEInk,
        theme = syncedReaderTheme,
    )
}

fun formatStudyBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.ROOT, "%.1f KB", kb)
    return String.format(Locale.ROOT, "%.2f MB", kb / 1024.0)
}

/**
 * Plan A WP3 "書房" screen decomposed from the former CloudSyncScreen.
 * Reuses existing [CloudSyncCoordinator], [CloudSyncConfig], [CloudLibraryCard],
 * [CloudStateRepairCard], [ReaderSettings], and [ExtensionManager] without changing semantics.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudyScreen(
    repository: AppRepository,
    extensionManager: ExtensionManager,
    settings: ReaderSettings,
    fontScanVersion: Int,
    onSettingsChange: (ReaderSettings) -> Unit,
    onAppThemeChange: (AppThemeMode, Boolean) -> Unit,
    onRequestAllFilesAccess: () -> Unit,
    onPickFontsFolder: () -> Unit,
    onSyncCompleted: () -> Unit,
    onOpenExtensions: () -> Unit,
    onBack: () -> Unit,
    syncStatusStrip: (@Composable () -> Unit)? = null,
    syncStatusStripNoSettings: (@Composable () -> Unit)? = syncStatusStrip,
    onConfigChanged: (CloudSyncConfig) -> Unit = {},
    externalConfigVersion: Int = 0,
    launchRequest: StudyLaunchRequest? = null,
    isSyncSettingsOverlay: Boolean = false,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    val animationsEnabled = LocalAnimationsEnabled.current
    val syncCoordinator = remember(context) { CloudSyncCoordinator.getInstance(context) }
    val syncManager = remember { CloudSyncManager(repository) }
    val bgSyncState by syncCoordinator.state.collectAsState()

    val installedExtensions by extensionManager.installedFlow.collectAsState()
    val showNsfw by extensionManager.showNsfwFlow.collectAsState()
    val repos by extensionManager.reposFlow.collectAsState()
    val enabledSourceCount = remember(installedExtensions, showNsfw) {
        installedExtensions
            .filter { it.isTrusted && (showNsfw || !it.isNsfw) }
            .sumOf { it.catalogueSources.size }
    }
    val enabledRepoCount = remember(repos) { repos.count { it.enabled } }

    var config by remember { mutableStateOf(repository.loadCloudSyncConfig()) }
    val oauthState by OAuthPkceHelper.flowState.collectAsState()
    val isOAuthInProgress = oauthState is OAuthFlowState.WaitingBrowser || oauthState is OAuthFlowState.ExchangingToken
    var localBusy by remember { mutableStateOf(false) }
    val isBusy = localBusy || isOAuthInProgress || bgSyncState.isSyncing
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    val effectiveStatusMessage = if (bgSyncState.isSyncing) {
        bgSyncState.statusMessage ?: "正在背景雙向同步…"
    } else {
        statusMessage ?: bgSyncState.statusMessage
    }
    val effectiveStatusIsError = if (bgSyncState.isSyncing) {
        false
    } else if (statusMessage != null) {
        statusIsError
    } else {
        bgSyncState.isError
    }

    var subPage by remember { mutableStateOf<StudySubPage>(StudySubPage.Home) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var showManualCallbackBox by remember { mutableStateOf(false) }
    var manualCallbackText by remember { mutableStateOf("") }
    var remoteFilesPreview by remember { mutableStateOf<List<RemoteFileEntry>?>(null) }
    var localBackupIncludeBooks by remember { mutableStateOf(true) }
    val homeListState = rememberLazyListState()

    var pendingScrollTarget by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(launchRequest?.nonce) {
        val req = launchRequest ?: return@LaunchedEffect
        subPage = StudySubPage.Home
        pendingScrollTarget = resolveStudyHomeItemIndex(req.destination)
    }

    LaunchedEffect(subPage, pendingScrollTarget) {
        val targetIndex = pendingScrollTarget ?: return@LaunchedEffect
        if (subPage == StudySubPage.Home) {
            if (animationsEnabled) {
                homeListState.animateScrollToItem(targetIndex)
            } else {
                homeListState.scrollToItem(targetIndex)
            }
            pendingScrollTarget = null
        }
    }

    var seenCompletedSyncVersion by remember { mutableIntStateOf(bgSyncState.lastCompletedVersion) }
    LaunchedEffect(bgSyncState.lastCompletedVersion) {
        if (bgSyncState.lastCompletedVersion != seenCompletedSyncVersion) {
            seenCompletedSyncVersion = bgSyncState.lastCompletedVersion
            val latest = repository.loadCloudSyncConfig()
            config = latest
            onConfigChanged(latest)
            onSyncCompleted()
        }
    }

    LaunchedEffect(externalConfigVersion) {
        if (externalConfigVersion > 0) {
            val latest = repository.loadCloudSyncConfig()
            if (latest != config) {
                config = latest
            }
        }
    }

    LaunchedEffect(oauthState) {
        when (val st = oauthState) {
            is OAuthFlowState.Idle -> Unit
            is OAuthFlowState.WaitingBrowser -> {
                statusIsError = false
                statusMessage = "正在瀏覽器進行 ${st.provider.label} 授權，完成後將自動跳回 Readify…"
            }
            is OAuthFlowState.ExchangingToken -> {
                statusIsError = false
                statusMessage = "已收到授權回呼，正在交換存取權杖與 Refresh Token…"
            }
            is OAuthFlowState.Succeeded -> {
                val latest = repository.loadCloudSyncConfig()
                config = latest
                onConfigChanged(latest)
                showManualCallbackBox = false
                manualCallbackText = ""
                statusIsError = false
                statusMessage = st.message
            }
            is OAuthFlowState.Failed -> {
                val latest = repository.loadCloudSyncConfig()
                config = latest
                onConfigChanged(latest)
                statusIsError = true
                statusMessage = st.message
            }
        }
    }

    DisposableEffect(context) {
        val owner = context as? LifecycleOwner
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val latest = repository.loadCloudSyncConfig()
                if (latest != config) {
                    config = latest
                    onConfigChanged(latest)
                }
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose {
            owner?.lifecycle?.removeObserver(observer)
        }
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { destUri ->
        if (destUri != null) {
            scope.launch {
                OAuthPkceHelper.clearFinishedState()
                localBusy = true
                statusIsError = false
                statusMessage = "準備匯出本機完整備份…"
                val res = syncManager.exportLocalBackupZip(
                    destUri = destUri,
                    includeBookFiles = localBackupIncludeBooks,
                    onProgress = { msg ->
                        withContext(Dispatchers.Main) { statusMessage = msg }
                    },
                )
                res.onSuccess { summary ->
                    statusIsError = false
                    statusMessage = summary
                }.onFailure { err ->
                    statusIsError = true
                    statusMessage = "匯出備份失敗：${err.message}"
                }
                localBusy = false
            }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { srcUri ->
        if (srcUri != null) {
            scope.launch {
                OAuthPkceHelper.clearFinishedState()
                localBusy = true
                statusIsError = false
                statusMessage = "準備還原備份檔案…"
                val res = syncManager.importLocalBackupUri(
                    srcUri = srcUri,
                    onProgress = { msg ->
                        withContext(Dispatchers.Main) { statusMessage = msg }
                    },
                )
                res.onSuccess { summary ->
                    statusIsError = false
                    statusMessage = summary
                    onSyncCompleted()
                }.onFailure { err ->
                    statusIsError = true
                    statusMessage = "還原備份失敗：${err.message}"
                }
                localBusy = false
            }
        }
    }

    fun handleBack() {
        val backTarget = resolveStudyBackTarget(subPage)
        if (backTarget != null) {
            if (subPage is StudySubPage.Provider) {
                OAuthPkceHelper.cancelActiveSession()
                showManualCallbackBox = false
            }
            subPage = backTarget
        } else {
            OAuthPkceHelper.cancelActiveSession()
            onBack()
        }
    }

    BackHandler {
        handleBack()
    }

    fun updateConfig(updated: CloudSyncConfig) {
        val providerChanged = updated.activeProvider != config.activeProvider
        config = updated
        if (providerChanged) {
            remoteFilesPreview = null
        }
        repository.saveCloudSyncConfig(updated)
        onConfigChanged(updated)
    }

    fun executeTestConnection(targetProvider: CloudProviderType = config.activeProvider) {
        scope.launch {
            OAuthPkceHelper.clearFinishedState()
            localBusy = true
            statusIsError = false
            statusMessage = "正在測試 ${targetProvider.label} 連線…"
            val res = syncManager.testConnection(config.copy(activeProvider = targetProvider)) { updated ->
                config = updated
                onConfigChanged(updated)
            }
            res.onSuccess { msg ->
                statusIsError = false
                statusMessage = msg
            }.onFailure { err ->
                statusIsError = true
                statusMessage = "連線測試失敗：${err.message}"
            }
            localBusy = false
        }
    }

    fun executeBidirectionalSync() {
        OAuthPkceHelper.clearFinishedState()
        statusMessage = null
        statusIsError = false
        syncCoordinator.startManualSync(config)
    }

    fun executeRebuildCorruptState() {
        OAuthPkceHelper.clearFinishedState()
        statusMessage = null
        statusIsError = false
        syncCoordinator.rebuildCorruptCloudState()
    }

    fun executeListCloudFiles() {
        scope.launch {
            OAuthPkceHelper.clearFinishedState()
            localBusy = true
            statusIsError = false
            statusMessage = "正在讀取雲端同步資料夾清單…"
            val res = syncManager.listCloudFiles(config) { updated ->
                config = updated
                onConfigChanged(updated)
            }
            res.onSuccess { list ->
                remoteFilesPreview = list
                statusMessage = "雲端共偵測到 ${list.size} 個項目"
            }.onFailure { err ->
                statusIsError = true
                statusMessage = "讀取雲端清單失敗：${err.message}"
            }
            localBusy = false
        }
    }

    val handleDismissStatus: () -> Unit = {
        statusMessage = null
        syncCoordinator.clearStatusMessage()
    }
    val handleCancelOAuth: () -> Unit = {
        OAuthPkceHelper.cancelActiveSession()
        showManualCallbackBox = false
        statusIsError = false
        statusMessage = "已取消等待授權"
    }
    val handleSubmitManualCallback: () -> Unit = {
        val ok = OAuthPkceHelper.submitManualCallbackUrlOrCode(manualCallbackText)
        if (!ok) {
            statusIsError = true
            statusMessage = "網址中未找到有效的授權碼 (code)，請複製完整網址重試"
        }
    }

    val latestConfig by rememberUpdatedState(config)
    val cloudLibrary = remember(config.activeProvider) {
        CloudLibraryModel(
            list = {
                syncManager.listCloudOnlyBooks(latestConfig) {
                    config = it
                    onConfigChanged(it)
                }
            },
            retrieve = { book ->
                syncManager.retrieveCloudOnlyBook(latestConfig, book) {
                    config = it
                    onConfigChanged(it)
                }.onSuccess {
                    onSyncCompleted()
                    syncCoordinator.enqueueAutoSyncIfConfigured()
                }
            },
            delete = { book ->
                syncManager.deleteCloudOnlyBook(latestConfig, book) {
                    config = it
                    onConfigChanged(it)
                }
            },
        )
    }
    val cloudLibraryState by cloudLibrary.state.collectAsState()
    // A sync can put listed books on the shelf.
    LaunchedEffect(cloudLibrary, bgSyncState.lastCompletedVersion) {
        if (cloudLibrary.state.value.books != null) cloudLibrary.refresh(quiet = true)
    }

    val eInkMode = settings.eInkMode
    val isProviderReady = config.isActiveProviderConfigured
    val activeRemoteFolder = resolveActiveRemoteFolder(config)
    val bgColor = if (eInkMode) Color.White else scheme.background
    val textColor = if (eInkMode) Color.Black else scheme.onBackground
    val subTextColor = if (eInkMode) Color(0xFF222222) else scheme.onSurfaceVariant
    val cardBorder = BorderStroke(
        if (eInkMode) 1.5.dp else 1.dp,
        if (eInkMode) Color.Black else scheme.outlineVariant,
    )
    val cardColors = CardDefaults.outlinedCardColors(
        containerColor = if (eInkMode) Color.White else scheme.surface,
    )

    when (val page = subPage) {
        StudySubPage.CloudLibrary -> {
            StudyCloudLibrarySubpage(
                config = config,
                isProviderReady = isProviderReady,
                corruptStateProvider = bgSyncState.corruptStateProvider,
                cloudLibrary = cloudLibrary,
                remoteFilesPreview = remoteFilesPreview,
                isBusy = isBusy,
                effectiveStatusMessage = effectiveStatusMessage,
                effectiveStatusIsError = effectiveStatusIsError,
                oauthState = oauthState,
                showManualCallbackBox = showManualCallbackBox,
                manualCallbackText = manualCallbackText,
                eInkMode = eInkMode,
                syncStatusStrip = syncStatusStripNoSettings,
                onBack = ::handleBack,
                onRebuildCorruptState = ::executeRebuildCorruptState,
                onListCloudFiles = ::executeListCloudFiles,
                onDismissRemoteFilesPreview = { remoteFilesPreview = null },
                onDismissStatus = handleDismissStatus,
                onCancelOAuth = handleCancelOAuth,
                onToggleManualCallbackBox = { showManualCallbackBox = !showManualCallbackBox },
                onManualCallbackTextChange = { manualCallbackText = it },
                onSubmitManualCallback = handleSubmitManualCallback,
            )
            return
        }

        is StudySubPage.Provider -> {
            StudyProviderSubpage(
                provider = page.provider,
                config = config,
                repository = repository,
                scope = scope,
                corruptStateProvider = bgSyncState.corruptStateProvider,
                isBusy = isBusy,
                effectiveStatusMessage = effectiveStatusMessage,
                effectiveStatusIsError = effectiveStatusIsError,
                oauthState = oauthState,
                showManualCallbackBox = showManualCallbackBox,
                manualCallbackText = manualCallbackText,
                eInkMode = eInkMode,
                syncStatusStrip = syncStatusStripNoSettings,
                onBack = ::handleBack,
                onUpdateConfig = ::updateConfig,
                onTestConnection = ::executeTestConnection,
                onStartBidirectionalSync = ::executeBidirectionalSync,
                onRebuildCorruptState = ::executeRebuildCorruptState,
                onSetStatus = { msg, err ->
                    statusIsError = err
                    statusMessage = msg
                },
                onClearStatus = handleDismissStatus,
                onHideManualCallbackBox = { showManualCallbackBox = false },
                onToggleManualCallbackBox = { showManualCallbackBox = !showManualCallbackBox },
                onManualCallbackTextChange = { manualCallbackText = it },
                onSubmitManualCallback = handleSubmitManualCallback,
                onCancelOAuth = handleCancelOAuth,
            )
            return
        }

        StudySubPage.ReadingPreferences -> {
            StudyReadingPreferencesSubpage(
                settings = settings,
                eInkMode = eInkMode,
                syncStatusStrip = syncStatusStripNoSettings,
                onSettingsChange = onSettingsChange,
                onBack = ::handleBack,
            )
            return
        }

        StudySubPage.AppearanceAndFont -> {
            StudyAppearanceAndFontSubpage(
                repository = repository,
                settings = settings,
                fontScanVersion = fontScanVersion,
                eInkMode = eInkMode,
                syncStatusStrip = syncStatusStripNoSettings,
                onSettingsChange = onSettingsChange,
                onAppThemeChange = onAppThemeChange,
                onRequestAllFilesAccess = onRequestAllFilesAccess,
                onPickFontsFolder = onPickFontsFolder,
                onBack = ::handleBack,
            )
            return
        }

        StudySubPage.Home -> Unit
    }

    Scaffold(
        containerColor = bgColor,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = bgColor,
                    titleContentColor = textColor,
                    navigationIconContentColor = textColor,
                ),
                navigationIcon = {
                    if (isSyncSettingsOverlay) {
                        IconButton(onClick = ::handleBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    }
                },
                title = {
                    Column {
                        Text(
                            text = if (isSyncSettingsOverlay) "同步設定" else "書房",
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = if (isSyncSettingsOverlay) {
                                "WebDAV · Google Drive · OneDrive · 本機 .zip 備份"
                            } else {
                                "同步、雲端、備份、偏好與擴充"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = subTextColor,
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (isSyncSettingsOverlay) {
                syncStatusStripNoSettings?.invoke()
            } else {
                syncStatusStrip?.invoke()
            }
            LazyColumn(
                state = homeListState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Item 0 (StudyHomeSections.OVERVIEW_INDEX): Sync overview card + live status banner
                item(key = "study_overview") {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 760.dp)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedCard(
                            colors = CardDefaults.outlinedCardColors(
                                containerColor = if (eInkMode) Color.White else scheme.surfaceContainerLow,
                            ),
                            border = BorderStroke(
                                if (eInkMode) 1.5.dp else 1.dp,
                                if (eInkMode) Color.Black else if (isProviderReady) scheme.primary else scheme.outlineVariant,
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "目前服務：${config.activeProvider.label}",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = textColor,
                                        )
                                        Text(
                                            text = "遠端目錄：/$activeRemoteFolder",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = subTextColor,
                                        )
                                    }

                                    Surface(
                                        color = when {
                                            eInkMode && isProviderReady -> Color.Black
                                            eInkMode -> Color.White
                                            isProviderReady -> scheme.primaryContainer
                                            else -> scheme.surfaceVariant
                                        },
                                        border = if (eInkMode) BorderStroke(1.25.dp, Color.Black) else null,
                                        shape = RoundedCornerShape(20.dp),
                                    ) {
                                        Text(
                                            text = resolveStudySyncOverviewBadge(isProviderReady),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = when {
                                                eInkMode && isProviderReady -> Color.White
                                                eInkMode -> Color.Black
                                                isProviderReady -> scheme.onPrimaryContainer
                                                else -> scheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                        )
                                    }
                                }

                                if (config.lastSyncTimeMs > 0L) {
                                    val timeStr = remember(config.lastSyncTimeMs) {
                                        SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault())
                                            .format(Date(config.lastSyncTimeMs))
                                    }
                                    Text(
                                        text = "上次同步：$timeStr · ${config.lastSyncSummary}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = subTextColor,
                                    )
                                }

                                SyncScopeToggleRow(
                                    title = "自動同步",
                                    subtitle = "新增書籍、開啟與離開書本時自動於背景雙向同步",
                                    checked = config.autoSyncOnBookOpenClose,
                                    subTextColor = subTextColor,
                                    onCheckedChange = { updateConfig(config.copy(autoSyncOnBookOpenClose = it)) },
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Button(
                                        enabled = !isBusy,
                                        onClick = { executeBidirectionalSync() },
                                        colors = if (eInkMode) {
                                            ButtonDefaults.buttonColors(
                                                containerColor = Color.Black,
                                                contentColor = Color.White,
                                            )
                                        } else {
                                            ButtonDefaults.buttonColors()
                                        },
                                        modifier = Modifier.weight(1.35f),
                                    ) {
                                        Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("立即雙向同步")
                                    }

                                    OutlinedButton(
                                        enabled = !isBusy,
                                        onClick = { executeTestConnection() },
                                        border = BorderStroke(1.dp, if (eInkMode) Color.Black else scheme.outline),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Icon(Icons.Default.Wifi, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("測試連線")
                                    }
                                }
                            }
                        }

                        if (effectiveStatusMessage != null) {
                            SyncLiveStatusBanner(
                                message = effectiveStatusMessage,
                                isError = effectiveStatusIsError,
                                isBusy = isBusy,
                                oauthState = oauthState,
                                showManualCallbackBox = showManualCallbackBox,
                                manualCallbackText = manualCallbackText,
                                eInkMode = eInkMode,
                                onDismiss = handleDismissStatus,
                                onCancelOAuth = handleCancelOAuth,
                                onToggleManualCallbackBox = { showManualCallbackBox = !showManualCallbackBox },
                                onManualCallbackTextChange = { manualCallbackText = it },
                                onSubmitManualCallback = handleSubmitManualCallback,
                            )
                        }
                    }
                }

                // Item 1 (StudyHomeSections.CLOUD_INDEX): Cloud section
                item(key = "study_cloud") {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 760.dp)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StudySectionHeader(title = "雲端", eInkMode = eInkMode)

                        val activeCorrupt = bgSyncState.corruptStateProvider?.takeIf { it == config.activeProvider }
                        if (activeCorrupt != null) {
                            CloudStateRepairCard(
                                provider = activeCorrupt,
                                enabled = !isBusy,
                                onRebuild = ::executeRebuildCorruptState,
                            )
                        }

                        OutlinedCard(
                            colors = cardColors,
                            border = cardBorder,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                val loadedCount = cloudLibraryState.books?.size
                                val librarySubtitle = when {
                                    !isProviderReady -> "尚未設定供應商；同步不會自動刪除只存在雲端的書"
                                    loadedCount != null -> "只存在雲端的書：$loadedCount 本 · 含資料夾檔案清單"
                                    else -> "同步不會自動刪除只存在雲端的書 · 點進檢視、取回或手動刪除"
                                }
                                StudyNavigationRow(
                                    title = "雲端書庫",
                                    subtitle = librarySubtitle,
                                    leadingIcon = Icons.Default.CloudQueue,
                                    eInkMode = eInkMode,
                                    onClick = { subPage = StudySubPage.CloudLibrary },
                                    showDivider = activeCorrupt == null,
                                )
                                if (activeCorrupt == null) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Cloud,
                                            contentDescription = null,
                                            tint = subTextColor,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "雲端狀態修復",
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                color = textColor,
                                            )
                                            Text(
                                                text = "目前狀態正常，僅在偵測到狀態檔損壞時出現修復操作。",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = subTextColor,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Item 2 (StudyHomeSections.SYNC_SETTINGS_INDEX): Sync settings (3 providers + scope toggles)
                item(key = "study_sync_settings") {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 760.dp)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        StudySectionHeader(title = "同步設定", eInkMode = eInkMode)

                        OutlinedCard(
                            colors = cardColors,
                            border = cardBorder,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                CloudProviderType.entries.forEachIndexed { idx, provider ->
                                    val summary = resolveProviderStatusSummary(config, provider)
                                    val isActive = config.activeProvider == provider
                                    StudyNavigationRow(
                                        title = provider.label,
                                        subtitle = "${summary.statusLabel} · 遠端目錄：/${summary.remoteFolder}",
                                        badgeText = if (isActive) "目前使用中" else null,
                                        eInkMode = eInkMode,
                                        onClick = { subPage = StudySubPage.Provider(provider) },
                                        showDivider = idx < CloudProviderType.entries.lastIndex,
                                    )
                                }
                            }
                        }

                        OutlinedCard(
                            colors = cardColors,
                            border = cardBorder,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text("雲端同步範圍設定", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)

                                SyncScopeToggleRow(
                                    title = "新增書籍、開啟與離開書本時自動同步",
                                    subtitle = "已設定雲端服務時，新增書籍後、開書前與離開閱讀器時自動於背景雙向同步（無須停留在同步頁）",
                                    checked = config.autoSyncOnBookOpenClose,
                                    subTextColor = subTextColor,
                                    onCheckedChange = { updateConfig(config.copy(autoSyncOnBookOpenClose = it)) },
                                )

                                SyncScopeToggleRow(
                                    title = "同步電子書／漫畫書檔本體",
                                    subtitle = "關閉時僅同步書架分組、閱讀進度與書籤（最省流量）",
                                    checked = config.syncBookFiles,
                                    subTextColor = subTextColor,
                                    onCheckedChange = { updateConfig(config.copy(syncBookFiles = it)) },
                                )

                                SyncScopeToggleRow(
                                    title = "依裝置獨立備份排版與閱讀設定",
                                    subtitle = "自動辨識不同裝置與平台並各自記憶專屬字級、邊界、主題與排版，變更設定後自動於背景同步",
                                    checked = config.syncReaderSettings,
                                    subTextColor = subTextColor,
                                    onCheckedChange = { updateConfig(config.copy(syncReaderSettings = it)) },
                                )

                                SyncScopeToggleRow(
                                    title = "同步儲存庫、擴充套件與來源瀏覽",
                                    subtitle = "同步儲存庫清單、已安裝擴充套件（含安裝包備份）、已釘選來源與來源偏好設定",
                                    checked = config.syncExtensions,
                                    subTextColor = subTextColor,
                                    onCheckedChange = { updateConfig(config.copy(syncExtensions = it)) },
                                )
                            }
                        }
                    }
                }

                // Item 3 (StudyHomeSections.BACKUP_INDEX): Local .zip backup & restore
                item(key = "study_backup") {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 760.dp)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StudySectionHeader(title = "備份與還原", eInkMode = eInkMode)

                        OutlinedCard(
                            colors = cardColors,
                            border = cardBorder,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = "本機檔案備份與還原 (.zip)",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = textColor,
                                )
                                Text(
                                    text = "一鍵匯出完整離線備份包，包含書架書籍與資料夾結構、閱讀進度、書籤、擴充儲存庫、已安裝擴充套件（含 .apk 安裝包）及來源偏好設定。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = subTextColor,
                                )

                                SyncScopeToggleRow(
                                    title = "包含本地電子書／漫畫書檔本體",
                                    subtitle = "關閉時僅打包進度、書架結構、儲存庫、擴充套件與來源設定",
                                    checked = localBackupIncludeBooks,
                                    subTextColor = subTextColor,
                                    onCheckedChange = { localBackupIncludeBooks = it },
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Button(
                                        enabled = !isBusy,
                                        onClick = {
                                            val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.getDefault()).format(Date())
                                            exportBackupLauncher.launch("Readify-Backup-$stamp.zip")
                                        },
                                        colors = if (eInkMode) {
                                            ButtonDefaults.buttonColors(
                                                containerColor = Color.Black,
                                                contentColor = Color.White,
                                            )
                                        } else {
                                            ButtonDefaults.buttonColors()
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Icon(Icons.Default.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("匯出 .zip 備份")
                                    }

                                    OutlinedButton(
                                        enabled = !isBusy,
                                        border = BorderStroke(1.dp, if (eInkMode) Color.Black else scheme.outline),
                                        onClick = {
                                            importBackupLauncher.launch(
                                                arrayOf("application/zip", "application/octet-stream", "application/json", "*/*")
                                            )
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Icon(Icons.Default.RestorePage, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("從備份檔還原")
                                    }
                                }
                            }
                        }
                    }
                }

                // Item 4 (StudyHomeSections.PREFERENCES_INDEX): Preferences (shown in Study tab)
                if (!isSyncSettingsOverlay) {
                    item(key = "study_preferences") {
                        Column(
                            modifier = Modifier
                                .widthIn(max = 760.dp)
                                .fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StudySectionHeader(title = "偏好設定", eInkMode = eInkMode)

                            OutlinedCard(
                                colors = cardColors,
                                border = cardBorder,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    StudyNavigationRow(
                                        title = "閱讀偏好",
                                        subtitle = buildStudyReadingPrefsSummary(settings),
                                        leadingIcon = Icons.Default.Tune,
                                        eInkMode = eInkMode,
                                        onClick = { subPage = StudySubPage.ReadingPreferences },
                                        showDivider = true,
                                    )
                                    StudyNavigationRow(
                                        title = "外觀與字體",
                                        subtitle = buildStudyAppearanceSummary(settings),
                                        leadingIcon = Icons.Default.Palette,
                                        eInkMode = eInkMode,
                                        onClick = { subPage = StudySubPage.AppearanceAndFont },
                                        showDivider = true,
                                    )
                                    StudyNavigationRow(
                                        title = "關於 Readify",
                                        subtitle = "版本 v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                                        leadingIcon = Icons.Default.Info,
                                        eInkMode = eInkMode,
                                        onClick = { showAboutDialog = true },
                                    )
                                }
                            }
                        }
                    }

                    // Item 5 (StudyHomeSections.EXTENSIONS_INDEX): Extensions section
                    item(key = "study_extensions") {
                        Column(
                            modifier = Modifier
                                .widthIn(max = 760.dp)
                                .fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StudySectionHeader(title = "擴充", eInkMode = eInkMode)

                            OutlinedCard(
                                colors = cardColors,
                                border = cardBorder,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                StudyNavigationRow(
                                    title = "擴充探索中心",
                                    subtitle = formatStudyExtensionsSummary(enabledSourceCount, enabledRepoCount),
                                    leadingIcon = Icons.Default.Explore,
                                    eInkMode = eInkMode,
                                    onClick = onOpenExtensions,
                                )
                            }
                        }
                    }
                }

                item(key = "study_footer_spacer") {
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }

    if (showAboutDialog) {
        StudyAboutDialog(
            eInkMode = eInkMode,
            onDismiss = { showAboutDialog = false },
        )
    }
}
