package com.inkflow.reader.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.inkflow.reader.data.StorageHealth
import com.inkflow.reader.sync.CloudSyncConfig
import com.inkflow.reader.sync.CloudSyncCoordinator
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * The five display states for Desktop [SyncStatusStrip].
 * Mirrors Android WP1 `SyncStripKind`.
 */
enum class SyncStripKind {
    STORAGE_ALERT,
    SYNCING,
    ERROR,
    UNCONFIGURED,
    SYNCED,
}

data class SyncStripUiModel(
    val kind: SyncStripKind,
    val primaryText: String,
    val panelTitle: String,
    val summaryText: String?,
    val isStoragePaused: Boolean = false,
)

fun extractStripSingleLine(raw: String?, fallback: String = ""): String {
    val line = raw
        ?.lineSequence()
        ?.map { it.trim() }
        ?.firstOrNull { it.isNotEmpty() }
    return line ?: fallback
}

fun formatSyncStripTime(
    timeMs: Long,
    nowMs: Long = System.currentTimeMillis(),
    zone: TimeZone = TimeZone.getDefault(),
): String {
    val calNow = Calendar.getInstance(zone).apply { timeInMillis = nowMs }
    val calThen = Calendar.getInstance(zone).apply { timeInMillis = timeMs }
    val sameDay = calNow.get(Calendar.YEAR) == calThen.get(Calendar.YEAR) &&
        calNow.get(Calendar.DAY_OF_YEAR) == calThen.get(Calendar.DAY_OF_YEAR)
    val pattern = if (sameDay) "HH:mm" else "MM/dd HH:mm"
    return SimpleDateFormat(pattern, Locale.ROOT).apply { timeZone = zone }.format(Date(timeMs))
}

/**
 * Pure resolver mapping existing [CloudSyncCoordinator.UiState], [CloudSyncConfig],
 * and [StorageHealth] notices into a single-source UI model for [SyncStatusStrip].
 *
 * Notice text from [StorageHealth] is intentionally NOT duplicated here; detailed messages
 * remain solely in [StorageNoticeBar] with its existing copy and priority.
 */
