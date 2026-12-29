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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.inkflow.reader.desktop.FileDialogs
import com.inkflow.reader.sync.BuiltInGoogleOAuth
import com.inkflow.reader.sync.CloudLibraryModel
import com.inkflow.reader.sync.CloudProviderType
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.OAuthPkceHelper
import com.inkflow.reader.sync.RemoteFileEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun StudySectionHeader(
    title: String,
    eInkMode: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = if (eInkMode) Color.Black else cs.primary,
        modifier = modifier.padding(start = 2.dp, top = 2.dp),
    )
}

@Composable
internal fun StudyNavigationRow(
    title: String,
    subtitle: String,
    eInkMode: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    badgeText: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = if (eInkMode) Color.Black else cs.primary,
                modifier = Modifier.size(22.dp),
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (eInkMode) Color.Black else cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!badgeText.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = if (eInkMode) Color(0xFFEDEDED) else cs.primaryContainer,
                        border = if (eInkMode) BorderStroke(1.25.dp, Color.Black) else null,
                    ) {
                        Text(
                            text = badgeText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (eInkMode) Color.Black else cs.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                }
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (eInkMode) Color(0xFF222222) else cs.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = null,
            tint = if (eInkMode) Color.Black else cs.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
internal fun StudyStatusBanner(
    message: String,
    isBusy: Boolean,
    isError: Boolean,
    eInkMode: Boolean,
    shape: RoundedCornerShape,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val bgColor = when {
        eInkMode && isError -> Color.White
        eInkMode -> Color(0xFFEDEDED)
        isError -> cs.errorContainer
        else -> cs.secondaryContainer
    }
    val fgColor = when {
        eInkMode -> Color.Black
        isError -> cs.onErrorContainer
        else -> cs.onSecondaryContainer
    }
    Surface(
        shape = shape,
        color = bgColor,
        border = if (eInkMode) BorderStroke(if (isError) 2.dp else 1.25.dp, Color.Black) else null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (isBusy) {
                ReadifyLoadingIndicator(size = 18.dp)
            } else {
                Icon(Icons.Default.Info, contentDescription = null, tint = fgColor)
            }
            Text(
                text = message,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (eInkMode && isError) FontWeight.Bold else null,
                color = fgColor,
            )
            if (!isBusy) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                ) { Text("關閉", fontSize = 12.sp) }
            }
        }
    }
}

@Composable
internal fun StudyToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
        )
    }
}

