import XCTest
@testable import Readify

/// Removing a repository or an extension, and what the next sync makes of it. Also changing something while a sync, or
/// the restore of a local backup, is running.
/// `FakeHost` stands in for the embedded Java runtime, which test builds do not contain. How the real one removes
/// things is not tested here.
@MainActor
final class ExtensionRemovalTests: XCTestCase {
    private enum Item: CaseIterable { case repo, ext }
    /// Both merge the records of this device with others: those in the cloud, or those in a backup file.
    private enum Route: CaseIterable { case sync, restore }

    private let repository = AppRepository.shared
    private let sourcesKey = "readify_extension_sources_cache"
    private var configBefore = CloudSyncConfig()
    private var sourcesBefore: Data?
    private var settingsBefore = ReaderSettings()
    private var folder = URL(fileURLWithPath: "/")
    private var host: FakeHost!
    private var model: ExtensionsModel!
    private var cloud: [String: Any] = [:]
    private var route = Route.sync
    private var hasChangedPreference = false

    private var backupURL: URL { folder.appendingPathComponent("backup.zip") }
    private var metaURL: URL { folder.appendingPathComponent("extension_backup_meta.json") }
    private var packageURL: URL { folder.appendingPathComponent("extension_apks/\(FakeHost.pkgName).apk") }

    override func setUp() async throws {
        configBefore = repository.loadCloudSyncConfig()
        sourcesBefore = UserDefaults.standard.data(forKey: sourcesKey)
        settingsBefore = repository.loadSettings()
    }

    override func tearDown() async throws {
        discardFolder()
        repository.saveCloudSyncConfig(configBefore)
        repository.saveSettings(settingsBefore)
        try? FileManager.default.removeItem(at: repository.appSupportDir.appendingPathComponent("device_settings_profiles.json"))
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

    /// The same, also in a backup file if that is what `route` needs.
    private func syncedExtensions(_ route: Route) async throws {
        try await syncedExtensions()
        self.route = route
        try await exportBackup()
    }

    private func exportBackup() async throws {
        guard route == .restore else { return }
        try? FileManager.default.removeItem(at: backupURL)
        let backup = try await CloudSyncManager(repository: repository, extensions: model)
            .exportLocalBackupZip(includeBookFiles: false, onProgress: { _ in }).0
        try FileManager.default.moveItem(at: backup, to: backupURL)
    }

    /// One sync, or one restore of the backup.
    private func merge() async throws {
        guard route == .restore else { return await sync() }
        let summary = try await CloudSyncManager(repository: repository, extensions: model)
            .importLocalBackupURL(backupURL, onProgress: { _ in })
        XCTAssertTrue(summary.hasPrefix("備份還原完成"), summary)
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

    private func isInRuntime(_ item: Item) async -> Bool {
        item == .repo ? await host.hasRepo : await host.hasExtension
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

    private func isInCloud(_ item: Item) -> Bool {
        (cloud[item == .repo ? "repos" : "installedExtensions"] as? [Any])?.isEmpty == false
    }

    private func isRecorded(_ item: Item) throws -> Bool {
        try Self.isRecorded(item, in: Data(contentsOf: metaURL))
    }

    private static func isRecorded(_ item: Item, in meta: Data) throws -> Bool {
        let meta = try XCTUnwrap(JSONSerialization.jsonObject(with: meta) as? [String: Any])
        let records = meta[item == .repo ? "deletedRepos" : "uninstalledExtensions"] as? [String: Any]
        return records?.isEmpty == false
    }

    /// When this device says the item was added.
    private func timeAdded(_ item: Item) throws -> Int64 {
        let meta = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: metaURL)) as? [String: Any])
        let records = try XCTUnwrap(meta[item == .repo ? "repoTimestamps" : "installedMeta"] as? [String: Any])
        let record = records.values.first
        return ((record as? [String: Any])?["updatedAtMs"] as? NSNumber ?? record as? NSNumber)?.int64Value ?? 0
    }

    /// One sync or restore during which the user does `change`, just before or after the runtime answers its call
    /// number `call`.
    private func merges(_ moment: Moment, during change: @escaping @MainActor () async throws -> Void) async throws {
        await host.interrupt(at: moment) { do { try await change() } catch { XCTFail("\(moment): \(error)") } }
        try await merge()
        let isInterrupted = await host.isInterrupted
        XCTAssertTrue(isInterrupted, "\(moment)")
    }

