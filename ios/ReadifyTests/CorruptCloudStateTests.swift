import XCTest
@testable import Readify

/// A cloud `sync_state.json` that downloads fine but cannot be read in full must stop the sync.
/// Treating it as "no cloud data yet" would replace the cloud record with this device's data.
final class CorruptCloudStateTests: XCTestCase {
    /// In-memory cloud that records every call that would change it.
    private final class FakeCloud: CloudStorageClient {
        let providerType: CloudProviderType = .WEBDAV
        var files: [String: Data] = [:]
        private(set) var writes: [String] = []

        func testConnection() async throws -> String { "ok" }
        func ensureRootFolder() async throws {}

        func listFiles(subFolder: String) async throws -> [RemoteFileEntry] {
            let prefix = subFolder.isEmpty ? "" : "\(subFolder)/"
            return files.keys
                .filter { $0.hasPrefix(prefix) && !$0.dropFirst(prefix.count).contains("/") }
                .map { RemoteFileEntry(name: String($0.dropFirst(prefix.count))) }
        }

        func downloadBytes(remotePath: String) async throws -> Data? { files[remotePath] }

        func uploadBytes(remotePath: String, data: Data, contentType: String) async throws {
            writes.append("uploadBytes \(remotePath)")
            files[remotePath] = data
        }

        func downloadFile(remotePath: String, destURL: URL) async throws -> Bool {
            guard let data = files[remotePath] else { return false }
            try data.write(to: destURL)
            return true
        }

        func uploadFile(remotePath: String, sourceURL: URL, contentType: String) async throws {
            writes.append("uploadFile \(remotePath)")
            files[remotePath] = try Data(contentsOf: sourceURL)
        }

        func deleteFile(remotePath: String) async throws {
            writes.append("deleteFile \(remotePath)")
            files[remotePath] = nil
        }
    }

    private static let stateFile = "sync_state.json"
    private let repo = AppRepository.shared
    private var cloud = FakeCloud()
    private var localBook = BookItem(id: "local", title: "L", format: .TXT, localPath: "Books/local.txt")

    /// Starts each case from a new device holding one local book, and a cloud where another device synced three.
    private func reset() throws {
        let fileURL = repo.booksDir.appendingPathComponent("local.txt")
        try Data(String(repeating: "第一章 本機的書\n", count: 40).utf8).write(to: fileURL)
        localBook.contentHash = repo.computeFastFingerprint(fileURL: fileURL)
        repo.saveBooks([localBook])
        repo.saveAllBookmarks([])
        repo.saveDeletedBookmarkIds([])
        repo.saveDeletedBookTombstones([])
        repo.saveSavedFolderTimestamps([:])
        repo.saveDeletedFolderTimestamps([:])
        OnlineLibraryStore.shared.replaceSyncedState(mergedWorks: [], mergedDeletedSyncKeys: [], repository: repo)
        repo.saveCloudSyncConfig(config)

        cloud = FakeCloud()
        for id in ["A", "B", "C"] {
            cloud.files["books/\(id).txt"] = Data(String(repeating: "第一章 雲端的書 \(id)\n", count: 40).utf8)
        }
        cloud.files[Self.stateFile] = try json(validState())
    }

    private var config: CloudSyncConfig {
        var cfg = CloudSyncConfig()
        cfg.autoSyncOnBookOpenClose = false
        cfg.syncReaderSettings = false
        cfg.syncExtensions = false
        return cfg
    }

    private func validState() -> [String: Any] {
        [
            "schemaVersion": 2,
            "books": ["A", "B", "C"].map { id in
                [
                    "id": id, "title": id, "author": "x", "format": "TXT", "contentType": "TEXT", "ext": "txt",
                    "remoteFileName": "\(id).txt", "addedTime": 1000, "lastReadTime": 1000, "contentHash": "hash-\(id)"
                ] as [String: Any]
            },
            "deletedBooks": [["id": "gone", "deletedAtMs": 900] as [String: Any]],
            "bookmarks": [["id": "bm1", "bookId": "A", "createdAt": 1000] as [String: Any]],
            "deletedBookmarkIds": ["bm0"],
            "onlineWorks": [
                [
                    "sourceId": "s", "workUrl": "/w", "title": "W", "inShelf": true,
                    "chapters": [["url": "/c1", "name": "c1"]],
                    "chapterProgress": [["chapterUrl": "/c1", "read": true, "lastReadTime": 5] as [String: Any]]
                ] as [String: Any]
            ],
            "deletedOnlineWorkKeys": ["s|/old"],
            "folderTimestamps": ["小說": 1000],
            "deletedFolderTimestamps": ["舊": 1000]
        ]
    }

    private func json(_ object: Any) throws -> Data {
        try JSONSerialization.data(withJSONObject: object)
    }

