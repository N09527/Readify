import Foundation
import SwiftUI

private struct InstalledExtBackupRecord: Codable, Equatable {
    var pkgName: String
    var repoUrl: String
    var updatedAtMs: Int64
}

private struct ExtensionBackupMetaPayload: Codable {
    var repoTimestamps: [String: Int64] = [:]
    var deletedRepos: [String: Int64] = [:]
    var installedMeta: [String: InstalledExtBackupRecord] = [:]
    var uninstalledExtensions: [String: Int64] = [:]
    var trustedSignatures: Set<String> = []
    var pinnedSources: [String: Int64] = [:]
    var unpinnedSources: [String: Int64] = [:]
    var sourcePrefTimestamps: [String: Int64] = [:]
    var cachedSourcePrefs: [String: [ExtensionHostClient.PreferenceValueImportItem]] = [:]
    var showNsfwUpdatedAtMs: Int64 = 0
    var cachedRepos: [ExtensionRepo] = []
    var cachedInstalled: [InstalledExtension] = []
}

@MainActor
final class ExtensionsModel: ObservableObject {
    static let shared = ExtensionsModel()

    enum State: Equatable {
        case notIncluded
        case idle
        case starting
        case ready
        case failed(String)
    }

    private static let sourcesDefaultsKey = "readify_extension_sources_cache"
    private static let showNsfwDefaultsKey = "readify_extension_show_nsfw"

    @Published private(set) var state: State
    @Published private(set) var repos: [ExtensionRepo] = []
    @Published private(set) var available: [AvailableExtension] = []
    @Published private(set) var installed: [InstalledExtension] = []
    @Published private(set) var sources: [ExtensionSource] = ExtensionsModel.loadCachedSources()
    @Published private(set) var pinnedSourceIds: Set<String> = []
    @Published private(set) var progress: [String: ExtensionProgress] = [:]
    @Published var showNsfw: Bool = {
        if UserDefaults.standard.object(forKey: ExtensionsModel.showNsfwDefaultsKey) == nil {
            return true
        }
        return UserDefaults.standard.bool(forKey: ExtensionsModel.showNsfwDefaultsKey)
    }()
    @Published var message: String?
    @Published private(set) var busy = false

    private let runtime = ExtensionRuntime.shared
    private let client: ExtensionHostClient
    private var observer: NSObjectProtocol?
    private let metaFileURL: URL
    private let extensionApksDir: URL
    private var pendingLocalImportURL: URL?
    private var recentFailedInstalls: [String: String] = [:]
    private var isWritingPreferences = false
    private var waitingToWritePreferences: [CheckedContinuation<Void, Never>] = []

    private convenience init() {
        self.init(
            support: FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
                .appendingPathComponent("Readify", isDirectory: true),
            host: nil
        )
    }

    /// Tests pass a `host` that is already running; the app uses the embedded one.
    init(support: URL, host: ExtensionTransport?) {
        client = ExtensionHostClient(transport: host ?? ExtensionRuntime.shared)
        try? FileManager.default.createDirectory(at: support, withIntermediateDirectories: true)
        self.metaFileURL = support.appendingPathComponent("extension_backup_meta.json")
        self.extensionApksDir = support.appendingPathComponent("extension_apks", isDirectory: true)
        try? FileManager.default.createDirectory(at: extensionApksDir, withIntermediateDirectories: true)

        state = host != nil ? .ready : ExtensionRuntime.shared.isIncluded ? .idle : .notIncluded
        let initialMeta = Self.loadMetaFromDisk(url: metaFileURL)
        self.repos = initialMeta.cachedRepos
        self.installed = initialMeta.cachedInstalled
        self.pinnedSourceIds = Self.computeEffectivePinnedIds(from: initialMeta)

        guard host == nil else { return }
        observer = NotificationCenter.default.addObserver(
            forName: .extensionHostEvent,
            object: nil,
            queue: .main
        ) { note in
            guard let data = note.userInfo?["event"] as? Data,
                  let event = try? HostEvent.decode(data) else { return }
            Task { @MainActor in
                ExtensionsModel.shared.handle(event)
            }
        }
    }

    // MARK: - Backup Metadata Helpers

    private static func loadMetaFromDisk(url: URL) -> ExtensionBackupMetaPayload {
        guard let data = try? Data(contentsOf: url),
              let decoded = try? JSONDecoder().decode(ExtensionBackupMetaPayload.self, from: data) else {
            return ExtensionBackupMetaPayload()
        }
        return decoded
    }

    private func loadMeta() -> ExtensionBackupMetaPayload {
        Self.loadMetaFromDisk(url: metaFileURL)
    }

    @discardableResult
    private func saveMeta(_ meta: ExtensionBackupMetaPayload) -> Result<Void, Error> {
        let saved = Result { try JSONEncoder().encode(meta).write(to: metaFileURL, options: .atomic) }
        if case .success = saved { pinnedSourceIds = Self.computeEffectivePinnedIds(from: meta) }
        return saved
    }

    @discardableResult
    private func updateMeta(_ transform: (inout ExtensionBackupMetaPayload) -> Void) -> Result<Void, Error> {
        var meta = loadMeta()
        transform(&meta)
        return saveMeta(meta)
    }

    private static func computeEffectivePinnedIds(from meta: ExtensionBackupMetaPayload) -> Set<String> {
        var out = Set<String>()
        for (sid, pTs) in meta.pinnedSources {
            let uTs = meta.unpinnedSources[sid] ?? 0
            if pTs > 0 && pTs >= uTs {
                out.insert(sid)
            }
        }
        return out
    }

    static func normalizeRepoBaseUrl(_ raw: String) -> String? {
        var s = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !s.isEmpty else { return nil }
        let lower = s.lowercased()
        guard lower.hasPrefix("http://") || lower.hasPrefix("https://") else { return nil }
        while s.hasSuffix("/") { s.removeLast() }
        for suffix in ["/index.min.json", "/index.json", "/index.pb", "/repo.json"] {
            if s.lowercased().hasSuffix(suffix) {
                s = String(s.dropLast(suffix.count))
                break
            }
        }
        while s.hasSuffix("/") { s.removeLast() }
        return s.isEmpty ? nil : s
    }