    /// Another device with the same repository and extension, and its own runtime and records.
    private func useAnotherDevice() async {
        let support = folder.appendingPathComponent("another", isDirectory: true)
        host = FakeHost(metaURL: support.appendingPathComponent("extension_backup_meta.json"))
        model = ExtensionsModel(support: support, host: host)
        await model.reload()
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

    // MARK: - Changes during a sync or a restore

    /// What a merge with nothing to do asks the runtime. After the fourth call it only looks at the result.
    private static let calls = [
        "repo.list", "repo.list", "ext.listInstalled", "ext.listInstalled",
        "repo.list", "ext.listInstalled", "ext.listAvailable", "source.list",
        "repo.list", "ext.listInstalled", "source.list",
    ]
    private static let moments = calls.indices.flatMap { [Moment(call: $0, isAnswered: false), Moment(call: $0, isAnswered: true)] }

    func testTheCallsOfAMerge() async throws {
        for route in Route.allCases {
            try await syncedExtensions(route)
            await host.forgetCalls()
            try await merge()
            let calls = await host.calls
            XCTAssertEqual(calls, Self.calls, "\(route)")
        }
    }

    private func assertStaysRemoved(_ item: Item, _ label: String) async throws {
        // The screen and the cloud may still show the item, if the merge had just asked for the list.
        let isInRuntime = await isInRuntime(item)
        XCTAssertFalse(isInRuntime, label)
        XCTAssertTrue(try isRecorded(item), label)
        XCTAssertNil(model.message, label)
        for round in 1...2 {
            try await merge()
            let isThere = await isPresent(item)
            XCTAssertFalse(isThere, "\(label), round \(round)")
            XCTAssertTrue(try isRecorded(item), "\(label), round \(round)")
            if route == .sync { XCTAssertFalse(isInCloud(item), "\(label), round \(round)") }
        }
        let (removals, additions) = (await host.removals, await host.additions)
        XCTAssertEqual(removals.count, 1, label)
        XCTAssertEqual(additions, [], label)
    }

    func testWhatIsRemovedDuringAMergeStaysRemoved() async throws {
        for route in Route.allCases {
            for item in Item.allCases {
                for moment in Self.moments {
                    try await syncedExtensions(route)
                    try await merges(moment) { try await self.remove(item) }
                    try await assertStaysRemoved(item, "\(route), \(item), \(moment)")
                }
            }
        }
    }

    /// The runtime fails to uninstall what is already gone, and a removal that fails is no longer recorded. So a merge
    /// must not do it first.
    func testARemovalThatOutlastsAMergeStaysRecorded() async throws {
        for route in Route.allCases {
            for item in Item.allCases {
                for moment in Self.moments {
                    try await syncedExtensions(route)
                    await host.holdRemoval()
                    var removal: Task<Void, Error>?
                    try await merges(moment) {
                        removal = Task { try await self.remove(item) }
                        while await !self.host.isHoldingRemoval { await Task.yield() }
                    }
                    await host.releaseRemoval()
                    try await removal?.value
                    try await assertStaysRemoved(item, "\(route), \(item), \(moment)")
                }
            }
        }
    }

    /// The merge finds a removal that is recorded but not done, and does it. The user's own removal then finds nothing
    /// left to remove, which must not undo the record.
    func testAMergeThatStartsDuringARemovalDoesNotUndoIt() async throws {
        for route in Route.allCases {
            for item in Item.allCases {
                let label = "\(route), \(item)"
                try await syncedExtensions(route)
                await host.holdRemoval()
                let removal = Task { try await self.remove(item) }
                while await !host.isHoldingRemoval { await Task.yield() }
                XCTAssertTrue(try isRecorded(item), label)
                try await merge()
                await host.releaseRemoval()
                try await removal.value

                XCTAssertNil(model.message, label)
                XCTAssertTrue(try isRecorded(item), label)
                if item == .ext { XCTAssertFalse(FileManager.default.fileExists(atPath: packageURL.path), label) }
                for round in 0...2 {
                    if round > 0 { try await merge() }
                    let isThere = await isPresent(item)
                    XCTAssertFalse(isThere, "\(label), round \(round)")
                    if route == .sync { XCTAssertFalse(isInCloud(item), "\(label), round \(round)") }
                }
                let additions = await host.additions
                XCTAssertEqual(additions, [], label)
            }
        }
    }

    /// Even if a sync does not add the item back itself, another device that still has it must not either.
    func testAnotherDeviceAlsoRemovesWhatIsRemovedDuringASync() async throws {
        for item in Item.allCases {
            for isDuringSync in [false, true] {
                let label = "\(item), during a sync: \(isDuringSync)"
                try await syncedExtensions(.sync)
                if isDuringSync {
                    try await merges(Moment(call: 3, isAnswered: true)) { try await self.remove(item) }
                } else {
                    try await remove(item)
                    await sync()
                }
                var isThere = await isPresent(item)
                XCTAssertFalse(isThere, label)

                let (thisHost, thisModel) = (host, model)
                await useAnotherDevice()
                await sync()
                isThere = await isPresent(item)
                XCTAssertFalse(isThere, "\(label), on the other device")

                (host, model) = (thisHost, thisModel)
                await sync()
                isThere = await isPresent(item)
                XCTAssertFalse(isThere, "\(label), back on this device")
            }
        }
    }

    func testWhatIsAddedAgainDuringAMergeStays() async throws {
        for route in Route.allCases {
            for item in Item.allCases {
                for moment in Self.moments {
                    let label = "\(route), \(item), \(moment)"
                    try await syncedExtensions(route)
                    let offer = try XCTUnwrap(model.available.first)
                    try await remove(item)
                    try await merge()
                    let start = BookItem.nowMs()
                    try await merges(moment) {
                        switch item {
                        case .repo:
                            let isAdded = await self.model.addRepo("https://repo.example.com")
                            XCTAssertTrue(isAdded, label)
                        case .ext:
                            await self.model.install(offer)
                            await self.model.reload()
                        }
                    }
                    let isInRuntime = await isInRuntime(item)
                    XCTAssertTrue(isInRuntime, label)
                    XCTAssertFalse(try isRecorded(item), label)
                    // Otherwise a device that has seen the removal would take it for the later of the two.
                    XCTAssertGreaterThanOrEqual(try timeAdded(item), start, label)
                    for round in 1...2 {
                        try await merge()
                        let isThere = await isPresent(item)
                        XCTAssertTrue(isThere, "\(label), round \(round)")
                        if route == .sync { XCTAssertTrue(isInCloud(item), "\(label), round \(round)") }
                    }
                }
            }
        }
    }

    /// Installing one extension can take a minute, and the others wait for it.
    func testAnExtensionUninstalledWhileItWaitsToBeInstalledIsNotInstalled() async throws {
        for route in Route.allCases {
            // Between them, the merge refreshes the repositories and asks what they offer.
            for moment in [Moment(call: 4, isAnswered: false), Moment(call: 5, isAnswered: true)] {
                let label = "\(route), \(moment)"
                try await syncedExtensions(route)
                await host.loseExtension()
                await model.reload()
                let offer = try XCTUnwrap(model.available.first)
                try await merges(moment) {
                    await self.model.install(offer)
                    await self.model.reload()
                    try await self.remove(.ext)
                }
                let isThere = await isPresent(.ext)
                XCTAssertFalse(isThere, label)
                XCTAssertTrue(try isRecorded(.ext), label)
                let additions = await host.additions
                XCTAssertEqual(additions, ["ext.install"], "\(label): only the user installed it")
            }
        }
    }

    func testASourcePinnedOrUnpinnedDuringAMergeStaysSo() async throws {
        for route in Route.allCases {
            for wasPinned in [false, true] {
                for moment in Self.moments {
                    let label = "\(route), \(moment), was pinned: \(wasPinned)"
                    try await syncedExtensions(route)
                    if wasPinned {
                        try model.togglePinSource("1").get()
                        try await merge()
                        // The later change wins, so the two must not have the same time.
                        try await Task.sleep(nanoseconds: 2_000_000)
                    }
                    let expected: Set<String> = wasPinned ? [] : ["1"]
                    try await merges(moment) { try self.model.togglePinSource("1").get() }
                    XCTAssertEqual(model.pinnedSourceIds, expected, label)
                    try await merge()
                    XCTAssertEqual(model.pinnedSourceIds, expected, "\(label), after another one")
                    guard route == .sync else { continue }
                    let browse = try XCTUnwrap(cloud["sourceBrowse"] as? [String: Any])
                    let pinned = try XCTUnwrap(browse["pinnedSources"] as? [String: Any])
                    XCTAssertEqual(Set(pinned.keys), expected, "\(label), in the cloud")
                }
            }
        }
    }

    // MARK: - Source preferences

    /// What a merge asks the runtime if only a preference is newer in the cloud.
    private static let preferenceCalls = [
        "repo.list", "repo.list", "ext.listInstalled", "ext.listInstalled", "prefs.importAll",
        "repo.list", "ext.listInstalled", "ext.listAvailable", "source.list",
        "repo.list", "ext.listInstalled", "source.list", "source.preferences",
    ]

    /// The cloud, or the backup, has a preference that another device changed. This device has not merged it yet.
    private func preferenceChangedElsewhere(_ route: Route) async throws {
        try await syncedExtensions(route)
        await host.addPreference("default")
        _ = try await model.setSourcePreference("1", index: 0, key: "server", value: .string("theirs"))
        cloud = await model.exportBackupDict()
        try await exportBackup()
        await useAnotherDevice()
        await host.addPreference("default")
        // The later change wins, so the two must not have the same time.
        try await Task.sleep(nanoseconds: 2_000_000)
    }

    /// The user changes the preference. Does not wait long for the answer, because that may have to wait for the merge.
    private func startChangingPreference() async throws -> Task<Void, Error> {
        hasChangedPreference = false
        let change = Task {
            _ = try await self.model.setSourcePreference("1", index: 0, key: "server", value: .string("mine"))
            self.hasChangedPreference = true
        }
        for _ in 0..<50 where !hasChangedPreference { try await Task.sleep(nanoseconds: 1_000_000) }
        return change
    }

    private func preferenceInCloud() throws -> (value: String?, time: Int64) {
        let browse = try XCTUnwrap(cloud["sourceBrowse"] as? [String: Any])
        let sources = try XCTUnwrap(browse["sourcePreferences"] as? [String: Any])
        let source = try XCTUnwrap(sources["source_1"] as? [String: Any])
        let entries = try XCTUnwrap(source["entries"] as? [[String: Any]])
        return (entries.first?["value"] as? String, (source["updatedAtMs"] as? NSNumber)?.int64Value ?? 0)
    }

    private func assertKeepsOwnPreference(since start: Int64, _ label: String) async throws {
        XCTAssertNil(model.message, label)
        for round in 0...2 {
            if round > 0 { try await merge() }
            let preference = await host.preference
            XCTAssertEqual(preference, "mine", "\(label), round \(round)")
            guard route == .sync else { continue }
            let (value, time) = try preferenceInCloud()
            // The first merge may have ended too early to send the change. But then it must not claim to have it: a device
            // that has seen that time takes nothing else with the same time.
            if round > 0 || time >= start {
                XCTAssertEqual(value, "mine", "\(label), in the cloud, round \(round)")
                XCTAssertGreaterThanOrEqual(time, start, "\(label), in the cloud, round \(round)")
            }
        }
    }

    func testANewerPreferenceIsMerged() async throws {
        for route in Route.allCases {
            try await preferenceChangedElsewhere(route)
            await host.forgetCalls()
            try await merge()
            let calls = await host.calls
            XCTAssertEqual(calls, Self.preferenceCalls, "\(route)")
            let preference = await host.preference
            XCTAssertEqual(preference, "theirs", "\(route)")
        }
    }

    func testAPreferenceChangedDuringAMergeStaysSo() async throws {
        for route in Route.allCases {
            for call in Self.preferenceCalls.indices {
                for isAnswered in [false, true] {
                    let moment = Moment(call: call, isAnswered: isAnswered)
                    try await preferenceChangedElsewhere(route)
                    let start = BookItem.nowMs()
                    var change: Task<Void, Error>?
                    try await merges(moment) { change = try await self.startChangingPreference() }
                    try await change?.value
                    try await assertKeepsOwnPreference(since: start, "\(route), \(moment)")
                }
            }
        }
    }

    /// The runtime saves the change at once, but loads the source again before it answers.
    func testAPreferenceWhoseChangeIsAnsweredLateStaysSo() async throws {
        for route in Route.allCases {
            try await preferenceChangedElsewhere(route)
            let start = BookItem.nowMs()
            await host.answerNextChangeLate()
            let change = Task {
                _ = try await self.model.setSourcePreference("1", index: 0, key: "server", value: .string("mine"))
            }
            while await host.preference != "mine" { await Task.yield() }
            try await merge()
            try await change.value
            try await assertKeepsOwnPreference(since: start, "\(route)")
        }
    }
}

/// Just before or after the runtime answers a call. Calls are counted from 0.
private struct Moment: CustomStringConvertible {
    let call: Int
    let isAnswered: Bool
    var description: String { "\(isAnswered ? "after" : "before") call \(call)" }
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

