package com.inkflow.reader.sync

import android.content.Context
import com.inkflow.reader.data.AppRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Application-scoped background cloud sync coordinator.
 * Promotes active sync work into [CloudSyncForegroundService] (`dataSync`) so transfers
 * continue uninterrupted with a live progress notification even when switching to other apps
 * or returning to the Android launcher desktop.
 */
class CloudSyncCoordinator private constructor(private val appContext: Context) {

    data class UiState(
        val isSyncing: Boolean = false,
        val statusMessage: String? = null,
        val isError: Boolean = false,
        val lastCompletedVersion: Int = 0,
        val lastCompletedSummary: String? = null,
        val lastTriggerWasManual: Boolean = false,
        val lastSettingsUpdatedFromRemote: Boolean = false,
        val shouldShowCompletionNotification: Boolean = false,
        val lastTriggerWasSilentSettings: Boolean = false,
        /** Cloud service whose sync state could not be parsed, i.e. where the user may choose to rebuild it. */
        val corruptStateProvider: CloudProviderType? = null,
    )

    private val repository = AppRepository(appContext)
    private val syncManager = CloudSyncManager(repository)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val queueLock = Any()
    private var workerRunning = false
    private var pendingRun = false
    private var pendingFullBookFiles = false
    private var pendingManual = false
    private var pendingNonSettingsSync = false
    private var pendingRebuildProvider: CloudProviderType? = null
    private var settingsDebounceJob: Job? = null

    fun hasPendingOrActiveWork(): Boolean = synchronized(queueLock) {
        workerRunning || pendingRun
    }

    fun clearStatusMessage() {
        _state.update { cur ->
            if (cur.isSyncing) cur else cur.copy(statusMessage = null, isError = false)
        }
    }

    fun startManualSync(config: CloudSyncConfig) {
        settingsDebounceJob?.cancel()
        repository.saveCloudSyncConfig(config)
        enqueueInternal(isManual = true, fullBookFiles = true, isSettingsOnly = false)
    }

    /**
     * Rebuilds the corrupt cloud state from this device. Call only after the user has confirmed; the consent holds
     * for one run against the service that was reported corrupt.
     */
    fun rebuildCorruptCloudState() {
        val provider = _state.value.corruptStateProvider ?: return
        settingsDebounceJob?.cancel()
        synchronized(queueLock) { pendingRebuildProvider = provider }
        enqueueInternal(isManual = true, fullBookFiles = true, isSettingsOnly = false)
    }

    fun enqueueAutoSyncIfConfigured(fullBookFiles: Boolean = true): Boolean {
        val cfg = repository.loadCloudSyncConfig()
        if (!cfg.shouldAutoSync) return false
        enqueueInternal(isManual = false, fullBookFiles = fullBookFiles, isSettingsOnly = false)
        return true
    }

    /**
     * Debounces layout & reader setting changes (e.g. font size / margin sliders) and triggers
     * an automatic background sync of this device's settings profile once adjustments settle.
     */
    fun scheduleSettingsAutoSync(debounceMs: Long = 1_600L) {
        val cfg = repository.loadCloudSyncConfig()
        if (!cfg.isActiveProviderConfigured || !cfg.syncReaderSettings) return
        settingsDebounceJob?.cancel()
        settingsDebounceJob = scope.launch {
            delay(debounceMs)
            val latestCfg = repository.loadCloudSyncConfig()
            if (latestCfg.isActiveProviderConfigured && latestCfg.syncReaderSettings) {
                enqueueInternal(isManual = false, fullBookFiles = false, isSettingsOnly = true)
            }
        }
    }

    private fun enqueueInternal(isManual: Boolean, fullBookFiles: Boolean, isSettingsOnly: Boolean) {
        var shouldLaunchWorker = false
        synchronized(queueLock) {
            pendingRun = true
            if (fullBookFiles) pendingFullBookFiles = true
            if (isManual) pendingManual = true
            if (!isSettingsOnly) pendingNonSettingsSync = true
            if (!workerRunning) {
                workerRunning = true
                shouldLaunchWorker = true
            }
        }

        val initialMsg = when {
            isManual -> "準備開始雙向同步…"
            isSettingsOnly -> "正在自動備份此裝置的排版與閱讀設定…"
            else -> "正在背景自動雙向同步…"
        }

        _state.update { cur ->
            cur.copy(
                isSyncing = true,
                isError = false,
                statusMessage = if (cur.isSyncing && !cur.statusMessage.isNullOrBlank()) {
                    cur.statusMessage
                } else {
                    initialMsg
                }
            )
        }

        CloudSyncForegroundService.startOrUpdate(appContext, initialMsg)

        if (shouldLaunchWorker) {
            scope.launch {
                runWorkerLoop()
            }
        }
    }