fun resolveSyncStripModel(
    syncState: CloudSyncCoordinator.UiState,
    config: CloudSyncConfig,
    storageNotices: Map<String, StorageHealth.Notice>,
    nowMs: Long = System.currentTimeMillis(),
    zone: TimeZone = TimeZone.getDefault(),
): SyncStripUiModel {
    val hasPausedNotice = storageNotices.values.any { !it.canDismiss }
    val lastSyncTimeLabel = if (config.lastSyncTimeMs > 0L) {
        formatSyncStripTime(config.lastSyncTimeMs, nowMs, zone)
    } else {
        null
    }
    val lastSyncSummaryBlock = when {
        lastSyncTimeLabel != null && config.lastSyncSummary.isNotBlank() ->
            "上次同步：$lastSyncTimeLabel · ${config.lastSyncSummary}"
        lastSyncTimeLabel != null ->
            "上次同步：$lastSyncTimeLabel"
        config.lastSyncSummary.isNotBlank() ->
            config.lastSyncSummary
        else -> null
    }

    if (hasPausedNotice) {
        val countSuffix = if (storageNotices.size > 1) "（${storageNotices.size} 項）" else ""
        return SyncStripUiModel(
            kind = SyncStripKind.STORAGE_ALERT,
            primaryText = "儲存異常・已暫停寫入$countSuffix",
            panelTitle = "儲存健康異常",
            summaryText = buildString {
                append("詳細訊息與處理方式請見畫面下方的儲存健康提示。")
                if (lastSyncSummaryBlock != null) {
                    append("\n")
                    append(lastSyncSummaryBlock)
                }
            },
            isStoragePaused = true,
        )
    }

    if (syncState.isSyncing) {
        val liveMsg = extractStripSingleLine(syncState.statusMessage, fallback = "正在背景同步…")
        return SyncStripUiModel(
            kind = SyncStripKind.SYNCING,
            primaryText = liveMsg,
            panelTitle = "正在同步",
            summaryText = syncState.statusMessage?.trim()?.takeIf { it.isNotEmpty() } ?: liveMsg,
        )
    }

    if (storageNotices.isNotEmpty()) {
        val countSuffix = if (storageNotices.size > 1) "（${storageNotices.size} 項）" else ""
        return SyncStripUiModel(
            kind = SyncStripKind.STORAGE_ALERT,
            primaryText = "儲存異常$countSuffix・詳見下方提示",
            panelTitle = "儲存健康異常",
            summaryText = buildString {
                append("詳細訊息與操作按鈕請見畫面下方的儲存健康提示。")
                if (lastSyncSummaryBlock != null) {
                    append("\n")
                    append(lastSyncSummaryBlock)
                }
            },
            isStoragePaused = false,
        )
    }

    if (syncState.isError) {
        val headline = extractStripSingleLine(
            syncState.statusMessage?.takeIf { it.isNotBlank() } ?: config.lastSyncSummary,
            fallback = "同步發生異常",
        )
        val fullDetail = buildString {
            val base = syncState.statusMessage?.trim()?.takeIf { it.isNotEmpty() }
                ?: config.lastSyncSummary.trim().takeIf { it.isNotEmpty() }
                ?: "同步發生異常，請稍後重試或檢查同步設定。"
            append(base)
            if (syncState.corruptStateProvider != null) {
                append("\n若雲端狀態檔損壞，請前往同步設定處理修復。")
            }
        }
        return SyncStripUiModel(
            kind = SyncStripKind.ERROR,
            primaryText = headline,
            panelTitle = "同步異常",
            summaryText = fullDetail,
        )
    }

    if (!config.isActiveProviderConfigured) {
        return SyncStripUiModel(
            kind = SyncStripKind.UNCONFIGURED,
            primaryText = "未設定雲端同步",
            panelTitle = "尚未設定供應商",
            summaryText = "尚未完成 WebDAV、Google Drive 或 OneDrive 連線設定。",
        )
    }

    if (config.lastSyncErrorCount > 0) {
        return SyncStripUiModel(
            kind = SyncStripKind.ERROR,
            primaryText = listOfNotNull("上次同步有 ${config.lastSyncErrorCount} 項異常", lastSyncTimeLabel).joinToString(" · "),
            panelTitle = "同步異常",
            summaryText = lastSyncSummaryBlock,
        )
    }

    val syncedText = if (lastSyncTimeLabel != null) {
        "已同步 · $lastSyncTimeLabel"
    } else {
        "已連線 · 尚未同步"
    }
    return SyncStripUiModel(
        kind = SyncStripKind.SYNCED,
        primaryText = syncedText,
        panelTitle = "雲端同步（${config.activeProvider.label}）",
        summaryText = lastSyncSummaryBlock ?: "已連線至 ${config.activeProvider.label}，尚未執行過同步。",
    )
}