    private(set) var calls: [String] = []
    private var interruption: (moment: Moment, action: @MainActor () async -> Void)?
    private(set) var isInterrupted = false

    private var holdsNextRemoval = false
    private var heldRemoval: CheckedContinuation<Void, Never>?
    var isHoldingRemoval: Bool { heldRemoval != nil }

    /// The value of the only preference of the only source. Without one, the runtime lists no source.
    private(set) var preference: String?
    private var answersNextChangeLate = false

    init(metaURL: URL) { self.metaURL = metaURL }

    func forgetCalls() { calls = [] }

    /// Runs `action` once, at `moment` counted from now. What it asks the runtime itself is answered meanwhile.
    func interrupt(at moment: Moment, _ action: @escaping @MainActor () async -> Void) {
        forgetCalls()
        isInterrupted = false
        interruption = (moment, action)
    }

    private func interruptIfDue(_ call: Int, isAnswered: Bool) async {
        guard let (moment, action) = interruption, moment.call == call, moment.isAnswered == isAnswered else { return }
        interruption = nil
        await action()
        isInterrupted = true
    }

    func failRemovals(_ fails: Bool = true) { failsRemovals = fails }
    func loseExtension() { hasExtension = false }

    /// The next removal waits until it is released.
    func holdRemoval() { holdsNextRemoval = true }
    func releaseRemoval() {
        heldRemoval?.resume()
        heldRemoval = nil
    }

