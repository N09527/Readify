import Foundation
import UIKit

/// App-scoped background cloud sync coordinator for iOS / iPadOS.
/// Runs two-way cloud sync independently of `StudyScreen`'s view lifecycle and requests
/// iOS background execution time (`beginBackgroundTask`) so active syncs continue when switching
/// screens or placing the app in the background (as long as the app is not force-closed).
@MainActor
final class CloudSyncCoordinator: ObservableObject {
    static let shared = CloudSyncCoordinator()

    @Published private(set) var isSyncing: Bool = false
    @Published private(set) var statusMessage: String? = nil
    @Published private(set) var isError: Bool = false
    @Published private(set) var lastCompletedVersion: Int = 0
    @Published private(set) var lastCompletedSummary: String? = nil
    @Published private(set) var lastTriggerWasManual: Bool = false
    @Published private(set) var lastSettingsUpdatedFromRemote: Bool = false
    @Published private(set) var lastTriggerWasSilentSettings: Bool = false

    private let repository = AppRepository.shared

    private var workerRunning = false
    private var pendingRun = false
    private var pendingFullBookFiles = false
    private var pendingManual = false
    private var pendingNonSettingsSync = false
    private var resumeOnForeground = false
    private var activeBgTaskId: UIBackgroundTaskIdentifier = .invalid
    private var settingsDebounceTask: Task<Void, Never>?

    private init() {}

    func clearStatusMessage() {
        guard !isSyncing else { return }
        statusMessage = nil
        isError = false
    }

    func startManualSync(config: CloudSyncConfig) {
        settingsDebounceTask?.cancel()
        // A sync reads the stored configuration, so it would use the old one.
        guard SaveNotice.shared.check(repository.saveCloudSyncConfig(config)) else { return }
        enqueueInternal(isManual: true, fullBookFiles: true, isSettingsOnly: false)
    }

    @discardableResult
    func enqueueAutoSyncIfConfigured(fullBookFiles: Bool = true) -> Bool {
        let cfg = repository.loadCloudSyncConfig()
        guard cfg.shouldAutoSync else { return false }
        enqueueInternal(isManual: false, fullBookFiles: fullBookFiles, isSettingsOnly: false)
        return true
    }

