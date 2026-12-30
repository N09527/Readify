import XCTest
@testable import Readify

/// Removing a repository or an extension, and what the next sync makes of it.
/// `FakeHost` stands in for the embedded Java runtime, which test builds do not contain. How the real one removes
/// things is not tested here.
@MainActor
final class ExtensionRemovalTests: XCTestCase {
    private enum Item: CaseIterable { case repo, ext }

    private let repository = AppRepository.shared
    private let sourcesKey = "readify_extension_sources_cache"
    private var configBefore = CloudSyncConfig()
    private var sourcesBefore: Data?
    private var folder = URL(fileURLWithPath: "/")
    private var host: FakeHost!
    private var model: ExtensionsModel!
    private var cloud: [String: Any] = [:]

    private var metaURL: URL { folder.appendingPathComponent("extension_backup_meta.json") }
    private var packageURL: URL { folder.appendingPathComponent("extension_apks/\(FakeHost.pkgName).apk") }

    override func setUp() async throws {
        configBefore = repository.loadCloudSyncConfig()
        sourcesBefore = UserDefaults.standard.data(forKey: sourcesKey)
    }

    override func tearDown() async throws {
        discardFolder()
        repository.saveCloudSyncConfig(configBefore)
        UserDefaults.standard.set(sourcesBefore, forKey: sourcesKey)
    }

    // MARK: - One device, one cloud

    private func discardFolder() {
        guard folder.path != "/" else { return }
        FakeHost.setBlocked(metaURL, false)
        try? FileManager.default.removeItem(at: folder)
    }

    /// A repository and an extension from it, both also in the cloud.
    private func syncedExtensions(hasCloud: Bool = true) async throws {
        discardFolder()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        host = FakeHost(metaURL: metaURL)
        model = ExtensionsModel(support: folder, host: host)
        var config = CloudSyncConfig()
        config.autoSyncOnBookOpenClose = false
        if hasCloud { config.webDav.serverUrl = "https://dav.example.com" }
        repository.saveCloudSyncConfig(config)
        await model.reload()
        try Data("package".utf8).write(to: packageURL)
        cloud = await model.exportBackupDict()
        XCTAssertEqual((cloud["repos"] as? [Any])?.count, 1)
        XCTAssertEqual((cloud["installedExtensions"] as? [Any])?.count, 1)
        XCTAssertNil(model.message)
    }

    private func remove(_ item: Item) async throws {
        switch item {
        case .repo: await model.removeRepo(try XCTUnwrap(model.repos.first))
        case .ext: await model.uninstall(try XCTUnwrap(model.installed.first))
        }
    }

    private func sync() async {
        let result = await model.mergeAndApplySyncedExtensionsDict(
            remoteObj: cloud,
            allowAutoInstallPackages: true,
            downloadFallbackApk: { _ in nil },
            onProgress: { _ in }
        )
        cloud = result.backup
        XCTAssertEqual(result.warnings, [])
        if case let .failure(error) = result.saved { XCTFail("\(error)") }
    }

    /// Whether the runtime has the item. The screen has to agree.
    private func isPresent(_ item: Item, line: UInt = #line) async -> Bool {
        let inHost: Bool
        let onScreen: Bool
        switch item {
        case .repo: (inHost, onScreen) = (await host.hasRepo, !model.repos.isEmpty)
        case .ext: (inHost, onScreen) = (await host.hasExtension, !model.installed.isEmpty)
        }
        XCTAssertEqual(onScreen, inHost, "\(item) on screen", line: line)
        return inHost
    }

    private func isRecorded(_ item: Item) throws -> Bool {
        try Self.isRecorded(item, in: Data(contentsOf: metaURL))
    }

    private static func isRecorded(_ item: Item, in meta: Data) throws -> Bool {
        let meta = try XCTUnwrap(JSONSerialization.jsonObject(with: meta) as? [String: Any])
        let records = meta[item == .repo ? "deletedRepos" : "uninstalledExtensions"] as? [String: Any]
        return records?.isEmpty == false
    }

    // MARK: - Tests