    func addPreference(_ value: String) { preference = value }

    /// The next change of the preference is answered after a merge had the time to import others.
    func answerNextChangeLate() { answersNextChangeLate = true }

    func onRemoval(_ hook: @escaping @Sendable (URL) -> Void) { removalHook = hook }

    /// A blocked file can be read but not replaced.
    nonisolated static func setBlocked(_ url: URL, _ isBlocked: Bool) {
        try? FileManager.default.setAttributes([.immutable: isBlocked], ofItemAtPath: url.path)
        guard isBlocked, let content = try? Data(contentsOf: url) else { return }
        XCTAssertThrowsError(try content.write(to: url, options: .atomic), "not blocked")
    }

    func send(method: String, params: Data) async throws -> Data {
        let call = calls.count
        calls.append(method)
        await interruptIfDue(call, isAnswered: false)
        if holdsNextRemoval, method == "repo.remove" || method == "ext.uninstall" {
            holdsNextRemoval = false
            await withCheckedContinuation { heldRemoval = $0 }
        }
        if method == "source.setPreference", answersNextChangeLate {
            answersNextChangeLate = false
            _ = try answer(method, params)
            for _ in 0..<300 where !calls.contains("prefs.importAll") { try await Task.sleep(nanoseconds: 1_000_000) }
            return try reply(["accepted": true, "preferences": preferences] as [String: Any])
        }
        let answer = try answer(method, params)
        await interruptIfDue(call, isAnswered: true)
        return answer
    }