@Composable
internal fun StudyRemoteFilesPreview(
    list: List<RemoteFileEntry>,
    eInkMode: Boolean,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(color = if (eInkMode) Color.Black else cs.outlineVariant)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("雲端同步資料夾檔案清單（${list.size} 項）：", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) { Text("收合清單", fontSize = 12.sp) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            list.take(60).forEach { entry ->
                Text(
                    "• ${entry.name} (${entry.sizeBytes?.let(::formatStudyBytes) ?: "大小不明"})",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (eInkMode) Color(0xFF222222) else cs.onSurfaceVariant,
                )
            }
            if (list.size > 60) {
                Text("…以及另外 ${list.size - 60} 個項目", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
internal fun StudyCloudLibrarySubpage(
    config: CloudSyncConfig,
    corruptStateProvider: CloudProviderType?,
    cloudLibrary: CloudLibraryModel,
    remoteFiles: List<RemoteFileEntry>?,
    isBusy: Boolean,
    statusMessage: String?,
    statusIsError: Boolean,
    onBack: () -> Unit,
    onRebuildCorruptState: () -> Unit,
    onListCloudFiles: () -> Unit,
    onDismissRemoteFiles: () -> Unit,
    onDismissStatus: () -> Unit,
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    val isConfigured = config.isActiveProviderConfigured
    val scrollState = rememberScrollState()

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
                StudySubpageTopBar(
                    title = "雲端書庫",
                    subtitle = if (isNarrow) null else "長期保留政策：同步不會自動刪除只存在雲端的書",
                    outerPadH = outerPadH,
                    isUltraNarrow = isUltraNarrow,
                    eInkMode = eInk,
                    onBack = onBack,
                )
            },
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(horizontal = outerPadH, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Column(
                        modifier = Modifier.widthIn(max = 880.dp).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        if (!statusMessage.isNullOrBlank()) {
                            StudyStatusBanner(
                                message = statusMessage,
                                isBusy = isBusy,
                                isError = statusIsError,
                                eInkMode = eInk,
                                shape = cardShape,
                                onDismiss = onDismissStatus,
                            )
                        }

                        corruptStateProvider?.takeIf { it == config.activeProvider }?.let { provider ->
                            CloudStateRepairCard(
                                provider = provider,
                                enabled = !isBusy,
                                onRebuild = onRebuildCorruptState,
                            )
                        }

                        if (isConfigured) {
                            CloudLibraryCard(model = cloudLibrary, enabled = !isBusy)
                        } else {
                            Surface(
                                shape = cardShape,
                                color = if (eInk) Color.White else cs.surface,
                                border = cardBorder,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(cardPad),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        "尚未完成 ${config.activeProvider.label} 連線設定",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        "請返回書房「同步設定」完成供應商設定後，即可檢視雲端書庫、取回或手動刪除。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (eInk) Color(0xFF222222) else cs.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        // Remote sync folder directory listing (preserved from former CloudSyncScreen hero card)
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
                                Text(
                                    "雲端資料夾檔案",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                OutlinedButton(
                                    enabled = !isBusy && isConfigured,
                                    border = cardBorder,
                                    onClick = onListCloudFiles,
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                ) {
                                    Text("檢視雲端檔案")
                                }
                                remoteFiles?.let { list ->
                                    StudyRemoteFilesPreview(
                                        list = list,
                                        eInkMode = eInk,
                                        onDismiss = onDismissRemoteFiles,
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(8.dp))
                    }
                }

                ReadifyVerticalScrollbar(
                    scrollState = scrollState,
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StudyProviderSubpage(
    provider: CloudProviderType,
    config: CloudSyncConfig,
    scope: CoroutineScope,
    corruptStateProvider: CloudProviderType?,
    isBusy: Boolean,
    awaitingOAuthProvider: CloudProviderType?,
    manualOAuthInput: String,
    statusMessage: String?,
    statusIsError: Boolean,
    onBack: () -> Unit,
    onSaveConfig: (CloudSyncConfig) -> Unit,
    onTestConnection: () -> Unit,
    onStartTwoWaySync: () -> Unit,
    onRebuildCorruptState: () -> Unit,
    onSetLocalStatus: (String, Boolean) -> Unit,
    onClearStatus: () -> Unit,
    onSetAwaitingOAuth: (CloudProviderType?) -> Unit,
    onManualOAuthInputChange: (String) -> Unit,
    onSetLocalBusy: (Boolean) -> Unit,
) {
    val eInk = LocalEInkMode.current
    val cs = MaterialTheme.colorScheme
    val scrollState = rememberScrollState()

    // Password & secret visibility toggles
    var showWebDavPassword by remember { mutableStateOf(false) }
    var showGoogleClientSecret by remember { mutableStateOf(false) }

    // Progressive disclosure for advanced OAuth fields when already authorized
    var showGoogleAdvanced by remember(provider) {
        mutableStateOf(!config.googleDrive.isAuthorized && !BuiltInGoogleOAuth.isAvailable)
    }
    var showOneDriveAdvanced by remember(provider) {
        mutableStateOf(!config.oneDrive.isAuthorized)
    }

    val isActiveProvider = config.activeProvider == provider
    val summary = resolveProviderStatusSummary(config, provider)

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
                StudySubpageTopBar(
                    title = "${provider.label} 設定",
                    subtitle = if (isNarrow) null else "欄位與驗證規則維持原樣，變更即時儲存並同步至狀態列",
                    outerPadH = outerPadH,
                    isUltraNarrow = isUltraNarrow,
                    eInkMode = eInk,
                    onBack = onBack,
                )
            },
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(horizontal = outerPadH, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Column(
                        modifier = Modifier.widthIn(max = 880.dp).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        if (!statusMessage.isNullOrBlank()) {
                            StudyStatusBanner(
                                message = statusMessage,
                                isBusy = isBusy,
                                isError = statusIsError,
                                eInkMode = eInk,
                                shape = cardShape,
                                onDismiss = onClearStatus,
                            )
                        }

                        corruptStateProvider?.takeIf { it == provider }?.let { corruptProvider ->
                            CloudStateRepairCard(
                                provider = corruptProvider,
                                enabled = !isBusy,
                                onRebuild = onRebuildCorruptState,
                            )
                        }

                        // Active provider switch bar
                        Surface(
                            shape = cardShape,
                            color = if (eInk) Color.White else cs.surface,
                            border = BorderStroke(
                                width = if (eInk && isActiveProvider) 1.5.dp else if (eInk) 1.25.dp else 1.dp,
                                color = if (eInk) Color.Black else if (isActiveProvider) cs.primary else cs.outlineVariant,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = cardPad, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                    modifier = Modifier.align(Alignment.CenterVertically),
                                ) {
                                    Text(
                                        text = if (isActiveProvider) "目前使用中的雲端服務" else "狀態：${summary.statusLabel}",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text = "${summary.statusLabel} · 遠端資料夾：${summary.remoteFolder}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (eInk) Color(0xFF222222) else cs.onSurfaceVariant,
                                    )
                                }
                                if (!isActiveProvider) {
                                    OutlinedButton(
                                        enabled = !isBusy,
                                        border = cardBorder,
                                        onClick = { onSaveConfig(config.copy(activeProvider = provider)) },
                                        modifier = Modifier
                                            .align(Alignment.CenterVertically)
                                            .pointerHoverIcon(PointerIcon.Hand),
                                    ) {
                                        Text("設為目前使用")
                                    }
                                }
                            }
                        }

                        // Provider form card (fields & validation moved verbatim from former CloudSyncScreen)
                        Surface(
                            shape = cardShape,
                            color = if (eInk) Color.White else cs.surface,
                            border = cardBorder,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(cardPad),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                when (provider) {
                                    CloudProviderType.WEBDAV -> {
                                        val wd = config.webDav
                                        OutlinedTextField(
                                            value = wd.serverUrl,
                                            onValueChange = { onSaveConfig(config.copy(webDav = wd.copy(serverUrl = it))) },
                                            label = { Text("WebDAV 伺服器網址（例：https://dav.jianguoyun.com/dav）") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                        val passwordField: @Composable (Modifier) -> Unit = { mod ->
                                            OutlinedTextField(
                                                value = wd.password,
                                                onValueChange = { onSaveConfig(config.copy(webDav = wd.copy(password = it))) },
                                                label = { Text("密碼 / 應用程式專用密碼") },
                                                visualTransformation = if (showWebDavPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                                trailingIcon = {
                                                    IconButton(
                                                        onClick = { showWebDavPassword = !showWebDavPassword },
                                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                                    ) {
                                                        Icon(
                                                            if (showWebDavPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                            contentDescription = if (showWebDavPassword) "隱藏密碼" else "顯示密碼",
                                                        )
                                                    }
                                                },
                                                singleLine = true,
                                                modifier = mod,
                                            )
                                        }
                                        if (isNarrow) {
                                            OutlinedTextField(
                                                value = wd.username,
                                                onValueChange = { onSaveConfig(config.copy(webDav = wd.copy(username = it))) },
                                                label = { Text("帳號") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                            passwordField(Modifier.fillMaxWidth())
                                        } else {
                                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                                                OutlinedTextField(
                                                    value = wd.username,
                                                    onValueChange = { onSaveConfig(config.copy(webDav = wd.copy(username = it))) },
                                                    label = { Text("帳號") },
                                                    singleLine = true,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                passwordField(Modifier.weight(1f))
                                            }
                                        }
                                        OutlinedTextField(
                                            value = wd.remoteFolder,
                                            onValueChange = { onSaveConfig(config.copy(webDav = wd.copy(remoteFolder = it))) },
                                            label = { Text("雲端同步資料夾名稱") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth(),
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
                                                color = if (eInk) Color(0xFFEDEDED) else cs.primaryContainer,
                                                border = if (eInk) BorderStroke(1.25.dp, Color.Black) else null,
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                        modifier = Modifier.weight(1f),
                                                    ) {
                                                        Icon(
                                                            Icons.Default.CheckCircle,
                                                            contentDescription = null,
                                                            tint = if (eInk) Color.Black else cs.onPrimaryContainer,
                                                            modifier = Modifier.size(18.dp),
                                                        )
                                                        Text(
                                                            "Google Drive OAuth 已授權完成",
                                                            fontWeight = FontWeight.SemiBold,
                                                            fontSize = 13.sp,
                                                            color = if (eInk) Color.Black else cs.onPrimaryContainer,
                                                        )
                                                    }
                                                    TextButton(
                                                        onClick = { showGoogleAdvanced = !showGoogleAdvanced },
                                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                                    ) {
                                                        Text(advancedToggleLabel, fontSize = 12.sp)
                                                    }
                                                }
                                            }
                                        } else if (builtInGoogle) {
                                            Text(
                                                "點下方按鈕，在瀏覽器登入 Google 帳號即可，不需要自己申請 API。",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = cs.onSurfaceVariant,
                                            )
                                        }

                                        OutlinedTextField(
                                            value = gd.remoteFolder,
                                            onValueChange = { onSaveConfig(config.copy(googleDrive = gd.copy(remoteFolder = it))) },
                                            label = { Text("Google Drive 雲端資料夾名稱") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth(),
                                        )

                                        if (builtInGoogle && !gd.isAuthorized) {
                                            TextButton(
                                                onClick = { showGoogleAdvanced = !showGoogleAdvanced },
                                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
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
                                                color = cs.onSurfaceVariant,
                                            )
                                            OutlinedTextField(
                                                value = gd.clientId,
                                                onValueChange = { onSaveConfig(config.copy(googleDrive = gd.copy(clientId = it))) },
                                                label = { Text("Google OAuth Client ID") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                            OutlinedTextField(
                                                value = gd.clientSecret,
                                                onValueChange = { onSaveConfig(config.copy(googleDrive = gd.copy(clientSecret = it))) },
                                                label = { Text("Client Secret（Desktop OAuth 若有提供請填寫）") },
                                                visualTransformation = if (showGoogleClientSecret) VisualTransformation.None else PasswordVisualTransformation(),
                                                trailingIcon = {
                                                    IconButton(
                                                        onClick = { showGoogleClientSecret = !showGoogleClientSecret },
                                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                                    ) {
                                                        Icon(
                                                            if (showGoogleClientSecret) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                            contentDescription = if (showGoogleClientSecret) "隱藏密鑰" else "顯示密鑰",
                                                        )
                                                    }
                                                },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                            OutlinedTextField(
                                                value = gd.redirectUri,
                                                onValueChange = { onSaveConfig(config.copy(googleDrive = gd.copy(redirectUri = it))) },
                                                label = { Text("Redirect URI") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }

                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            val authAction: () -> Unit = {
                                                scope.launch {
                                                    onSetLocalBusy(true)
                                                    val session = OAuthPkceHelper.createGoogleSession(gd)
                                                    onSetAwaitingOAuth(CloudProviderType.GOOGLE_DRIVE)
                                                    FileDialogs.openSystemBrowser(session.authUrl)
                                                    onSetLocalStatus("已開啟系統瀏覽器，請登入並同意授權 Google Drive…", false)
                                                    val tokenRes = OAuthPkceHelper.awaitAndExchangeToken(session)
                                                    onSetAwaitingOAuth(null)
                                                    tokenRes.fold(
                                                        onSuccess = { tok ->
                                                            onSaveConfig(
                                                                config.copy(
                                                                    googleDrive = gd.copy(
                                                                        accessToken = tok.accessToken,
                                                                        refreshToken = tok.refreshToken.ifBlank { gd.refreshToken },
                                                                        tokenExpiresAtMs = tok.expiresAtMs,
                                                                    ),
                                                                ),
                                                            )
                                                            showGoogleAdvanced = false
                                                            onSetLocalStatus("Google Drive 授權成功！", false)
                                                        },
                                                        onFailure = { onSetLocalStatus("Google Drive 授權未完成：${it.message}", true) },
                                                    )
                                                    onSetLocalBusy(false)
                                                }
                                            }
                                            val hasGoogleClient = gd.resolveClient().clientId.isNotBlank()
                                            if (gd.isAuthorized) {
                                                OutlinedButton(
                                                    enabled = !isBusy && hasGoogleClient,
                                                    border = cardBorder,
                                                    onClick = authAction,
                                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                                ) { Text("重新授權 Google Drive") }
                                            } else {
                                                Button(
                                                    enabled = !isBusy && hasGoogleClient,
                                                    onClick = authAction,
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
                                                ) { Text("開啟瀏覽器登入 Google Drive") }
                                            }
                                        }
                                    }

                                    CloudProviderType.ONEDRIVE -> {
                                        val od = config.oneDrive
                                        if (od.isAuthorized) {
                                            Surface(
                                                shape = RoundedCornerShape(if (eInk) 6.dp else 10.dp),
                                                color = if (eInk) Color(0xFFEDEDED) else cs.primaryContainer,
                                                border = if (eInk) BorderStroke(1.25.dp, Color.Black) else null,
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                        modifier = Modifier.weight(1f),
                                                    ) {
                                                        Icon(
                                                            Icons.Default.CheckCircle,
                                                            contentDescription = null,
                                                            tint = if (eInk) Color.Black else cs.onPrimaryContainer,
                                                            modifier = Modifier.size(18.dp),
                                                        )
                                                        Text(
                                                            "Microsoft OneDrive OAuth 已授權完成",
                                                            fontWeight = FontWeight.SemiBold,
                                                            fontSize = 13.sp,
                                                            color = if (eInk) Color.Black else cs.onPrimaryContainer,
                                                        )
                                                    }
                                                    TextButton(
                                                        onClick = { showOneDriveAdvanced = !showOneDriveAdvanced },
                                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                                    ) {
                                                        Text(if (showOneDriveAdvanced) "收合 OAuth 憑證 ▲" else "編輯 OAuth 憑證 ▼", fontSize = 12.sp)
                                                    }
                                                }
                                            }
                                        }

                                        OutlinedTextField(
                                            value = od.remoteFolder,
                                            onValueChange = { onSaveConfig(config.copy(oneDrive = od.copy(remoteFolder = it))) },
                                            label = { Text("OneDrive 雲端資料夾名稱") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth(),
                                        )

                                        if (!od.isAuthorized || showOneDriveAdvanced) {
                                            Text(
                                                "請在 Azure App Registration「行動與桌面應用程式」平台勾選或新增 http://localhost:48123/callback 即可自動登入。",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = cs.onSurfaceVariant,
                                            )
                                            if (isNarrow) {
                                                OutlinedTextField(
                                                    value = od.clientId,
                                                    onValueChange = { onSaveConfig(config.copy(oneDrive = od.copy(clientId = it))) },
                                                    label = { Text("Azure Application (Client) ID") },
                                                    singleLine = true,
                                                    modifier = Modifier.fillMaxWidth(),
                                                )
                                                OutlinedTextField(
                                                    value = od.tenantId,
                                                    onValueChange = { onSaveConfig(config.copy(oneDrive = od.copy(tenantId = it))) },
                                                    label = { Text("Tenant ID") },
                                                    singleLine = true,
                                                    modifier = Modifier.fillMaxWidth(),
                                                )
                                            } else {
                                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                                                    OutlinedTextField(
                                                        value = od.clientId,
                                                        onValueChange = { onSaveConfig(config.copy(oneDrive = od.copy(clientId = it))) },
                                                        label = { Text("Azure Application (Client) ID") },
                                                        singleLine = true,
                                                        modifier = Modifier.weight(2f),
                                                    )
                                                    OutlinedTextField(
                                                        value = od.tenantId,
                                                        onValueChange = { onSaveConfig(config.copy(oneDrive = od.copy(tenantId = it))) },
                                                        label = { Text("Tenant ID") },
                                                        singleLine = true,
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                }
                                            }
                                            OutlinedTextField(
                                                value = od.redirectUri,
                                                onValueChange = { onSaveConfig(config.copy(oneDrive = od.copy(redirectUri = it))) },
                                                label = { Text("Redirect URI（建議 http://localhost:48123/callback）") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }

                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            val authAction: () -> Unit = {
                                                scope.launch {
                                                    onSetLocalBusy(true)
                                                    val session = OAuthPkceHelper.createOneDriveSession(od)
                                                    onSetAwaitingOAuth(CloudProviderType.ONEDRIVE)
                                                    FileDialogs.openSystemBrowser(session.authUrl)
                                                    onSetLocalStatus("已開啟系統瀏覽器，請完成 Microsoft OneDrive 授權…", false)
                                                    val tokenRes = OAuthPkceHelper.awaitAndExchangeToken(session)
                                                    onSetAwaitingOAuth(null)
                                                    tokenRes.fold(
                                                        onSuccess = { tok ->
                                                            onSaveConfig(
                                                                config.copy(
                                                                    oneDrive = od.copy(
                                                                        accessToken = tok.accessToken,
                                                                        refreshToken = tok.refreshToken.ifBlank { od.refreshToken },
                                                                        tokenExpiresAtMs = tok.expiresAtMs,
                                                                    ),
                                                                ),
                                                            )
                                                            showOneDriveAdvanced = false
                                                            onSetLocalStatus("OneDrive 授權成功！", false)
                                                        },
                                                        onFailure = { onSetLocalStatus("OneDrive 授權未完成：${it.message}", true) },
                                                    )
                                                    onSetLocalBusy(false)
                                                }
                                            }
                                            if (od.isAuthorized) {
                                                OutlinedButton(
                                                    enabled = !isBusy && od.clientId.isNotBlank(),
                                                    border = cardBorder,
                                                    onClick = authAction,
                                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                                ) { Text("重新授權 OneDrive") }
                                            } else {
                                                Button(
                                                    enabled = !isBusy && od.clientId.isNotBlank(),
                                                    onClick = authAction,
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
                                                ) { Text("開啟瀏覽器登入 OneDrive") }
                                            }
                                        }
                                    }
                                }

                                if (awaitingOAuthProvider != null) {
                                    HorizontalDivider(color = if (eInk) Color.Black else cs.outlineVariant)
                                    OutlinedTextField(
                                        value = manualOAuthInput,
                                        onValueChange = onManualOAuthInputChange,
                                        label = { Text("若瀏覽器未自動跳回，請貼上完整回呼網址") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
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
                                            onClick = {
                                                if (OAuthPkceHelper.submitManualCallbackUrlOrCode(manualOAuthInput)) {
                                                    onManualOAuthInputChange("")
                                                } else {
                                                    onSetLocalStatus("網址中未找到有效的授權碼 (code)，請複製完整網址重試", true)
                                                }
                                            },
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                        ) { Text("送出授權碼") }
                                        TextButton(
                                            onClick = {
                                                OAuthPkceHelper.cancelActiveSession()
                                                onSetAwaitingOAuth(null)
                                                onSetLocalBusy(false)
                                            },
                                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                        ) { Text("取消") }
                                    }
                                }

                                HorizontalDivider(color = if (eInk) Color.Black else cs.outlineVariant)

                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedButton(
                                        enabled = !isBusy && summary.isConfigured,
                                        border = cardBorder,
                                        onClick = onTestConnection,
                                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                    ) {
                                        Text("測試連線")
                                    }
                                    if (isActiveProvider) {
                                        Button(
                                            enabled = !isBusy && summary.isConfigured,
                                            onClick = onStartTwoWaySync,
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
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(8.dp))
                    }
                }

                ReadifyVerticalScrollbar(
                    scrollState = scrollState,
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp),
                )
            }
        }
    }
}

@Composable
internal fun StudySubpageTopBar(
    title: String,
    subtitle: String?,
    outerPadH: androidx.compose.ui.unit.Dp,
    isUltraNarrow: Boolean,
    eInkMode: Boolean,
    onBack: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = if (eInkMode) Color.White else cs.surface,
        tonalElevation = if (eInkMode) 0.dp else 2.dp,
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = outerPadH, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReadifyTooltipIconButton(
                    tooltip = "返回書房 (Esc)",
                    onClick = onBack,
                    size = 36.dp,
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回書房")
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        fontWeight = FontWeight.Bold,
                        fontSize = if (isUltraNarrow) 16.sp else 18.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            HorizontalDivider(
                thickness = if (eInkMode) 1.25.dp else 1.dp,
                color = if (eInkMode) Color.Black else cs.outlineVariant,
            )
        }
    }
}
