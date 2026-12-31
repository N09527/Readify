package com.inkflow.reader.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.DesktopPaths
import com.inkflow.reader.desktop.FileDialogs
import com.inkflow.reader.extensions.ExtensionManager
import com.inkflow.reader.extensions.ExtensionRepoItem
import com.inkflow.reader.extensions.InstalledExtension
import com.inkflow.reader.model.AppThemeMode
import com.inkflow.reader.model.ReaderSettings
import com.inkflow.reader.model.ReaderTheme
import com.inkflow.reader.sync.CloudLibraryModel
import com.inkflow.reader.sync.CloudProviderType
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.CloudSyncCoordinator
import com.inkflow.reader.sync.CloudSyncManager
import com.inkflow.reader.sync.OAuthPkceHelper
import com.inkflow.reader.sync.RemoteFileEntry
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Navigation sub-pages inside desktop [StudyScreen] (Plan A DP3).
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

data class StudyExtensionCounts(
    val enabledSources: Int,
    val enabledRepos: Int,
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

fun resolveStudyExtensionCounts(
    installed: List<InstalledExtension>,
    showNsfw: Boolean,
    repos: List<ExtensionRepoItem>,
): StudyExtensionCounts = StudyExtensionCounts(
    enabledSources = installed
        .filter { it.isTrusted && (showNsfw || !it.isNsfw) }
        .sumOf { it.sources.size },
    enabledRepos = repos.count { it.enabled },
)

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
    val fontLabel = settings.customFontName ?: "系統預設字型"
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

fun resolveDesktopAppVersion(systemProp: String? = System.getProperty("readify.version")): String {
    return systemProp?.trim()?.takeIf { it.isNotEmpty() } ?: "1.7.2"
}

fun formatStudyBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.ROOT, "%.1f KB", kb)
    return String.format(Locale.ROOT, "%.2f MB", kb / 1024.0)
}