    func testARemovalIsRecordedFirstAndNoSyncUndoesIt() async throws {
        for item in Item.allCases {
            try await syncedExtensions()
            try await remove(item)
            let metaAtRemoval = await host.metaAtRemoval
            XCTAssertTrue(try Self.isRecorded(item, in: XCTUnwrap(metaAtRemoval)), "\(item) was removed before it was recorded")
            XCTAssertNil(model.message, "\(item)")
            for round in 1...2 {
                let isThere = await isPresent(item)
                XCTAssertFalse(isThere, "\(item), round \(round)")
                await sync()
            }
            if item == .ext { XCTAssertFalse(FileManager.default.fileExists(atPath: packageURL.path)) }
        }
    }

    func testNothingIsRemovedIfTheRemovalCannotBeRecorded() async throws {
        for item in Item.allCases {
            try await syncedExtensions()
            FakeHost.setBlocked(metaURL, true)
            try await remove(item)
            FakeHost.setBlocked(metaURL, false)

            let removals = await host.removals
            XCTAssertEqual(removals, [], "\(item)")
            XCTAssertTrue(model.message?.contains("刪除紀錄沒有存到，請確認儲存空間後再試一次") == true, "\(item): \(model.message ?? "no message")")
            XCTAssertTrue(FileManager.default.fileExists(atPath: packageURL.path), "\(item)")
            await sync()
            var isThere = await isPresent(item)
            XCTAssertTrue(isThere, "\(item)")
            let additions = await host.additions
            XCTAssertEqual(additions, [], "\(item) was brought back by the sync")

            try await remove(item)
            await sync()
            isThere = await isPresent(item)
            XCTAssertFalse(isThere, "\(item) can be removed once there is room")
        }
    }

    func testACloudThatIsNotSelectedAlsoNeedsTheRecord() async throws {
        for item in Item.allCases {
            try await syncedExtensions(hasCloud: false)
            var config = repository.loadCloudSyncConfig()
            config.googleDrive.refreshToken = "test"
            XCTAssertFalse(config.isActiveProviderConfigured)
            repository.saveCloudSyncConfig(config)
            FakeHost.setBlocked(metaURL, true)
            try await remove(item)
            FakeHost.setBlocked(metaURL, false)
            let isThere = await isPresent(item)
            XCTAssertTrue(isThere, "\(item)")
        }
    }

    /// No sync can bring it back, and removing things may be what makes room.
    func testWithoutACloudTheRemovalDoesNotNeedTheRecord() async throws {
        for item in Item.allCases {
            for removalMakesRoom in [false, true] {
                let label = "\(item), removal makes room: \(removalMakesRoom)"
                try await syncedExtensions(hasCloud: false)
                FakeHost.setBlocked(metaURL, true)
                if removalMakesRoom { await host.onRemoval { FakeHost.setBlocked($0, false) } }
                try await remove(item)
                let isThere = await isPresent(item)
                XCTAssertFalse(isThere, label)
                XCTAssertNil(model.message, label)
                XCTAssertEqual(try isRecorded(item), removalMakesRoom, label)
            }
        }
    }

    /// Otherwise the next sync would remove, on every device, what this one said it could not remove.
    func testARemovalThatFailsLeavesNoRecord() async throws {
        for item in Item.allCases {
            try await syncedExtensions()
            await host.failRemovals()
            try await remove(item)
            XCTAssertEqual(model.message, "執行環境無法移除", "\(item)")
            XCTAssertFalse(try isRecorded(item), "\(item)")
            XCTAssertTrue(FileManager.default.fileExists(atPath: packageURL.path), "\(item)")
            await sync()
            let isThere = await isPresent(item)
            XCTAssertTrue(isThere, "\(item)")
        }
    }

    /// The same is left behind when the app is closed between the two steps.
    func testARemovalThatIsOnlyRecordedIsCompletedByTheNextSync() async throws {
        for item in Item.allCases {
            try await syncedExtensions()
            await host.failRemovals()
            await host.onRemoval { FakeHost.setBlocked($0, true) }
            try await remove(item)
            FakeHost.setBlocked(metaURL, false)
            var isThere = await isPresent(item)
            XCTAssertTrue(isThere, "\(item)")
            XCTAssertTrue(try isRecorded(item), "\(item)")

            await host.failRemovals(false)
            await host.onRemoval { _ in }
            await sync()
            isThere = await isPresent(item)
            XCTAssertFalse(isThere, "\(item)")
        }
    }
}