    /// Debounces layout & reader setting changes (e.g. font size / margin sliders) and
    /// automatically backs up this device's settings profile in the background.
    func scheduleSettingsAutoSync(debounceNanoseconds: UInt64 = 1_600_000_000) {
        let cfg = repository.loadCloudSyncConfig()
        guard cfg.isActiveProviderConfigured && cfg.syncReaderSettings else { return }
        settingsDebounceTask?.cancel()
        settingsDebounceTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: debounceNanoseconds)
            guard !Task.isCancelled, let self else { return }
            let latestCfg = self.repository.loadCloudSyncConfig()
            if latestCfg.isActiveProviderConfigured && latestCfg.syncReaderSettings {
                self.enqueueInternal(isManual: false, fullBookFiles: false, isSettingsOnly: true)
            }
        }
    }

    func handleAppBecameActive() {
        if resumeOnForeground {
            resumeOnForeground = false
            enqueueAutoSyncIfConfigured(fullBookFiles: true)
        }
    }

    private func enqueueInternal(isManual: Bool, fullBookFiles: Bool, isSettingsOnly: Bool) {
        pendingRun = true
        if fullBookFiles { pendingFullBookFiles = true }
        if isManual { pendingManual = true }
        if !isSettingsOnly { pendingNonSettingsSync = true }

        isError = false
        if !isSyncing || (statusMessage ?? "").isEmpty {
            if isManual {
                statusMessage = "準備開始雙向同步…"
            } else if isSettingsOnly {
                statusMessage = "正在自動備份此裝置的排版與閱讀設定…"
            } else {
                statusMessage = "正在背景自動雙向同步…"
            }
        }
        isSyncing = true

        guard !workerRunning else { return }
        workerRunning = true
        beginOSBackgroundTaskIfNeeded()

        Task { [weak self] in
            await self?.runWorkerLoop()
        }
    }

    private func beginOSBackgroundTaskIfNeeded() {
        guard activeBgTaskId == .invalid else { return }
        var taskId: UIBackgroundTaskIdentifier = .invalid
        taskId = UIApplication.shared.beginBackgroundTask(withName: "com.inkflow.reader.cloudsync") { [weak self] in
            Task { @MainActor [weak self] in
                guard let self else { return }
                if self.isSyncing || self.pendingRun {
                    self.resumeOnForeground = true
                }
                self.endOSBackgroundTaskIfNeeded()
            }
        }
        activeBgTaskId = taskId
    }

    private func endOSBackgroundTaskIfNeeded() {
        guard activeBgTaskId != .invalid else { return }
        let id = activeBgTaskId
        activeBgTaskId = .invalid
        UIApplication.shared.endBackgroundTask(id)
    }

    private func runWorkerLoop() async {
        let repo = repository
        while pendingRun {
            beginOSBackgroundTaskIfNeeded()
            let runFullBooks = pendingFullBookFiles
            let runManual = pendingManual
            let runNonSettings = pendingNonSettingsSync
            pendingRun = false
            pendingFullBookFiles = false
            pendingManual = false
            pendingNonSettingsSync = false

            let currentConfig = repo.loadCloudSyncConfig()
            guard currentConfig.isActiveProviderConfigured else {
                isSyncing = false
                isError = runManual
                statusMessage = runManual ? "尚未完成 \(currentConfig.activeProvider.label) 連線設定" : nil
                continue
            }

            let beforeLocalSettingsTs = repo.loadSettingsUpdatedAtMs()
            let syncOverride: Bool? = runFullBooks ? nil : false
            let syncResult: Result<SyncReport, Error> = await Task.detached(priority: .utility) {
                let manager = CloudSyncManager(repository: repo)
                do {
                    let report = try await manager.syncNow(
                        config: currentConfig,
                        syncBookFilesOverride: syncOverride,
                        onConfigUpdated: { _ in },
                        onProgress: { progressMsg in
                            await MainActor.run {
                                CloudSyncCoordinator.shared.updateProgress(progressMsg)
                            }
                        }
                    )
                    return .success(report)
                } catch {
                    return .failure(error)
                }
            }.value

            let afterLocalSettingsTs = repo.loadSettingsUpdatedAtMs()
            let remoteUpdatedLocalSettings = afterLocalSettingsTs > beforeLocalSettingsTs
            let hasMore = pendingRun
            let wasSilentSettingsOnly = !runManual && !runNonSettings && !runFullBooks

            switch syncResult {
            case .success(let report):
                let (msg, hasWarnings) = Self.outcome(of: report)
                let transferredFiles = report.uploadedBooks > 0 || report.downloadedBooks > 0 || report.deletedBooks > 0
                isSyncing = hasMore
                isError = hasMore ? false : hasWarnings
                statusMessage = hasMore ? "正在接續同步最新變更…" : msg
                lastCompletedSummary = msg
                lastTriggerWasManual = runManual
                lastSettingsUpdatedFromRemote = remoteUpdatedLocalSettings
                lastTriggerWasSilentSettings = wasSilentSettingsOnly && !transferredFiles && !hasWarnings
                lastCompletedVersion += 1

            case .failure(let error):
                let errMsg = "同步失敗：\(error.localizedDescription)"
                isSyncing = hasMore
                isError = !hasMore
                statusMessage = hasMore ? "正在重試最新同步佇列…" : errMsg
                lastCompletedSummary = errMsg
                lastTriggerWasManual = runManual
                lastSettingsUpdatedFromRemote = false
                lastTriggerWasSilentSettings = wasSilentSettingsOnly
                lastCompletedVersion += 1
            }
        }

        workerRunning = false
        isSyncing = false
        endOSBackgroundTaskIfNeeded()
    }

    /// How a finished sync is reported to the user.
    nonisolated static func outcome(of report: SyncReport) -> (message: String, hasWarnings: Bool) {
        if report.errors.isEmpty {
            return ("同步完成！\(report.toDisplaySummary())", false)
        }
        let topErrs = report.errors.prefix(3).joined(separator: "\n")
        return ("同步已完成（部分異常）：\(report.toDisplaySummary())\n\(topErrs)", true)
    }

    fileprivate func updateProgress(_ message: String) {
        isSyncing = true
        isError = false
        statusMessage = message
    }
}