    // MARK: - User Actions

    func setShowNsfw(_ enabled: Bool) {
        showNsfw = enabled
        UserDefaults.standard.set(enabled, forKey: Self.showNsfwDefaultsKey)
        updateMeta { meta in
            meta.showNsfwUpdatedAtMs = BookItem.nowMs()
        }
    }

    @discardableResult
    func togglePinSource(_ sourceId: String) -> Result<Void, Error> {
        let now = BookItem.nowMs()
        return updateMeta { meta in
            let currentlyPinned = Self.computeEffectivePinnedIds(from: meta).contains(sourceId)
            if currentlyPinned {
                meta.unpinnedSources[sourceId] = now
                meta.pinnedSources.removeValue(forKey: sourceId)
            } else {
                meta.pinnedSources[sourceId] = now
                meta.unpinnedSources.removeValue(forKey: sourceId)
            }
        }
    }

    /// Changes a preference of a source in the runtime, and records when, for the next sync.
    func setSourcePreference(_ sourceId: String, index: Int, key: String?, value: JSONValue) async throws -> SourcePreferenceResult {
        try await writingPreferences {
            let result = try await client.setPreference(sourceId, index: index, key: key, value: value)
            if result.accepted { recordSourcePreferencesChanged(sourceId: sourceId, preferences: result.preferences) }
            return result
        }
    }

    /// The runtime writes preferences concurrently, and a change by the user is recorded only once it answers. So the
    /// changes by the user and those from a merge take turns, each including its record.
    private func writingPreferences<Value>(_ write: () async throws -> Value) async rethrows -> Value {
        if isWritingPreferences {
            await withCheckedContinuation { waitingToWritePreferences.append($0) }
        }
        isWritingPreferences = true
        defer {
            // The next one takes over directly, so that nobody gets in between.
            if waitingToWritePreferences.isEmpty { isWritingPreferences = false } else { waitingToWritePreferences.removeFirst().resume() }
        }
        return try await write()
    }

    private func recordSourcePreferencesChanged(sourceId: String, preferences: [SourcePreference]) {
        let prefName = "source_\(sourceId)"
        let items = Self.extractImportItems(from: preferences)
        let now = BookItem.nowMs()
        updateMeta { meta in
            meta.sourcePrefTimestamps[prefName] = now
            meta.cachedSourcePrefs[prefName] = items
        }
    }

    private static func extractImportItems(from preferences: [SourcePreference]) -> [ExtensionHostClient.PreferenceValueImportItem] {
        var out: [ExtensionHostClient.PreferenceValueImportItem] = []
        for pref in preferences {
            guard let key = pref.key?.trimmingCharacters(in: .whitespacesAndNewlines),
                  !key.isEmpty,
                  let val = pref.value else { continue }
            switch val {
            case .bool:
                out.append(.init(key: key, type: "boolean", value: val))
            case let .number(num):
                if num.rounded() == num {
                    out.append(.init(key: key, type: "int", value: val))
                } else {
                    out.append(.init(key: key, type: "float", value: val))
                }
            case .string:
                out.append(.init(key: key, type: "string", value: val))
            case .array:
                out.append(.init(key: key, type: "stringSet", value: val))
            case .null, .object:
                break
            }
        }
        return out
    }

    func load() async {
        guard state != .notIncluded else { return }
        do {
            try await ensureReady()
        } catch {
            return
        }
        await reload()
    }

    func ensureReady() async throws {
        if state == .ready { return }
        state = .starting
        do {
            try await runtime.start()
            state = .ready
        } catch {
            state = .failed(error.localizedDescription)
            throw error
        }
    }

    func reload() async {
        guard state == .ready else { return }
        busy = true
        defer { busy = false }
        do {
            let loadedRepos = try await client.repos()
            let loadedInstalled = try await client.installedExtensions().sorted {
                $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending
            }
            let loadedAvailable = try await client.availableExtensions(includeNsfw: true)
            let loadedSources = try await client.sources().sorted {
                $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending
            }
            repos = loadedRepos
            installed = loadedInstalled
            available = loadedAvailable
            sources = loadedSources
            Self.saveCachedSources(loadedSources)

            updateMeta { meta in
                meta.cachedRepos = loadedRepos
                meta.cachedInstalled = loadedInstalled
                for r in loadedRepos {
                    if let base = Self.normalizeRepoBaseUrl(r.indexUrl)?.lowercased(),
                       meta.repoTimestamps[base] == nil {
                        meta.repoTimestamps[base] = 1
                    }
                    let fp = r.signingKeyFingerprint.lowercased().replacingOccurrences(of: ":", with: "")
                    if !fp.isEmpty {
                        meta.trustedSignatures.insert(fp)
                    }
                }
                for ext in loadedInstalled {
                    if ext.isTrusted, let sig = ext.signatureHash?.lowercased(), !sig.isEmpty {
                        meta.trustedSignatures.insert(sig)
                    }
                    if meta.installedMeta[ext.pkgName] == nil {
                        let base = ext.repoIndexUrl.flatMap { Self.normalizeRepoBaseUrl($0) } ?? ""
                        meta.installedMeta[ext.pkgName] = InstalledExtBackupRecord(
                            pkgName: ext.pkgName,
                            repoUrl: base,
                            updatedAtMs: 1
                        )
                    }
                }
            }
        } catch {
            message = Self.describe(error)
        }
    }

    var installable: [AvailableExtension] {
        let installedNames = Set(installed.map(\.pkgName))
        var newest: [String: AvailableExtension] = [:]
        for offer in available where !installedNames.contains(offer.pkgName) {
            if !showNsfw && offer.contentWarning != .safe { continue }
            if let other = newest[offer.pkgName], other.versionCode >= offer.versionCode { continue }
            newest[offer.pkgName] = offer
        }
        return newest.values.sorted {
            $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending
        }
    }

    var visibleInstalled: [InstalledExtension] {
        installed.filter { showNsfw || $0.contentWarning == .safe }
    }

    var visibleSources: [ExtensionSource] {
        sources.filter { showNsfw || $0.contentWarning == .safe }
    }

