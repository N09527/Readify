import XCTest
@testable import Readify

/// Whatever step of a sync fails, and however often, no sync deletes a cloud file the user did not delete.
/// Another device has synced A and B, left C as a file without a record, and deleted D, whose file is still there.
/// This device has only "local".
@MainActor
final class SyncFailureRecoveryTests: XCTestCase {
    private enum FailurePoint: CaseIterable {
        case folder, stateDownload, list, bookUpload, oneBookDownload, stateUpload, delete

        func matches(_ call: String) -> Bool {
            switch self {
            case .folder: return call == "ensureRootFolder"
            case .stateDownload: return call.hasPrefix("downloadBytes")
            case .list: return call.hasPrefix("listFiles")
            case .bookUpload: return call.hasPrefix("uploadFile")
            case .oneBookDownload: return call == "downloadFile books/A.txt"
            case .stateUpload: return call.hasPrefix("uploadBytes")
            case .delete: return call.hasPrefix("deleteFile")
            }
        }
    }

    private let repo = AppRepository.shared
    private var cloud = FakeCloud()

    override func setUp() async throws { try await reset() }
    override func tearDown() async throws { clear() }

    private func text(_ name: String) -> Data {
        Data(String(repeating: "第一章 \(name)\n內文\n", count: 40).utf8)
    }

    private func reset() async throws {
        clear()
        let localURL = repo.booksDir.appendingPathComponent("local.txt")
        try text("本機").write(to: localURL)
        var local = BookItem(id: "local", title: "本機", format: .TXT, localPath: "Books/local.txt")
        local.contentHash = repo.computeFastFingerprint(fileURL: localURL)
        repo.saveBooks([local])
        repo.saveCloudSyncConfig(config)

        cloud = FakeCloud()
        for id in ["A", "B", "C", "D"] { cloud.files["books/\(id).txt"] = text(id) }
        let records: [[String: Any]] = ["A", "B"].map { id in
            [
                "id": id, "title": "書 \(id)", "author": "x", "format": "TXT", "contentType": "TEXT", "ext": "txt",
                "remoteFileName": "\(id).txt", "addedTime": 1000, "lastReadTime": 1000, "contentHash": "hash-\(id)"
            ]
        }
        cloud.files["sync_state.json"] = try JSONSerialization.data(withJSONObject: [
            "schemaVersion": 2, "books": records, "bookmarks": [Any](),
            "deletedBooks": [["id": "D", "remoteFileName": "D.txt", "deletedAtMs": 2000] as [String: Any]]
        ] as [String: Any])
    }

    private func clear() {
        repo.saveBooks([])
        repo.saveAllBookmarks([])
        repo.saveDeletedBookmarkIds([])
        repo.saveDeletedBookTombstones([])
        repo.saveSavedFolderTimestamps([:])
        repo.saveDeletedFolderTimestamps([:])
        OnlineLibraryStore.shared.replaceSyncedState(mergedWorks: [], mergedDeletedSyncKeys: [], repository: repo)
        repo.saveCloudSyncConfig(CloudSyncConfig())
        for id in ["A", "B", "C", "D", "local"] {
            try? FileManager.default.removeItem(at: repo.booksDir.appendingPathComponent("\(id).txt"))
        }
    }

    private var config: CloudSyncConfig {
        var cfg = CloudSyncConfig()
        cfg.autoSyncOnBookOpenClose = false
        cfg.syncReaderSettings = false
        cfg.syncExtensions = false
        cfg.webDav.serverUrl = "https://dav.example.com"
        return cfg
    }

    private func sync() async throws -> SyncReport {
        let cloud = self.cloud
        return try await CloudSyncManager(repository: repo, clientFactory: { _ in cloud })
            .syncNow(config: config, onConfigUpdated: { _ in }, onProgress: { _ in })
    }

    private func shelf() -> Set<String> { Set(repo.loadBooks().map(\.id)) }

    private func bookFiles() -> Set<String> { Set(cloud.files.keys.filter { $0.hasPrefix("books/") }) }

    private func assertCloudBooksKept(_ label: String) {
        XCTAssertEqual(Set(cloud.deletions).subtracting(["deleteFile books/D.txt"]), [], label)
        for id in ["A", "B", "C"] { XCTAssertEqual(cloud.files["books/\(id).txt"], text(id), "\(label) \(id)") }
    }