    private func state() throws -> [String: Any] {
        let data = try XCTUnwrap(cloud.files[Self.stateFile])
        return try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private func sync() async throws -> SyncReport {
        let cloud = self.cloud
        let manager = CloudSyncManager(repository: repo, clientFactory: { _ in cloud })
        return try await manager.syncNow(config: config, onConfigUpdated: { _ in }, onProgress: { _ in })
    }

    /// The sync must fail recognisably and change neither the cloud nor this device.
    private func assertAborts(_ kind: String, _ damaged: Data) async throws {
        try reset()
        cloud.files[Self.stateFile] = damaged
        let filesBefore = cloud.files

        do {
            _ = try await sync()
            XCTFail("\(kind)：應中止同步並回報失敗")
        } catch {
            let message = error.localizedDescription
            XCTAssertTrue(message.contains(Self.stateFile) && message.contains("中止同步"), "\(kind)：錯誤應可辨識，實際為 \(message)")
        }
        XCTAssertEqual(cloud.writes, [], "\(kind)：不應有任何雲端寫入或刪除")
        XCTAssertTrue(cloud.files[Self.stateFile] == damaged, "\(kind)：雲端狀態檔位元組不應改變")
        XCTAssertTrue(cloud.files == filesBefore, "\(kind)：雲端檔案不應改變")
        XCTAssertEqual(repo.loadBooks().map(\.id), [localBook.id], "\(kind)：本機書架不應改變")
        XCTAssertEqual(repo.loadCloudSyncConfig().lastSyncTimeMs, 0, "\(kind)：不應記為同步成功")
    }

    // MARK: - Unparseable file

    func testTruncatedStateAborts() async throws {
        let valid = try json(validState())
        try await assertAborts("截斷", valid.prefix(valid.count / 2))
    }

    func testEmptyStateAborts() async throws {
        try await assertAborts("空檔", Data())
    }

    func testZeroFilledStateAborts() async throws {
        try await assertAborts("全零", Data(count: 512))
    }

    func testHtmlStateAborts() async throws {
        try await assertAborts("HTML", Data("<html><body>Sign in</body></html>".utf8))
    }

    func testNonObjectStateAborts() async throws {
        try await assertAborts("非物件 JSON", Data("[]".utf8))
    }

    // MARK: - Parseable file with damaged records

    func testMissingBookListAborts() async throws {
        var root = validState()
        root["books"] = nil
        try await assertAborts("缺少 books", json(root))
    }

    func testListsOfTheWrongTypeAbort() async throws {
        for key in validState().keys.sorted() where key != "schemaVersion" {
            var root = validState()
            root[key] = "damaged"
            try await assertAborts("\(key) 型別錯誤", json(root))
        }
    }

    func testSettingsAndExtensionsOfTheWrongTypeAbort() async throws {
        for key in ["deviceSettingsProfiles", "extensionsBackup"] {
            var root = validState()
            root[key] = "damaged"
            try await assertAborts("\(key) 型別錯誤", json(root))
        }
    }

    func testOneUnreadableEntryAborts() async throws {
        let lists = ["books", "deletedBooks", "bookmarks", "deletedBookmarkIds", "onlineWorks", "deletedOnlineWorkKeys"]
        for key in lists {
            var root = validState()
            root[key] = try XCTUnwrap(root[key] as? [Any]) + [42]
            try await assertAborts("\(key) 有壞掉的單筆", json(root))
        }
    }

    func testRecordWithoutItsKeyAborts() async throws {
        let keys = [
            ("books", "id"), ("deletedBooks", "id"), ("deletedBooks", "deletedAtMs"),
            ("bookmarks", "id"), ("bookmarks", "bookId"), ("onlineWorks", "sourceId"), ("onlineWorks", "workUrl")
        ]
        for (list, key) in keys {
            var root = validState()
            var records = try XCTUnwrap(root[list] as? [[String: Any]])
            records[0][key] = nil
            root[list] = records
            try await assertAborts("\(list) 缺少 \(key)", json(root))
        }
    }

    func testDamagedOnlineChaptersAbort() async throws {
        for key in ["chapters", "chapterProgress"] {
            var root = validState()
            var works = try XCTUnwrap(root["onlineWorks"] as? [[String: Any]])
            works[0][key] = [42]
            root["onlineWorks"] = works
            try await assertAborts("onlineWorks.\(key) 有壞掉的單筆", json(root))
        }
    }

    // MARK: - Controls

    func testSyncWorksAgainOnceTheStateIsReadable() async throws {
        let valid = try json(validState())
        try await assertAborts("截斷", valid.prefix(valid.count / 2))

        cloud.files[Self.stateFile] = valid
        let report = try await sync()

        XCTAssertEqual(report.errors, [])
        XCTAssertEqual(Set(repo.loadBooks().filter { $0.format != .ONLINE }.map(\.id)), ["A", "B", "C", "local"])
        XCTAssertEqual((try state()["books"] as? [Any])?.count, 4)
        XCTAssertEqual((try state()["bookmarks"] as? [Any])?.count, 1)
        XCTAssertEqual((try state()["onlineWorks"] as? [Any])?.count, 1)
    }

    /// Files written before a list existed simply lack its key.
    func testOlderStateWithOnlyBooksStillSyncs() async throws {
        try reset()
        cloud.files[Self.stateFile] = try json(["books": try XCTUnwrap(validState()["books"])])

        let report = try await sync()

        XCTAssertEqual(report.errors, [])
        XCTAssertEqual((try state()["books"] as? [Any])?.count, 4)
    }

    func testMissingStateIsAFirstSyncAndCompletes() async throws {
        try reset()
        cloud = FakeCloud()

        let report = try await sync()

        XCTAssertEqual(report.errors, [])
        XCTAssertEqual((try state()["books"] as? [Any])?.count, 1)
        XCTAssertTrue(cloud.writes.contains("uploadBytes \(Self.stateFile)"))
        XCTAssertGreaterThan(repo.loadCloudSyncConfig().lastSyncTimeMs, 0)
    }
}
