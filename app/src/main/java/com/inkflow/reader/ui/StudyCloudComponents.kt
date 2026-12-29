package com.inkflow.reader.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.app.Activity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inkflow.reader.data.AppRepository
import com.inkflow.reader.sync.BuiltInGoogleOAuth
import com.inkflow.reader.sync.CloudLibraryModel
import com.inkflow.reader.sync.CloudProviderType
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.OAuthFlowState
import com.inkflow.reader.sync.OAuthPkceHelper
import com.inkflow.reader.sync.RemoteFileEntry
import com.inkflow.reader.ui.theme.ReadifyLinearProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal fun launchOAuthBrowser(context: Context, authUrl: String) {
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

@Composable
internal fun StudySectionHeader(
    title: String,
    eInkMode: Boolean,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = if (eInkMode) Color.Black else scheme.primary,
        modifier = modifier.padding(top = 6.dp, bottom = 2.dp, start = 2.dp),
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
    showDivider: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val textColor = if (eInkMode) Color.Black else scheme.onSurface
    val subTextColor = if (eInkMode) Color(0xFF222222) else scheme.onSurfaceVariant

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = if (eInkMode) Color.Black else scheme.primary,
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
                        fontWeight = FontWeight.Medium,
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!badgeText.isNullOrBlank()) {
                        Surface(
                            color = if (eInkMode) Color.Black else scheme.primaryContainer,
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text(
                                text = badgeText,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (eInkMode) Color.White else scheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = subTextColor,
                )
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = subTextColor,
                modifier = Modifier.size(20.dp),
            )
        }
        if (showDivider) {
            HorizontalDivider(
                thickness = if (eInkMode) 1.dp else 0.75.dp,
                color = if (eInkMode) Color.Black else scheme.outlineVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

@Composable
internal fun SyncScopeToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    subTextColor: Color,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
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
            enabled = enabled,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
internal fun SyncLiveStatusBanner(
    message: String,
    isError: Boolean,
    isBusy: Boolean,
    oauthState: OAuthFlowState,
    showManualCallbackBox: Boolean,
    manualCallbackText: String,
    eInkMode: Boolean,
    onDismiss: () -> Unit,
    onCancelOAuth: () -> Unit,
    onToggleManualCallbackBox: () -> Unit,
    onManualCallbackTextChange: (String) -> Unit,
    onSubmitManualCallback: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        color = when {
            eInkMode && isError -> Color.White
            eInkMode -> Color(0xFFF2F2F2)
            isError -> scheme.errorContainer
            else -> scheme.secondaryContainer
        },
        shape = RoundedCornerShape(10.dp),
        border = if (eInkMode) BorderStroke(if (isError) 2.dp else 1.25.dp, Color.Black) else null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (eInkMode && isError) FontWeight.Bold else null,
                    color = when {
                        eInkMode -> Color.Black
                        isError -> scheme.onErrorContainer
                        else -> scheme.onSecondaryContainer
                    },
                    modifier = Modifier.weight(1f),
                )
                if (!isBusy) {
                    IconButton(
                        onClick = onDismiss,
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
                    OutlinedButton(onClick = onCancelOAuth) {
                        Text("取消等待")
                    }
                    TextButton(onClick = onToggleManualCallbackBox) {
                        Text(if (showManualCallbackBox) "收合手動回呼" else "手動貼上回呼網址")
                    }
                }
                if (showManualCallbackBox) {
                    OutlinedTextField(
                        value = manualCallbackText,
                        onValueChange = onManualCallbackTextChange,
                        label = { Text("貼上瀏覽器網址列完整回呼網址 (含 code=...)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        enabled = manualCallbackText.isNotBlank(),
                        onClick = onSubmitManualCallback,
                    ) {
                        Text("送出授權碼")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StudyCloudLibrarySubpage(
    config: CloudSyncConfig,
    isProviderReady: Boolean,
    corruptStateProvider: CloudProviderType?,
    cloudLibrary: CloudLibraryModel,
    remoteFilesPreview: List<RemoteFileEntry>?,
    isBusy: Boolean,
    effectiveStatusMessage: String?,
    effectiveStatusIsError: Boolean,
    oauthState: OAuthFlowState,
    showManualCallbackBox: Boolean,
    manualCallbackText: String,
    eInkMode: Boolean,
    syncStatusStrip: (@Composable () -> Unit)?,
    onBack: () -> Unit,
    onRebuildCorruptState: () -> Unit,
    onListCloudFiles: () -> Unit,
    onDismissRemoteFilesPreview: () -> Unit,
    onDismissStatus: () -> Unit,
    onCancelOAuth: () -> Unit,
    onToggleManualCallbackBox: () -> Unit,
    onManualCallbackTextChange: (String) -> Unit,
    onSubmitManualCallback: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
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
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回書房")
                    }
                },
                title = {
                    Column {
                        Text("雲端書庫", fontWeight = FontWeight.Bold)
                        Text(
                            text = "${config.activeProvider.label} · 遠端目錄：/${resolveActiveRemoteFolder(config)}",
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
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 760.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (effectiveStatusMessage != null) {
                        SyncLiveStatusBanner(
                            message = effectiveStatusMessage,
                            isError = effectiveStatusIsError,
                            isBusy = isBusy,
                            oauthState = oauthState,
                            showManualCallbackBox = showManualCallbackBox,
                            manualCallbackText = manualCallbackText,
                            eInkMode = eInkMode,
                            onDismiss = onDismissStatus,
                            onCancelOAuth = onCancelOAuth,
                            onToggleManualCallbackBox = onToggleManualCallbackBox,
                            onManualCallbackTextChange = onManualCallbackTextChange,
                            onSubmitManualCallback = onSubmitManualCallback,
                        )
                    }

                    corruptStateProvider?.takeIf { it == config.activeProvider }?.let { provider ->
                        CloudStateRepairCard(
                            provider = provider,
                            enabled = !isBusy,
                            onRebuild = onRebuildCorruptState,
                        )
                    }

                    if (isProviderReady) {
                        CloudLibraryCard(model = cloudLibrary, enabled = !isBusy)
                    } else {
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
                                Text(
                                    text = "尚未完成 ${config.activeProvider.label} 連線設定",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = textColor,
                                )
                                Text(
                                    text = "這台裝置同步時不會自動刪除只存在雲端的書。請先到書房「同步設定」完成供應商連線，再檢視雲端書庫。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = subTextColor,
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
                            Text(
                                text = "雲端同步資料夾",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = textColor,
                            )
                            Text(
                                text = "直接查看雲端目錄中的原始檔案清單，不會變更或刪除任何檔案。",
                                style = MaterialTheme.typography.bodySmall,
                                color = subTextColor,
                            )
                            OutlinedButton(
                                enabled = !isBusy && isProviderReady,
                                border = BorderStroke(1.dp, if (eInkMode) Color.Black else scheme.outline),
                                onClick = onListCloudFiles,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Default.CloudQueue, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("檢視雲端資料夾檔案清單")
                            }
                        }
                    }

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
                                    Text(
                                        text = "雲端檔案（共 ${files.size} 項）",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = textColor,
                                    )
                                    TextButton(onClick = onDismissRemoteFilesPreview) { Text("收合") }
                                }
                                if (files.isEmpty()) {
                                    Text("目前資料夾是空的", style = MaterialTheme.typography.bodySmall, color = subTextColor)
                                } else {
                                    files.take(40).forEach { entry ->
                                        val sizeStr = if (entry.isDirectory) "資料夾" else entry.sizeBytes?.let(::formatStudyBytes) ?: "大小不明"
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(
                                                text = entry.name,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = textColor,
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
                                        Text(
                                            text = "…還有 ${files.size - 40} 個檔案",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = subTextColor,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StudyProviderSubpage(
    provider: CloudProviderType,
    config: CloudSyncConfig,
    repository: AppRepository,
    scope: CoroutineScope,
    corruptStateProvider: CloudProviderType?,
    isBusy: Boolean,
    effectiveStatusMessage: String?,
    effectiveStatusIsError: Boolean,
    oauthState: OAuthFlowState,
    showManualCallbackBox: Boolean,
    manualCallbackText: String,
    eInkMode: Boolean,
    syncStatusStrip: (@Composable () -> Unit)?,
    onBack: () -> Unit,
    onUpdateConfig: (CloudSyncConfig) -> Unit,
    onTestConnection: (CloudProviderType) -> Unit,
    onStartBidirectionalSync: () -> Unit,
    onRebuildCorruptState: () -> Unit,
    onSetStatus: (message: String?, isError: Boolean) -> Unit,
    onClearStatus: () -> Unit,
    onHideManualCallbackBox: () -> Unit,
    onToggleManualCallbackBox: () -> Unit,
    onManualCallbackTextChange: (String) -> Unit,
    onSubmitManualCallback: () -> Unit,
    onCancelOAuth: () -> Unit,
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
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

    var showPassword by remember(provider) { mutableStateOf(false) }
    var showGuide by remember(provider) { mutableStateOf(false) }
    var showAdvancedOAuth by remember(provider) { mutableStateOf(false) }
    val isActiveProvider = config.activeProvider == provider
    val summary = resolveProviderStatusSummary(config, provider)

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
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回書房")
                    }
                },
                title = {
                    Column {
                        Text(provider.label, fontWeight = FontWeight.Bold)
                        Text(
                            text = if (isActiveProvider) "目前使用中的同步服務 · ${summary.statusLabel}" else summary.statusLabel,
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
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 760.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (effectiveStatusMessage != null) {
                        SyncLiveStatusBanner(
                            message = effectiveStatusMessage,
                            isError = effectiveStatusIsError,
                            isBusy = isBusy,
                            oauthState = oauthState,
                            showManualCallbackBox = showManualCallbackBox,
                            manualCallbackText = manualCallbackText,
                            eInkMode = eInkMode,
                            onDismiss = onClearStatus,
                            onCancelOAuth = onCancelOAuth,
                            onToggleManualCallbackBox = onToggleManualCallbackBox,
                            onManualCallbackTextChange = onManualCallbackTextChange,
                            onSubmitManualCallback = onSubmitManualCallback,
                        )
                    }

                    corruptStateProvider?.takeIf { it == provider }?.let { corruptProvider ->
                        CloudStateRepairCard(
                            provider = corruptProvider,
                            enabled = !isBusy,
                            onRebuild = onRebuildCorruptState,
                        )
                    }

                    // Active provider status & actions card
                    OutlinedCard(
                        colors = CardDefaults.outlinedCardColors(
                            containerColor = if (eInkMode) Color.White else scheme.surfaceContainerLow,
                        ),
                        border = BorderStroke(
                            if (eInkMode) 1.5.dp else 1.dp,
                            if (eInkMode) Color.Black else if (summary.isConfigured) scheme.primary else scheme.outlineVariant,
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
                                        text = if (isActiveProvider) "目前使用中的服務" else "未設為目前同步服務",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = textColor,
                                    )
                                    Text(
                                        text = "遠端目錄：/${summary.remoteFolder}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = subTextColor,
                                    )
                                }
                                Surface(
                                    color = when {
                                        eInkMode && summary.isConfigured -> Color.Black
                                        eInkMode -> Color.White
                                        summary.isConfigured -> scheme.primaryContainer
                                        else -> scheme.surfaceVariant
                                    },
                                    border = if (eInkMode) BorderStroke(1.25.dp, Color.Black) else null,
                                    shape = RoundedCornerShape(20.dp),
                                ) {
                                    Text(
                                        text = if (summary.isConfigured) "● 已連線" else "○ 尚未授權",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = when {
                                            eInkMode && summary.isConfigured -> Color.White
                                            eInkMode -> Color.Black
                                            summary.isConfigured -> scheme.onPrimaryContainer
                                            else -> scheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (isActiveProvider) {
                                    Button(
                                        enabled = !isBusy,
                                        onClick = onStartBidirectionalSync,
                                        colors = if (eInkMode) {
                                            ButtonDefaults.buttonColors(
                                                containerColor = Color.Black,
                                                contentColor = Color.White,
                                            )
                                        } else {
                                            ButtonDefaults.buttonColors()
                                        },
                                        modifier = Modifier.weight(1.2f),
                                    ) {
                                        Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("立即雙向同步")
                                    }
                                } else {
                                    Button(
                                        enabled = !isBusy,
                                        onClick = { onUpdateConfig(config.copy(activeProvider = provider)) },
                                        colors = if (eInkMode) {
                                            ButtonDefaults.buttonColors(
                                                containerColor = Color.Black,
                                                contentColor = Color.White,
                                            )
                                        } else {
                                            ButtonDefaults.buttonColors()
                                        },
                                        modifier = Modifier.weight(1.2f),
                                    ) {
                                        Text("設為目前服務")
                                    }
                                }
                                OutlinedButton(
                                    enabled = !isBusy,
                                    onClick = { onTestConnection(provider) },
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

                    // Verbatim Provider Configuration Card (migrated from CloudSyncScreen)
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
                            when (provider) {
                                CloudProviderType.WEBDAV -> {
                                    Text("WebDAV 伺服器設定", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text(
                                        text = "適用 Nextcloud、Synology / QNAP NAS、堅果雲或任何標準 WebDAV 服務。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = subTextColor,
                                    )
                                    OutlinedTextField(
                                        value = config.webDav.serverUrl,
                                        onValueChange = { onUpdateConfig(config.copy(webDav = config.webDav.copy(serverUrl = it))) },
                                        label = { Text("伺服器網址") },
                                        placeholder = { Text("例如：https://nas.example.com:5006/dav") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedTextField(
                                        value = config.webDav.username,
                                        onValueChange = { onUpdateConfig(config.copy(webDav = config.webDav.copy(username = it))) },
                                        label = { Text("帳號") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedTextField(
                                        value = config.webDav.password,
                                        onValueChange = { onUpdateConfig(config.copy(webDav = config.webDav.copy(password = it))) },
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
                                        onValueChange = { onUpdateConfig(config.copy(webDav = config.webDav.copy(remoteFolder = it))) },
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
                                            onValueChange = { onUpdateConfig(config.copy(googleDrive = config.googleDrive.copy(clientId = it))) },
                                            label = { Text("Google OAuth Client ID") },
                                            placeholder = { Text("xxxx.apps.googleusercontent.com") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                        OutlinedTextField(
                                            value = config.googleDrive.clientSecret,
                                            onValueChange = { onUpdateConfig(config.copy(googleDrive = config.googleDrive.copy(clientSecret = it))) },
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
                                        color = if (eInkMode) Color.Black else if (config.googleDrive.isAuthorized) scheme.primary else subTextColor,
                                    )

                                    if (!builtInGoogle) {
                                        googleClientFields()
                                    }
                                    OutlinedTextField(
                                        value = config.googleDrive.remoteFolder,
                                        onValueChange = { onUpdateConfig(config.copy(googleDrive = config.googleDrive.copy(remoteFolder = it))) },
                                        label = { Text("Google Drive 同步資料夾名稱") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )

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
                                            color = if (eInkMode) Color.Black else scheme.primary,
                                        )
                                        Icon(
                                            imageVector = if (showAdvancedOAuth) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                            contentDescription = null,
                                            tint = if (eInkMode) Color.Black else scheme.primary,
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
                                            onValueChange = { onUpdateConfig(config.copy(googleDrive = config.googleDrive.copy(redirectUri = it))) },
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
                                                    onHideManualCallbackBox()
                                                    onSetStatus("正在啟動本機回呼監聽並開啟 Google 授權視窗…", false)
                                                    val startRes = OAuthPkceHelper.startGoogleAuth(repository, config)
                                                    startRes.onSuccess { authUrl ->
                                                        runCatching {
                                                            launchOAuthBrowser(context, authUrl)
                                                        }.onFailure { err ->
                                                            OAuthPkceHelper.cancelActiveSession()
                                                            onSetStatus("無法開啟瀏覽器：${err.message}", true)
                                                        }
                                                    }.onFailure { err ->
                                                        onSetStatus("啟動 Google 授權失敗：${err.message}", true)
                                                    }
                                                }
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
                                            Text(if (config.googleDrive.isAuthorized) "重新授權登入" else "瀏覽器授權登入 Google")
                                        }

                                        if (config.googleDrive.isAuthorized) {
                                            OutlinedButton(
                                                enabled = !isBusy,
                                                border = BorderStroke(1.dp, if (eInkMode) Color.Black else scheme.outline),
                                                onClick = {
                                                    OAuthPkceHelper.clearFinishedState()
                                                    onUpdateConfig(
                                                        config.copy(
                                                            googleDrive = config.googleDrive.copy(
                                                                accessToken = "",
                                                                refreshToken = "",
                                                                tokenExpiresAtMs = 0L,
                                                            )
                                                        )
                                                    )
                                                    onSetStatus("已清除 Google Drive 登入憑證", false)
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
                                        color = if (eInkMode) Color.Black else if (config.oneDrive.isAuthorized) scheme.primary else subTextColor,
                                    )

                                    OutlinedTextField(
                                        value = config.oneDrive.clientId,
                                        onValueChange = { onUpdateConfig(config.copy(oneDrive = config.oneDrive.copy(clientId = it))) },
                                        label = { Text("Azure 應用程式 (用戶端) 識別碼 Client ID") },
                                        placeholder = { Text("xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedTextField(
                                        value = config.oneDrive.remoteFolder,
                                        onValueChange = { onUpdateConfig(config.copy(oneDrive = config.oneDrive.copy(remoteFolder = it))) },
                                        label = { Text("OneDrive 同步資料夾名稱") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )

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
                                            color = if (eInkMode) Color.Black else scheme.primary,
                                        )
                                        Icon(
                                            imageVector = if (showAdvancedOAuth) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                            contentDescription = null,
                                            tint = if (eInkMode) Color.Black else scheme.primary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }

                                    if (showAdvancedOAuth) {
                                        OutlinedTextField(
                                            value = config.oneDrive.tenantId,
                                            onValueChange = { onUpdateConfig(config.copy(oneDrive = config.oneDrive.copy(tenantId = it))) },
                                            label = { Text("Tenant（預設 common，僅個人帳號可填 consumers）") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                        OutlinedTextField(
                                            value = config.oneDrive.redirectUri,
                                            onValueChange = { onUpdateConfig(config.copy(oneDrive = config.oneDrive.copy(redirectUri = it))) },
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
                                                    onHideManualCallbackBox()
                                                    onSetStatus("正在開啟瀏覽器進行 Microsoft 授權，授權完將自動跳回 Readify…", false)
                                                    val startRes = OAuthPkceHelper.startOneDriveAuth(repository, config)
                                                    startRes.onSuccess { authUrl ->
                                                        runCatching {
                                                            launchOAuthBrowser(context, authUrl)
                                                        }.onFailure { err ->
                                                            OAuthPkceHelper.cancelActiveSession()
                                                            onSetStatus("無法開啟瀏覽器：${err.message}", true)
                                                        }
                                                    }.onFailure { err ->
                                                        onSetStatus("啟動 OneDrive 授權失敗：${err.message}", true)
                                                    }
                                                }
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
                                            Text(if (config.oneDrive.isAuthorized) "重新授權登入" else "瀏覽器授權登入 Microsoft")
                                        }

                                        if (config.oneDrive.isAuthorized) {
                                            OutlinedButton(
                                                enabled = !isBusy,
                                                border = BorderStroke(1.dp, if (eInkMode) Color.Black else scheme.outline),
                                                onClick = {
                                                    OAuthPkceHelper.clearFinishedState()
                                                    onUpdateConfig(
                                                        config.copy(
                                                            oneDrive = config.oneDrive.copy(
                                                                accessToken = "",
                                                                refreshToken = "",
                                                                tokenExpiresAtMs = 0L,
                                                            )
                                                        )
                                                    )
                                                    onSetStatus("已清除 OneDrive 登入憑證", false)
                                                },
                                            ) { Text("登出") }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}