    @discardableResult
    func addRepo(_ url: String) async -> Bool {
        let address = url.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !address.isEmpty else { return false }
        do {
            try await ensureReady()
            let added = try await client.addRepo(address)
            let now = BookItem.nowMs()
            if let key = Self.normalizeRepoBaseUrl(added.indexUrl)?.lowercased() {
                let saved = updateMeta { meta in
                    meta.repoTimestamps[key] = now
                    meta.deletedRepos.removeValue(forKey: key)
                    let fp = added.signingKeyFingerprint.lowercased().replacingOccurrences(of: ":", with: "")
                    if !fp.isEmpty { meta.trustedSignatures.insert(fp) }
                }
                SaveNotice.shared.check(saved)
            }
            _ = try await client.refreshRepos()
            await reload()
            return true
        } catch {
            message = Self.describe(error)
            return false
        }
    }

    func removeRepo(_ repo: ExtensionRepo) async {
        let key = Self.normalizeRepoBaseUrl(repo.indexUrl)?.lowercased()
        let now = BookItem.nowMs()
        await perform {
            try await self.removeRecorded(
                repo.name,
                record: { meta in
                    guard let key else { return }
                    meta.deletedRepos[key] = now
                    meta.repoTimestamps.removeValue(forKey: key)
                },
                undo: { meta, before in
                    guard let key else { return }
                    meta.deletedRepos[key] = before.deletedRepos[key]
                    meta.repoTimestamps[key] = before.repoTimestamps[key]
                },
                remove: { try await self.client.removeRepo(repo.indexUrl) }
            )
            _ = CloudSyncCoordinator.shared.enqueueAutoSyncIfConfigured(fullBookFiles: true)
        }
    }

    func setRepoEnabled(_ repo: ExtensionRepo, _ enabled: Bool) async {
        let key = Self.normalizeRepoBaseUrl(repo.indexUrl)?.lowercased()
        let now = BookItem.nowMs()
        await perform {
            _ = try await self.client.setRepoEnabled(repo.indexUrl, enabled)
            if let key {
                self.updateMeta { meta in
                    meta.repoTimestamps[key] = now
                }
            }
        }
    }

    func refresh() async {
        busy = true
        do {
            try await ensureReady()
            let result = try await client.refreshRepos()
            if !result.failedRepos.isEmpty {
                message = "部分儲存庫更新失敗：\n\(result.failedRepos.joined(separator: "\n"))"
            }
        } catch {
            message = Self.describe(error)
        }
        busy = false
        await reload()
    }

    func install(_ offer: AvailableExtension) async {
        progress[offer.pkgName] = ExtensionProgress(jobId: "", pkgName: offer.pkgName, phase: .queued)
        do {
            try await ensureReady()
            let now = BookItem.nowMs()
            let baseRepo = Self.normalizeRepoBaseUrl(offer.repoIndexUrl) ?? offer.repoIndexUrl
            updateMeta { meta in
                meta.installedMeta[offer.pkgName] = InstalledExtBackupRecord(
                    pkgName: offer.pkgName,
                    repoUrl: baseRepo,
                    updatedAtMs: now
                )
                meta.uninstalledExtensions.removeValue(forKey: offer.pkgName)
            }
            _ = try await client.install(offer.pkgName, repoIndexUrl: offer.repoIndexUrl)
        } catch {
            progress[offer.pkgName] = nil
            message = Self.describe(error)
        }
    }

    func installLocalFile(_ pickedURL: URL) async {
        let scoped = pickedURL.startAccessingSecurityScopedResource()
        defer { if scoped { pickedURL.stopAccessingSecurityScopedResource() } }

        let tempDir = ExtensionRuntime.Paths.app.temporary
        try? FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)
        let dst = tempDir.appendingPathComponent(pickedURL.lastPathComponent)
        try? FileManager.default.removeItem(at: dst)

