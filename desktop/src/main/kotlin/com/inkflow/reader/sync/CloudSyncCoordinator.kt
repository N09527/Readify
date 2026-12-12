package com.inkflow.reader.sync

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
 * Process-scoped background cloud sync coordinator for Windows Desktop.
 * Continues running when leaving CloudSyncScreen or minimizing the window while the app remains open.
 */
class CloudSyncCoordinator private constructor(private val repository: AppRepository) {

    data class UiState(
        val isSyncing: Boolean = false,
        val statusMessage: String? = null,
        val isError: Boolean = false,
        val lastCompletedVersion: Int = 0,
        val lastCompletedSummary: String? = null,
        val lastTriggerWasManual: Boolean = false,
    )

    val syncManager = CloudSyncManager(repository)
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
                    "正在開始雲端雙向同步…"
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
                val errNote = if (hasWarnings) "\n注意：${report.errors.joinToString("；")}" else ""
                val msg = "同步完成！${report.toDisplaySummary()}$errNote"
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

        fun getInstance(repository: AppRepository = AppRepository()): CloudSyncCoordinator {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: CloudSyncCoordinator(repository).also { INSTANCE = it }
            }
        }
    }
}