    private func failedRounds(_ point: FailurePoint) async {
        cloud.fails = point.matches
        for round in 1...2 {
            let failedBefore = cloud.failedCalls
            let errors = (try? await sync())?.errors
            // A transfer that an earlier round finished is not tried again, so there may be nothing left to fail.
            if cloud.failedCalls > failedBefore { XCTAssertNotEqual(errors, [], "\(point) \(round): not reported") }
            assertCloudBooksKept("\(point) \(round)")
            XCTAssertTrue(shelf().contains("local"), "\(point) \(round)")
        }
        cloud.fails = { _ in false }
    }

    private func assertRecovers(_ label: String) async throws {
        for _ in 1...2 {
            let report = try await sync()
            XCTAssertEqual(report.errors, [], label)
            assertCloudBooksKept(label)
        }
        XCTAssertEqual(shelf(), ["A", "B", "local"], label)
        XCTAssertEqual(bookFiles(), ["books/A.txt", "books/B.txt", "books/C.txt", "books/local.txt"], label)
        XCTAssertEqual(cloud.deletions, ["deleteFile books/D.txt"], "\(label): only what the user deleted, and only once")
    }

    func testRepeatedFailuresAtOneStepDeleteNothingAndTheNextSyncsCatchUp() async throws {
        for point in FailurePoint.allCases {
            try await reset()
            await failedRounds(point)
            try await assertRecovers("\(point)")
        }
    }

    func testEveryFailurePointIsReached() async throws {
        for point in FailurePoint.allCases {
            try await reset()
            cloud.fails = point.matches
            _ = try? await sync()
            XCTAssertGreaterThan(cloud.failedCalls, 0, "\(point)")
        }
    }

    func testFailuresAtEveryStepInTurnDeleteNothingAndTheNextSyncsCatchUp() async throws {
        for point in FailurePoint.allCases { await failedRounds(point) }
        try await assertRecovers("all")
    }

    func testOneFailedDownloadDoesNotHoldBackTheOtherBooks() async throws {
        cloud.fails = FailurePoint.oneBookDownload.matches
        let report = try await sync()
        XCTAssertEqual(report.errors.count, 1)
        XCTAssertEqual(shelf(), ["B", "local"])
        cloud.fails = { _ in false }
        try await assertRecovers("one download")
    }

    /// A deletion the other device has recorded while its own record of the book is still in the state.
    func testAnUnreadableListDeletesOnlyBooksDeletedElsewhere() async throws {
        var state = try XCTUnwrap(
            JSONSerialization.jsonObject(with: XCTUnwrap(cloud.files["sync_state.json"])) as? [String: Any]
        )
        state["deletedBooks"] = [["id": "B", "remoteFileName": "B.txt", "deletedAtMs": 2000] as [String: Any]]
        cloud.files["sync_state.json"] = try JSONSerialization.data(withJSONObject: state)
        cloud.fails = FailurePoint.list.matches
        for _ in 1...2 { _ = try await sync() }
        cloud.fails = { _ in false }
        _ = try await sync()
        XCTAssertEqual(Set(cloud.deletions), ["deleteFile books/B.txt"])
        XCTAssertEqual(bookFiles(), ["books/A.txt", "books/C.txt", "books/D.txt", "books/local.txt"])
        XCTAssertEqual(shelf(), ["A", "local"])
    }

    /// After the app is reopened, only the stored configuration is left to tell how the last sync went.
    func testErrorsOfTheLastSyncAreVisibleOnTheStripAfterReopeningTheApp() async throws {
        func reopened() -> SyncStripModel {
            SyncStripModel.resolve(isSyncing: false, isError: false, statusMessage: nil, config: repo.loadCloudSyncConfig())
        }
        cloud.fails = FailurePoint.oneBookDownload.matches
        _ = try await sync()
        XCTAssertEqual(reopened().kind, .error)
        XCTAssertTrue(reopened().primaryText.hasPrefix("上次同步有 1 項異常 · "), reopened().primaryText)

        cloud.fails = { _ in false }
        _ = try await sync()
        XCTAssertEqual(reopened().kind, .synced)
        XCTAssertTrue(reopened().primaryText.hasPrefix("已同步 · "), reopened().primaryText)
    }
}