/**
 * Plan A DP3 desktop "書房" screen decomposed from the former CloudSyncScreen.
 * Shares [syncConfig] directly with [Main] and [SyncStatusStrip] as a single source of truth,
 * so edits in StudyScreen update the top status strip immediately.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StudyScreen(
    repository: AppRepository,
    syncManager: CloudSyncManager,
    syncCoordinator: CloudSyncCoordinator,
    syncConfig: CloudSyncConfig,
    onConfigChanged: (CloudSyncConfig) -> Unit,
    cloudLibrary: CloudLibraryModel,
    extensionManager: ExtensionManager,
    settings: ReaderSettings,
    onUpdateSettings: (ReaderSettings) -> Unit,
    onOpenExtensionsHub: () -> Unit,
    onBack: () -> Unit,
    onDataRestoredOrSynced: () -> Unit,
    subPage: StudySubPage,
    onSubPageChange: (StudySubPage) -> Unit,
    launchRequest: StudyLaunchRequest? = null,
    isSyncSettingsOverlay: Boolean = false,
) {
    val eInk = LocalEInkMode.current
    val animationsEnabled = LocalAnimationsEnabled.current && !eInk
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()

    val bgSyncState by syncCoordinator.state.collectAsState()
    val installedExtensions by extensionManager.installedFlow.collectAsState()
    val showNsfw by extensionManager.showNsfwFlow.collectAsState()
    val repos by extensionManager.reposFlow.collectAsState()
    val extCounts = remember(installedExtensions, showNsfw, repos) {
        resolveStudyExtensionCounts(installedExtensions, showNsfw, repos)
    }

    var localBusy by remember { mutableStateOf(false) }
    var awaitingOAuthProvider by remember { mutableStateOf<CloudProviderType?>(null) }
    var manualOAuthInput by remember { mutableStateOf("") }
    val isBusy = localBusy || awaitingOAuthProvider != null || bgSyncState.isSyncing

    var localStatusMessage by remember { mutableStateOf<String?>(null) }
    var localStatusIsError by remember { mutableStateOf(false) }
    val effectiveStatusMessage = if (bgSyncState.isSyncing) {
        bgSyncState.statusMessage ?: "正在背景雙向同步…"
    } else {
        localStatusMessage ?: bgSyncState.statusMessage
    }
    val effectiveStatusIsError = when {
        bgSyncState.isSyncing -> false
        localStatusMessage != null -> localStatusIsError
        else -> bgSyncState.isError
    }

    var remoteFiles by remember { mutableStateOf<List<RemoteFileEntry>?>(null) }
    var includeBooksInLocalZip by remember { mutableStateOf(true) }
    var showAboutDialog by remember { mutableStateOf(false) }

    val homeListState = rememberLazyListState()
    var pendingScrollTarget by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(launchRequest?.nonce) {
        val req = launchRequest ?: return@LaunchedEffect
        onSubPageChange(StudySubPage.Home)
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
            localStatusMessage = null
            localStatusIsError = false
            onConfigChanged(repository.loadCloudSyncConfig())
            onDataRestoredOrSynced()
        }
    }

    // A sync can put listed books on the shelf.
    LaunchedEffect(cloudLibrary, bgSyncState.lastCompletedVersion) {
        if (cloudLibrary.state.value.books != null) cloudLibrary.refresh(quiet = true)
    }

    fun saveCfg(updated: CloudSyncConfig) {
        if (updated.activeProvider != syncConfig.activeProvider) {
            remoteFiles = null
        }
        repository.saveCloudSyncConfig(updated)
        onConfigChanged(updated)
    }

    fun handleBack() {
        val backTarget = resolveStudyBackTarget(subPage)
        if (backTarget != null) {
            if (subPage is StudySubPage.Provider && awaitingOAuthProvider != null) {
                OAuthPkceHelper.cancelActiveSession()
                awaitingOAuthProvider = null
                manualOAuthInput = ""
                localBusy = false
            }
            onSubPageChange(backTarget)
        } else {
            if (awaitingOAuthProvider != null) {
                OAuthPkceHelper.cancelActiveSession()
                awaitingOAuthProvider = null
                manualOAuthInput = ""
                localBusy = false
            }
            onBack()
        }
    }

    fun dismissStatus() {
        localStatusMessage = null
        localStatusIsError = false
        syncCoordinator.clearStatusMessage()
    }

    fun triggerTwoWaySync() {
        if (isBusy || !syncConfig.isActiveProviderConfigured) return
        localStatusMessage = null
        localStatusIsError = false
        syncCoordinator.startManualSync(syncConfig)
    }

    fun executeTestConnection(targetProvider: CloudProviderType = syncConfig.activeProvider) {
        scope.launch {
            localBusy = true
            localStatusIsError = false
            localStatusMessage = "正在測試 ${targetProvider.label} 連線…"
            val res = syncManager.testConnection(syncConfig.copy(activeProvider = targetProvider)) { updated ->
                onConfigChanged(updated)
            }
            localStatusMessage = res.fold(
                onSuccess = {
                    localStatusIsError = false
                    it
                },
                onFailure = {
                    localStatusIsError = true
                    "連線失敗：${it.message}"
                }
            )
            localBusy = false
        }
    }

    fun executeListCloudFiles() {
        scope.launch {
            localBusy = true
            localStatusIsError = false
            localStatusMessage = "正在讀取雲端檔案列表…"
            val res = syncManager.listCloudFiles(syncConfig) { updated ->
                onConfigChanged(updated)
            }
            res.onSuccess {
                remoteFiles = it
                localStatusIsError = false
                localStatusMessage = "已讀取雲端目錄，共 ${it.size} 個檔案。"
            }.onFailure {
                localStatusIsError = true
                localStatusMessage = "讀取雲端目錄失敗：${it.message}"
            }
            localBusy = false
        }
    }

    val handleAppThemeChange: (AppThemeMode, Boolean) -> Unit = { newMode, newEInk ->
        onUpdateSettings(applyAppThemeChangeToSettings(settings, newMode, newEInk))
    }

    when (val page = subPage) {
        StudySubPage.CloudLibrary -> {
            StudyCloudLibrarySubpage(
                config = syncConfig,
                corruptStateProvider = bgSyncState.corruptStateProvider,
                cloudLibrary = cloudLibrary,
                remoteFiles = remoteFiles,
                isBusy = isBusy,
                statusMessage = effectiveStatusMessage,
                statusIsError = effectiveStatusIsError,
                onBack = ::handleBack,
                onRebuildCorruptState = {
                    localStatusMessage = null
                    localStatusIsError = false
                    syncCoordinator.rebuildCorruptCloudState()
                },
                onListCloudFiles = ::executeListCloudFiles,
                onDismissRemoteFiles = { remoteFiles = null },
                onDismissStatus = ::dismissStatus,
            )
            return
        }

        is StudySubPage.Provider -> {
            StudyProviderSubpage(
                provider = page.provider,
                config = syncConfig,
                scope = scope,
                corruptStateProvider = bgSyncState.corruptStateProvider,
                isBusy = isBusy,
                awaitingOAuthProvider = awaitingOAuthProvider,
                manualOAuthInput = manualOAuthInput,
                statusMessage = effectiveStatusMessage,
                statusIsError = effectiveStatusIsError,
                onBack = ::handleBack,
                onSaveConfig = ::saveCfg,
                onTestConnection = { executeTestConnection(page.provider) },
                onStartTwoWaySync = ::triggerTwoWaySync,
                onRebuildCorruptState = {
                    localStatusMessage = null
                    localStatusIsError = false
                    syncCoordinator.rebuildCorruptCloudState()
                },
                onSetLocalStatus = { msg, err ->
                    localStatusIsError = err
                    localStatusMessage = msg
                },
                onClearStatus = ::dismissStatus,
                onSetAwaitingOAuth = { awaitingOAuthProvider = it },
                onManualOAuthInputChange = { manualOAuthInput = it },
                onSetLocalBusy = { localBusy = it },
            )
            return
        }

        StudySubPage.ReadingPreferences -> {
            StudyReadingPreferencesSubpage(
                settings = settings,
                onSettingsChange = onUpdateSettings,
                onBack = ::handleBack,
            )
            return
        }

        StudySubPage.AppearanceAndFont -> {
            StudyAppearanceAndFontSubpage(
                settings = settings,
                onSettingsChange = onUpdateSettings,
                onAppThemeChange = handleAppThemeChange,
                onBack = ::handleBack,
            )
            return
        }

        StudySubPage.Home -> Unit
    }

    val isConfigured = syncConfig.isActiveProviderConfigured
    val activeRemoteFolder = resolveActiveRemoteFolder(syncConfig)

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(cs.background)) {
        val isNarrow = maxWidth < 620.dp
        val isUltraNarrow = maxWidth < 400.dp
        val outerPadH = when {
            isUltraNarrow -> 10.dp
            isNarrow -> 14.dp
            else -> 24.dp
        }
        val cardPad = if (isUltraNarrow) 12.dp else 18.dp
        val cardBorder = BorderStroke(
            width = if (eInk) 1.25.dp else 1.dp,
            color = if (eInk) Color.Black else cs.outlineVariant,
        )
        val cardShape = RoundedCornerShape(if (eInk) 6.dp else 14.dp)

        Scaffold(
            containerColor = cs.background,
            topBar = {
                Surface(
                    color = if (eInk) Color.White else cs.surface,
                    tonalElevation = if (eInk) 0.dp else 2.dp,
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = outerPadH, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (isSyncSettingsOverlay) {
                                ReadifyTooltipIconButton(
                                    tooltip = "返回 (Esc)",
                                    onClick = ::handleBack,
                                    size = 36.dp,
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isSyncSettingsOverlay) "同步設定" else "書房",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = if (isUltraNarrow) 16.sp else 18.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!isNarrow) {
                                    Text(
                                        text = if (isSyncSettingsOverlay) {
                                            "WebDAV · Google Drive · OneDrive · 本機 .zip 備份"
                                        } else {
                                            "同步、雲端、備份、偏好與擴充"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (isNarrow) {
                                ReadifyTooltipIconButton(
                                    tooltip = "開啟本機資料目錄",
                                    onClick = { FileDialogs.openSystemFolder(DesktopPaths.appDataDir) },
                                    size = 36.dp,
                                ) {
                                    Icon(Icons.Default.FolderOpen, contentDescription = "開啟本機資料目錄")
                                }
                            } else {
                                OutlinedButton(
                                    onClick = { FileDialogs.openSystemFolder(DesktopPaths.appDataDir) },
                                    border = cardBorder,
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                ) {
                                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("開啟本機資料目錄", fontSize = 12.sp)
                                }
                            }
                        }
                        HorizontalDivider(
                            thickness = if (eInk) 1.25.dp else 1.dp,
                            color = if (eInk) Color.Black else cs.outlineVariant,
                        )
                    }
                }
            },
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                LazyColumn(
                    state = homeListState,
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    contentPadding = PaddingValues(horizontal = outerPadH, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // Item 0 (StudyHomeSections.OVERVIEW_INDEX): Sync overview card + live status banner
                    item(key = "study_overview") {
                        Column(
                            modifier = Modifier.widthIn(max = 880.dp).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (!effectiveStatusMessage.isNullOrBlank()) {
                                StudyStatusBanner(
                                    message = effectiveStatusMessage,
                                    isBusy = isBusy,
                                    isError = effectiveStatusIsError,
                                    eInkMode = eInk,
                                    shape = cardShape,
                                    onDismiss = ::dismissStatus,
                                )
                            }

                            Surface(
                                shape = cardShape,
                                color = if (eInk) Color.White else cs.surface,
                                border = BorderStroke(
                                    width = if (eInk) 1.5.dp else 1.dp,
                                    color = if (eInk) Color.Black else if (isConfigured) cs.primary else cs.outlineVariant,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(cardPad),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(if (eInk) 6.dp else 10.dp),
                                            color = if (eInk) Color(0xFFEDEDED) else if (isConfigured) cs.primaryContainer else cs.surfaceVariant,
                                            border = if (eInk) BorderStroke(1.25.dp, Color.Black) else null,
                                            modifier = Modifier.size(40.dp),
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    if (isConfigured) Icons.Default.CloudDone else Icons.Default.CloudOff,
                                                    contentDescription = null,
                                                    tint = if (eInk) Color.Black else if (isConfigured) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                                    modifier = Modifier.size(22.dp),
                                                )
                                            }
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                Text(
                                                    text = "目前雲端服務：${syncConfig.activeProvider.label}",
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.align(Alignment.CenterVertically),
                                                )
                                                Surface(
                                                    shape = RoundedCornerShape(4.dp),
                                                    color = if (eInk) Color(0xFFEDEDED) else if (isConfigured) cs.primaryContainer else cs.surfaceContainerHighest,
                                                    border = if (eInk) BorderStroke(1.25.dp, Color.Black) else null,
                                                    modifier = Modifier.align(Alignment.CenterVertically),
                                                ) {
                                                    Text(
                                                        text = resolveStudySyncOverviewBadge(isConfigured),
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = if (eInk) Color.Black else if (isConfigured) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                    )
                                                }
                                            }
                                            val lastSyncText = if (syncConfig.lastSyncTimeMs > 0L) {
                                                val timeStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
                                                    .format(Date(syncConfig.lastSyncTimeMs))
                                                "上次同步：$timeStr · ${syncConfig.lastSyncSummary}"
                                            } else {
                                                "尚無雲端同步紀錄 · 遠端資料夾：$activeRemoteFolder"
                                            }
                                            Text(
                                                text = lastSyncText,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = cs.onSurfaceVariant,
                                            )
                                        }
                                    }

                                    HorizontalDivider(color = if (eInk) Color.Black else cs.outlineVariant)

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                            Text(
                                                text = "自動同步",
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                            )
                                            Text(
                                                text = "新增書籍、開書與離開閱讀時背景雙向同步",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = cs.onSurfaceVariant,
                                            )
                                        }
                                        Switch(
                                            checked = syncConfig.autoSyncOnBookOpenClose,
                                            onCheckedChange = { saveCfg(syncConfig.copy(autoSyncOnBookOpenClose = it)) },
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                        )
                                    }

                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Button(
                                            enabled = !isBusy && isConfigured,
                                            onClick = ::triggerTwoWaySync,
                                            border = if (eInk) BorderStroke(1.25.dp, Color.Black) else null,
                                            colors = if (eInk) {
                                                ButtonDefaults.buttonColors(
                                                    containerColor = Color.Black,
                                                    contentColor = Color.White,
                                                    disabledContainerColor = Color(0xFFEDEDED),
                                                    disabledContentColor = Color(0xFF444444),
                                                )
                                            } else {
                                                ButtonDefaults.buttonColors()
                                            },
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                        ) {
                                            Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("立即雙向同步", fontWeight = FontWeight.SemiBold)
                                        }

                                        OutlinedButton(
                                            enabled = !isBusy && isConfigured,
                                            border = cardBorder,
                                            onClick = { executeTestConnection(syncConfig.activeProvider) },
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                        ) {
                                            Text("測試連線")
                                        }

                                        OutlinedButton(
                                            enabled = !isBusy && isConfigured,
                                            border = cardBorder,
                                            onClick = ::executeListCloudFiles,
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                        ) {
                                            Text("檢視雲端檔案")
                                        }
                                    }

                                    remoteFiles?.let { list ->
                                        StudyRemoteFilesPreview(
                                            list = list,
                                            eInkMode = eInk,
                                            onDismiss = { remoteFiles = null },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Item 1 (StudyHomeSections.CLOUD_INDEX): Cloud library + corrupt state repair
                    item(key = "study_cloud") {
                        Column(
                            modifier = Modifier.widthIn(max = 880.dp).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StudySectionHeader("雲端", eInk)
                            bgSyncState.corruptStateProvider?.takeIf { it == syncConfig.activeProvider }?.let { provider ->
                                CloudStateRepairCard(
                                    provider = provider,
                                    enabled = !isBusy,
                                    onRebuild = {
                                        localStatusMessage = null
                                        localStatusIsError = false
                                        syncCoordinator.rebuildCorruptCloudState()
                                    },
                                )
                            }
                            Surface(
                                shape = cardShape,
                                color = if (eInk) Color.White else cs.surface,
                                border = cardBorder,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    StudyNavigationRow(
                                        title = "雲端書庫",
                                        subtitle = "查看只存在雲端的書、取回本機或手動刪除（同步不會自動刪除雲端書檔）",
                                        eInkMode = eInk,
                                        leadingIcon = Icons.Default.Cloud,
                                        onClick = { onSubPageChange(StudySubPage.CloudLibrary) },
                                    )
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                        color = if (eInk) Color.Black else cs.outlineVariant,
                                    )
                                    val corruptActive = bgSyncState.corruptStateProvider == syncConfig.activeProvider
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Icon(
                                            Icons.Default.Info,
                                            contentDescription = null,
                                            tint = if (eInk) Color.Black else if (corruptActive) cs.error else cs.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = if (corruptActive) "雲端狀態修復：需處理" else "雲端狀態修復：狀態正常",
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                color = if (eInk) Color.Black else if (corruptActive) cs.error else cs.onSurface,
                                            )
                                            Text(
                                                text = if (corruptActive) {
                                                    "請於上方修復卡片確認後以本機書架重建雲端狀態"
                                                } else {
                                                    "當雲端狀態檔損壞時，將自動於此區顯示備份與二次確認重建選項"
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = cs.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Item 2 (StudyHomeSections.SYNC_SETTINGS_INDEX): Three provider sub-pages + 4 sync toggles
                    item(key = "study_sync_settings") {
                        Column(
                            modifier = Modifier.widthIn(max = 880.dp).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StudySectionHeader("同步設定", eInk)
                            Surface(
                                shape = cardShape,
                                color = if (eInk) Color.White else cs.surface,
                                border = cardBorder,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    CloudProviderType.entries.forEachIndexed { idx, provider ->
                                        val summary = resolveProviderStatusSummary(syncConfig, provider)
                                        val isActive = syncConfig.activeProvider == provider
                                        StudyNavigationRow(
                                            title = provider.label,
                                            subtitle = "${summary.statusLabel} · 遠端資料夾：${summary.remoteFolder}",
                                            eInkMode = eInk,
                                            badgeText = if (isActive) "使用中" else null,
                                            onClick = { onSubPageChange(StudySubPage.Provider(provider)) },
                                        )
                                        if (idx < CloudProviderType.entries.lastIndex) {
                                            HorizontalDivider(
                                                modifier = Modifier.padding(horizontal = 16.dp),
                                                color = if (eInk) Color.Black else cs.outlineVariant,
                                            )
                                        }
                                    }

                                    HorizontalDivider(color = if (eInk) Color.Black else cs.outlineVariant)

                                    Column(
                                        modifier = Modifier.padding(cardPad),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Icon(
                                                Icons.Default.Tune,
                                                contentDescription = null,
                                                tint = if (eInk) Color.Black else cs.primary,
                                                modifier = Modifier.size(20.dp),
                                            )
                                            Text(
                                                "跨裝置同步項目偏好",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                        StudyToggleRow(
                                            label = "新增書籍、開啟與關閉書籍時自動於背景雙向同步",
                                            checked = syncConfig.autoSyncOnBookOpenClose,
                                            onCheckedChange = { saveCfg(syncConfig.copy(autoSyncOnBookOpenClose = it)) },
                                        )
                                        StudyToggleRow(
                                            label = "同步上傳／下載本機電子書與漫畫原檔",
                                            checked = syncConfig.syncBookFiles,
                                            onCheckedChange = { saveCfg(syncConfig.copy(syncBookFiles = it)) },
                                        )
                                        StudyToggleRow(
                                            label = "依各裝置／平台獨立備份排版與閱讀設定（自動辨識裝置，變更設定後自動同步）",
                                            checked = syncConfig.syncReaderSettings,
                                            onCheckedChange = { saveCfg(syncConfig.copy(syncReaderSettings = it)) },
                                        )
                                        StudyToggleRow(
                                            label = "同步擴充儲存庫、已裝套件與釘選來源",
                                            checked = syncConfig.syncExtensions,
                                            onCheckedChange = { saveCfg(syncConfig.copy(syncExtensions = it)) },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Item 3 (StudyHomeSections.BACKUP_INDEX): Local .zip backup & restore
                    item(key = "study_backup") {
                        Column(
                            modifier = Modifier.widthIn(max = 880.dp).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StudySectionHeader("備份與還原", eInk)
                            Surface(
                                shape = cardShape,
                                color = if (eInk) Color.White else cs.surface,
                                border = cardBorder,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(cardPad),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            Icons.Default.Archive,
                                            contentDescription = null,
                                            tint = if (eInk) Color.Black else cs.primary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Text(
                                            "本機完整備份匯出與還原 (.zip)",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                    Text(
                                        "完整打包書架、多層資料夾、閱讀進度、書籤、閱讀設定，以及擴充套件儲存庫、已安裝擴充套件 (.apk)、釘選來源與來源偏好設定。可與 Android / iOS 版雙向匯入還原。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant,
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .clickable { includeBooksInLocalZip = !includeBooksInLocalZip }
                                            .pointerHoverIcon(PointerIcon.Hand),
                                    ) {
                                        Checkbox(
                                            checked = includeBooksInLocalZip,
                                            onCheckedChange = { includeBooksInLocalZip = it },
                                        )
                                        Text(
                                            "連同本機電子書與漫畫原檔一併打包進 .zip 備份檔",
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                    }
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Button(
                                            enabled = !isBusy,
                                            onClick = {
                                                scope.launch {
                                                    val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                                                    val dest = FileDialogs.pickSaveBackupZip(defaultFileName = "Readify_Backup_$stamp.zip")
                                                        ?: return@launch
                                                    localBusy = true
                                                    localStatusIsError = false
                                                    localStatusMessage = "正在準備匯出備份檔…"
                                                    val res = syncManager.exportLocalBackupZipFile(dest, includeBooksInLocalZip) { msg ->
                                                        localStatusMessage = msg
                                                    }
                                                    localStatusMessage = res.fold(
                                                        onSuccess = {
                                                            localStatusIsError = false
                                                            "$it\n儲存位置：${dest.absolutePath}"
                                                        },
                                                        onFailure = {
                                                            localStatusIsError = true
                                                            "匯出備份失敗：${it.message}"
                                                        },
                                                    )
                                                    localBusy = false
                                                }
                                            },
                                            border = if (eInk) BorderStroke(1.25.dp, Color.Black) else null,
                                            colors = if (eInk) {
                                                ButtonDefaults.buttonColors(
                                                    containerColor = Color.Black,
                                                    contentColor = Color.White,
                                                    disabledContainerColor = Color(0xFFEDEDED),
                                                    disabledContentColor = Color(0xFF444444),
                                                )
                                            } else {
                                                ButtonDefaults.buttonColors()
                                            },
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                        ) {
                                            Icon(Icons.Default.Archive, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("匯出完整備份檔 (.zip)")
                                        }

                                        FilledTonalButton(
                                            enabled = !isBusy,
                                            border = if (eInk) BorderStroke(1.25.dp, Color.Black) else null,
                                            colors = if (eInk) {
                                                ButtonDefaults.filledTonalButtonColors(
                                                    containerColor = Color.White,
                                                    contentColor = Color.Black,
                                                    disabledContainerColor = Color(0xFFEDEDED),
                                                    disabledContentColor = Color(0xFF444444),
                                                )
                                            } else {
                                                ButtonDefaults.filledTonalButtonColors()
                                            },
                                            onClick = {
                                                scope.launch {
                                                    val src = FileDialogs.pickOpenBackupFile() ?: return@launch
                                                    localBusy = true
                                                    localStatusIsError = false
                                                    localStatusMessage = "正在讀取備份檔…"
                                                    val res = syncManager.importLocalBackupFile(src) { msg ->
                                                        localStatusMessage = msg
                                                    }
                                                    localStatusMessage = res.fold(
                                                        onSuccess = {
                                                            localStatusIsError = false
                                                            onDataRestoredOrSynced()
                                                            it
                                                        },
                                                        onFailure = {
                                                            localStatusIsError = true
                                                            "還原備份失敗：${it.message}"
                                                        },
                                                    )
                                                    localBusy = false
                                                }
                                            },
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                        ) {
                                            Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("從備份檔還原 (.zip / .json)")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Item 4 (StudyHomeSections.PREFERENCES_INDEX): Reading prefs, appearance & fonts, about
                    item(key = "study_preferences") {
                        Column(
                            modifier = Modifier.widthIn(max = 880.dp).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StudySectionHeader("偏好設定", eInk)
                            Surface(
                                shape = cardShape,
                                color = if (eInk) Color.White else cs.surface,
                                border = cardBorder,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    StudyNavigationRow(
                                        title = "閱讀偏好",
                                        subtitle = buildStudyReadingPrefsSummary(settings),
                                        eInkMode = eInk,
                                        leadingIcon = Icons.AutoMirrored.Filled.MenuBook,
                                        onClick = { onSubPageChange(StudySubPage.ReadingPreferences) },
                                    )
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                        color = if (eInk) Color.Black else cs.outlineVariant,
                                    )
                                    StudyNavigationRow(
                                        title = "外觀與字體",
                                        subtitle = buildStudyAppearanceSummary(settings),
                                        eInkMode = eInk,
                                        leadingIcon = Icons.Default.Palette,
                                        onClick = { onSubPageChange(StudySubPage.AppearanceAndFont) },
                                    )
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                        color = if (eInk) Color.Black else cs.outlineVariant,
                                    )
                                    StudyNavigationRow(
                                        title = "關於 Readify",
                                        subtitle = "版本 v${resolveDesktopAppVersion()} · 支援格式與本機資料目錄",
                                        eInkMode = eInk,
                                        leadingIcon = Icons.Default.Info,
                                        onClick = { showAboutDialog = true },
                                    )
                                }
                            }
                        }
                    }

                    // Item 5 (StudyHomeSections.EXTENSIONS_INDEX): Extensions hub entry
                    item(key = "study_extensions") {
                        Column(
                            modifier = Modifier.widthIn(max = 880.dp).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StudySectionHeader("擴充", eInk)
                            Surface(
                                shape = cardShape,
                                color = if (eInk) Color.White else cs.surface,
                                border = cardBorder,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                StudyNavigationRow(
                                    title = "探索中心",
                                    subtitle = formatStudyExtensionsSummary(extCounts.enabledSources, extCounts.enabledRepos),
                                    eInkMode = eInk,
                                    leadingIcon = Icons.Default.Extension,
                                    onClick = onOpenExtensionsHub,
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }

                ReadifyVerticalScrollbar(
                    lazyListState = homeListState,
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp),
                )
            }
        }
    }

    if (showAboutDialog) {
        StudyAboutDialog(
            eInkMode = eInk,
            onDismiss = { showAboutDialog = false },
        )
    }
}
