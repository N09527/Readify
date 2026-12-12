import Foundation
import UIKit

/// App-scoped background cloud sync coordinator for iOS / iPadOS.
/// Runs two-way cloud sync independently of `CloudSyncScreen`'s view lifecycle and requests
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

    private let repository = AppRepository.shared

    private var workerRunning = false
    private var pendingRun = false
    private var pendingFullBookFiles = false
    private var pendingManual = false
    private var resumeOnForeground = false
    private var activeBgTaskId: UIBackgroundTaskIdentifier = .invalid

    private init() {}

    func clearStatusMessage() {
        guard !isSyncing else { return }
        statusMessage = nil
        isError = false
    }

    func startManualSync(config: CloudSyncConfig) {
        repository.saveCloudSyncConfig(config)
        enqueueInternal(isManual: true, fullBookFiles: true)
    }

    @discardableResult
    func enqueueAutoSyncIfConfigured(fullBookFiles: Bool = true) -> Bool {
        let cfg = repository.loadCloudSyncConfig()
        guard cfg.shouldAutoSync else { return false }
        enqueueInternal(isManual: false, fullBookFiles: fullBookFiles)
        return true
    }

    func handleAppBecameActive() {
        if resumeOnForeground {
            resumeOnForeground = false
            enqueueAutoSyncIfConfigured(fullBookFiles: true)
        }
    }

    private func enqueueInternal(isManual: Bool, fullBookFiles: Bool) {
        pendingRun = true
        if fullBookFiles { pendingFullBookFiles = true }
        if isManual { pendingManual = true }

        isError = false
        if !isSyncing || (statusMessage ?? "").isEmpty {
            statusMessage = isManual ? "準備開始雙向同步…" : "正在背景自動雙向同步…"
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
            pendingRun = false
            pendingFullBookFiles = false
            pendingManual = false

            let currentConfig = repo.loadCloudSyncConfig()
            guard currentConfig.isActiveProviderConfigured else {
                isSyncing = false
                isError = runManual
                statusMessage = runManual ? "尚未完成 \(currentConfig.activeProvider.label) 連線設定" : nil
                continue
            }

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

            let hasMore = pendingRun
            switch syncResult {
            case .success(let report):
                let hasWarnings = !report.errors.isEmpty
                let msg: String
                if !hasWarnings {
                    msg = "同步完成！\(report.toDisplaySummary())"
                } else {
                    let topErrs = report.errors.prefix(3).joined(separator: "\n")
                    msg = "同步已完成（部分異常）：\(report.toDisplaySummary())\n\(topErrs)"
                }
                isSyncing = hasMore
                isError = hasMore ? false : hasWarnings
                statusMessage = hasMore ? "正在接續同步最新變更…" : msg
                lastCompletedSummary = msg
                lastTriggerWasManual = runManual
                lastCompletedVersion += 1

            case .failure(let error):
                let errMsg = "同步失敗：\(error.localizedDescription)"
                isSyncing = hasMore
                isError = !hasMore
                statusMessage = hasMore ? "正在重試最新同步佇列…" : errMsg
                lastCompletedSummary = errMsg
                lastTriggerWasManual = runManual
                lastCompletedVersion += 1
            }
        }

        workerRunning = false
        isSyncing = false
        endOSBackgroundTaskIfNeeded()
    }

    fileprivate func updateProgress(_ message: String) {
        isSyncing = true
        isError = false
        statusMessage = message
    }
}
