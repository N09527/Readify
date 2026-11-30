import Foundation
import SwiftUI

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
    private var observer: NSObjectProtocol?

    private init() {
        state = ExtensionRuntime.shared.isIncluded ? .idle : .notIncluded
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

    private var client: ExtensionHostClient { runtime.client }

    func setShowNsfw(_ enabled: Bool) {
        showNsfw = enabled
        UserDefaults.standard.set(enabled, forKey: Self.showNsfwDefaultsKey)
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
            repos = try await client.repos()
            installed = try await client.installedExtensions().sorted {
                $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending
            }
            available = try await client.availableExtensions(includeNsfw: true)
            sources = try await client.sources().sorted {
                $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending
            }
            Self.saveCachedSources(sources)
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
            _ = try await client.addRepo(address)
            _ = try await client.refreshRepos()
            await reload()
            return true
        } catch {
            message = Self.describe(error)
            return false
        }
    }

    func removeRepo(_ repo: ExtensionRepo) async {
        await perform { try await self.client.removeRepo(repo.indexUrl) }
    }

    func setRepoEnabled(_ repo: ExtensionRepo, _ enabled: Bool) async {
        await perform { _ = try await self.client.setRepoEnabled(repo.indexUrl, enabled) }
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
            busy = true
            defer { busy = false }
            try await ensureReady()
            _ = try await client.installFile(dst.path)
            message = "正在安裝匯入的擴充套件「\(pickedURL.lastPathComponent)」…"
        } catch {
            message = "匯入擴充檔案失敗：\(Self.describe(error))"
        }
    }

    func update(_ ext: InstalledExtension) async {
        progress[ext.pkgName] = ExtensionProgress(jobId: "", pkgName: ext.pkgName, phase: .queued)
        do {
            try await ensureReady()
            _ = try await client.update(ext.pkgName)
        } catch {
            progress[ext.pkgName] = nil
            message = Self.describe(error)
        }
    }

    func uninstall(_ ext: InstalledExtension) async {
        await perform { try await self.client.uninstall(ext.pkgName) }
    }

    func trust(_ ext: InstalledExtension) async {
        guard let signature = ext.signatureHash else { return }
        await perform {
            _ = try await self.client.trust(ext.pkgName, versionCode: ext.versionCode, signatureHash: signature)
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
                    message = update.error.map { Self.describe($0) } ?? "擴充套件安裝失敗"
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
