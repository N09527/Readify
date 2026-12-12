package com.inkflow.reader.sync

import android.content.Context
import com.inkflow.reader.data.AppRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Application-scoped background cloud sync coordinator.
 * Runs two-way sync independently of CloudSyncScreen UI lifecycle so sync continues
 * seamlessly when navigating to other screens or placing the app in the background
 * (while the app process has not been force-closed).
 */
class CloudSyncCoordinator private constructor(appContext: Context) {

    data class UiState(
        val isSyncing: Boolean = false,
        val statusMessage: String? = null,
        val isError: Boolean = false,
        val lastCompletedVersion: Int = 0,
        val lastCompletedSummary: String? = null,
        val lastTriggerWasManual: Boolean = false,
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

    fun clearStatusMessage() {
        _state.update { cur ->
            if (cur.isSyncing) cur else cur.copy(statusMessage = null, isError = false)
        }
    }

    fun startManualSync(config: CloudSyncConfig) {
        repository.saveCloudSyncConfig(config)
        enqueueInternal(isManual = true, fullBookFiles = true)
    }

    fun enqueueAutoSyncIfConfigured(fullBookFiles: Boolean = true): Boolean {
        val cfg = repository.loadCloudSyncConfig()
        if (!cfg.shouldAutoSync) return false
        enqueueInternal(isManual = false, fullBookFiles = fullBookFiles)
        return true
    }

    private fun enqueueInternal(isManual: Boolean, fullBookFiles: Boolean) {
        var shouldLaunchWorker = false
        synchronized(queueLock) {
            pendingRun = true
            if (fullBookFiles) pendingFullBookFiles = true
            if (isManual) pendingManual = true
            if (!workerRunning) {
                workerRunning = true
                shouldLaunchWorker = true
            }
        }

        _state.update { cur ->
            cur.copy(
                isSyncing = true,
                isError = false,
                statusMessage = if (cur.isSyncing && !cur.statusMessage.isNullOrBlank()) {
                    cur.statusMessage
                } else if (isManual) {
                    "準備開始雙向同步…"
                } else {
                    "正在背景自動雙向同步…"
                }
            )
        }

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
            synchronized(queueLock) {
                if (!pendingRun) {
                    workerRunning = false
                    return
                }
                runFullBooks = pendingFullBookFiles
                runManual = pendingManual
                pendingRun = false
                pendingFullBookFiles = false
                pendingManual = false
            }

            val currentConfig = repository.loadCloudSyncConfig()
            if (!currentConfig.isActiveProviderConfigured) {
                _state.update { cur ->
                    cur.copy(
                        isSyncing = false,
                        isError = runManual,
                        statusMessage = if (runManual) "尚未完成 ${currentConfig.activeProvider.label} 連線設定" else null
                    )
                }
                continue
            }

            val syncOverride: Boolean? = if (runFullBooks) null else false
            val result = syncManager.syncNow(
                config = currentConfig,
                syncBookFilesOverride = syncOverride,
                onConfigUpdated = {},
                onProgress = { msg ->
                    _state.update { cur ->
                        cur.copy(isSyncing = true, isError = false, statusMessage = msg)
                    }
                }
            )

            val hasMoreQueued = synchronized(queueLock) { pendingRun }
            result.onSuccess { report ->
                val hasWarnings = report.errors.isNotEmpty()
                val msg = if (!hasWarnings) {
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
                    )
                }
            }
        }
    }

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