/**
 * Global compact sync status strip for Desktop with solid in-place expandable sync panel.
 * Reads only existing [CloudSyncCoordinator.UiState], [CloudSyncConfig], and [StorageHealth] state.
 * In E-Ink or reduced-motion mode, renders static high-contrast indicators with zero animation modifiers.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SyncStatusStrip(
    syncState: CloudSyncCoordinator.UiState,
    config: CloudSyncConfig,
    storageNotices: Map<String, StorageHealth.Notice>,
    onTriggerManualSync: () -> Unit,
    onToggleAutoSync: (Boolean) -> Unit,
    onOpenSyncSettings: (() -> Unit)?,
    modifier: Modifier = Modifier,
    eInkMode: Boolean = LocalEInkMode.current,
) {
    val scheme = MaterialTheme.colorScheme
    val animationsEnabled = LocalAnimationsEnabled.current && !eInkMode
    val isDark = !eInkMode && scheme.background.luminance() < 0.5f

    val model = remember(syncState, config, storageNotices) {
        resolveSyncStripModel(syncState, config, storageNotices)
    }

    var expanded by remember { mutableStateOf(false) }
    val panelFocusRequester = remember { FocusRequester() }

    LaunchedEffect(expanded) {
        if (expanded) {
            runCatching { panelFocusRequester.requestFocus() }
        }
    }

    val stripBg = if (eInkMode) Color.White else scheme.surfaceContainerLow
    val panelBg = if (eInkMode) Color.White else scheme.surface
    val textColor = if (eInkMode) Color.Black else scheme.onSurface
    val subTextColor = if (eInkMode) Color(0xFF222222) else scheme.onSurfaceVariant
    val dividerColor = if (eInkMode) Color.Black else scheme.outlineVariant
    val dividerWidth = if (eInkMode) 1.25.dp else 0.75.dp

    val isDirectSettingsTap = model.kind == SyncStripKind.UNCONFIGURED && onOpenSyncSettings != null

    val handleHeaderClick: () -> Unit = {
        if (isDirectSettingsTap) {
            expanded = false
            onOpenSyncSettings?.invoke()
        } else {
            expanded = !expanded
        }
    }

    val panelContent: @Composable () -> Unit = {
        Surface(
            color = panelBg,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            border = if (eInkMode) {
                BorderStroke(1.5.dp, Color.Black)
            } else {
                BorderStroke(1.dp, scheme.outlineVariant)
            },
            shape = RoundedCornerShape(if (eInkMode) 6.dp else 12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .focusRequester(panelFocusRequester)
                .focusable()
                .onPreviewKeyEvent { evt ->
                    if (evt.type == KeyEventType.KeyDown && evt.key == Key.Escape) {
                        expanded = false
                        true
                    } else {
                        false
                    }
                },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SyncStripIndicator(
                        kind = model.kind,
                        eInkMode = eInkMode,
                        animationsEnabled = animationsEnabled,
                        isDark = isDark,
                    )
                    Text(
                        text = model.panelTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = textColor,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(
                        onClick = { expanded = false },
                        modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "收合同步面板",
                            tint = textColor,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                if (model.kind == SyncStripKind.SYNCING) {
                    if (eInkMode || !animationsEnabled) {
                        Surface(
                            color = if (eInkMode) Color.White else scheme.surfaceContainerHigh,
                            border = BorderStroke(1.25.dp, if (eInkMode) Color.Black else scheme.outline),
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "同步進行中…",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = textColor,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }

                if (!model.summaryText.isNullOrBlank()) {
                    Text(
                        text = model.summaryText,
                        style = MaterialTheme.typography.bodySmall,
                        color = subTextColor,
                    )
                }

                HorizontalDivider(thickness = dividerWidth, color = dividerColor)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "自動同步",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = textColor,
                        )
                        Text(
                            text = "新增書籍、開書與離開閱讀時背景同步",
                            style = MaterialTheme.typography.labelSmall,
                            color = subTextColor,
                        )
                    }
                    Switch(
                        checked = config.autoSyncOnBookOpenClose,
                        enabled = !model.isStoragePaused,
                        onCheckedChange = onToggleAutoSync,
                        modifier = Modifier.pointerHoverIcon(
                            if (!model.isStoragePaused) PointerIcon.Hand else PointerIcon.Default
                        ),
                    )
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val syncEnabled = !syncState.isSyncing && config.isActiveProviderConfigured && !model.isStoragePaused
                    Button(
                        enabled = syncEnabled,
                        onClick = onTriggerManualSync,
                        border = if (eInkMode) BorderStroke(1.25.dp, Color.Black) else null,
                        colors = if (eInkMode) {
                            ButtonDefaults.buttonColors(
                                containerColor = Color.Black,
                                contentColor = Color.White,
                                disabledContainerColor = Color(0xFFEDEDED),
                                disabledContentColor = Color(0xFF444444),
                            )
                        } else {
                            ButtonDefaults.buttonColors()
                        },
                        modifier = Modifier.pointerHoverIcon(
                            if (syncEnabled) PointerIcon.Hand else PointerIcon.Default
                        ),
                    ) {
                        Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("立即同步", maxLines = 1)
                    }

                    if (onOpenSyncSettings != null) {
                        // 前往書房頁的同步設定區塊（DP3 StudyScreen）
                        OutlinedButton(
                            onClick = {
                                expanded = false
                                onOpenSyncSettings()
                            },
                            border = BorderStroke(if (eInkMode) 1.25.dp else 1.dp, if (eInkMode) Color.Black else scheme.outline),
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("前往同步設定", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }

    Surface(
        color = stripBg,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(role = Role.Button, onClick = handleHeaderClick)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SyncStripIndicator(
                    kind = model.kind,
                    eInkMode = eInkMode,
                    animationsEnabled = animationsEnabled,
                    isDark = isDark,
                )
                Text(
                    text = model.primaryText,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (model.kind == SyncStripKind.ERROR || model.kind == SyncStripKind.STORAGE_ALERT) {
                        FontWeight.Bold
                    } else {
                        FontWeight.Medium
                    },
                    color = if (!eInkMode && model.kind == SyncStripKind.ERROR) {
                        scheme.error
                    } else {
                        textColor
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (isDirectSettingsTap) {
                    Text(
                        text = "去設定",
                        style = MaterialTheme.typography.labelSmall,
                        color = subTextColor,
                        maxLines = 1,
                    )
                    Icon(
                        imageVector = Icons.Default.ChevronRight,
                        contentDescription = "前往同步設定",
                        tint = subTextColor,
                        modifier = Modifier.size(16.dp),
                    )
                } else {
                    Icon(
                        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (expanded) "收合同步面板" else "展開同步面板",
                        tint = subTextColor,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (animationsEnabled) {
                AnimatedVisibility(
                    visible = expanded,
                    enter = expandVertically(tween(ReadifyMotionTokens.PanelToggleMs)) +
                        fadeIn(tween(ReadifyMotionTokens.PanelToggleMs)),
                    exit = shrinkVertically(tween(ReadifyMotionTokens.PanelToggleMs)) +
                        fadeOut(tween(ReadifyMotionTokens.PanelToggleMs)),
                ) {
                    panelContent()
                }
            } else if (expanded) {
                panelContent()
            }

            HorizontalDivider(thickness = dividerWidth, color = dividerColor)
        }
    }
}

@Composable
private fun SyncStripIndicator(
    kind: SyncStripKind,
    eInkMode: Boolean,
    animationsEnabled: Boolean,
    isDark: Boolean,
) {
    val scheme = MaterialTheme.colorScheme
    when (kind) {
        SyncStripKind.SYNCING -> {
            if (eInkMode || !animationsEnabled) {
                StaticTagBadge(label = "同步中", eInkMode = eInkMode)
            } else {
                CircularProgressIndicator(
                    modifier = Modifier.size(13.dp),
                    strokeWidth = 2.dp,
                    color = scheme.primary,
                )
            }
        }
        SyncStripKind.SYNCED -> {
            val dotColor = when {
                eInkMode -> Color.Black
                isDark -> Color(0xFF66BB6A)
                else -> Color(0xFF2E7D32)
            }
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
        }
        SyncStripKind.UNCONFIGURED -> {
            if (eInkMode) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .border(1.25.dp, Color.Black, CircleShape),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(scheme.onSurfaceVariant),
                )
            }
        }
        SyncStripKind.ERROR -> {
            if (eInkMode) {
                StaticTagBadge(label = "錯誤", eInkMode = true)
            } else {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(scheme.error),
                )
            }
        }
        SyncStripKind.STORAGE_ALERT -> {
            if (eInkMode) {
                StaticTagBadge(label = "異常", eInkMode = true)
            } else {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(scheme.error),
                )
            }
        }
    }
}

@Composable
private fun StaticTagBadge(label: String, eInkMode: Boolean) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .border(
                width = 1.25.dp,
                color = if (eInkMode) Color.Black else scheme.outline,
                shape = RoundedCornerShape(3.dp),
            )
            .background(if (eInkMode) Color.Black else scheme.surfaceContainerHigh)
            .padding(horizontal = 4.dp, vertical = 1.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = if (eInkMode) Color.White else scheme.onSurface,
        )
    }
}
