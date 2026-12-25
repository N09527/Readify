package com.inkflow.reader.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.RestorePage
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.sync.BuiltInGoogleOAuth
import com.inkflow.reader.sync.CloudLibraryModel
import com.inkflow.reader.sync.CloudProviderType
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.CloudSyncCoordinator
import com.inkflow.reader.sync.CloudSyncManager
import com.inkflow.reader.sync.OAuthFlowState
import com.inkflow.reader.sync.OAuthPkceHelper
import com.inkflow.reader.sync.RemoteFileEntry
import com.inkflow.reader.ui.theme.ReadifyLinearProgress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun launchOAuthBrowser(context: Context, authUrl: String) {
    val uri = Uri.parse(authUrl)
    val customTabIntent = Intent(Intent.ACTION_VIEW, uri).apply {
        val extras = Bundle()
        extras.putBinder("android.support.customtabs.extra.SESSION", null)
        putExtras(extras)
        putExtra("android.support.customtabs.extra.SHARE_STATE", 2)
        if (context !is Activity) {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
    context.startActivity(customTabIntent)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloudSyncScreen(
    repository: AppRepository,
    eInkMode: Boolean,
    onSyncCompleted: () -> Unit,
    onBack: () -> Unit,
    syncStatusStrip: (@Composable () -> Unit)? = null,
    onConfigChanged: (CloudSyncConfig) -> Unit = {},
    externalConfigVersion: Int = 0,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    val syncCoordinator = remember(context) { CloudSyncCoordinator.getInstance(context) }
    val syncManager = remember { CloudSyncManager(repository) }
    val bgSyncState by syncCoordinator.state.collectAsState()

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
    var showPassword by remember { mutableStateOf(false) }
    var showGuide by remember { mutableStateOf(false) }
    var showAdvancedOAuth by remember { mutableStateOf(false) }
    var showManualCallbackBox by remember { mutableStateOf(false) }
    var manualCallbackText by remember { mutableStateOf("") }
    var remoteFilesPreview by remember { mutableStateOf<List<RemoteFileEntry>?>(null) }
    var localBackupIncludeBooks by remember { mutableStateOf(true) }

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
                showAdvancedOAuth = false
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

    BackHandler {
        OAuthPkceHelper.cancelActiveSession()
        onBack()
    }

    fun updateConfig(updated: CloudSyncConfig) {
        config = updated
        repository.saveCloudSyncConfig(updated)
        onConfigChanged(updated)
    }

    fun executeTestConnection() {
        scope.launch {
            OAuthPkceHelper.clearFinishedState()
            localBusy = true
            statusIsError = false
            statusMessage = "正在測試 ${config.activeProvider.label} 連線…"
            val res = syncManager.testConnection(config) { updated ->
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
            }
        )
    }
    // A sync can put listed books on the shelf.
    LaunchedEffect(cloudLibrary, bgSyncState.lastCompletedVersion) {
        if (cloudLibrary.state.value.books != null) cloudLibrary.refresh(quiet = true)
    }

    val bgColor = if (eInkMode) Color.White else scheme.background
    val textColor = if (eInkMode) Color.Black else scheme.onBackground
    val subTextColor = if (eInkMode) Color(0xFF222222) else scheme.onSurfaceVariant
    val cardBorder = BorderStroke(if (eInkMode) 1.25.dp else 1.dp, if (eInkMode) Color.Black else scheme.outlineVariant)
    val cardColors = CardDefaults.outlinedCardColors(
        containerColor = if (eInkMode) Color.White else scheme.surface
    )

    val isProviderReady = config.isActiveProviderConfigured
    val activeRemoteFolder = when (config.activeProvider) {
        CloudProviderType.WEBDAV -> config.webDav.remoteFolder
        CloudProviderType.GOOGLE_DRIVE -> config.googleDrive.remoteFolder
        CloudProviderType.ONEDRIVE -> config.oneDrive.remoteFolder
    }.ifBlank { "Readify" }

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
                    IconButton(onClick = {
                        OAuthPkceHelper.cancelActiveSession()
                        onBack()
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回書架")
                    }
                },
                title = {
                    Column {
                        Text("雲端同步與備份", fontWeight = FontWeight.Bold)
                        Text(
                            text = "WebDAV · Google Drive · OneDrive · 本機 .zip 備份",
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
            syncStatusStrip?.invoke()
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // ---------------- Top Connection Status & Primary Sync Header Card ----------------
                OutlinedCard(
                    colors = CardDefaults.outlinedCardColors(
                        containerColor = if (eInkMode) Color.White else scheme.surfaceContainerLow,
                    ),
                    border = BorderStroke(
                        if (eInkMode) 1.5.dp else 1.dp,
                        if (eInkMode) Color.Black else if (isProviderReady) scheme.primary.copy(alpha = 0.55f) else scheme.outlineVariant,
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
                                    text = if (isProviderReady) "● 已連線" else "○ 尚未授權",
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
                                SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(config.lastSyncTimeMs))
                            }
                            Text(
                                text = "上次同步：$timeStr · ${config.lastSyncSummary}",
                                style = MaterialTheme.typography.bodySmall,
                                color = subTextColor,
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                enabled = !isBusy,
                                onClick = { executeBidirectionalSync() },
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

                bgSyncState.corruptStateProvider?.takeIf { it == config.activeProvider }?.let { provider ->
                    CloudStateRepairCard(
                        provider = provider,
                        enabled = !isBusy,
                        onRebuild = {
                            OAuthPkceHelper.clearFinishedState()
                            statusMessage = null
                            statusIsError = false
                            syncCoordinator.rebuildCorruptCloudState()
                        },
                    )
                }

                // ---------------- Live Status Banner ----------------
                if (effectiveStatusMessage != null) {
                    Surface(
                        color = when {
                            eInkMode -> Color(0xFFF2F2F2)
                            effectiveStatusIsError -> scheme.errorContainer
                            else -> scheme.secondaryContainer
                        },
                        shape = RoundedCornerShape(10.dp),
                        border = if (eInkMode) BorderStroke(1.25.dp, Color.Black) else null,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = effectiveStatusMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = when {
                                        eInkMode -> Color.Black
                                        effectiveStatusIsError -> scheme.onErrorContainer
                                        else -> scheme.onSecondaryContainer
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                if (!isBusy) {
                                    IconButton(
                                        onClick = {
                                            statusMessage = null
                                            syncCoordinator.clearStatusMessage()
                                        },
                                        modifier = Modifier.size(26.dp),
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "關閉", modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                            if (isBusy) {
                                ReadifyLinearProgress(modifier = Modifier.fillMaxWidth())
                            }
                            if (oauthState is OAuthFlowState.WaitingBrowser) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            OAuthPkceHelper.cancelActiveSession()
                                            showManualCallbackBox = false
                                            statusIsError = false
                                            statusMessage = "已取消等待授權"
                                        }
                                    ) {
                                        Text("取消等待")
                                    }
                                    TextButton(
                                        onClick = { showManualCallbackBox = !showManualCallbackBox }
                                    ) {
                                        Text(if (showManualCallbackBox) "收合手動回呼" else "手動貼上回呼網址")
                                    }
                                }
                                if (showManualCallbackBox) {
                                    OutlinedTextField(
                                        value = manualCallbackText,
                                        onValueChange = { manualCallbackText = it },
                                        label = { Text("貼上瀏覽器網址列完整回呼網址 (含 code=...)") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Button(
                                        enabled = manualCallbackText.isNotBlank(),
                                        onClick = {
                                            val ok = OAuthPkceHelper.submitManualCallbackUrlOrCode(manualCallbackText)
                                            if (!ok) {
                                                statusIsError = true
                                                statusMessage = "網址中未找到有效的授權碼 (code)，請複製完整網址重試"
                                            }
                                        },
                                    ) {
                                        Text("送出授權碼")
                                    }
                                }
                            }
                        }
                    }
                }

                // ---------------- Provider Selector ----------------
                Text("切換雲端服務商", style = MaterialTheme.typography.labelLarge, color = textColor)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CloudProviderType.entries.forEach { provider ->
                        val selected = config.activeProvider == provider
                        FilterChip(
                            selected = selected,
                            onClick = {
                                if (!isBusy) {
                                    showGuide = false
                                    showAdvancedOAuth = false
                                    remoteFilesPreview = null
                                    updateConfig(config.copy(activeProvider = provider))
                                }
                            },
                            label = { Text(provider.label, maxLines = 1) },
                            border = BorderStroke(
                                width = if (eInkMode) 1.25.dp else 1.dp,
                                color = if (eInkMode) Color.Black else if (selected) scheme.primary else scheme.outlineVariant,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // ---------------- Provider Configuration Card ----------------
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
                        when (config.activeProvider) {
                            CloudProviderType.WEBDAV -> {
                                Text("WebDAV 伺服器設定", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text(
                                    text = "適用 Nextcloud、Synology / QNAP NAS、堅果雲或任何標準 WebDAV 服務。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = subTextColor,
                                )
                                OutlinedTextField(
                                    value = config.webDav.serverUrl,
                                    onValueChange = { updateConfig(config.copy(webDav = config.webDav.copy(serverUrl = it))) },
                                    label = { Text("伺服器網址") },
                                    placeholder = { Text("例如：https://nas.example.com:5006/dav") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedTextField(
                                    value = config.webDav.username,
                                    onValueChange = { updateConfig(config.copy(webDav = config.webDav.copy(username = it))) },
                                    label = { Text("帳號") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedTextField(
                                    value = config.webDav.password,
                                    onValueChange = { updateConfig(config.copy(webDav = config.webDav.copy(password = it))) },
                                    label = { Text("密碼 / 應用程式密碼") },
                                    singleLine = true,
                                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(onClick = { showPassword = !showPassword }) {
                                            Icon(
                                                imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                contentDescription = "顯示密碼",
                                            )
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedTextField(
                                    value = config.webDav.remoteFolder,
                                    onValueChange = { updateConfig(config.copy(webDav = config.webDav.copy(remoteFolder = it))) },
                                    label = { Text("遠端同步資料夾名稱") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            CloudProviderType.GOOGLE_DRIVE -> {
                                // Release builds carry Readify's own OAuth client, so users only sign in; the client fields move under 進階.
                                val builtInGoogle = BuiltInGoogleOAuth.isAvailable
                                val googleClientFields: @Composable () -> Unit = {
                                    OutlinedTextField(
                                        value = config.googleDrive.clientId,
                                        onValueChange = { updateConfig(config.copy(googleDrive = config.googleDrive.copy(clientId = it))) },
                                        label = { Text("Google OAuth Client ID") },
                                        placeholder = { Text("xxxx.apps.googleusercontent.com") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedTextField(
                                        value = config.googleDrive.clientSecret,
                                        onValueChange = { updateConfig(config.copy(googleDrive = config.googleDrive.copy(clientSecret = it))) },
                                        label = { Text("Client Secret（Desktop 憑證必填）") },
                                        singleLine = true,
                                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                        trailingIcon = {
                                            IconButton(onClick = { showPassword = !showPassword }) {
                                                Icon(
                                                    imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                    contentDescription = "顯示 Secret",
                                                )
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("Google Drive 授權設定", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    if (!builtInGoogle) {
                                        AssistChip(
                                            onClick = { showGuide = !showGuide },
                                            label = { Text(if (showGuide) "收合說明" else "申請步驟") },
                                            border = BorderStroke(
                                                1.dp,
                                                if (eInkMode) Color.Black else scheme.outlineVariant,
                                            ),
                                        )
                                    }
                                }

                                if (builtInGoogle) {
                                    Text(
                                        text = "點下方按鈕，在瀏覽器登入 Google 帳號即可，不需要自己申請 API。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = subTextColor,
                                    )
                                } else if (showGuide) {
                                    Surface(
                                        color = if (eInkMode) Color(0xFFF5F5F5) else scheme.surfaceContainer,
                                        border = if (eInkMode) BorderStroke(1.dp, Color.Black) else null,
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            text = "1. 前往 Google Cloud Console 建立專案並啟用「Google Drive API」。\n" +
                                                "2. 在「OAuth 同意畫面」把發布狀態改為「實際運作中」（只用 drive.file 權限不需送審；停在「測試中」的話，授權 7 天就會失效）。\n" +
                                                "3. 到「憑證 → 建立憑證 → OAuth 用戶端 ID」，類型選「電腦版應用程式 (Desktop app)」（免填 SHA-1，支援本機迴路 http://127.0.0.1:48123/callback）。\n" +
                                                "4. 貼上 Client ID 與 Client Secret 後點「瀏覽器授權登入 Google」即可。",
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.padding(10.dp),
                                        )
                                    }
                                }

                                Text(
                                    text = when {
                                        config.googleDrive.refreshToken.isNotBlank() ->
                                            "● 已連線 Google Drive（含長期 Refresh Token）"
                                        config.googleDrive.accessToken.isNotBlank() ->
                                            "● 已連線（僅暫時權杖，建議重新授權取得長期 Refresh Token）"
                                        else -> "○ 尚未授權登入"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = if (config.googleDrive.isAuthorized) scheme.primary else subTextColor,
                                )

                                if (!builtInGoogle) {
                                    googleClientFields()
                                }
                                OutlinedTextField(
                                    value = config.googleDrive.remoteFolder,
                                    onValueChange = { updateConfig(config.copy(googleDrive = config.googleDrive.copy(remoteFolder = it))) },
                                    label = { Text("Google Drive 同步資料夾名稱") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )

                                // Collapsible Advanced OAuth Parameters
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { showAdvancedOAuth = !showAdvancedOAuth }
                                        .padding(vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = if (builtInGoogle) "進階：自訂 OAuth 用戶端與 Redirect URI" else "進階 OAuth 參數（Redirect URI）",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = scheme.primary,
                                    )
                                    Icon(
                                        imageVector = if (showAdvancedOAuth) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        contentDescription = null,
                                        tint = scheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }

                                if (showAdvancedOAuth) {
                                    if (builtInGoogle) {
                                        Text(
                                            text = "留空就使用 Readify 內建的登入；填入自己的 Client ID 會改用你的用戶端，改完請重新登入。",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = subTextColor,
                                        )
                                        googleClientFields()
                                    }
                                    OutlinedTextField(
                                        value = config.googleDrive.redirectUri,
                                        onValueChange = { updateConfig(config.copy(googleDrive = config.googleDrive.copy(redirectUri = it))) },
                                        label = { Text("Redirect URI") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Button(
                                        enabled = !isBusy && config.googleDrive.resolveClient().clientId.isNotBlank(),
                                        onClick = {
                                            scope.launch {
                                                OAuthPkceHelper.clearFinishedState()
                                                showManualCallbackBox = false
                                                statusIsError = false
                                                statusMessage = "正在啟動本機回呼監聽並開啟 Google 授權視窗…"
                                                val startRes = OAuthPkceHelper.startGoogleAuth(repository, config)
                                                startRes.onSuccess { authUrl ->
                                                    runCatching {
                                                        launchOAuthBrowser(context, authUrl)
                                                    }.onFailure { err ->
                                                        OAuthPkceHelper.cancelActiveSession()
                                                        statusIsError = true
                                                        statusMessage = "無法開啟瀏覽器：${err.message}"
                                                    }
                                                }.onFailure { err ->
                                                    statusIsError = true
                                                    statusMessage = "啟動 Google 授權失敗：${err.message}"
                                                }
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text(if (config.googleDrive.isAuthorized) "重新授權登入" else "瀏覽器授權登入 Google")
                                    }

                                    if (config.googleDrive.isAuthorized) {
                                        OutlinedButton(
                                            enabled = !isBusy,
                                            border = BorderStroke(1.dp, if (eInkMode) Color.Black else scheme.outline),
                                            onClick = {
                                                OAuthPkceHelper.clearFinishedState()
                                                updateConfig(
                                                    config.copy(
                                                        googleDrive = config.googleDrive.copy(
                                                            accessToken = "",
                                                            refreshToken = "",
                                                            tokenExpiresAtMs = 0L,
                                                        )
                                                    )
                                                )
                                                statusIsError = false
                                                statusMessage = "已清除 Google Drive 登入憑證"
                                            },
                                        ) { Text("登出") }
                                    }
                                }
                            }

                            CloudProviderType.ONEDRIVE -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("Microsoft OneDrive 授權設定", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    AssistChip(
                                        onClick = { showGuide = !showGuide },
                                        label = { Text(if (showGuide) "收合說明" else "申請步驟") },
                                        border = BorderStroke(
                                            1.dp,
                                            if (eInkMode) Color.Black else scheme.outlineVariant,
                                        ),
                                    )
                                }

                                if (showGuide) {
                                    Surface(
                                        color = if (eInkMode) Color(0xFFF5F5F5) else scheme.surfaceContainer,
                                        border = if (eInkMode) BorderStroke(1.dp, Color.Black) else null,
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            text = "1. 前往 Microsoft Entra 管理中心（Azure Portal → 應用程式註冊 → 新增註冊）。\n" +
                                                "2. 支援帳戶選「任何組織目錄中的帳戶和個人 Microsoft 帳戶」（Tenant 保持 common）。\n" +
                                                "3. 重新導向 URI 平台選「行動裝置和傳統型應用程式」，填入：com.inkflow.reader://oauth/onedrive\n" +
                                                "4. API 權限確認包含 Microsoft Graph 委派權限：Files.ReadWrite 與 offline_access。\n" +
                                                "5. 複製 Client ID 貼到下方後點登入即可（免 Client Secret）。",
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.padding(10.dp),
                                        )
                                    }
                                }

                                Text(
                                    text = when {
                                        config.oneDrive.refreshToken.isNotBlank() ->
                                            "● 已連線 Microsoft OneDrive（含長期 Refresh Token）"
                                        config.oneDrive.accessToken.isNotBlank() ->
                                            "● 已連線（僅暫時權杖，建議重新授權登入）"
                                        else -> "○ 尚未授權登入"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = if (config.oneDrive.isAuthorized) scheme.primary else subTextColor,
                                )

                                OutlinedTextField(
                                    value = config.oneDrive.clientId,
                                    onValueChange = { updateConfig(config.copy(oneDrive = config.oneDrive.copy(clientId = it))) },
                                    label = { Text("Azure 應用程式 (用戶端) 識別碼 Client ID") },
                                    placeholder = { Text("xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedTextField(
                                    value = config.oneDrive.remoteFolder,
                                    onValueChange = { updateConfig(config.copy(oneDrive = config.oneDrive.copy(remoteFolder = it))) },
                                    label = { Text("OneDrive 同步資料夾名稱") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )

                                // Collapsible Advanced OAuth Parameters
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { showAdvancedOAuth = !showAdvancedOAuth }
                                        .padding(vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "進階 OAuth 參數（Tenant / Redirect URI）",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = scheme.primary,
                                    )
                                    Icon(
                                        imageVector = if (showAdvancedOAuth) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        contentDescription = null,
                                        tint = scheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }

                                if (showAdvancedOAuth) {
                                    OutlinedTextField(
                                        value = config.oneDrive.tenantId,
                                        onValueChange = { updateConfig(config.copy(oneDrive = config.oneDrive.copy(tenantId = it))) },
                                        label = { Text("Tenant（預設 common，僅個人帳號可填 consumers）") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedTextField(
                                        value = config.oneDrive.redirectUri,
                                        onValueChange = { updateConfig(config.copy(oneDrive = config.oneDrive.copy(redirectUri = it))) },
                                        label = { Text("Redirect URI") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Button(
                                        enabled = !isBusy && config.oneDrive.clientId.isNotBlank(),
                                        onClick = {
                                            scope.launch {
                                                OAuthPkceHelper.clearFinishedState()
                                                showManualCallbackBox = false
                                                statusIsError = false
                                                statusMessage = "正在開啟瀏覽器進行 Microsoft 授權，授權完將自動跳回 Readify…"
                                                val startRes = OAuthPkceHelper.startOneDriveAuth(repository, config)
                                                startRes.onSuccess { authUrl ->
                                                    runCatching {
                                                        launchOAuthBrowser(context, authUrl)
                                                    }.onFailure { err ->
                                                        OAuthPkceHelper.cancelActiveSession()
                                                        statusIsError = true
                                                        statusMessage = "無法開啟瀏覽器：${err.message}"
                                                    }
                                                }.onFailure { err ->
                                                    statusIsError = true
                                                    statusMessage = "啟動 OneDrive 授權失敗：${err.message}"
                                                }
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text(if (config.oneDrive.isAuthorized) "重新授權登入" else "瀏覽器授權登入 Microsoft")
                                    }

                                    if (config.oneDrive.isAuthorized) {
                                        OutlinedButton(
                                            enabled = !isBusy,
                                            border = BorderStroke(1.dp, if (eInkMode) Color.Black else scheme.outline),
                                            onClick = {
                                                OAuthPkceHelper.clearFinishedState()
                                                updateConfig(
                                                    config.copy(
                                                        oneDrive = config.oneDrive.copy(
                                                            accessToken = "",
                                                            refreshToken = "",
                                                            tokenExpiresAtMs = 0L,
                                                        )
                                                    )
                                                )
                                                statusIsError = false
                                                statusMessage = "已清除 OneDrive 登入憑證"
                                            },
                                        ) { Text("登出") }
                                    }
                                }
                            }
                        }
                    }
                }

                // ---------------- Sync Scope Options ----------------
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

                        OutlinedButton(
                            enabled = !isBusy,
                            border = BorderStroke(1.dp, if (eInkMode) Color.Black else scheme.outline),
                            onClick = {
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
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.CloudQueue, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("檢視雲端資料夾檔案清單")
                        }
                    }
                }

                if (isProviderReady) {
                    CloudLibraryCard(model = cloudLibrary, enabled = !isBusy)
                }

                // ---------------- Cloud Files Preview List ----------------
                remoteFilesPreview?.let { files ->
                    OutlinedCard(
                        colors = cardColors,
                        border = cardBorder,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("雲端檔案（共 ${files.size} 項）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                TextButton(onClick = { remoteFilesPreview = null }) { Text("收合") }
                            }
                            if (files.isEmpty()) {
                                Text("目前資料夾是空的", style = MaterialTheme.typography.bodySmall, color = subTextColor)
                            } else {
                                files.take(40).forEach { entry ->
                                    val sizeStr = if (entry.isDirectory) "資料夾" else formatBytes(entry.sizeBytes)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = entry.name,
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = sizeStr,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = subTextColor,
                                        )
                                    }
                                }
                                if (files.size > 40) {
                                    Text("…還有 ${files.size - 40} 個檔案", style = MaterialTheme.typography.labelSmall, color = subTextColor)
                                }
                            }
                        }
                    }
                }

                // ---------------- Clear Section Separation: Local .zip Backup ----------------
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HorizontalDivider(
                        color = if (eInkMode) Color.Black else scheme.outlineVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "本機離線備份",
                        style = MaterialTheme.typography.labelMedium,
                        color = subTextColor,
                    )
                    HorizontalDivider(
                        color = if (eInkMode) Color.Black else scheme.outlineVariant,
                        modifier = Modifier.weight(1f),
                    )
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
                        Text(
                            text = "本機檔案備份與還原 (.zip)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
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

                Spacer(Modifier.height(20.dp))
            }
            }
        }
    }
}

@Composable
private fun SyncScopeToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    subTextColor: Color,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = subTextColor,
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "%.1f KB".format(kb)
    return "%.2f MB".format(kb / 1024.0)
}