    private suspend fun runWorkerLoop() {
        while (true) {
            val runFullBooks: Boolean
            val runManual: Boolean
            val runNonSettings: Boolean
            val runRebuildProvider: CloudProviderType?
            synchronized(queueLock) {
                if (!pendingRun) {
                    workerRunning = false
                    CloudSyncForegroundService.dismissProgressFallback(appContext)
                    return
                }
                runFullBooks = pendingFullBookFiles
                runManual = pendingManual
                runNonSettings = pendingNonSettingsSync
                runRebuildProvider = pendingRebuildProvider
                pendingRun = false
                pendingFullBookFiles = false
                pendingManual = false
                pendingNonSettingsSync = false
                pendingRebuildProvider = null
            }

            val currentConfig = repository.loadCloudSyncConfig()
            if (!currentConfig.isActiveProviderConfigured) {
                _state.update { cur ->
                    cur.copy(
                        isSyncing = false,
                        isError = runManual,
                        statusMessage = if (runManual) "尚未完成 ${currentConfig.activeProvider.label} 連線設定" else null,
                        shouldShowCompletionNotification = runManual
                    )
                }
                continue
            }

            val beforeLocalSettingsTs = repository.loadSettingsUpdatedAtMs()
            val syncOverride: Boolean? = if (runFullBooks) null else false
            val onProgress: suspend (String) -> Unit = { msg ->
                _state.update { cur ->
                    cur.copy(isSyncing = true, isError = false, statusMessage = msg)
                }
                CloudSyncForegroundService.startOrUpdate(appContext, msg)
            }
            val result = if (runRebuildProvider == currentConfig.activeProvider) {
                syncManager.rebuildCorruptCloudState(currentConfig, onConfigUpdated = {}, onProgress = onProgress)
            } else {
                syncManager.syncNow(
                    config = currentConfig,
                    syncBookFilesOverride = syncOverride,
                    onConfigUpdated = {},
                    onProgress = onProgress
                )
            }
            val afterLocalSettingsTs = repository.loadSettingsUpdatedAtMs()
            val remoteUpdatedLocalSettings = afterLocalSettingsTs > beforeLocalSettingsTs

            val hasMoreQueued = synchronized(queueLock) { pendingRun }
            val wasSilentSettingsOnly = !runManual && !runNonSettings && !runFullBooks

            result.onSuccess { report ->
                val hasWarnings = report.errors.isNotEmpty()
                val transferredFiles = report.uploadedBooks > 0 || report.downloadedBooks > 0 || report.deletedBooks > 0
                val msg = rebuiltNote(report) + if (!hasWarnings) {
                    "同步完成！${report.toDisplaySummary()}"
                } else {
                    "同步已完成（部分異常）：${report.toDisplaySummary()}\n${report.errors.take(3).joinToString("\n")}"
                }
                _state.update { cur ->
                    cur.copy(
                        isSyncing = hasMoreQueued,
                        isError = if (hasMoreQueued) false else hasWarnings,
                        statusMessage = if (hasMoreQueued) "正在接續同步最新變更…" else msg,
                        lastCompletedVersion = cur.lastCompletedVersion + 1,
                        lastCompletedSummary = msg,
                        lastTriggerWasManual = runManual,
                        lastSettingsUpdatedFromRemote = remoteUpdatedLocalSettings,
                        shouldShowCompletionNotification = !hasMoreQueued && (runManual || transferredFiles || hasWarnings),
                        lastTriggerWasSilentSettings = wasSilentSettingsOnly && !transferredFiles && !hasWarnings,
                        corruptStateProvider = null,
                    )
                }
            }.onFailure { err ->
                val errMsg = "同步失敗：${err.message}"
                _state.update { cur ->
                    cur.copy(
                        isSyncing = hasMoreQueued,
                        isError = !hasMoreQueued,
                        statusMessage = if (hasMoreQueued) "正在重試最新同步佇列…" else errMsg,
                        lastCompletedVersion = cur.lastCompletedVersion + 1,
                        lastCompletedSummary = errMsg,
                        lastTriggerWasManual = runManual,
                        lastSettingsUpdatedFromRemote = false,
                        shouldShowCompletionNotification = !hasMoreQueued && (runManual || !wasSilentSettingsOnly),
                        lastTriggerWasSilentSettings = wasSilentSettingsOnly,
                        corruptStateProvider = if (err is CorruptCloudStateException) currentConfig.activeProvider else cur.corruptStateProvider,
                    )
                }
            }
        }
    }

    private fun rebuiltNote(report: SyncReport): String =
        report.corruptStateBackup?.let { "已重建雲端狀態，損壞的舊檔保留為 $it。\n" }.orEmpty()

    companion object {
        @Volatile
        private var INSTANCE: CloudSyncCoordinator? = null

        fun getInstance(context: Context): CloudSyncCoordinator {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: CloudSyncCoordinator(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}