/// Holds one repository and one extension, and answers like the embedded runtime does.
private actor FakeHost: ExtensionTransport {
    static let pkgName = "test.extension"
    private static let indexUrl = "https://repo.example.com/index.min.json"

    private let metaURL: URL
    private(set) var hasRepo = true
    private(set) var hasExtension = true
    private(set) var removals: [String] = []
    private(set) var additions: [String] = []
    /// The saved records at the moment something is removed.
    private(set) var metaAtRemoval: Data?
    private var failsRemovals = false
    private var removalHook: @Sendable (URL) -> Void = { _ in }

    init(metaURL: URL) { self.metaURL = metaURL }

    func failRemovals(_ fails: Bool = true) { failsRemovals = fails }
    func onRemoval(_ hook: @escaping @Sendable (URL) -> Void) { removalHook = hook }

    /// A blocked file can be read but not replaced.
    nonisolated static func setBlocked(_ url: URL, _ isBlocked: Bool) {
        try? FileManager.default.setAttributes([.immutable: isBlocked], ofItemAtPath: url.path)
        guard isBlocked, let content = try? Data(contentsOf: url) else { return }
        XCTAssertThrowsError(try content.write(to: url, options: .atomic), "not blocked")
    }

    func send(method: String, params: Data) async throws -> Data {
        func reply(_ result: Any) throws -> Data { try JSONSerialization.data(withJSONObject: ["result": result]) }
        switch method {
        case "repo.list":
            return try reply((hasRepo ? [repo] : []) as [[String: Any]])
        case "ext.listInstalled":
            return try reply((hasExtension ? [installed] : []) as [[String: Any]])
        case "ext.listAvailable":
            return try reply((hasRepo ? [available] : []) as [[String: Any]])
        case "source.list":
            return try reply([Any]())
        case "repo.refresh":
            let repos: [[String: Any]] = hasRepo ? [repo] : []
            return try reply(["repos": repos, "extensionCount": 1, "failedRepos": [String]()] as [String: Any])
        case "repo.remove", "ext.uninstall":
            removals.append(method)
            metaAtRemoval = try? Data(contentsOf: metaURL)
            removalHook(metaURL)
            if failsRemovals {
                return try JSONSerialization.data(withJSONObject: ["error": ["code": "INTERNAL", "message": "執行環境無法移除"]])
            }
            if method == "repo.remove" { hasRepo = false } else { hasExtension = false }
            return try reply([String: Any]())
        case "repo.add":
            additions.append(method)
            hasRepo = true
            return try reply(repo)
        case "ext.install":
            additions.append(method)
            hasExtension = true
            return try reply(["jobId": "1"])
        default:
            XCTFail("unexpected call: \(method)")
            throw HostError(code: "UNSUPPORTED", message: method)
        }
    }

    private var repo: [String: Any] { ["indexUrl": Self.indexUrl, "name": "測試儲存庫"] }

    private var installed: [String: Any] {
        [
            "pkgName": Self.pkgName, "name": "測試擴充", "versionName": "1.0", "versionCode": 1, "libVersion": "1.5",
            "lang": "zh", "contentWarning": "SAFE", "repoIndexUrl": Self.indexUrl, "signatureHash": "abc",
            "isTrusted": true, "hasUpdate": false, "isObsolete": false, "sources": [Any](),
        ]
    }

    private var available: [String: Any] {
        [
            "pkgName": Self.pkgName, "name": "測試擴充", "versionName": "1.0", "versionCode": 1, "libVersion": "1.5",
            "lang": "zh", "contentWarning": "SAFE", "repoIndexUrl": Self.indexUrl,
            "apkUrl": "https://repo.example.com/a.apk", "iconUrl": "", "sources": [Any](),
        ]
    }
}