        do {
            try FileManager.default.copyItem(at: pickedURL, to: dst)
            pendingLocalImportURL = dst
            busy = true
            defer { busy = false }
            try await ensureReady()
            _ = try await client.installFile(dst.path)
            message = "正在安裝匯入的擴充套件「\(pickedURL.lastPathComponent)」…"
        } catch {
            pendingLocalImportURL = nil
            message = "匯入擴充檔案失敗：\(Self.describe(error))"
        }
    }

    func update(_ ext: InstalledExtension) async {
        progress[ext.pkgName] = ExtensionProgress(jobId: "", pkgName: ext.pkgName, phase: .queued)
        do {
            try await ensureReady()
            let now = BookItem.nowMs()
            updateMeta { meta in
                let prevRepo = meta.installedMeta[ext.pkgName]?.repoUrl
                    ?? ext.repoIndexUrl.flatMap { Self.normalizeRepoBaseUrl($0) }
                    ?? ""
                meta.installedMeta[ext.pkgName] = InstalledExtBackupRecord(
                    pkgName: ext.pkgName,
                    repoUrl: prevRepo,
                    updatedAtMs: now
                )
            }
            _ = try await client.update(ext.pkgName)
        } catch {
            progress[ext.pkgName] = nil
            message = Self.describe(error)
        }
    }

    func uninstall(_ ext: InstalledExtension) async {
        let now = BookItem.nowMs()
        let pkg = ext.pkgName
        await perform {
            try await self.removeRecorded(
                ext.name,
                record: { meta in
                    meta.uninstalledExtensions[pkg] = now
                    meta.installedMeta.removeValue(forKey: pkg)
                },
                undo: { meta, before in
                    meta.uninstalledExtensions[pkg] = before.uninstalledExtensions[pkg]
                    meta.installedMeta[pkg] = before.installedMeta[pkg]
                },
                remove: {
                    do {
                        try await self.client.uninstall(pkg)
                    } catch let error as HostError where error.code == "NOT_INSTALLED" {
                        // A sync that found the record was faster. It is gone, so the record has to stay.
                    }
                }
            )
            try? FileManager.default.removeItem(at: self.extensionApksDir.appendingPathComponent("\(pkg).apk"))
            _ = CloudSyncCoordinator.shared.enqueueAutoSyncIfConfigured(fullBookFiles: true)
        }
    }

    private struct NotRemovedError: LocalizedError {
        let name: String
        var errorDescription: String? {
            "沒有移除「\(name)」：\(DeletionNotRecordedError().localizedDescription)"
        }
    }

    /// Like `AppRepository.deleteBooks`, removes nothing if there is a cloud and the removal cannot be recorded,
    /// because the next sync would bring it back. If only the removal fails, the record is undone: otherwise the next
    /// sync would remove it on every device.
    private func removeRecorded(
        _ name: String,
        record: (inout ExtensionBackupMetaPayload) -> Void,
        undo: (inout ExtensionBackupMetaPayload, _ before: ExtensionBackupMetaPayload) -> Void,
        remove: () async throws -> Void
    ) async throws {
        let before = loadMeta()
        let recorded = updateMeta(record)
        if case .failure = recorded, AppRepository.shared.loadCloudSyncConfig().hasAnyProviderConfigured {
            throw NotRemovedError(name: name)
        }
        do {
            try await remove()
        } catch {
            updateMeta { undo(&$0, before) }
            throw error
        }
        // No cloud needs the record now, but one may be set up later, and there may be room for it now.
        if case .failure = recorded { updateMeta(record) }
    }

    func trust(_ ext: InstalledExtension) async {
        guard let signature = ext.signatureHash else { return }
        let now = BookItem.nowMs()
        await perform {
            _ = try await self.client.trust(ext.pkgName, versionCode: ext.versionCode, signatureHash: signature)
            self.updateMeta { meta in
                meta.trustedSignatures.insert(signature.lowercased())
                var entry = meta.installedMeta[ext.pkgName] ?? InstalledExtBackupRecord(
                    pkgName: ext.pkgName,
                    repoUrl: ext.repoIndexUrl.flatMap { Self.normalizeRepoBaseUrl($0) } ?? "",
                    updatedAtMs: now
                )
                entry.updatedAtMs = now
                meta.installedMeta[ext.pkgName] = entry
            }
        }
    }

    private func perform(_ action: @escaping () async throws -> Void) async {
        do {
            try await ensureReady()
            try await action()
        } catch {
            message = Self.describe(error)
        }
        await reload()
    }

    private func handle(_ event: HostEvent) {
        switch event {
        case let .progress(update):
            guard let name = update.pkgName else { return }
            if update.phase.isFinished {
                progress[name] = nil
                if update.phase == .failed {
                    let errStr = update.error.map { Self.describe($0) } ?? "擴充套件安裝失敗"
                    recentFailedInstalls[name] = errStr
                    message = errStr
                } else if update.phase == .done {
                    recentFailedInstalls.removeValue(forKey: name)
                    if let pending = pendingLocalImportURL, FileManager.default.fileExists(atPath: pending.path) {
                        let archiveDst = extensionApksDir.appendingPathComponent("\(name).apk")
                        try? FileManager.default.removeItem(at: archiveDst)
                        try? FileManager.default.copyItem(at: pending, to: archiveDst)
                        pendingLocalImportURL = nil
                    }
                    let now = BookItem.nowMs()
                    let saved = updateMeta { meta in
                        let repoUrl = update.extension?.repoIndexUrl.flatMap { Self.normalizeRepoBaseUrl($0) }
                            ?? meta.installedMeta[name]?.repoUrl
                            ?? ""
                        if meta.installedMeta[name] == nil {
                            meta.installedMeta[name] = InstalledExtBackupRecord(
                                pkgName: name,
                                repoUrl: repoUrl,
                                updatedAtMs: now
                            )
                        }
                        meta.uninstalledExtensions.removeValue(forKey: name)
                    }
                    SaveNotice.shared.check(saved)
                }
                Task { await reload() }
            } else {
                progress[name] = update
            }
        case let .toast(toast):
            message = toast.text
        case .other:
            break
        }
    }

    // MARK: - Backup & Cloud Sync Integration (1:1 Compatible with Android ExtensionManager)

    func getLocalExtensionApkFiles() -> [String: URL] {
        let fm = FileManager.default
        let meta = loadMeta()
        let activePkgs = Set((installed.isEmpty ? meta.cachedInstalled : installed).map(\.pkgName))
        var out: [String: URL] = [:]
        for pkg in activePkgs {
            let candidate = extensionApksDir.appendingPathComponent("\(pkg).apk")
            if fm.fileExists(atPath: candidate.path),
               let sz = (try? fm.attributesOfItem(atPath: candidate.path)[.size] as? NSNumber)?.int64Value,
               sz > 0 {
                out[pkg] = candidate
            }
        }
        return out
    }

    func exportBackupDict() async -> [String: Any] {
        if state == .ready {
            // Refresh live snapshots from host when already running
            if let liveRepos = try? await client.repos() {
                repos = liveRepos
            }
            if let liveInstalled = try? await client.installedExtensions() {
                installed = liveInstalled
            }
            let liveSources = (try? await client.sources()) ?? sources
            for src in liveSources where src.isConfigurable {
                let prefName = "source_\(src.id)"
                let changedAt = loadMeta().sourcePrefTimestamps[prefName]
                if let prefs = try? await client.preferences(src.id) {
                    let items = Self.extractImportItems(from: prefs)
                    if !items.isEmpty {
                        updateMeta { meta in
                            // Changed meanwhile. What was recorded then is newer than this answer.
                            guard meta.sourcePrefTimestamps[prefName] == changedAt else { return }
                            meta.cachedSourcePrefs[prefName] = items
                            if meta.sourcePrefTimestamps[prefName] == nil {
                                meta.sourcePrefTimestamps[prefName] = 1
                            }
                        }
                    }
                }
            }
        }

        let meta = loadMeta()
        let effectiveRepos = repos.isEmpty ? meta.cachedRepos : repos
        let effectiveInstalled = installed.isEmpty ? meta.cachedInstalled : installed

        let reposArr: [[String: Any]] = effectiveRepos.map { r in
            let baseUrl = Self.normalizeRepoBaseUrl(r.indexUrl) ?? r.indexUrl
            let key = baseUrl.lowercased()
            let ts = meta.repoTimestamps[key] ?? 1
            return [
                "baseUrl": baseUrl,
                "indexUrl": r.indexUrl,
                "name": r.name,
                "website": r.website,
                "signingKeyFingerprint": r.signingKeyFingerprint,
                "enabled": r.enabled,
                "updatedAtMs": ts
            ]
        }

        var trustedSet = meta.trustedSignatures
        for r in effectiveRepos {
            let fp = r.signingKeyFingerprint.lowercased().replacingOccurrences(of: ":", with: "")
            if !fp.isEmpty { trustedSet.insert(fp) }
        }
        for ext in effectiveInstalled {
            if ext.isTrusted, let sig = ext.signatureHash?.lowercased(), !sig.isEmpty {
                trustedSet.insert(sig)
            }
        }

        let availByPkg = Dictionary(available.map { ($0.pkgName, $0) }, uniquingKeysWith: { first, _ in first })
        let installedArr: [[String: Any]] = effectiveInstalled.map { ext in
            let m = meta.installedMeta[ext.pkgName]
            let rawRepo = (m?.repoUrl.isEmpty == false)
                ? m!.repoUrl
                : (ext.repoIndexUrl ?? availByPkg[ext.pkgName]?.repoIndexUrl ?? "")
            let normRepo = Self.normalizeRepoBaseUrl(rawRepo) ?? rawRepo
            let ts = m?.updatedAtMs ?? 1
            return [
                "pkgName": ext.pkgName,
                "name": ext.name,
                "versionName": ext.versionName,
                "versionCode": ext.versionCode,
                "repoUrl": normRepo,
                "signatureHash": ext.signatureHash ?? "",
                "isTrusted": ext.isTrusted,
                "updatedAtMs": ts
            ]
        }

        var sourcePrefsDict: [String: Any] = [:]
        for (prefName, items) in meta.cachedSourcePrefs where !items.isEmpty {
            let ts = meta.sourcePrefTimestamps[prefName] ?? 1
            let entriesArr: [[String: Any]] = items.compactMap { item in
                guard let anyVal = Self.jsonValueToFoundation(item.value) else { return nil }
                return [
                    "key": item.key,
                    "type": item.type,
                    "value": anyVal
                ]
            }
            if !entriesArr.isEmpty {
                sourcePrefsDict[prefName] = [
                    "updatedAtMs": ts,
                    "entries": entriesArr
                ]
            }
        }

        let sourceBrowseObj: [String: Any] = [
            "showNsfw": showNsfw,
            "showNsfwUpdatedAtMs": meta.showNsfwUpdatedAtMs,
            "customUserAgent": runtime.customUserAgentOverride,
            "customUserAgentUpdatedAtMs": runtime.customUserAgentUpdatedAtMs,
            "pinnedSources": meta.pinnedSources,
            "unpinnedSources": meta.unpinnedSources,
            "sourcePreferences": sourcePrefsDict
        ]

        return [
            "repos": reposArr,
            "deletedRepos": meta.deletedRepos,
            "installedExtensions": installedArr,
            "uninstalledExtensions": meta.uninstalledExtensions,
            "trustedSignatures": Array(trustedSet).sorted(),
            "sourceBrowse": sourceBrowseObj
        ]
    }

    /// `saved` tells whether the merged records could be saved on this device. If not, `backup` lacks some of what
    /// `remoteObj` had and must not replace it.
    func mergeAndApplySyncedExtensionsDict(
        remoteObj: [String: Any]?,
        allowAutoInstallPackages: Bool,
        downloadFallbackApk: @escaping @Sendable (String) async -> URL?,
        onProgress: @escaping @Sendable (String) async -> Void
    ) async -> (backup: [String: Any], warnings: [String], saved: Result<Void, Error>) {
        guard let remoteObj else {
            return (await exportBackupDict(), [], .success(()))
        }

        var warnings: [String] = []
        if let sb = remoteObj["sourceBrowse"] as? [String: Any] {
            let remoteUaTs = (sb["customUserAgentUpdatedAtMs"] as? NSNumber)?.int64Value ?? 0
            if remoteUaTs > runtime.customUserAgentUpdatedAtMs, let remoteUa = sb["customUserAgent"] as? String {
                await runtime.applySyncedCustomUserAgent(remoteUa, updatedAtMs: remoteUaTs)
            }
        }

        // The user can change the records whenever this waits. So nothing up to `saveMeta` may wait, and after it every
        // step reads them again and saves only its own change. `meta` stays as it was at the start.
        var meta = loadMeta()

        // 1. Merge Trusted Signatures
        if let remoteSigs = remoteObj["trustedSignatures"] as? [String] {
            for sig in remoteSigs {
                let cleaned = sig.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                if !cleaned.isEmpty {
                    meta.trustedSignatures.insert(cleaned)
                }
            }
        }

        // 2. Merge Source Browse lightweight settings first (works even before JVM starts)
        var pendingPrefImports: [ExtensionHostClient.SourcePreferencesImportItem] = []
        if let sb = remoteObj["sourceBrowse"] as? [String: Any] {
            let remoteNsfwTs = (sb["showNsfwUpdatedAtMs"] as? NSNumber)?.int64Value ?? 0
            if remoteNsfwTs > meta.showNsfwUpdatedAtMs, let remoteNsfw = sb["showNsfw"] as? Bool {
                showNsfw = remoteNsfw
                UserDefaults.standard.set(remoteNsfw, forKey: Self.showNsfwDefaultsKey)
                meta.showNsfwUpdatedAtMs = remoteNsfwTs
            }

            if let pMap = sb["pinnedSources"] as? [String: Any] {
                for (sid, rawTs) in pMap {
                    let ts = (rawTs as? NSNumber)?.int64Value ?? 0
                    if !sid.isEmpty && ts > (meta.pinnedSources[sid] ?? 0) {
                        meta.pinnedSources[sid] = ts
                    }
                }
            }
            if let uMap = sb["unpinnedSources"] as? [String: Any] {
                for (sid, rawTs) in uMap {
                    let ts = (rawTs as? NSNumber)?.int64Value ?? 0
                    if !sid.isEmpty && ts > (meta.unpinnedSources[sid] ?? 0) {
                        meta.unpinnedSources[sid] = ts
                    }
                }
            }
            let allPinKeys = Set(meta.pinnedSources.keys).union(meta.unpinnedSources.keys)
            for sid in allPinKeys {
                let pTs = meta.pinnedSources[sid] ?? 0
                let uTs = meta.unpinnedSources[sid] ?? 0
                if pTs >= uTs && pTs > 0 {
                    meta.unpinnedSources.removeValue(forKey: sid)
                } else {
                    meta.pinnedSources.removeValue(forKey: sid)
                }
            }

            if let spRoot = sb["sourcePreferences"] as? [String: Any] {
                for (prefName, rawPrefObj) in spRoot {
                    guard prefName.hasPrefix("source_"),
                          let prefObj = rawPrefObj as? [String: Any],
                          let entriesArr = prefObj["entries"] as? [[String: Any]] else { continue }
                    let remoteTs = (prefObj["updatedAtMs"] as? NSNumber)?.int64Value ?? 1
                    let localTs = meta.sourcePrefTimestamps[prefName] ?? 0
                    guard remoteTs > localTs else { continue }
                    let parsedValues: [ExtensionHostClient.PreferenceValueImportItem] = entriesArr.compactMap { entry in
                        guard let k = (entry["key"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
                              !k.isEmpty,
                              let t = (entry["type"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
                              let rawVal = entry["value"],
                              let jv = Self.foundationToJsonValue(rawVal) else {
                            return nil
                        }
                        return .init(key: k, type: t, value: jv)
                    }
                    if !parsedValues.isEmpty {
                        meta.sourcePrefTimestamps[prefName] = remoteTs
                        meta.cachedSourcePrefs[prefName] = parsedValues
                        pendingPrefImports.append(.init(sourceKey: prefName, values: parsedValues))
                    }
                }
            }
        }

        // 3. Merge Repo & Extension Desired State
        if let delRepos = remoteObj["deletedRepos"] as? [String: Any] {
            for (rawK, rawTs) in delRepos {
                let key = (Self.normalizeRepoBaseUrl(rawK) ?? rawK.trimmingCharacters(in: .whitespacesAndNewlines)).lowercased()
                let ts = (rawTs as? NSNumber)?.int64Value ?? 0
                if !key.isEmpty && ts > (meta.deletedRepos[key] ?? 0) {
                    meta.deletedRepos[key] = ts
                }
            }
        }

        if let uninstObj = remoteObj["uninstalledExtensions"] as? [String: Any] {
            for (pkg, rawTs) in uninstObj {
                let ts = (rawTs as? NSNumber)?.int64Value ?? 0
                if !pkg.isEmpty && ts > (meta.uninstalledExtensions[pkg] ?? 0) {
                    meta.uninstalledExtensions[pkg] = ts
                }
            }
        }

        struct RemoteRepoSpec {
            var baseUrl: String
            var indexUrl: String
            var enabled: Bool
            var updatedAtMs: Int64
        }
        var remoteReposByKey: [String: RemoteRepoSpec] = [:]
        if let reposArr = remoteObj["repos"] as? [[String: Any]] {
            for item in reposArr {
                let rawBase = (item["baseUrl"] as? String) ?? ""
                let rawIndex = (item["indexUrl"] as? String) ?? ""
                guard let baseUrl = Self.normalizeRepoBaseUrl(rawBase.isEmpty ? rawIndex : rawBase) else { continue }
                let key = baseUrl.lowercased()
                let indexUrl = rawIndex.isEmpty ? "\(baseUrl)/index.min.json" : rawIndex
                let enabled = (item["enabled"] as? Bool) ?? true
                let ts = (item["updatedAtMs"] as? NSNumber)?.int64Value ?? 1
                if let fp = (item["signingKeyFingerprint"] as? String)?.lowercased().replacingOccurrences(of: ":", with: ""),
                   !fp.isEmpty {
                    meta.trustedSignatures.insert(fp)
                }
                remoteReposByKey[key] = RemoteRepoSpec(
                    baseUrl: baseUrl,
                    indexUrl: indexUrl,
                    enabled: enabled,
                    updatedAtMs: ts
                )
            }
        }

        struct DesiredExtSpec {
            var pkgName: String
            var name: String
            var repoUrl: String
            var signatureHash: String
            var isTrusted: Bool
            var updatedAtMs: Int64
        }
        var remoteExtsByPkg: [String: DesiredExtSpec] = [:]
        if let extArr = remoteObj["installedExtensions"] as? [[String: Any]] {
            for item in extArr {
                guard let pkg = (item["pkgName"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
                      !pkg.isEmpty else { continue }
                let ts = (item["updatedAtMs"] as? NSNumber)?.int64Value ?? 1
                let sig = ((item["signatureHash"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                let trusted = (item["isTrusted"] as? Bool) ?? true
                if trusted && !sig.isEmpty {
                    meta.trustedSignatures.insert(sig)
                }
                let rawRepo = (item["repoUrl"] as? String) ?? ""
                remoteExtsByPkg[pkg] = DesiredExtSpec(
                    pkgName: pkg,
                    name: (item["name"] as? String) ?? pkg,
                    repoUrl: Self.normalizeRepoBaseUrl(rawRepo) ?? rawRepo,
                    signatureHash: sig,
                    isTrusted: trusted,
                    updatedAtMs: ts
                )
            }
        }

        var saved = saveMeta(meta)
        func change(_ transform: (inout ExtensionBackupMetaPayload) -> Void) {
            let changed = updateMeta(transform)
            saved = saved.flatMap { changed }
        }

        // Check whether we need to interact with the embedded JVM runtime
        let knownRepoKeys = Set((repos.isEmpty ? meta.cachedRepos : repos).compactMap { Self.normalizeRepoBaseUrl($0.indexUrl)?.lowercased() })
        let knownInstalledPkgs = Set((installed.isEmpty ? meta.cachedInstalled : installed).map(\.pkgName))
        let hasRepoDiff = !remoteReposByKey.keys.allSatisfy({ knownRepoKeys.contains($0) }) ||
            !Set(meta.deletedRepos.keys).isDisjoint(with: knownRepoKeys)
        let hasExtDiff = (allowAutoInstallPackages && !remoteExtsByPkg.keys.allSatisfy({ knownInstalledPkgs.contains($0) })) ||
            !Set(meta.uninstalledExtensions.keys).isDisjoint(with: knownInstalledPkgs) ||
            !pendingPrefImports.isEmpty

        guard state != .notIncluded, (state == .ready || hasRepoDiff || hasExtDiff) else {
            return (await exportBackupDict(), warnings, saved)
        }

        do {
            try await ensureReady()
        } catch {
            warnings.append("擴充執行環境啟動失敗：\(error.localizedDescription)")
            return (await exportBackupDict(), warnings, saved)
        }

        // 4. Apply Repository Sync in JVM Host
        var currentRepos = (try? await client.repos()) ?? []
        var currentReposByKey: [String: ExtensionRepo] = [:]
        for r in currentRepos {
            if let k = Self.normalizeRepoBaseUrl(r.indexUrl)?.lowercased() {
                currentReposByKey[k] = r
            }
        }

        var reposModified = false
        for (key, spec) in remoteReposByKey {
            // Read after the list of the runtime: a removal is recorded before it is done.
            let current = loadMeta()
            let delTs = current.deletedRepos[key] ?? 0
            guard spec.updatedAtMs >= delTs else { continue }
            if current.deletedRepos[key] != nil { change { $0.deletedRepos.removeValue(forKey: key) } }
            let localTs = current.repoTimestamps[key] ?? 0
            if let existing = currentReposByKey[key] {
                if spec.updatedAtMs > localTs && existing.enabled != spec.enabled {
                    _ = try? await client.setRepoEnabled(existing.indexUrl, spec.enabled)
                    change { $0.repoTimestamps[key] = max($0.repoTimestamps[key] ?? 0, spec.updatedAtMs) }
                    reposModified = true
                }
            } else {
                await onProgress("正在新增同步儲存庫：\(spec.baseUrl)…")
                if let added = try? await client.addRepo(spec.indexUrl) {
                    if !spec.enabled {
                        _ = try? await client.setRepoEnabled(added.indexUrl, false)
                    }
                    change { $0.repoTimestamps[key] = max($0.repoTimestamps[key] ?? 0, spec.updatedAtMs) }
                    reposModified = true
                } else if let addedFallback = try? await client.addRepo(spec.baseUrl) {
                    if !spec.enabled {
                        _ = try? await client.setRepoEnabled(addedFallback.indexUrl, false)
                    }
                    change { $0.repoTimestamps[key] = max($0.repoTimestamps[key] ?? 0, spec.updatedAtMs) }
                    reposModified = true
                }
            }
        }

        // Remove locally present repos that were deleted more recently
        currentRepos = (try? await client.repos()) ?? currentRepos
        for r in currentRepos {
            guard let key = Self.normalizeRepoBaseUrl(r.indexUrl)?.lowercased() else { continue }
            let current = loadMeta()
            let delTs = current.deletedRepos[key] ?? 0
            let addTs = current.repoTimestamps[key] ?? 1
            // What the user removes meanwhile is left to the user's own removal.
            if delTs > addTs && delTs == meta.deletedRepos[key] {
                try? await client.removeRepo(r.indexUrl)
                change {
                    if $0.repoTimestamps[key] == current.repoTimestamps[key] { $0.repoTimestamps.removeValue(forKey: key) }
                }
                reposModified = true
            }
        }

        // 5. Apply Extension Uninstalls & Auto-Installs
        var liveInstalled = (try? await client.installedExtensions()) ?? []
        for ext in liveInstalled {
            let current = loadMeta()
            let uninstTs = current.uninstalledExtensions[ext.pkgName] ?? 0
            let instTs = current.installedMeta[ext.pkgName]?.updatedAtMs ?? 1
            let remoteTs = remoteExtsByPkg[ext.pkgName]?.updatedAtMs ?? 0
            if uninstTs > max(instTs, remoteTs) && uninstTs == meta.uninstalledExtensions[ext.pkgName] {
                try? await client.uninstall(ext.pkgName)
                try? FileManager.default.removeItem(at: extensionApksDir.appendingPathComponent("\(ext.pkgName).apk"))
                change {
                    if $0.installedMeta[ext.pkgName] == current.installedMeta[ext.pkgName] {
                        $0.installedMeta.removeValue(forKey: ext.pkgName)
                    }
                }
            }
        }

        liveInstalled = (try? await client.installedExtensions()) ?? []
        let installedMap = Dictionary(liveInstalled.map { ($0.pkgName, $0) }, uniquingKeysWith: { _, last in last })

        var missingSpecs: [DesiredExtSpec] = []
        for (pkg, spec) in remoteExtsByPkg {
            let uninstTs = loadMeta().uninstalledExtensions[pkg] ?? 0
            guard spec.updatedAtMs >= uninstTs else { continue }
            change {
                $0.uninstalledExtensions.removeValue(forKey: pkg)
                // Installed again meanwhile.
                if let time = $0.installedMeta[pkg]?.updatedAtMs, time > spec.updatedAtMs,
                   $0.installedMeta[pkg] != meta.installedMeta[pkg] { return }
                $0.installedMeta[pkg] = InstalledExtBackupRecord(
                    pkgName: pkg,
                    repoUrl: spec.repoUrl,
                    updatedAtMs: spec.updatedAtMs
                )
            }
            if let existing = installedMap[pkg] {
                if !existing.isTrusted,
                   let sig = existing.signatureHash,
                   (spec.isTrusted || meta.trustedSignatures.contains(sig.lowercased())) {
                    _ = try? await client.trust(existing.pkgName, versionCode: existing.versionCode, signatureHash: sig)
                }
            } else if allowAutoInstallPackages {
                missingSpecs.append(spec)
            }
        }

        if reposModified || !missingSpecs.isEmpty {
            await onProgress("正在重新整理擴充儲存庫索引…")
            _ = try? await client.refreshRepos()
        }

        if allowAutoInstallPackages && !missingSpecs.isEmpty {
            let allAvail = (try? await client.availableExtensions(includeNsfw: true)) ?? []
            let availByPkg = Dictionary(allAvail.map { ($0.pkgName, $0) }, uniquingKeysWith: { a, b in
                a.versionCode >= b.versionCode ? a : b
            })

            for missing in missingSpecs {
                await onProgress("正在安裝還原擴充套件：\(missing.name)…")
                // The user may have installed and uninstalled it while the others were being installed.
                guard (loadMeta().uninstalledExtensions[missing.pkgName] ?? 0) <= missing.updatedAtMs else { continue }
                recentFailedInstalls.removeValue(forKey: missing.pkgName)
                var restoredExt: InstalledExtension?

                if let offer = availByPkg[missing.pkgName] {
                    if (try? await client.install(offer.pkgName, repoIndexUrl: offer.repoIndexUrl)) != nil {
                        restoredExt = await waitForExtensionInstall(pkgName: missing.pkgName, timeoutSeconds: 45)
                    }
                }

                if restoredExt == nil {
                    if let fallbackURL = await downloadFallbackApk(missing.pkgName),
                       FileManager.default.fileExists(atPath: fallbackURL.path) {
                        let keptCopy = extensionApksDir.appendingPathComponent("\(missing.pkgName).apk")
                        try? FileManager.default.removeItem(at: keptCopy)
                        try? FileManager.default.copyItem(at: fallbackURL, to: keptCopy)
                        try? FileManager.default.removeItem(at: fallbackURL)

                        recentFailedInstalls.removeValue(forKey: missing.pkgName)
                        if (try? await client.installFile(keptCopy.path)) != nil {
                            restoredExt = await waitForExtensionInstall(pkgName: missing.pkgName, timeoutSeconds: 45)
                        }
                    }
                }

                if let ext = restoredExt {
                    if !ext.isTrusted,
                       let sig = ext.signatureHash,
                       (missing.isTrusted || meta.trustedSignatures.contains(sig.lowercased())) {
                        _ = try? await client.trust(ext.pkgName, versionCode: ext.versionCode, signatureHash: sig)
                    }
                } else {
                    warnings.append("擴充套件「\(missing.name)」暫時無法自動下載安裝")
                }
            }
        }

        // 6. Import Source Preferences into JVM Host
        if !pendingPrefImports.isEmpty {
            await writingPreferences {
                // What the user has changed since the merge above is newer than what the cloud had.
                let times = loadMeta().sourcePrefTimestamps
                let imports = pendingPrefImports.filter { times[$0.sourceKey] == meta.sourcePrefTimestamps[$0.sourceKey] }
                if !imports.isEmpty { _ = try? await client.importPreferences(imports) }
            }
        }

        await reload()
        return (await exportBackupDict(), warnings, saved)
    }

    private func waitForExtensionInstall(pkgName: String, timeoutSeconds: Double) async -> InstalledExtension? {
        let deadline = Date().addingTimeInterval(timeoutSeconds)
        while Date() < deadline {
            if recentFailedInstalls[pkgName] != nil {
                return nil
            }
            if let list = try? await client.installedExtensions(),
               let found = list.first(where: { $0.pkgName == pkgName }) {
                return found
            }
            try? await Task.sleep(nanoseconds: 400_000_000)
        }
        return (try? await client.installedExtensions())?.first(where: { $0.pkgName == pkgName })
    }

    private static func jsonValueToFoundation(_ val: JSONValue) -> Any? {
        switch val {
        case .null: return nil
        case let .bool(b): return b
        case let .number(d):
            if d.rounded() == d, abs(d) < 9.0e15 { return Int64(d) }
            return d
        case let .string(s): return s
        case let .array(arr): return arr.compactMap { jsonValueToFoundation($0) }
        case let .object(obj):
            var dict: [String: Any] = [:]
            for (k, v) in obj {
                if let converted = jsonValueToFoundation(v) {
                    dict[k] = converted
                }
            }
            return dict
        }
    }

    private static func foundationToJsonValue(_ raw: Any) -> JSONValue? {
        if let b = raw as? Bool { return .bool(b) }
        if let s = raw as? String { return .string(s) }
        if let n = raw as? NSNumber {
            if CFGetTypeID(n) == CFBooleanGetTypeID() {
                return .bool(n.boolValue)
            }
            return .number(n.doubleValue)
        }
        if let arr = raw as? [Any] {
            return .array(arr.compactMap { foundationToJsonValue($0) })
        }
        return nil
    }

    // MARK: - Helpers

    private static func loadCachedSources() -> [ExtensionSource] {
        guard let data = UserDefaults.standard.data(forKey: sourcesDefaultsKey) else { return [] }
        return (try? JSONDecoder().decode([ExtensionSource].self, from: data)) ?? []
    }

    private static func saveCachedSources(_ sources: [ExtensionSource]) {
        UserDefaults.standard.set(try? JSONEncoder().encode(sources), forKey: sourcesDefaultsKey)
    }

    static func languageDisplayName(_ lang: String) -> String {
        let trimmed = lang.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty || trimmed.caseInsensitiveCompare("all") == .orderedSame {
            return "多語言 (All)"
        }
        let zhLocale = Locale(identifier: "zh-Hant-TW")
        if let localized = zhLocale.localizedString(forIdentifier: trimmed), !localized.isEmpty {
            return "\(localized) (\(trimmed.uppercased()))"
        }
        return trimmed.uppercased()
    }

    static func describe(_ error: Error) -> String {
        if let hostError = error as? HostError {
            switch hostError.code {
            case "UNTRUSTED":
                return "此擴充套件尚未信任，請先於「擴充套件」分頁確認簽章並信任。"
            case "UNSUPPORTED_LIB":
                return "此擴充套件的介面版本不相容（支援 1.3～1.6）。"
            case "CLOUDFLARE":
                return "來源網站需要瀏覽器驗證或登入，請點擊「開啟網站瀏覽器」完成載入。"
            case "NETWORK", "TIMEOUT", "HTTP":
                return "網路連線錯誤：\(hostError.message)"
            default:
                return hostError.message.isEmpty ? hostError.code : hostError.message
            }
        }
        return error.localizedDescription
    }
}
