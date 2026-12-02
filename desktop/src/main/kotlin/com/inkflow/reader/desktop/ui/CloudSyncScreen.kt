package com.inkflow.reader.desktop.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
    val scope = rememberCoroutineScope()
    var config by remember { mutableStateOf(repository.loadCloudSyncConfig()) }
    var isBusy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var remoteFiles by remember { mutableStateOf<List<RemoteFileEntry>?>(null) }
    var includeBooksInLocalZip by remember { mutableStateOf(true) }

    // Manual OAuth callback fallback dialog (useful if sharing mobile custom URI redirect)
    var awaitingOAuthProvider by remember { mutableStateOf<CloudProviderType?>(null) }
    var manualOAuthInput by remember { mutableStateOf("") }

    fun saveCfg(updated: CloudSyncConfig) {
        config = updated
        repository.saveCloudSyncConfig(updated)
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isNarrow = maxWidth < 620.dp
        val isUltraNarrow = maxWidth < 400.dp
        val outerPadH = when {
            isUltraNarrow -> 10.dp
            isNarrow -> 14.dp
            else -> 24.dp
        }
        val cardPad = if (isUltraNarrow) 12.dp else 18.dp

        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = if (isNarrow) "雲端同步與備份" else "雲端同步與完整備份（PC / Android / iOS 互通）",
                            fontWeight = FontWeight.Bold,
                            fontSize = if (isUltraNarrow) 16.sp else 19.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    },
                    actions = {
                        if (isNarrow) {
                            IconButton(onClick = { FileDialogs.openSystemFolder(DesktopPaths.appDataDir) }) {
                                Icon(Icons.Default.FolderOpen, contentDescription = "開啟本機資料目錄")
                            }
                        } else {
                            OutlinedButton(
                                onClick = { FileDialogs.openSystemFolder(DesktopPaths.appDataDir) },
                                modifier = Modifier.padding(end = 12.dp)
                            ) {
                                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("開啟本機資料目錄")
                            }
                        }
                    }
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = outerPadH, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (!statusMessage.isNullOrBlank()) {
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (isBusy) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            }
                            Text(statusMessage.orEmpty(), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                // Section 1: Local Full Backup (.zip) Export & Restore
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(cardPad), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("📦 本機完整備份匯出與還原 (.zip)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "完整打包書架、多層資料夾、閱讀進度、書籤、閱讀設定，以及擴充套件儲存庫、已安裝擴充套件 (.apk)、釘選來源與來源偏好設定。可與 Android / iOS 版雙向匯入還原。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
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
                                }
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
                                }
                            ) {
                                Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("從備份檔還原 (.zip / .json)")
                            }
                        }
                    }
                }

                // Section 2: Cloud Sync Options
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(cardPad), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("☁️ 跨裝置雲端雙向同步設定", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        if (config.lastSyncTimeMs > 0L) {
                            val timeStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(config.lastSyncTimeMs))
                            Text(
                                "上次同步：$timeStr · ${config.lastSyncSummary}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        SyncToggleRow(
                            label = "開關書籍時自動同步進度",
                            checked = config.autoSyncOnBookOpenClose,
                            onCheckedChange = { saveCfg(config.copy(autoSyncOnBookOpenClose = it)) }
                        )
                        SyncToggleRow(
                            label = "同步上傳／下載書籍原檔",
                            checked = config.syncBookFiles,
                            onCheckedChange = { saveCfg(config.copy(syncBookFiles = it)) }
                        )
                        SyncToggleRow(
                            label = "同步閱讀排版與主題設定",
                            checked = config.syncReaderSettings,
                            onCheckedChange = { saveCfg(config.copy(syncReaderSettings = it)) }
                        )
                        SyncToggleRow(
                            label = "同步儲存庫、擴充套件與來源瀏覽",
                            checked = config.syncExtensions,
                            onCheckedChange = { saveCfg(config.copy(syncExtensions = it)) }
                        )
                    }
                }

                // Section 3: Provider Configuration
                OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(cardPad), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            CloudProviderType.entries.forEach { p ->
                                FilterChip(
                                    selected = config.activeProvider == p,
                                    onClick = { saveCfg(config.copy(activeProvider = p)) },
                                    label = { Text(p.label) }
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
                                if (isNarrow) {
                                    OutlinedTextField(
                                        value = wd.username,
                                        onValueChange = { saveCfg(config.copy(webDav = wd.copy(username = it))) },
                                        label = { Text("帳號") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    OutlinedTextField(
                                        value = wd.password,
                                        onValueChange = { saveCfg(config.copy(webDav = wd.copy(password = it))) },
                                        label = { Text("密碼 / 應用程式專用密碼") },
                                        visualTransformation = PasswordVisualTransformation(),
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                } else {
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                                        OutlinedTextField(
                                            value = wd.username,
                                            onValueChange = { saveCfg(config.copy(webDav = wd.copy(username = it))) },
                                            label = { Text("帳號") },
                                            singleLine = true,
                                            modifier = Modifier.weight(1f)
                                        )
                                        OutlinedTextField(
                                            value = wd.password,
                                            onValueChange = { saveCfg(config.copy(webDav = wd.copy(password = it))) },
                                            label = { Text("密碼 / 應用程式專用密碼") },
                                            visualTransformation = PasswordVisualTransformation(),
                                            singleLine = true,
                                            modifier = Modifier.weight(1f)
                                        )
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
                                Text(
                                    "提示：請使用「桌面應用程式 (Desktop app)」類型的 OAuth Client ID，Redirect URI 預設為 http://127.0.0.1:48123/callback，點擊下方按鈕將自動開啟電腦瀏覽器完成授權。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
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
                                    visualTransformation = PasswordVisualTransformation(),
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                if (isNarrow) {
                                    OutlinedTextField(
                                        value = gd.redirectUri,
                                        onValueChange = { saveCfg(config.copy(googleDrive = gd.copy(redirectUri = it))) },
                                        label = { Text("Redirect URI") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    OutlinedTextField(
                                        value = gd.remoteFolder,
                                        onValueChange = { saveCfg(config.copy(googleDrive = gd.copy(remoteFolder = it))) },
                                        label = { Text("雲端資料夾名稱") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                } else {
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                                        OutlinedTextField(
                                            value = gd.redirectUri,
                                            onValueChange = { saveCfg(config.copy(googleDrive = gd.copy(redirectUri = it))) },
                                            label = { Text("Redirect URI") },
                                            singleLine = true,
                                            modifier = Modifier.weight(1f)
                                        )
                                        OutlinedTextField(
                                            value = gd.remoteFolder,
                                            onValueChange = { saveCfg(config.copy(googleDrive = gd.copy(remoteFolder = it))) },
                                            label = { Text("雲端資料夾名稱") },
                                            singleLine = true,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        enabled = !isBusy && gd.clientId.isNotBlank(),
                                        onClick = {
                                            scope.launch {
                                                isBusy = true
                                                val session = OAuthPkceHelper.createGoogleSession(gd)
                                                awaitingOAuthProvider = CloudProviderType.GOOGLE_DRIVE
                                                FileDialogs.openSystemBrowser(session.authUrl)
                                                statusMessage = "已開啟系統瀏覽器，請在瀏覽器中登入並同意授權 Google Drive…"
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
                                                        "Google Drive 授權成功！"
                                                    },
                                                    onFailure = { "Google Drive 授權未完成：${it.message}" }
                                                )
                                                isBusy = false
                                            }
                                        }
                                    ) {
                                        Text(if (gd.isAuthorized) "重新授權 Google Drive" else "開啟瀏覽器登入 Google Drive")
                                    }
                                    if (gd.isAuthorized) {
                                        Text(
                                            "✓ 已授權",
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.align(Alignment.CenterVertically)
                                        )
                                    }
                                }
                            }

                            CloudProviderType.ONEDRIVE -> {
                                val od = config.oneDrive
                                Text(
                                    "提示：請在 Azure App Registration 的「行動與桌面應用程式」平台勾選或新增 http://localhost:48123/callback，即可在電腦瀏覽器自動完成登入；若使用 com.inkflow.reader://oauth/onedrive 亦可在下方貼上回呼網址完成驗證。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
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
                                    OutlinedTextField(
                                        value = od.redirectUri,
                                        onValueChange = { saveCfg(config.copy(oneDrive = od.copy(redirectUri = it))) },
                                        label = { Text("Redirect URI") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    OutlinedTextField(
                                        value = od.remoteFolder,
                                        onValueChange = { saveCfg(config.copy(oneDrive = od.copy(remoteFolder = it))) },
                                        label = { Text("雲端資料夾名稱") },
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
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                                        OutlinedTextField(
                                            value = od.redirectUri,
                                            onValueChange = { saveCfg(config.copy(oneDrive = od.copy(redirectUri = it))) },
                                            label = { Text("Redirect URI（建議 http://localhost:48123/callback）") },
                                            singleLine = true,
                                            modifier = Modifier.weight(2f)
                                        )
                                        OutlinedTextField(
                                            value = od.remoteFolder,
                                            onValueChange = { saveCfg(config.copy(oneDrive = od.copy(remoteFolder = it))) },
                                            label = { Text("雲端資料夾名稱") },
                                            singleLine = true,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        enabled = !isBusy && od.clientId.isNotBlank(),
                                        onClick = {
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
                                                        "OneDrive 授權成功！"
                                                    },
                                                    onFailure = { "OneDrive 授權未完成：${it.message}" }
                                                )
                                                isBusy = false
                                            }
                                        }
                                    ) {
                                        Text(if (od.isAuthorized) "重新授權 OneDrive" else "開啟瀏覽器登入 OneDrive")
                                    }
                                    if (od.isAuthorized) {
                                        Text(
                                            "✓ 已授權",
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.align(Alignment.CenterVertically)
                                        )
                                    }
                                }
                            }
                        }

                        if (awaitingOAuthProvider != null) {
                            HorizontalDivider()
                            OutlinedTextField(
                                value = manualOAuthInput,
                                onValueChange = { manualOAuthInput = it },
                                label = { Text("若未自動跳回，請貼上瀏覽器完整回呼網址") },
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

                        HorizontalDivider()
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                enabled = !isBusy && config.isActiveProviderConfigured,
                                onClick = {
                                    scope.launch {
                                        isBusy = true
                                        statusMessage = "正在開始雲端雙向同步…"
                                        val res = syncManager.syncNow(
                                            config = config,
                                            onConfigUpdated = { config = it },
                                            onProgress = { statusMessage = it }
                                        )
                                        statusMessage = res.fold(
                                            onSuccess = { report ->
                                                onDataRestoredOrSynced()
                                                val errNote = if (report.errors.isNotEmpty()) "\n注意：${report.errors.joinToString("；")}" else ""
                                                "同步完成！${report.toDisplaySummary()}$errNote"
                                            },
                                            onFailure = { "同步失敗：${it.message}" }
                                        )
                                        isBusy = false
                                    }
                                }
                            ) {
                                Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("立即雙向同步")
                            }

                            OutlinedButton(
                                enabled = !isBusy && config.isActiveProviderConfigured,
                                onClick = {
                                    scope.launch {
                                        isBusy = true
                                        statusMessage = "正在測試 ${config.activeProvider.label} 連線…"
                                        val res = syncManager.testConnection(config) { config = it }
                                        statusMessage = res.fold(onSuccess = { it }, onFailure = { "連線失敗：${it.message}" })
                                        isBusy = false
                                    }
                                }
                            ) {
                                Text("測試連線")
                            }

                            OutlinedButton(
                                enabled = !isBusy && config.isActiveProviderConfigured,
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
                                }
                            ) {
                                Text("檢視雲端檔案")
                            }
                        }

                        remoteFiles?.let { list ->
                            HorizontalDivider()
                            Text("雲端同步資料夾檔案清單（${list.size} 項）：", fontWeight = FontWeight.SemiBold)
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                list.take(80).forEach { entry ->
                                    val kb = (entry.sizeBytes / 1024L).coerceAtLeast(1L)
                                    Text(
                                        "• ${entry.name} (${kb} KB)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (list.size > 80) {
                                    Text("…以及另外 ${list.size - 80} 個項目", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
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