    private func reply(_ result: Any) throws -> Data { try JSONSerialization.data(withJSONObject: ["result": result]) }

    private func answer(_ method: String, _ params: Data) throws -> Data {
        switch method {
        case "repo.list":
            return try reply((hasRepo ? [repo] : []) as [[String: Any]])
        case "ext.listInstalled":
            return try reply((hasExtension ? [installed] : []) as [[String: Any]])
        case "ext.listAvailable":
            return try reply((hasRepo ? [available] : []) as [[String: Any]])
        case "source.list":
            return try reply((preference != nil ? [source] : []) as [[String: Any]])
        case "source.preferences":
            return try reply(preferences)
        case "source.setPreference":
            let params = try XCTUnwrap(JSONSerialization.jsonObject(with: params) as? [String: Any])
            preference = try XCTUnwrap(params["value"] as? String)
            return try reply(["accepted": true, "preferences": preferences] as [String: Any])
        case "prefs.importAll":
            let params = try JSONDecoder().decode(ExtensionHostClient.PreferencesImportParams.self, from: params)
            XCTAssertEqual(params.sources.map(\.sourceKey), ["source_1"])
            guard case let .string(value)? = params.sources.first?.values.first?.value else { throw HostError(code: "INVALID_PARAMS", message: method) }
            preference = value
            return try reply(["imported": 1])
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
            if method == "ext.uninstall", !hasExtension {
                return try JSONSerialization.data(withJSONObject: ["error": ["code": "NOT_INSTALLED", "message": "沒有安裝"]])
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

    private var source: [String: Any] {
        [
            "id": "1", "name": "測試來源", "lang": "zh", "pkgName": Self.pkgName, "supportsLatest": true,
            "isConfigurable": true, "contentWarning": "SAFE",
        ]
    }

    private var preferences: [[String: Any]] {
        preference.map { [["type": "editText", "key": "server", "title": "伺服器", "value": $0]] } ?? []
    }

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
