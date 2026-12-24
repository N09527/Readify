package com.inkflow.reader.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.data.DesktopPaths
import com.inkflow.reader.desktop.FileDialogs
import com.inkflow.reader.sync.*
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CloudSyncScreen(
    repository: AppRepository,
    syncManager: CloudSyncManager,
    onBack: () -> Unit,
    onDataRestoredOrSynced: () -> Unit
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()

    val syncCoordinator = remember(repository) { CloudSyncCoordinator.getInstance(repository) }
    val bgSyncState by syncCoordinator.state.collectAsState()

    var config by remember { mutableStateOf(repository.loadCloudSyncConfig()) }
    var isBusy by remember { mutableStateOf(bgSyncState.isSyncing) }
    var statusMessage by remember { mutableStateOf(bgSyncState.statusMessage) }
    var seenCompletedSyncVersion by remember { mutableIntStateOf(bgSyncState.lastCompletedVersion) }

    LaunchedEffect(bgSyncState.isSyncing, bgSyncState.statusMessage) {
        if (bgSyncState.isSyncing) {
            isBusy = true
            statusMessage = bgSyncState.statusMessage ?: "正在背景雙向同步…"
        }
    }

    LaunchedEffect(bgSyncState.lastCompletedVersion) {
        if (bgSyncState.lastCompletedVersion != seenCompletedSyncVersion) {
            seenCompletedSyncVersion = bgSyncState.lastCompletedVersion
            isBusy = bgSyncState.isSyncing
            statusMessage = bgSyncState.statusMessage
            config = repository.loadCloudSyncConfig()
            onDataRestoredOrSynced()
        }
    }
    var remoteFiles by remember { mutableStateOf<List<RemoteFileEntry>?>(null) }
    var includeBooksInLocalZip by remember { mutableStateOf(true) }

    // Password & secret visibility toggles
    var showWebDavPassword by remember { mutableStateOf(false) }
    var showGoogleClientSecret by remember { mutableStateOf(false) }

    // Progressive disclosure for advanced OAuth fields when already authorized
    var showGoogleAdvanced by remember { mutableStateOf(!config.googleDrive.isAuthorized && !BuiltInGoogleOAuth.isAvailable) }
    var showOneDriveAdvanced by remember { mutableStateOf(!config.oneDrive.isAuthorized) }

    // Manual OAuth callback fallback
    var awaitingOAuthProvider by remember { mutableStateOf<CloudProviderType?>(null) }
    var manualOAuthInput by remember { mutableStateOf("") }

    fun saveCfg(updated: CloudSyncConfig) {
        config = updated
        repository.saveCloudSyncConfig(updated)
    }

    fun triggerTwoWaySync() {
        if (isBusy || bgSyncState.isSyncing || !config.isActiveProviderConfigured) return
        syncCoordinator.startManualSync(config)
    }

    val latestConfig by rememberUpdatedState(config)
    val cloudLibrary = remember(config.activeProvider) {
        CloudLibraryModel(
            list = { syncManager.listCloudOnlyBooks(latestConfig) { config = it } },
            retrieve = { book ->
                syncManager.retrieveCloudOnlyBook(latestConfig, book) { config = it }.onSuccess {
                    onDataRestoredOrSynced()
                    syncCoordinator.enqueueAutoSyncIfConfigured()
                }
            },
            delete = { book -> syncManager.deleteCloudOnlyBook(latestConfig, book) { config = it } }
        )
    }
    // A sync can put listed books on the shelf.
    LaunchedEffect(cloudLibrary, bgSyncState.lastCompletedVersion) {
        if (cloudLibrary.state.value.books != null) cloudLibrary.refresh(quiet = true)
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(cs.background)) {
        val isNarrow = maxWidth < 620.dp
        val isUltraNarrow = maxWidth < 400.dp
        val outerPadH = when {
            isUltraNarrow -> 10.dp
            isNarrow -> 14.dp
            else -> 24.dp
        }
        val cardPad = if (isUltraNarrow) 12.dp else 18.dp
        val scrollState = rememberScrollState()
        val cardBorder = BorderStroke(
            width = if (eInk) 1.25.dp else 1.dp,
            color = if (eInk) Color.Black else cs.outlineVariant
        )
        val cardShape = RoundedCornerShape(if (eInk) 6.dp else 14.dp)

        Scaffold(
            containerColor = cs.background,
            topBar = {
                Surface(
                    color = if (eInk) Color.White else cs.surface,
                    tonalElevation = if (eInk) 0.dp else 2.dp
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = outerPadH, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ReadifyTooltipIconButton(
                                tooltip = "返回書架 (Esc)",
                                onClick = onBack,
                                size = 36.dp
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isNarrow) "雲端同步與備份" else "雲端同步與完整備份（PC / Android / iOS 互通）",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = if (isUltraNarrow) 16.sp else 18.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (!isNarrow) {
                                    Text(
                                        text = "雙向合併閱讀進度、書籤、資料夾結構、書檔與擴充套件設定",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (isNarrow) {
                                ReadifyTooltipIconButton(
                                    tooltip = "開啟本機資料目錄",
                                    onClick = { FileDialogs.openSystemFolder(DesktopPaths.appDataDir) },
                                    size = 36.dp
                                ) {
                                    Icon(Icons.Default.FolderOpen, contentDescription = "開啟本機資料目錄")
                                }
                            } else {
                                OutlinedButton(
                                    onClick = { FileDialogs.openSystemFolder(DesktopPaths.appDataDir) },
                                    border = cardBorder,
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                ) {
                                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("開啟本機資料目錄", fontSize = 12.sp)
                                }
                            }
                        }
                        HorizontalDivider(
                            thickness = if (eInk) 1.25.dp else 1.dp,
                            color = if (eInk) Color.Black else cs.outlineVariant
                        )
                    }
                }
            }
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(horizontal = outerPadH, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Column(
                        modifier = Modifier.widthIn(max = 880.dp).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        // Top Status / Progress Banner
                        if (!statusMessage.isNullOrBlank()) {
                            Surface(
                                shape = cardShape,
                                color = if (eInk) Color(0xFFEDEDED) else cs.secondaryContainer,
                                border = if (eInk) BorderStroke(1.25.dp, Color.Black) else null,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    if (isBusy) {
                                        ReadifyLoadingIndicator(size = 18.dp)
                                    } else {
                                        Icon(Icons.Default.Info, contentDescription = null, tint = cs.onSecondaryContainer)
                                    }
                                    Text(
                                        statusMessage.orEmpty(),
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSecondaryContainer
                                    )
                                    if (!isBusy) {
                                        TextButton(onClick = {
                                            statusMessage = null
                                            syncCoordinator.clearStatusMessage()
                                        }) { Text("關閉", fontSize = 12.sp) }
                                    }
                                }
                            }
                        }

                        bgSyncState.corruptStateProvider?.takeIf { it == config.activeProvider }?.let { provider ->
                            CloudStateRepairCard(
                                provider = provider,
                                enabled = !isBusy && !bgSyncState.isSyncing,
                                onRebuild = syncCoordinator::rebuildCorruptCloudState
                            )
                        }

                        // Hero Card: Top Connection Status + Primary "立即雙向同步" CTA
                        val isConfigured = config.isActiveProviderConfigured
                        Surface(
                            shape = cardShape,
                            color = if (eInk) Color.White else cs.surface,
                            border = BorderStroke(
                                width = if (eInk) 1.5.dp else 1.dp,
                                color = if (eInk) Color.Black else (if (isConfigured) cs.primary.copy(alpha = 0.55f) else cs.outlineVariant)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(cardPad), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(if (eInk) 6.dp else 10.dp),
                                            color = if (eInk) Color(0xFFEDEDED) else (if (isConfigured) cs.primaryContainer else cs.surfaceVariant),
                                            border = if (eInk) BorderStroke(1.dp, Color.Black) else null,
                                            modifier = Modifier.size(40.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    if (isConfigured) Icons.Default.CloudDone else Icons.Default.CloudOff,
                                                    contentDescription = null,
                                                    tint = if (eInk) Color.Black else (if (isConfigured) cs.onPrimaryContainer else cs.onSurfaceVariant),
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                        }
                                        Column {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Text(
                                                    text = "目前雲端服務：${config.activeProvider.label}",
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                Surface(
                                                    shape = RoundedCornerShape(4.dp),
                                                    color = if (eInk) Color(0xFFEDEDED) else (if (isConfigured) cs.primaryContainer else cs.surfaceContainerHighest),
                                                    border = if (eInk) BorderStroke(1.dp, Color.Black) else null
                                                ) {
                                                    Text(
                                                        text = if (isConfigured) "✓ 已連線就緒" else "尚未完成憑證設定",
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = if (eInk) Color.Black else (if (isConfigured) cs.onPrimaryContainer else cs.onSurfaceVariant),
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                            val lastSyncText = if (config.lastSyncTimeMs > 0L) {
                                                val timeStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(config.lastSyncTimeMs))
                                                "上次同步：$timeStr · ${config.lastSyncSummary}"
                                            } else {
                                                "尚無雲端同步紀錄 · 完成下方服務設定後即可一鍵雙向同步"
                                            }
                                            Text(
                                                text = lastSyncText,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = cs.onSurfaceVariant
                                            )
                                        }
                                    }

                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.align(Alignment.CenterVertically)
                                    ) {
                                        Button(
                                            enabled = !isBusy && isConfigured,
                                            onClick = ::triggerTwoWaySync,
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                        ) {
                                            Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("立即雙向同步", fontWeight = FontWeight.SemiBold)
                                        }

                                        OutlinedButton(
                                            enabled = !isBusy && isConfigured,
                                            border = cardBorder,
                                            onClick = {
                                                scope.launch {
                                                    isBusy = true
                                                    statusMessage = "正在測試 ${config.activeProvider.label} 連線…"
                                                    val res = syncManager.testConnection(config) { config = it }
                                                    statusMessage = res.fold(onSuccess = { it }, onFailure = { "連線失敗：${it.message}" })
                                                    isBusy = false
                                                }
                                            },
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                        ) {
                                            Text("測試連線")
                                        }

                                        OutlinedButton(
                                            enabled = !isBusy && isConfigured,
                                            border = cardBorder,
                                            onClick = {
                                                scope.launch {
                                                    isBusy = true
                                                    statusMessage = "正在讀取雲端檔案列表…"
                                                    val res = syncManager.listCloudFiles(config) { config = it }
                                                    res.onSuccess {
                                                        remoteFiles = it
                                                        statusMessage = "已讀取雲端目錄，共 ${it.size} 個檔案。"
                                                    }.onFailure {
                                                        statusMessage = "讀取雲端目錄失敗：${it.message}"
                                                    }
                                                    isBusy = false
                                                }
                                            },
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                        ) {
                                            Text("檢視雲端檔案")
                                        }
                                    }
                                }

                                remoteFiles?.let { list ->
                                    HorizontalDivider(color = if (eInk) Color.Black else cs.outlineVariant)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("雲端同步資料夾檔案清單（${list.size} 項）：", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                        TextButton(onClick = { remoteFiles = null }) { Text("收合清單", fontSize = 12.sp) }
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        list.take(60).forEach { entry ->
                                            val kb = (entry.sizeBytes / 1024L).coerceAtLeast(1L)
                                            Text(
                                                "• ${entry.name} (${kb} KB)",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = cs.onSurfaceVariant
                                            )
                                        }
                                        if (list.size > 60) {
                                            Text("…以及另外 ${list.size - 60} 個項目", style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                        }

                        if (isConfigured) {
                            CloudLibraryCard(model = cloudLibrary, enabled = !isBusy && !bgSyncState.isSyncing)
                        }

                        // Section 1: Cloud Provider Credentials Configuration
                        Surface(
                            shape = cardShape,
                            color = if (eInk) Color.White else cs.surface,
                            border = cardBorder,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(cardPad), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Default.CloudSync, contentDescription = null, tint = cs.primary, modifier = Modifier.size(20.dp))
                                    Text("雲端儲存服務與授權設定", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                }

                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    CloudProviderType.entries.forEach { p ->
                                        FilterChip(
                                            selected = config.activeProvider == p,
                                            onClick = { saveCfg(config.copy(activeProvider = p)) },
                                            label = { Text(p.label) },
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                        )
                                    }
                                }

                                when (config.activeProvider) {
                                    CloudProviderType.WEBDAV -> {
                                        val wd = config.webDav
                                        OutlinedTextField(
                                            value = wd.serverUrl,
                                            onValueChange = { saveCfg(config.copy(webDav = wd.copy(serverUrl = it))) },
                                            label = { Text("WebDAV 伺服器網址（例：https://dav.jianguoyun.com/dav）") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        val passwordField: @Composable (Modifier) -> Unit = { mod ->
                                            OutlinedTextField(
                                                value = wd.password,
                                                onValueChange = { saveCfg(config.copy(webDav = wd.copy(password = it))) },
                                                label = { Text("密碼 / 應用程式專用密碼") },
                                                visualTransformation = if (showWebDavPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                                trailingIcon = {
                                                    IconButton(
                                                        onClick = { showWebDavPassword = !showWebDavPassword },
                                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                                    ) {
                                                        Icon(
                                                            if (showWebDavPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                            contentDescription = if (showWebDavPassword) "隱藏密碼" else "顯示密碼"
                                                        )
                                                    }
                                                },
                                                singleLine = true,
                                                modifier = mod
                                            )
                                        }
                                        if (isNarrow) {
                                            OutlinedTextField(
                                                value = wd.username,
                                                onValueChange = { saveCfg(config.copy(webDav = wd.copy(username = it))) },
                                                label = { Text("帳號") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            passwordField(Modifier.fillMaxWidth())
                                        } else {
                                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                                                OutlinedTextField(
                                                    value = wd.username,
                                                    onValueChange = { saveCfg(config.copy(webDav = wd.copy(username = it))) },
                                                    label = { Text("帳號") },
                                                    singleLine = true,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                passwordField(Modifier.weight(1f))
                                            }
                                        }
                                        OutlinedTextField(
                                            value = wd.remoteFolder,
                                            onValueChange = { saveCfg(config.copy(webDav = wd.copy(remoteFolder = it))) },
                                            label = { Text("雲端同步資料夾名稱") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }

                                    CloudProviderType.GOOGLE_DRIVE -> {
                                        val gd = config.googleDrive
                                        // Release builds carry Readify's own OAuth client, so users only sign in; the client fields become an advanced option.
                                        val builtInGoogle = BuiltInGoogleOAuth.isAvailable
                                        val showClientFields = if (builtInGoogle) showGoogleAdvanced else !gd.isAuthorized || showGoogleAdvanced
                                        val advancedToggleLabel = if (builtInGoogle) {
                                            if (showGoogleAdvanced) "收合進階設定 ▲" else "進階：自訂 OAuth 用戶端 ▼"
                                        } else {
                                            if (showGoogleAdvanced) "收合 OAuth 憑證 ▲" else "編輯 OAuth 憑證 ▼"
                                        }
                                        if (gd.isAuthorized) {
                                            Surface(
                                                shape = RoundedCornerShape(if (eInk) 6.dp else 10.dp),
                                                color = if (eInk) Color(0xFFEDEDED) else cs.primaryContainer.copy(alpha = 0.55f),
                                                border = if (eInk) BorderStroke(1.dp, Color.Black) else null,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                        modifier = Modifier.weight(1f)
                                                    ) {
                                                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = cs.primary, modifier = Modifier.size(18.dp))
                                                        Text("Google Drive OAuth 已授權完成", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                                    }
                                                    TextButton(
                                                        onClick = { showGoogleAdvanced = !showGoogleAdvanced },
                                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                                    ) {
                                                        Text(advancedToggleLabel, fontSize = 12.sp)
                                                    }
                                                }
                                            }
                                        } else if (builtInGoogle) {
                                            Text(
                                                "點下方按鈕，在瀏覽器登入 Google 帳號即可，不需要自己申請 API。",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = cs.onSurfaceVariant
                                            )
                                        }

                                        OutlinedTextField(
                                            value = gd.remoteFolder,
                                            onValueChange = { saveCfg(config.copy(googleDrive = gd.copy(remoteFolder = it))) },
                                            label = { Text("Google Drive 雲端資料夾名稱") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )

                                        if (builtInGoogle && !gd.isAuthorized) {
                                            TextButton(
                                                onClick = { showGoogleAdvanced = !showGoogleAdvanced },
                                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                            ) {
                                                Text(advancedToggleLabel, fontSize = 12.sp)
                                            }
                                        }

                                        if (showClientFields) {
                                            Text(
                                                if (builtInGoogle) {
                                                    "留空就使用 Readify 內建的登入；填入自己的「桌面應用程式 (Desktop app)」Client ID 會改用你的用戶端，改完請重新授權。"
                                                } else {
                                                    "請使用「桌面應用程式 (Desktop app)」類型的 Google OAuth Client ID，Redirect URI 預設為 http://127.0.0.1:48123/callback。"
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = cs.onSurfaceVariant
                                            )
                                            OutlinedTextField(
                                                value = gd.clientId,
                                                onValueChange = { saveCfg(config.copy(googleDrive = gd.copy(clientId = it))) },
                                                label = { Text("Google OAuth Client ID") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            OutlinedTextField(
                                                value = gd.clientSecret,
                                                onValueChange = { saveCfg(config.copy(googleDrive = gd.copy(clientSecret = it))) },
                                                label = { Text("Client Secret（Desktop OAuth 若有提供請填寫）") },
                                                visualTransformation = if (showGoogleClientSecret) VisualTransformation.None else PasswordVisualTransformation(),
                                                trailingIcon = {
                                                    IconButton(
                                                        onClick = { showGoogleClientSecret = !showGoogleClientSecret },
                                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                                    ) {
                                                        Icon(
                                                            if (showGoogleClientSecret) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                            contentDescription = if (showGoogleClientSecret) "隱藏密鑰" else "顯示密鑰"
                                                        )
                                                    }
                                                },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            OutlinedTextField(
                                                value = gd.redirectUri,
                                                onValueChange = { saveCfg(config.copy(googleDrive = gd.copy(redirectUri = it))) },
                                                label = { Text("Redirect URI") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }

                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            val authAction: () -> Unit = {
                                                scope.launch {
                                                    isBusy = true
                                                    val session = OAuthPkceHelper.createGoogleSession(gd)
                                                    awaitingOAuthProvider = CloudProviderType.GOOGLE_DRIVE
                                                    FileDialogs.openSystemBrowser(session.authUrl)
                                                    statusMessage = "已開啟系統瀏覽器，請登入並同意授權 Google Drive…"
                                                    val tokenRes = OAuthPkceHelper.awaitAndExchangeToken(session)
                                                    awaitingOAuthProvider = null
                                                    statusMessage = tokenRes.fold(
                                                        onSuccess = { tok ->
                                                            saveCfg(
                                                                config.copy(
                                                                    googleDrive = gd.copy(
                                                                        accessToken = tok.accessToken,
                                                                        refreshToken = tok.refreshToken.ifBlank { gd.refreshToken },
                                                                        tokenExpiresAtMs = tok.expiresAtMs
                                                                    )
                                                                )
                                                            )
                                                            showGoogleAdvanced = false
                                                            "Google Drive 授權成功！"
                                                        },
                                                        onFailure = { "Google Drive 授權未完成：${it.message}" }
                                                    )
                                                    isBusy = false
                                                }
                                            }
                                            val hasGoogleClient = gd.resolveClient().clientId.isNotBlank()
                                            if (gd.isAuthorized) {
                                                OutlinedButton(
                                                    enabled = !isBusy && hasGoogleClient,
                                                    border = cardBorder,
                                                    onClick = authAction,
                                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                                ) { Text("重新授權 Google Drive") }
                                            } else {
                                                Button(
                                                    enabled = !isBusy && hasGoogleClient,
                                                    onClick = authAction,
                                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                                ) { Text("開啟瀏覽器登入 Google Drive") }
                                            }
                                        }
                                    }

                                    CloudProviderType.ONEDRIVE -> {
                                        val od = config.oneDrive
                                        if (od.isAuthorized) {
                                            Surface(
                                                shape = RoundedCornerShape(if (eInk) 6.dp else 10.dp),
                                                color = if (eInk) Color(0xFFEDEDED) else cs.primaryContainer.copy(alpha = 0.55f),
                                                border = if (eInk) BorderStroke(1.dp, Color.Black) else null,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                        modifier = Modifier.weight(1f)
                                                    ) {
                                                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = cs.primary, modifier = Modifier.size(18.dp))
                                                        Text("Microsoft OneDrive OAuth 已授權完成", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                                    }
                                                    TextButton(
                                                        onClick = { showOneDriveAdvanced = !showOneDriveAdvanced },
                                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                                    ) {
                                                        Text(if (showOneDriveAdvanced) "收合 OAuth 憑證 ▲" else "編輯 OAuth 憑證 ▼", fontSize = 12.sp)
                                                    }
                                                }
                                            }
                                        }

                                        OutlinedTextField(
                                            value = od.remoteFolder,
                                            onValueChange = { saveCfg(config.copy(oneDrive = od.copy(remoteFolder = it))) },
                                            label = { Text("OneDrive 雲端資料夾名稱") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )

                                        if (!od.isAuthorized || showOneDriveAdvanced) {
                                            Text(
                                                "請在 Azure App Registration「行動與桌面應用程式」平台勾選或新增 http://localhost:48123/callback 即可自動登入。",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = cs.onSurfaceVariant
                                            )
                                            if (isNarrow) {
                                                OutlinedTextField(
                                                    value = od.clientId,
                                                    onValueChange = { saveCfg(config.copy(oneDrive = od.copy(clientId = it))) },
                                                    label = { Text("Azure Application (Client) ID") },
                                                    singleLine = true,
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                                OutlinedTextField(
                                                    value = od.tenantId,
                                                    onValueChange = { saveCfg(config.copy(oneDrive = od.copy(tenantId = it))) },
                                                    label = { Text("Tenant ID") },
                                                    singleLine = true,
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                            } else {
                                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                                                    OutlinedTextField(
                                                        value = od.clientId,
                                                        onValueChange = { saveCfg(config.copy(oneDrive = od.copy(clientId = it))) },
                                                        label = { Text("Azure Application (Client) ID") },
                                                        singleLine = true,
                                                        modifier = Modifier.weight(2f)
                                                    )
                                                    OutlinedTextField(
                                                        value = od.tenantId,
                                                        onValueChange = { saveCfg(config.copy(oneDrive = od.copy(tenantId = it))) },
                                                        label = { Text("Tenant ID") },
                                                        singleLine = true,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                }
                                            }
                                            OutlinedTextField(
                                                value = od.redirectUri,
                                                onValueChange = { saveCfg(config.copy(oneDrive = od.copy(redirectUri = it))) },
                                                label = { Text("Redirect URI（建議 http://localhost:48123/callback）") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }

                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            val authAction: () -> Unit = {
                                                scope.launch {
                                                    isBusy = true
                                                    val session = OAuthPkceHelper.createOneDriveSession(od)
                                                    awaitingOAuthProvider = CloudProviderType.ONEDRIVE
                                                    FileDialogs.openSystemBrowser(session.authUrl)
                                                    statusMessage = "已開啟系統瀏覽器，請完成 Microsoft OneDrive 授權…"
                                                    val tokenRes = OAuthPkceHelper.awaitAndExchangeToken(session)
                                                    awaitingOAuthProvider = null
                                                    statusMessage = tokenRes.fold(
                                                        onSuccess = { tok ->
                                                            saveCfg(
                                                                config.copy(
                                                                    oneDrive = od.copy(
                                                                        accessToken = tok.accessToken,
                                                                        refreshToken = tok.refreshToken.ifBlank { od.refreshToken },
                                                                        tokenExpiresAtMs = tok.expiresAtMs
                                                                    )
                                                                )
                                                            )
                                                            showOneDriveAdvanced = false
                                                            "OneDrive 授權成功！"
                                                        },
                                                        onFailure = { "OneDrive 授權未完成：${it.message}" }
                                                    )
                                                    isBusy = false
                                                }
                                            }
                                            if (od.isAuthorized) {
                                                OutlinedButton(
                                                    enabled = !isBusy && od.clientId.isNotBlank(),
                                                    border = cardBorder,
                                                    onClick = authAction,
                                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                                ) { Text("重新授權 OneDrive") }
                                            } else {
                                                Button(
                                                    enabled = !isBusy && od.clientId.isNotBlank(),
                                                    onClick = authAction,
                                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                                ) { Text("開啟瀏覽器登入 OneDrive") }
                                            }
                                        }
                                    }
                                }

                                if (awaitingOAuthProvider != null) {
                                    HorizontalDivider(color = if (eInk) Color.Black else cs.outlineVariant)
                                    OutlinedTextField(
                                        value = manualOAuthInput,
                                        onValueChange = { manualOAuthInput = it },
                                        label = { Text("若瀏覽器未自動跳回，請貼上完整回呼網址") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(onClick = {
                                            if (OAuthPkceHelper.submitManualCallbackUrlOrCode(manualOAuthInput)) {
                                                manualOAuthInput = ""
                                            }
                                        }) { Text("送出授權碼") }
                                        TextButton(onClick = {
                                            OAuthPkceHelper.cancelActiveSession()
                                            awaitingOAuthProvider = null
                                            isBusy = false
                                        }) { Text("取消") }
                                    }
                                }
                            }
                        }

                        // Section 2: Sync Policy Options
                        Surface(
                            shape = cardShape,
                            color = if (eInk) Color.White else cs.surface,
                            border = cardBorder,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(cardPad), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Default.Tune, contentDescription = null, tint = cs.primary, modifier = Modifier.size(20.dp))
                                    Text("跨裝置同步項目偏好", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                }

                                SyncToggleRow(
                                    label = "新增書籍、開啟與關閉書籍時自動於背景雙向同步",
                                    checked = config.autoSyncOnBookOpenClose,
                                    onCheckedChange = { saveCfg(config.copy(autoSyncOnBookOpenClose = it)) }
                                )
                                SyncToggleRow(
                                    label = "同步上傳／下載本機電子書與漫畫原檔",
                                    checked = config.syncBookFiles,
                                    onCheckedChange = { saveCfg(config.copy(syncBookFiles = it)) }
                                )
                                SyncToggleRow(
                                    label = "依各裝置／平台獨立備份排版與閱讀設定（自動辨識裝置，變更設定後自動同步）",
                                    checked = config.syncReaderSettings,
                                    onCheckedChange = { saveCfg(config.copy(syncReaderSettings = it)) }
                                )
                                SyncToggleRow(
                                    label = "同步擴充儲存庫、已裝套件與釘選來源",
                                    checked = config.syncExtensions,
                                    onCheckedChange = { saveCfg(config.copy(syncExtensions = it)) }
                                )
                            }
                        }

                        // Section 3: Local Full Backup (.zip) Export & Restore
                        Surface(
                            shape = cardShape,
                            color = if (eInk) Color.White else cs.surface,
                            border = cardBorder,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(cardPad), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Default.Archive, contentDescription = null, tint = cs.primary, modifier = Modifier.size(20.dp))
                                    Text("本機完整備份匯出與還原 (.zip)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                }
                                Text(
                                    "完整打包書架、多層資料夾、閱讀進度、書籤、閱讀設定，以及擴充套件儲存庫、已安裝擴充套件 (.apk)、釘選來源與來源偏好設定。可與 Android / iOS 版雙向匯入還原。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = includeBooksInLocalZip,
                                        onCheckedChange = { includeBooksInLocalZip = it }
                                    )
                                    Text("連同本機電子書與漫畫原檔一併打包進 .zip 備份檔", style = MaterialTheme.typography.bodyMedium)
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        enabled = !isBusy,
                                        onClick = {
                                            scope.launch {
                                                val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                                                val dest = FileDialogs.pickSaveBackupZip(defaultFileName = "Readify_Backup_$stamp.zip") ?: return@launch
                                                isBusy = true
                                                statusMessage = "正在準備匯出備份檔…"
                                                val res = syncManager.exportLocalBackupZipFile(dest, includeBooksInLocalZip) { msg ->
                                                    statusMessage = msg
                                                }
                                                statusMessage = res.fold(
                                                    onSuccess = { "$it\n儲存位置：${dest.absolutePath}" },
                                                    onFailure = { "匯出備份失敗：${it.message}" }
                                                )
                                                isBusy = false
                                            }
                                        },
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    ) {
                                        Icon(Icons.Default.Archive, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("匯出完整備份檔 (.zip)")
                                    }

                                    FilledTonalButton(
                                        enabled = !isBusy,
                                        onClick = {
                                            scope.launch {
                                                val src = FileDialogs.pickOpenBackupFile() ?: return@launch
                                                isBusy = true
                                                statusMessage = "正在讀取備份檔…"
                                                val res = syncManager.importLocalBackupFile(src) { msg ->
                                                    statusMessage = msg
                                                }
                                                statusMessage = res.fold(
                                                    onSuccess = {
                                                        onDataRestoredOrSynced()
                                                        it
                                                    },
                                                    onFailure = { "還原備份失敗：${it.message}" }
                                                )
                                                isBusy = false
                                            }
                                        },
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    ) {
                                        Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("從備份檔還原 (.zip / .json)")
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(8.dp))
                    }
                }

                ReadifyVerticalScrollbar(
                    scrollState = scrollState,
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun SyncToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
