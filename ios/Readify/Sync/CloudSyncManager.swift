import Foundation
import ZIPFoundation

private actor CloudSyncGate {
    static let shared = CloudSyncGate()
    private var isLocked = false
    private var waiters: [CheckedContinuation<Void, Never>] = []

    func acquire() async {
        if !isLocked {
            isLocked = true
            return
        }
        await withCheckedContinuation { continuation in
            waiters.append(continuation)
        }
    }

    func release() {
        if !waiters.isEmpty {
            let next = waiters.removeFirst()
            next.resume()
        } else {
            isLocked = false
        }
    }
}

final class CloudSyncManager {
    private static let stateFile = "sync_state.json"
    private static let backupStateFile = "backup_state.json"
    private static let booksSubfolder = "books"
    private static let extApkCloudPrefix = "_ext_"

    private let repository: AppRepository
    /// Lets tests supply a fake cloud; nil uses the configured provider.
    private let clientFactory: ((CloudSyncConfig) -> CloudStorageClient)?
    /// Lets tests supply extensions with a fake runtime; nil uses the ones of the app.
    private let testExtensions: ExtensionsModel?
    @MainActor private var extensions: ExtensionsModel { testExtensions ?? .shared }

    init(
        repository: AppRepository,
        clientFactory: ((CloudSyncConfig) -> CloudStorageClient)? = nil,
        extensions: ExtensionsModel? = nil
    ) {
        self.repository = repository
        self.clientFactory = clientFactory
        testExtensions = extensions
    }

    func createClient(
        config: CloudSyncConfig,
        onConfigUpdated: @escaping @Sendable (CloudSyncConfig) -> Void
    ) -> CloudStorageClient {
        if let clientFactory { return clientFactory(config) }
        let repo = repository
        switch config.activeProvider {
        case .WEBDAV:
            return WebDavClient(config: config.webDav)
        case .GOOGLE_DRIVE:
            return GoogleDriveClient(initialConfig: config.googleDrive) { updatedGDrive in
                var newCfg = repo.loadCloudSyncConfig()
                newCfg.googleDrive = updatedGDrive
                repo.saveCloudSyncConfig(newCfg)
                onConfigUpdated(newCfg)
            }
        case .ONEDRIVE:
            return OneDriveClient(initialConfig: config.oneDrive) { updatedOneDrive in
                var newCfg = repo.loadCloudSyncConfig()
                newCfg.oneDrive = updatedOneDrive
                repo.saveCloudSyncConfig(newCfg)
                onConfigUpdated(newCfg)
            }
        }
    }

    func testConnection(
        config: CloudSyncConfig,
        onConfigUpdated: @escaping @Sendable (CloudSyncConfig) -> Void
    ) async throws -> String {
        let client = createClient(config: config, onConfigUpdated: onConfigUpdated)
        return try await client.testConnection()
    }

    func listCloudFiles(
        config: CloudSyncConfig,
        onConfigUpdated: @escaping @Sendable (CloudSyncConfig) -> Void
    ) async throws -> [RemoteFileEntry] {
        let client = createClient(config: config, onConfigUpdated: onConfigUpdated)
        try await client.ensureRootFolder()
        let rootEntries = try await client.listFiles(subFolder: "")
        let bookEntries = try await client.listFiles(subFolder: Self.booksSubfolder)
        let mappedBooks = bookEntries.map { entry -> RemoteFileEntry in
            var copy = entry
            copy.name = "\(Self.booksSubfolder)/\(entry.name)"
            return copy
        }
        let filteredRoot = rootEntries.filter { !($0.isDirectory && $0.name.lowercased() == Self.booksSubfolder) }
        return (filteredRoot + mappedBooks).sorted { $0.name.lowercased() < $1.name.lowercased() }
    }

    // MARK: - Cloud Library

    /// Books in the cloud library that are not on this device's shelf. Changes nothing.
    func listCloudOnlyBooks(
        config: CloudSyncConfig,
        onConfigUpdated: @escaping @Sendable (CloudSyncConfig) -> Void
    ) async throws -> [CloudOnlyBook] {
        try await withCloudLibrary(config: config, onConfigUpdated: onConfigUpdated) { _, library in
            library.cloudOnly.map(\.book).sorted { $0.title.lowercased() < $1.title.lowercased() }
        }
    }

    /// Downloads `book` and puts it on this device's shelf. The cloud is left as it is.
    func retrieveCloudOnlyBook(
        config: CloudSyncConfig,
        book: CloudOnlyBook,
        onConfigUpdated: @escaping @Sendable (CloudSyncConfig) -> Void
    ) async throws -> BookItem {
        try await withCloudLibrary(config: config, onConfigUpdated: onConfigUpdated) { client, library in
            let entry = try library.require(book)
            let found: BookItem?
            if let record = entry.record {
                found = try await self.downloadBook(client: client, remote: record)?.book
            } else {
                found = try await self.downloadUnrecordedBook(client: client, book: entry.book)
            }
            guard let downloaded = found else { throw CloudSyncError("雲端沒有這本書的書檔") }
            try self.repository.addDownloadedBook(downloaded)
            return downloaded
        }
    }

    /// Deletes `book` from the cloud library: first its record, then its file. Call only after the user has confirmed.
    /// No deletion record is left, because that would delete the copies on other devices as well.
    func deleteCloudOnlyBook(
        config: CloudSyncConfig,
        book: CloudOnlyBook,
        onConfigUpdated: @escaping @Sendable (CloudSyncConfig) -> Void
    ) async throws {
        try await withCloudLibrary(config: config, onConfigUpdated: onConfigUpdated) { client, library in
            let entry = try library.require(book)
            if let record = entry.record, var state = library.state,
               let books = state["books"] as? [[String: Any]] {
                state["books"] = books.filter {
                    ($0["id"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) != record.id
                }
                state["updatedAtMs"] = BookItem.nowMs()
                try await client.uploadBytes(
                    remotePath: Self.stateFile,
                    data: try JSONSerialization.data(withJSONObject: state, options: [.prettyPrinted]),
                    contentType: "application/json; charset=utf-8"
                )
            }
            for fileName in entry.files.sorted() {
                do {
                    try await client.deleteFile(remotePath: "\(Self.booksSubfolder)/\(fileName)")
                } catch {
                    throw CloudSyncError("書檔還在雲端，請重新整理後再刪除一次（\(error.localizedDescription)）")
                }
            }
        }
    }

    private struct CloudLibraryEntry {
        var book: CloudOnlyBook
        var record: RemoteBookRecord?
        var files: Set<String>
    }

    private struct CloudLibrarySnapshot {
        var state: [String: Any]?
        var cloudOnly: [CloudLibraryEntry]

        /// The list the user chose from may be out of date, so every action looks the book up again.
        func require(_ book: CloudOnlyBook) throws -> CloudLibraryEntry {
            guard let entry = cloudOnly.first(where: { $0.book.id == book.id }) else {
                throw CloudSyncError("這本書已不在雲端清單中，請重新整理")
            }
            return entry
        }
    }

    private func withCloudLibrary<T>(
        config: CloudSyncConfig,
        onConfigUpdated: @escaping @Sendable (CloudSyncConfig) -> Void,
        action: (CloudStorageClient, CloudLibrarySnapshot) async throws -> T
    ) async throws -> T {
        await CloudSyncGate.shared.acquire()
        do {
            let client = createClient(config: config, onConfigUpdated: onConfigUpdated)
            try await client.ensureRootFolder()
            let result = try await action(client, try await readCloudLibrary(client: client))
            await CloudSyncGate.shared.release()
            return result
        } catch {
            await CloudSyncGate.shared.release()
            throw error
        }
    }

    private func readCloudLibrary(client: CloudStorageClient) async throws -> CloudLibrarySnapshot {
        let state = try CloudStateReader.read(
            try await client.downloadBytes(remotePath: Self.stateFile), fileName: Self.stateFile
        )
        let files = try await client.listFiles(subFolder: Self.booksSubfolder).filter { !$0.isDirectory }
        let sizes = Dictionary(files.map { ($0.name, $0.sizeBytes ?? 0) }, uniquingKeysWith: { first, _ in first })

        // With an unreadable shelf, every cloud book would look like it is missing here.
        try repository.checkShelfReadable()
        let shelf: [BookItem] = repository.loadBooks().filter { $0.format != .ONLINE }.map { book in
            guard book.contentHash.isEmpty else { return book }
            var copy = book
            copy.contentHash = repository.computeFastFingerprint(fileURL: repository.resolveBookFileURL(book))
            return copy
        }

        let tombstones = mergeDeletedBookTombstones(
            local: repository.loadDeletedBookTombstones(), remote: parseRemoteDeletedBooks(state)
        )
        let allRecords = parseRemoteBooks(state).filter { $0.format != .ONLINE }
        let records = allRecords.filter { r in
            !isKilledByTombstone(
                bookAddedTime: r.addedTime,
                tombstone: findMatchingTombstone(
                    id: r.id,
                    contentHash: r.contentHash,
                    sourceFileName: r.sourceFileName,
                    fileSizeBytes: r.fileSizeBytes,
                    tombstones: tombstones
                )
            )
        }
        var onShelf: Set<String> = []
        for local in shelf {
            if let match = findMatchingRemoteBook(local: local, remoteBooks: records, alreadyMatchedIds: onShelf) {
                onShelf.insert(match.id)
            }
        }

        let shelfFiles = Set(shelf.map { buildRemoteBookFileName($0) })
        // A file that another record can refer to must not be deleted along with this one.
        var owners: [String: Set<String>] = [:]
        for r in records {
            for name in cloudFileNames(r) { owners[name, default: []].insert(r.id) }
        }
        let recorded: [CloudLibraryEntry] = records.filter { !onShelf.contains($0.id) }.map { r in
            let names = cloudFileNames(r)
            // The same file a sync would download.
            let fileName = names[0]
            let size = sizes[fileName] ?? 0
            return CloudLibraryEntry(
                book: CloudOnlyBook(
                    bookId: r.id,
                    title: r.title.isEmpty ? (r.sourceFileName.isEmpty ? fileName : r.sourceFileName) : r.title,
                    author: r.author,
                    format: r.format,
                    fileName: fileName,
                    sizeBytes: size > 0 ? size : r.fileSizeBytes,
                    fileInCloud: sizes[fileName] != nil
                ),
                record: r,
                files: Set(names.filter { sizes[$0] != nil && owners[$0]?.count == 1 && !shelfFiles.contains($0) })
            )
        }

        // Files of deleted books are left out: the next sync removes them.
        let known = shelfFiles
            .union(allRecords.flatMap { cloudFileNames($0) })
            .union(tombstones.map(\.remoteFileName))
        let shelfIds = Set(shelf.map(\.id))
        let unrecorded = CloudLibrary.unrecordedFiles(files, known: known, extensionPrefix: Self.extApkCloudPrefix)
            .filter { !shelfIds.contains($0.bookId) }
            .map { CloudLibraryEntry(book: $0, record: nil, files: [$0.fileName]) }
        return CloudLibrarySnapshot(state: state, cloudOnly: recorded + unrecorded)
    }

    /// Names the file of `record` can have in the cloud; the first is the one a sync downloads.
    private func cloudFileNames(_ record: RemoteBookRecord) -> [String] {
        let fallback = "\(record.id).\(record.ext.isEmpty ? record.format.rawValue.lowercased() : record.ext)"
        return record.remoteFileName.isEmpty ? [fallback] : [record.remoteFileName, fallback]
    }

    /// A file without a record is treated like a new import, except that it keeps the id its name carries.
    private func downloadUnrecordedBook(client: CloudStorageClient, book: CloudOnlyBook) async throws -> BookItem? {
        let record = RemoteBookRecord(
            id: book.bookId,
            title: "",
            author: "",
            format: book.format,
            contentType: .TEXT,
            ext: (book.fileName as NSString).pathExtension.lowercased(),
            remoteFileName: book.fileName,
            tags: [],
            folderPath: "",
            hasFolderPathKey: false,
            lastChapterIndex: 0,
            lastCharOffset: 0,
            lastPageIndex: 0,
            lastReadTime: 0,
            addedTime: 0,
            sourceFileName: book.fileName,
            fileSizeBytes: book.sizeBytes,
            contentHash: "",
            readingProgress: 0,
            isRead: false,
            hasStartedReading: false
        )
        guard var downloaded = try await downloadBook(client: client, remote: record, recorded: false)?.book else { return nil }
        let now = repository.resolveImportTimestampAndPruneTombstones(
            id: downloaded.id,
            contentHash: downloaded.contentHash,
            sourceFileName: downloaded.sourceFileName,
            fileSizeBytes: downloaded.fileSizeBytes
        )
        downloaded.addedTime = now
        downloaded.lastReadTime = now
        return downloaded
    }

    /// Always true without a recorded fingerprint, because there is nothing to compare with.
    private func hasFingerprint(_ fileURL: URL, recorded: String) -> Bool {
        recorded.isEmpty || repository.computeFastFingerprint(fileURL: fileURL) == recorded
    }

    private func fileSize(_ url: URL) -> Int64 {
        ((try? FileManager.default.attributesOfItem(atPath: url.path))?[.size] as? NSNumber)?.int64Value ?? 0
    }

    /// Returns false if another device has put a file that must not be overwritten there since `cloudSizes` was read.
    private func uploadBookFile(
        client: CloudStorageClient,
        name: String,
        fileURL: URL,
        contentType: String,
        cloudSizes: [String: CloudFileSize]
    ) async throws -> Bool {
        if cloudSizes[name] != nil {
            // Earlier transfers may have taken hours, so look again before overwriting.
            let sizesNow = CloudLibrary.sizesByName(try await client.listFiles(subFolder: Self.booksSubfolder))
            guard CloudLibrary.isMissingOrSmaller(name, cloudSizes: sizesNow, localSize: fileSize(fileURL)) else { return false }
        }
        try await client.uploadFile(
            remotePath: "\(Self.booksSubfolder)/\(name)", sourceURL: fileURL, contentType: contentType
        )
        return true
    }

    private struct DownloadedBook {
        var book: BookItem
        /// The book can be read without its cover, so a cover that cannot be written does not undo the download.
        var coverSaved: Result<Void, Error>
    }

    /// Downloads the file of `remote` and builds the shelf entry. nil if the file is not in the cloud.
    /// - Parameters:
    ///   - recorded: false if `remote` was made up from a file name, so that the book file knows better.
    ///   - existingFile: incomplete file to replace, which stays as it is if the download fails.
    private func downloadBook(
        client: CloudStorageClient,
        remote: RemoteBookRecord,
        recorded: Bool = true,
        existingFile: URL? = nil
    ) async throws -> DownloadedBook? {
        let fm = FileManager.default
        let ext = remote.ext.isEmpty ? remote.format.rawValue.lowercased() : remote.ext
        let remoteFileName = remote.remoteFileName.isEmpty ? "\(remote.id).\(ext)" : remote.remoteFileName
        let destURL = existingFile ?? repository.booksDir.appendingPathComponent("\(remote.id).\(ext)")
        let tmpURL = destURL.appendingPathExtension("download")
        defer { try? fm.removeItem(at: tmpURL) }
        let downloaded = try await client.downloadFile(
            remotePath: "\(Self.booksSubfolder)/\(remoteFileName)",
            destURL: tmpURL
        )
        guard downloaded && fm.fileExists(atPath: tmpURL.path) else { return nil }
        let sizeBytes = fileSize(tmpURL)
        guard hasFingerprint(tmpURL, recorded: remote.contentHash) else {
            throw CloudSyncError("雲端書檔不完整或內容不符（\(sizeBytes) 位元組），沒有放進書庫；雲端修正後會自動重新下載")
        }
        guard sizeBytes > 0 else { return nil }
        if fm.fileExists(atPath: destURL.path) {
            _ = try fm.replaceItemAt(destURL, withItemAt: tmpURL)
        } else {
            try fm.moveItem(at: tmpURL, to: destURL)
        }

        let parsed = BookParser.parseMetadataAndCover(
            fileURL: destURL,
            format: remote.format,
            fallbackTitle: remote.title.isEmpty ? remote.sourceFileName : remote.title
        )
        var relCoverPath: String?
        var coverSaved: Result<Void, Error> = .success(())
        if let coverBytes = parsed.coverBytes, !coverBytes.isEmpty {
            let relCover = "Covers/\(remote.id).img"
            let coverURL = repository.appSupportDir.appendingPathComponent(relCover)
            coverSaved = Result { try coverBytes.write(to: coverURL, options: .atomic) }
            if case .success = coverSaved { relCoverPath = relCover }
        }

        let book = BookItem(
            id: remote.id,
            title: remote.title.isEmpty ? parsed.title : remote.title,
            author: remote.author.isEmpty ? parsed.author : remote.author,
            format: remote.format,
            contentType: recorded ? remote.contentType : parsed.contentType,
            localPath: "Books/\(remote.id).\(ext)",
            coverPath: relCoverPath,
            tags: remote.tags,
            folderPath: remote.folderPath,
            lastChapterIndex: remote.lastChapterIndex,
            lastCharOffset: remote.lastCharOffset,
            lastPageIndex: remote.lastPageIndex,
            lastReadTime: remote.lastReadTime,
            addedTime: remote.addedTime,
            sourceFileName: remote.sourceFileName,
            fileSizeBytes: sizeBytes,
            contentHash: remote.contentHash.isEmpty ? repository.computeFastFingerprint(fileURL: destURL) : remote.contentHash,
            readingProgress: remote.readingProgress,
            isRead: remote.isRead,
            hasStartedReading: remote.hasStartedReading
        )
        return DownloadedBook(book: book, coverSaved: coverSaved)
    }

    /// Lists the cloud `books` folder for a single sync round ("該輪").
    /// Truly empty folders return `([], nil)`. Unparseable answers (per PR #55's error contract) fail fast
    /// without blind retries, while read/network failures retry up to `maxAttempts` times.
    private func listBookFilesWithRetry(
        client: CloudStorageClient,
        maxAttempts: Int = 3
    ) async -> (listed: [RemoteFileEntry]?, errorMessage: String?) {
        let limit = max(1, maxAttempts)
        var lastError: Error?
        for attempt in 1...limit {
            do {
                let listed = try await client.listFiles(subFolder: Self.booksSubfolder)
                return (listed, nil)
            } catch let cancel as CancellationError {
                return (nil, "讀取雲端書檔清單已中斷，這次沒有比對或重傳雲端書檔：\(cancel.localizedDescription)")
            } catch {
                if error.localizedDescription.contains("無法解析") {
                    return (nil, "解析雲端書檔清單失敗，這次沒有比對或重傳雲端書檔：\(error.localizedDescription)")
                }
                lastError = error
                if attempt < limit {
                    continue
                }
            }
        }
        let detail = lastError?.localizedDescription ?? "未知錯誤"
        return (nil, "讀取雲端書檔清單失敗（已嘗試 \(limit) 次），這次沒有比對或重傳雲端書檔：\(detail)")
    }

    func syncNow(
        config: CloudSyncConfig,
        syncBookFilesOverride: Bool? = nil,
        onConfigUpdated: @escaping @Sendable (CloudSyncConfig) -> Void,
        onProgress: @escaping @Sendable (String) async -> Void
    ) async throws -> SyncReport {
        await CloudSyncGate.shared.acquire()
        do {
            let report = try await performSyncNow(
                config: config,
                syncBookFilesOverride: syncBookFilesOverride,
                onConfigUpdated: onConfigUpdated,
                onProgress: onProgress
            )
            await CloudSyncGate.shared.release()
            return report
        } catch {
            await CloudSyncGate.shared.release()
            throw error
        }
    }

    private func performSyncNow(
        config: CloudSyncConfig,
        syncBookFilesOverride: Bool?,
        onConfigUpdated: @escaping @Sendable (CloudSyncConfig) -> Void,
        onProgress: @escaping @Sendable (String) async -> Void
    ) async throws -> SyncReport {
        let effectiveSyncBookFiles = syncBookFilesOverride ?? config.syncBookFiles
        let client = createClient(config: config, onConfigUpdated: onConfigUpdated)
        var errors: [String] = []
        var uploadedBooks = 0
        var downloadedBooks = 0
        var deletedCloudFiles = 0

        /// For files that the sync can do without: it goes on, but the failure counts as an error.
        func countFailure(_ part: String, _ result: Result<Void, Error>) {
            guard case .failure(let error) = result else { return }
            errors.append("無法寫入\(part)：\(error.localizedDescription)")
        }

        await onProgress("正在連線 \(config.activeProvider.label) 並檢查同步目錄…")
        try await client.ensureRootFolder()

        await onProgress("正在掃描本機書架與計算書籍指紋…")
        let fm = FileManager.default
        // Only decides which files to transfer. The user can go on changing things, so step F reads everything again.
        let isShelfReadable = (try? repository.checkShelfReadable()) != nil
        let localBooks = loadLocalBooks()
        let localDeletedBooks = repository.loadDeletedBookTombstones()

        await onProgress("正在下載雲端同步紀錄 (\(Self.stateFile))…")
        let remoteStateBytes = try await client.downloadBytes(remotePath: Self.stateFile)
        // Must throw before anything below merges, uploads or deletes.
        let remoteJson = try CloudStateReader.read(remoteStateBytes, fileName: Self.stateFile)

        let remoteSupportsFolders = (remoteJson?["folderTimestamps"] != nil) || (remoteJson?["deletedFolderTimestamps"] != nil)
        let rawRemoteBooks = parseRemoteBooks(remoteJson).filter { $0.format != .ONLINE }
        let remoteDeletedBooks = parseRemoteDeletedBooks(remoteJson)
        let remoteBookmarks = parseRemoteBookmarks(remoteJson)
        let remoteDeletedBookmarks = parseRemoteStringSet(remoteJson, key: "deletedBookmarkIds")
        let remoteOnlineWorks = parseRemoteOnlineWorks(remoteJson)
        let remoteDeletedOnlineKeys = parseRemoteStringSet(remoteJson, key: "deletedOnlineWorkKeys")
        let remoteSavedFolders = parseRemoteFolderTimestamps(remoteJson, key: "folderTimestamps")
        let remoteDeletedFolders = parseRemoteFolderTimestamps(remoteJson, key: "deletedFolderTimestamps")

        var remoteListSucceeded = false
        var cloudBookSizes: [String: CloudFileSize] = [:]
        if effectiveSyncBookFiles {
            await onProgress("正在比對雲端書檔清單…")
            let result = await listBookFilesWithRetry(client: client, maxAttempts: 3)
            if let listed = result.listed {
                remoteListSucceeded = true
                cloudBookSizes = CloudLibrary.sizesByName(listed)
            } else if let errorMessage = result.errorMessage {
                errors.append(errorMessage)
            }
        }

        func mergeWithCloud(_ books: [BookItem], deletedBooks: [DeletedBookTombstone]) -> BookMerge {
            mergeBooks(
                local: books,
                remote: rawRemoteBooks,
                deletedBooks: mergeDeletedBookTombstones(local: deletedBooks, remote: remoteDeletedBooks),
                remoteSupportsFolders: remoteSupportsFolders
            )
        }

        let cachesDir = fm.urls(for: .cachesDirectory, in: .userDomainMask)[0]

        func removeFiles(of book: BookItem) {
            try? fm.removeItem(at: repository.resolveBookFileURL(book))
            if let coverURL = repository.resolveCoverFileURL(book) {
                try? fm.removeItem(at: coverURL)
            }
            try? fm.removeItem(at: cachesDir.appendingPathComponent("cbr_cache/\(book.id)"))
        }

        // Step A: Reconcile local books against tombstones & remote records
        var pendingBookUploads: [(book: BookItem, localURL: URL, remoteFileName: String)] = []
        var pendingBookRepairs: [(book: BookItem, localURL: URL)] = []

        func planBookFile(_ book: BookItem) {
            // Without the list, a larger file in the cloud could be overwritten.
            guard remoteListSucceeded else { return }
            let localURL = repository.resolveBookFileURL(book)
            guard fm.fileExists(atPath: localURL.path) else { return }
            let remoteFileName = buildRemoteBookFileName(book)
            let action = CloudLibrary.bookFileAction(
                remoteFileName, cloudSizes: cloudBookSizes, localSize: fileSize(localURL)
            ) { hasFingerprint(localURL, recorded: book.contentHash) }
            switch action {
            case .nothing: break
            case .upload: pendingBookUploads.append((book, localURL, remoteFileName))
            case .download: pendingBookRepairs.append((book, localURL))
            case .reportDamage:
                errors.append("「\(book.title)」在這台裝置上的書檔不完整或內容不符，沒有上傳；雲端也沒有完整的書檔")
            }
        }

        let plan = mergeWithCloud(localBooks, deletedBooks: localDeletedBooks)
        plan.killedLocal.forEach(removeFiles)
        plan.books.forEach(planBookFile)

        let totalUploads = pendingBookUploads.count
        for (idx, item) in pendingBookUploads.enumerated() {
            await onProgress("正在上傳書檔 (\(idx + 1) / \(totalUploads))：\(item.book.title)…")
            do {
                let isUploaded = try await uploadBookFile(
                    client: client,
                    name: item.remoteFileName,
                    fileURL: item.localURL,
                    contentType: "application/octet-stream",
                    cloudSizes: cloudBookSizes
                )
                if isUploaded { uploadedBooks += 1 }
            } catch {
                errors.append("上傳「\(item.book.title)」失敗：\(error.localizedDescription)")
            }
        }

        /// Files this sync has put here, and the covers made from them.
        var placedFiles: [(file: URL, coverPath: String?)] = []
        /// By the path of the book, which stays the same when its id changes.
        var repairedBooks: [String: BookItem] = [:]
        for (book, localURL) in pendingBookRepairs {
            await onProgress("正在重新下載不完整的書檔：\(book.title)…")
            do {
                guard let repaired = try await downloadBook(
                    client: client, remote: toRemoteBookRecord(book), existingFile: localURL
                ) else { throw CloudSyncError("雲端沒有這本書的書檔") }
                repairedBooks[book.localPath] = repaired.book
                placedFiles.append((localURL, repaired.book.coverPath))
                countFailure("「\(book.title)」的封面圖", repaired.coverSaved)
                // Holds pages of the incomplete file.
                try? fm.removeItem(at: cachesDir.appendingPathComponent("cbr_cache/\(book.id)"))
                downloadedBooks += 1
            } catch {
                errors.append("重新下載「\(book.title)」失敗：\(error.localizedDescription)")
            }
        }

        // Step B: Download remote-only books (if effectiveSyncBookFiles is enabled)
        var downloadedById: [String: BookItem] = [:]
        if effectiveSyncBookFiles {
            for (dlIdx, remote) in plan.remoteOnly.enumerated() {
                await onProgress("正在從雲端下載 (\(dlIdx + 1) / \(plan.remoteOnly.count))：\(remote.title)…")
                do {
                    guard let downloaded = try await downloadBook(client: client, remote: remote) else { continue }
                    downloadedById[remote.id] = downloaded.book
                    placedFiles.append((repository.resolveBookFileURL(downloaded.book), downloaded.book.coverPath))
                    downloadedBooks += 1
                    countFailure("「\(downloaded.book.title)」的封面圖", downloaded.coverSaved)
                } catch {
                    errors.append("下載「\(remote.title)」失敗：\(error.localizedDescription)")
                }
            }
        }

        // Step D: Per-device / per-platform ReaderSettings sync (auto-identifies this device without sharing settings across distinct devices)
        let deviceSettingsMerge = repository.resolveAndMergeDeviceSettingsProfiles(
            remoteRootJson: remoteJson,
            syncEnabled: config.syncReaderSettings,
            allowLegacyFallback: false
        )
        try requireSaved(deviceSettingsMerge.saved, config: config, errors: errors)
        countFailure("各裝置的閱讀設定", deviceSettingsMerge.profilesSaved)
        countFailure("這台裝置的識別碼", deviceSettingsMerge.identitySaved)
        let effectiveSettingsUpdatedAt = deviceSettingsMerge.effectiveUpdatedAtMs
        let settingsSynced = deviceSettingsMerge.appliedFromRemote

        // Step E: Fetch the covers of online works, those that only the cloud has included
        func mergeOnlineWorksWithCloud() -> ([OnlineWorkRecord], Set<String>) {
            mergeOnlineWorks(
                localWorks: OnlineLibraryStore.shared.getAllWorks(),
                remoteWorks: remoteOnlineWorks,
                localDeleted: OnlineLibraryStore.shared.getDeletedWorkKeys(),
                remoteDeleted: remoteDeletedOnlineKeys,
                remoteSupportsFolders: remoteSupportsFolders
            )
        }
        let plannedOnlineWorks = mergeOnlineWorksWithCloud().0
        // By book, because a cover may be tried twice.
        var onlineCoverErrors: [String: String] = [:]
        func fetchMissingOnlineCovers() async {
            for ow in plannedOnlineWorks where ow.inShelf {
                guard let thumb = ow.thumbnailUrl, !thumb.isEmpty else { continue }
                let coverURL = repository.coversDir.appendingPathComponent("\(ow.bookId).img")
                let coverSize = ((try? fm.attributesOfItem(atPath: coverURL.path))?[.size] as? NSNumber)?.int64Value ?? 0
                guard !fm.fileExists(atPath: coverURL.path) || coverSize <= 0 else { continue }
                if let coverData = await fetchOnlineWorkCover(sourceId: ow.sourceId, url: thumb), !coverData.isEmpty {
                    do {
                        try coverData.write(to: coverURL, options: .atomic)
                        onlineCoverErrors[ow.bookId] = nil
                    } catch {
                        onlineCoverErrors[ow.bookId] = "無法寫入「\(ow.title)」的封面圖：\(error.localizedDescription)"
                    }
                }
            }
        }
        await fetchMissingOnlineCovers()

        // Step E2: Merge Extension Repositories, Installed Extensions & Source Browse Settings
        var mergedExtensionsObj: [String: Any]? = remoteJson?["extensionsBackup"] as? [String: Any]
        if config.syncExtensions {
            let clientBox = UncheckedSendableClient(client: client)
            let allowPkgInstall = syncBookFilesOverride != false
            let (mergedExt, extWarnings, extensionsSaved) = await extensions.mergeAndApplySyncedExtensionsDict(
                remoteObj: mergedExtensionsObj,
                allowAutoInstallPackages: allowPkgInstall,
                downloadFallbackApk: { pkgName in
                    let remoteApkPath = "\(Self.booksSubfolder)/\(Self.extApkCloudPrefix)\(pkgName).apk"
                    let tmpURL = FileManager.default.temporaryDirectory
                        .appendingPathComponent("sync_ext_\(pkgName)_\(UUID().uuidString).apk")
                    let ok = (try? await clientBox.client.downloadFile(remotePath: remoteApkPath, destURL: tmpURL)) ?? false
                    let sz = ((try? FileManager.default.attributesOfItem(atPath: tmpURL.path))?[.size] as? NSNumber)?.int64Value ?? 0
                    if ok && sz > 0 {
                        return tmpURL
                    }
                    try? FileManager.default.removeItem(at: tmpURL)
                    return nil
                },
                onProgress: onProgress
            )
            mergedExtensionsObj = mergedExt
            errors.append(contentsOf: extWarnings)
            // `mergedExt` is made from what is saved, so uploading it would undo changes of other devices.
            try requireSaved(extensionsSaved, config: config, errors: errors + onlineCoverErrors.values)

            if effectiveSyncBookFiles && remoteListSucceeded {
                let localApkMap = await extensions.getLocalExtensionApkFiles()
                for (pkg, apkURL) in localApkMap {
                    let remoteApkName = "\(Self.extApkCloudPrefix)\(pkg).apk"
                    // Versions differ in size, so a smaller file in the cloud is incomplete or another version. Either way
                    // a complete package may replace it. Never the other way round, so devices do not take turns.
                    guard fm.fileExists(atPath: apkURL.path), CloudLibrary.isMissingOrSmaller(
                        remoteApkName, cloudSizes: cloudBookSizes, localSize: fileSize(apkURL)
                    ) else { continue }
                    guard (try? ZIPFoundation.Archive(url: apkURL, accessMode: .read, pathEncoding: nil)) != nil else {
                        errors.append("擴充套件「\(pkg)」在這台裝置上的安裝檔不完整，沒有上傳")
                        continue
                    }
                    await onProgress("正在備份擴充套件檔案：\(pkg)…")
                    do {
                        _ = try await uploadBookFile(
                            client: client,
                            name: remoteApkName,
                            fileURL: apkURL,
                            contentType: "application/vnd.android.package-archive",
                            cloudSizes: cloudBookSizes
                        )
                    } catch {
                        errors.append("上傳擴充套件「\(pkg)」失敗：\(error.localizedDescription)")
                    }
                }
            }

            // Re-try fetching covers for synced online works now that newly synced extensions are active
            await fetchMissingOnlineCovers()
        }
        errors.append(contentsOf: onlineCoverErrors.values.sorted())

        // Step F: Merge what is on this device now with the cloud, and save it. If that fails, the cloud record must not be
        // replaced. Nothing can be saved in between, and nothing here may wait for the cloud.
        await onProgress("正在合併書籤資料…")
        func mergeAndSave() throws -> MergedState {
            // An unreadable shelf looks empty, and saving that would erase it.
            if isShelfReadable {
                try requireSaved(Result { try repository.checkShelfReadable() }, config: config, errors: errors)
            }
            let merge = mergeWithCloud(loadLocalBooks(), deletedBooks: repository.loadDeletedBookTombstones())
            var state = MergedState(books: merge.books)
            for index in state.books.indices {
                guard let repaired = repairedBooks[state.books[index].localPath] else { continue }
                state.books[index].fileSizeBytes = repaired.fileSizeBytes
                state.books[index].coverPath = repaired.coverPath ?? state.books[index].coverPath
            }
            var remoteOnlyRecords: [RemoteBookRecord] = []
            for remote in merge.remoteOnly {
                if let downloaded = downloadedById[remote.id] {
                    state.books.append(downloaded)
                } else {
                    remoteOnlyRecords.append(remote)
                }
            }
            state.records = state.books.map { toRemoteBookRecord($0) } + remoteOnlyRecords
            state.deletedBooks = merge.deletedBooks.filter { t in
                !state.records.contains { live in
                    live.addedTime > t.deletedAtMs && tombstoneMatchesBook(
                        tombstone: t,
                        id: live.id,
                        contentHash: live.contentHash,
                        sourceFileName: live.sourceFileName,
                        fileSizeBytes: live.fileSizeBytes
                    )
                }
            }
            for killed in merge.killedRemote { state.killedRemoteFiles.formUnion(cloudFileNames(killed)) }
            let killedLocal = plan.killedLocal + merge.killedLocal
            state.deletedBookFiles = state.killedRemoteFiles
                .union(killedLocal.map { buildRemoteBookFileName($0) })
                .union(state.deletedBooks.map(\.remoteFileName).filter { !$0.isEmpty })

            // Bookmarks: union minus deleted ones
            let deletedBookIds = Set(killedLocal.map(\.id)).union(state.deletedBooks.map(\.id))
            let localBookmarks = repository.loadAllBookmarks()
            state.deletedBookmarkIds = repository.loadDeletedBookmarkIds()
                .union(remoteDeletedBookmarks)
                .union(localBookmarks.filter { deletedBookIds.contains($0.bookId) }.map(\.id))
            var bookmarkMap: [String: BookmarkItem] = [:]
            for bm in remoteBookmarks where !state.deletedBookmarkIds.contains(bm.id) && !deletedBookIds.contains(bm.bookId) {
                bookmarkMap[bm.id] = bm
            }
            for bm in localBookmarks where !state.deletedBookmarkIds.contains(bm.id) {
                var copy = bm
                if let mappedId = merge.idRemap[bm.bookId] { copy.bookId = mappedId }
                if !deletedBookIds.contains(copy.bookId) { bookmarkMap[copy.id] = copy }
            }
            state.bookmarks = bookmarkMap.values.sorted { $0.createdAt > $1.createdAt }

            (state.onlineWorks, state.deletedOnlineWorkKeys) = mergeOnlineWorksWithCloud()
            let liveBookFolders = Set(
                (state.records.map(\.folderPath) + state.onlineWorks.filter(\.inShelf).map(\.folderPath))
                    .flatMap { FolderPaths.ancestorsAndSelf($0) }
            )
            (state.savedFolders, state.deletedFolders) = mergeFolderTimestamps(
                localSaved: repository.loadSavedFolderTimestamps(),
                remoteSaved: remoteSavedFolders,
                localDeleted: repository.loadDeletedFolderTimestamps(),
                remoteDeleted: remoteDeletedFolders,
                liveBookFolders: liveBookFolders
            )

            try requireSaved(repository.saveSavedFolderTimestamps(state.savedFolders), config: config, errors: errors)
            try requireSaved(repository.saveDeletedFolderTimestamps(state.deletedFolders), config: config, errors: errors)
            try requireSaved(repository.saveDeletedBookTombstones(state.deletedBooks), config: config, errors: errors)
            try requireSaved(repository.saveBooks(state.books), config: config, errors: errors)
            try requireSaved(
                OnlineLibraryStore.shared.replaceSyncedState(
                    mergedWorks: state.onlineWorks,
                    mergedDeletedSyncKeys: state.deletedOnlineWorkKeys,
                    repository: repository
                ),
                config: config,
                errors: errors
            )
            try requireSaved(repository.saveAllBookmarks(state.bookmarks), config: config, errors: errors)
            try requireSaved(repository.saveDeletedBookmarkIds(state.deletedBookmarkIds), config: config, errors: errors)

            // The user may have deleted a book, or imported it again, while its file was on the way.
            merge.killedLocal.forEach(removeFiles)
            let shelfFiles = Set(state.books.map { repository.resolveBookFileURL($0).lastPathComponent })
            let shelfCovers = Set(state.books.compactMap(\.coverPath))
            for (file, coverPath) in placedFiles where !shelfFiles.contains(file.lastPathComponent) {
                try? fm.removeItem(at: file)
                if let coverPath, !shelfCovers.contains(coverPath) {
                    try? fm.removeItem(at: repository.appSupportDir.appendingPathComponent(coverPath))
                }
            }
            return state
        }
        let merged = try repository.withStateLocked {
            try OnlineLibraryStore.shared.withWorksLocked { try mergeAndSave() }
        }

        // Step G: Upload merged sync_state.json to cloud
        await onProgress("正在上傳合併後的雲端同步紀錄…")
        let stateObj = buildSyncStateJson(
            books: merged.records,
            deletedBooks: merged.deletedBooks,
            bookmarks: merged.bookmarks,
            deletedBookmarkIds: merged.deletedBookmarkIds,
            onlineWorks: merged.onlineWorks,
            deletedOnlineWorkKeys: merged.deletedOnlineWorkKeys,
            folderTimestamps: merged.savedFolders,
            deletedFolderTimestamps: merged.deletedFolders,
            deviceSettingsProfiles: deviceSettingsMerge.mergedProfilesDict,
            settingsUpdatedAtMs: effectiveSettingsUpdatedAt,
            extensionsBackup: mergedExtensionsObj
        )
        let stateData = try JSONSerialization.data(withJSONObject: stateObj, options: [.prettyPrinted])
        try await client.uploadBytes(
            remotePath: Self.stateFile,
            data: stateData,
            contentType: "application/json; charset=utf-8"
        )

        // Step G2: Delete files of books the user deleted & uninstalled extension APKs from cloud storage
        if effectiveSyncBookFiles {
            let expectedLiveBookFiles = Set(merged.records.flatMap { cloudFileNames($0) })

            let uninstalledExtApkFiles: Set<String> = {
                guard config.syncExtensions, let mergedExtensionsObj else { return [] }
                return extractUninstalledExtensionApkNames(mergedExtensionsObj)
            }()

            let filesToDeleteFromCloud: [String]
            if remoteListSucceeded {
                filesToDeleteFromCloud = CloudLibrary.filesToDelete(
                    deletedBooks: merged.deletedBookFiles,
                    live: expectedLiveBookFiles,
                    uninstalledExtensions: uninstalledExtApkFiles,
                    existing: Set(cloudBookSizes.keys)
                )
            } else {
                filesToDeleteFromCloud = merged.killedRemoteFiles.subtracting(expectedLiveBookFiles).filter { !$0.isEmpty }.sorted()
            }

            let totalDeletes = filesToDeleteFromCloud.count
            for (delIdx, fileName) in filesToDeleteFromCloud.enumerated() {
                await onProgress("正在刪除雲端已移除檔案 (\(delIdx + 1) / \(totalDeletes))：\(fileName)…")
                do {
                    try await client.deleteFile(remotePath: "\(Self.booksSubfolder)/\(fileName)")
                    deletedCloudFiles += 1
                } catch {
                    errors.append("刪除雲端檔案「\(fileName)」失敗：\(error.localizedDescription)")
                }
            }
        }

        let report = SyncReport(
            provider: config.activeProvider,
            uploadedBooks: uploadedBooks,
            downloadedBooks: downloadedBooks,
            deletedBooks: deletedCloudFiles,
            mergedBooksCount: merged.books.count + merged.onlineWorks.filter(\.inShelf).count,
            mergedBookmarksCount: merged.bookmarks.count,
            settingsSynced: settingsSynced || config.syncReaderSettings,
            extensionsSynced: config.syncExtensions,
            errors: errors
        )

        var refreshedCfg = repository.loadCloudSyncConfig()
        refreshedCfg.lastSyncTimeMs = BookItem.nowMs()
        refreshedCfg.lastSyncSummary = report.toDisplaySummary()
        try requireSaved(repository.saveCloudSyncConfig(refreshedCfg), config: config, errors: errors)
        onConfigUpdated(refreshedCfg)

        return report
    }

    /// The books on this device, with a fingerprint.
    private func loadLocalBooks() -> [BookItem] {
        repository.loadBooks()
            .filter { $0.format != .ONLINE }
            .map { book in
                let fileURL = repository.resolveBookFileURL(book)
                guard book.contentHash.isEmpty && FileManager.default.fileExists(atPath: fileURL.path) else { return book }
                var copy = book
                copy.contentHash = repository.computeFastFingerprint(fileURL: fileURL)
                if copy.fileSizeBytes <= 0 { copy.fileSizeBytes = fileSize(fileURL) }
                return copy
            }
    }

    /// The shelf of this device merged with the record in the cloud. Nothing is changed by making one.
    private struct BookMerge {
        /// Those on this device, with their id in the cloud.
        var books: [BookItem] = []
        /// From the id on this device to the one in the cloud, where they differ.
        var idRemap: [String: String] = [:]
        var remoteOnly: [RemoteBookRecord] = []
        var killedLocal: [BookItem] = []
        var killedRemote: [RemoteBookRecord] = []
        var deletedBooks: [DeletedBookTombstone] = []
    }

    /// What a sync saves on this device and uploads.
    private struct MergedState {
        var books: [BookItem]
        /// `books` and those that only the cloud has.
        var records: [RemoteBookRecord] = []
        var deletedBooks: [DeletedBookTombstone] = []
        /// Names in the cloud of the files of deleted books.
        var deletedBookFiles: Set<String> = []
        /// Those of `deletedBookFiles` that the record in the cloud still had.
        var killedRemoteFiles: Set<String> = []
        var bookmarks: [BookmarkItem] = []
        var deletedBookmarkIds: Set<String> = []
        var onlineWorks: [OnlineWorkRecord] = []
        var deletedOnlineWorkKeys: Set<String> = []
        var savedFolders: [String: Int64] = [:]
        var deletedFolders: [String: Int64] = [:]
    }

    private func mergeBooks(
        local: [BookItem],
        remote: [RemoteBookRecord],
        deletedBooks: [DeletedBookTombstone],
        remoteSupportsFolders: Bool
    ) -> BookMerge {
        var result = BookMerge(deletedBooks: deletedBooks)
        var remoteBooks: [RemoteBookRecord] = []
        for rb in remote {
            let tombstone = findMatchingTombstone(
                id: rb.id,
                contentHash: rb.contentHash,
                sourceFileName: rb.sourceFileName,
                fileSizeBytes: rb.fileSizeBytes,
                tombstones: deletedBooks
            )
            if isKilledByTombstone(bookAddedTime: rb.addedTime, tombstone: tombstone) {
                result.killedRemote.append(rb)
            } else {
                remoteBooks.append(rb)
            }
        }

        var matchedRemoteIds: Set<String> = []
        for local in local {
            let tombstone = findMatchingTombstone(
                id: local.id,
                contentHash: local.contentHash,
                sourceFileName: local.sourceFileName,
                fileSizeBytes: local.fileSizeBytes,
                tombstones: deletedBooks
            )
            if isKilledByTombstone(bookAddedTime: local.addedTime, tombstone: tombstone) {
                result.killedLocal.append(local)
                continue
            }
            guard let remoteMatch = findMatchingRemoteBook(
                local: local, remoteBooks: remoteBooks, alreadyMatchedIds: matchedRemoteIds
            ) else {
                result.books.append(local)
                continue
            }
            matchedRemoteIds.insert(remoteMatch.id)
            var merged = local
            if local.id != remoteMatch.id {
                result.idRemap[local.id] = remoteMatch.id
                merged.id = remoteMatch.id
            }
            merged.addedTime = max(local.addedTime, remoteMatch.addedTime)
            if remoteMatch.lastReadTime > local.lastReadTime {
                if !remoteMatch.tags.isEmpty || remoteSupportsFolders { merged.tags = remoteMatch.tags }
                if remoteMatch.hasFolderPathKey { merged.folderPath = remoteMatch.folderPath }
                merged.lastChapterIndex = remoteMatch.lastChapterIndex
                merged.lastCharOffset = remoteMatch.lastCharOffset
                merged.lastPageIndex = remoteMatch.lastPageIndex
                merged.lastReadTime = remoteMatch.lastReadTime
                merged.contentType = remoteMatch.contentType
                merged.readingProgress = remoteMatch.readingProgress
                merged.isRead = remoteMatch.isRead
                merged.hasStartedReading = remoteMatch.hasStartedReading
            }
            result.books.append(merged)
        }
        result.remoteOnly = remoteBooks.filter { !matchedRemoteIds.contains($0.id) }
        return result
    }

    /// Stops the sync if its result could not be saved on this device. The error is counted with the `errors` that sync
    /// already had, so that it is still visible after the app is reopened, unless that cannot be saved either.
    private func requireSaved(_ result: Result<Void, Error>, config: CloudSyncConfig, errors: [String]) throws {
        guard case .failure(let error) = result else { return }
        var stored = repository.loadCloudSyncConfig()
        // An unreadable configuration loads as an empty one. Saving that would erase the sign-in.
        if stored.isActiveProviderConfigured {
            stored.lastSyncTimeMs = BookItem.nowMs()
            stored.lastSyncSummary =
                "[\(config.activeProvider.label)] 無法寫入這台裝置的同步資料，同步已中止 · \(errors.count + 1) 項異常"
            repository.saveCloudSyncConfig(stored)
        }
        throw CloudSyncError("無法寫入這台裝置的同步資料，這次同步已中止：\(error.localizedDescription)")
    }

    private func fetchOnlineWorkCover(sourceId: String, url: String) async -> Data? {
        if ExtensionRuntime.shared.isRunning,
           let data = await SourceCoverView.fetchRawCoverData(sourceId: sourceId, url: url),
           !data.isEmpty {
            return data
        }
        guard let parsed = URL(string: url),
              let scheme = parsed.scheme?.lowercased(),
              scheme == "http" || scheme == "https" else {
            return nil
        }
        var req = URLRequest(url: parsed, timeoutInterval: 8)
        req.setValue(ExtensionRuntime.shared.effectiveUserAgent, forHTTPHeaderField: "User-Agent")
        if let (data, resp) = try? await URLSession.shared.data(for: req),
           let http = resp as? HTTPURLResponse,
           (200..<300).contains(http.statusCode),
           !data.isEmpty {
            return data
        }
        return nil
    }

    // MARK: - Serialization & Matching

    private struct RemoteBookRecord {
        var id: String
        var title: String
        var author: String
        var format: BookFormat
        var contentType: BookContentType
        var ext: String
        var remoteFileName: String
        var tags: [String]
        var folderPath: String
        var hasFolderPathKey: Bool
        var lastChapterIndex: Int
        var lastCharOffset: Int
        var lastPageIndex: Int
        var lastReadTime: Int64
        var addedTime: Int64
        var sourceFileName: String
        var fileSizeBytes: Int64
        var contentHash: String
        var readingProgress: Float
        var isRead: Bool
        var hasStartedReading: Bool
    }

    private func resolveBookExtension(_ book: BookItem) -> String {
        let rawExt = URL(fileURLWithPath: book.localPath).pathExtension.lowercased()
        return rawExt.isEmpty ? book.format.rawValue.lowercased() : rawExt
    }

    private func buildRemoteBookFileName(_ book: BookItem) -> String {
        "\(book.id).\(resolveBookExtension(book))"
    }

    private func toRemoteBookRecord(_ book: BookItem) -> RemoteBookRecord {
        let ext = resolveBookExtension(book)
        return RemoteBookRecord(
            id: book.id,
            title: book.title,
            author: book.author,
            format: book.format,
            contentType: book.contentType,
            ext: ext,
            remoteFileName: "\(book.id).\(ext)",
            tags: repository.sanitizeTags(book.tags),
            folderPath: FolderPaths.normalize(book.folderPath),
            hasFolderPathKey: true,
            lastChapterIndex: book.lastChapterIndex,
            lastCharOffset: book.lastCharOffset,
            lastPageIndex: book.lastPageIndex,
            lastReadTime: book.lastReadTime,
            addedTime: book.addedTime,
            sourceFileName: book.sourceFileName,
            fileSizeBytes: book.fileSizeBytes,
            contentHash: book.contentHash,
            readingProgress: book.readingProgress,
            isRead: book.isRead,
            hasStartedReading: book.hasStartedReading
        )
    }

    private func findMatchingRemoteBook(
        local: BookItem,
        remoteBooks: [RemoteBookRecord],
        alreadyMatchedIds: Set<String>
    ) -> RemoteBookRecord? {
        let candidates = remoteBooks.filter { !alreadyMatchedIds.contains($0.id) }
        if let exact = candidates.first(where: { $0.id == local.id }) {
            return exact
        }
        if !local.contentHash.isEmpty,
           let byHash = candidates.first(where: { !$0.contentHash.isEmpty && $0.contentHash == local.contentHash }) {
            return byHash
        }
        if !local.sourceFileName.isEmpty && local.fileSizeBytes > 0,
           let byNameSize = candidates.first(where: {
               $0.sourceFileName.caseInsensitiveCompare(local.sourceFileName) == .orderedSame &&
                   $0.fileSizeBytes == local.fileSizeBytes
           }) {
            return byNameSize
        }
        return nil
    }

    private func parseRemoteBooks(_ root: [String: Any]?) -> [RemoteBookRecord] {
        guard let arr = root?["books"] as? [[String: Any]] else { return [] }
        let now = BookItem.nowMs()
        return arr.compactMap { obj in
            let id = ((obj["id"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            guard !id.isEmpty else { return nil }
            let fmt = BookFormat(rawValue: (obj["format"] as? String) ?? "TXT") ?? .TXT
            let ct = BookContentType(rawValue: (obj["contentType"] as? String) ?? "TEXT") ?? .TEXT
            let ext = (obj["ext"] as? String) ?? fmt.rawValue.lowercased()
            let tags: [String] = {
                if let tArr = obj["tags"] as? [String] {
                    return repository.sanitizeTags(tArr)
                }
                let legacy = ((obj["groupName"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                return (!legacy.isEmpty && legacy != "未分類") ? [legacy] : []
            }()
            let prog = min(1.0, max(0.0, (obj["readingProgress"] as? NSNumber)?.floatValue ?? 0))
            let hasFolderKey = obj["folderPath"] != nil

            return RemoteBookRecord(
                id: id,
                title: (obj["title"] as? String) ?? "未命名",
                author: (obj["author"] as? String) ?? "未知作者",
                format: fmt,
                contentType: ct,
                ext: ext,
                remoteFileName: (obj["remoteFileName"] as? String) ?? "\(id).\(fmt.rawValue.lowercased())",
                tags: tags,
                folderPath: FolderPaths.normalize((obj["folderPath"] as? String) ?? ""),
                hasFolderPathKey: hasFolderKey,
                lastChapterIndex: max(0, (obj["lastChapterIndex"] as? NSNumber)?.intValue ?? 0),
                lastCharOffset: max(0, (obj["lastCharOffset"] as? NSNumber)?.intValue ?? 0),
                lastPageIndex: max(0, (obj["lastPageIndex"] as? NSNumber)?.intValue ?? 0),
                lastReadTime: (obj["lastReadTime"] as? NSNumber)?.int64Value ?? 0,
                addedTime: (obj["addedTime"] as? NSNumber)?.int64Value ?? 0,
                sourceFileName: (obj["sourceFileName"] as? String) ?? "",
                fileSizeBytes: (obj["fileSizeBytes"] as? NSNumber)?.int64Value ?? 0,
                contentHash: (obj["contentHash"] as? String) ?? "",
                readingProgress: prog,
                isRead: (obj["isRead"] as? Bool) ?? false,
                hasStartedReading: (obj["hasStartedReading"] as? Bool) ?? false
            )
        }
    }

    private func parseRemoteBookmarks(_ root: [String: Any]?) -> [BookmarkItem] {
        guard let arr = root?["bookmarks"] as? [[String: Any]] else { return [] }
        let now = BookItem.nowMs()
        return arr.compactMap { obj in
            let id = ((obj["id"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let bookId = ((obj["bookId"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            guard !id.isEmpty && !bookId.isEmpty else { return nil }
            return BookmarkItem(
                id: id,
                bookId: bookId,
                chapterIndex: (obj["chapterIndex"] as? NSNumber)?.intValue ?? 0,
                chapterTitle: (obj["chapterTitle"] as? String) ?? "",
                charOffset: (obj["charOffset"] as? NSNumber)?.intValue ?? 0,
                preview: (obj["preview"] as? String) ?? "",
                createdAt: (obj["createdAt"] as? NSNumber)?.int64Value ?? now
            )
        }
    }

    private func parseRemoteStringSet(_ root: [String: Any]?, key: String) -> Set<String> {
        guard let arr = root?[key] as? [String] else { return [] }
        return Set(arr.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty })
    }

    private func parseRemoteFolderTimestamps(_ root: [String: Any]?, key: String) -> [String: Int64] {
        guard let dict = root?[key] as? [String: Any] else { return [:] }
        var out: [String: Int64] = [:]
        for (raw, val) in dict {
            let norm = FolderPaths.normalize(raw)
            let ts = (val as? NSNumber)?.int64Value ?? 1
            if !norm.isEmpty {
                out[norm] = max(out[norm] ?? 0, max(1, ts))
            }
        }
        return out
    }

    private func mergeFolderTimestamps(
        localSaved: [String: Int64],
        remoteSaved: [String: Int64],
        localDeleted: [String: Int64],
        remoteDeleted: [String: Int64],
        liveBookFolders: Set<String>
    ) -> ([String: Int64], [String: Int64]) {
        var expandedSaved: [String: Int64] = [:]
        for (p, ts) in localSaved {
            for anc in FolderPaths.ancestorsAndSelf(p) {
                expandedSaved[anc] = max(expandedSaved[anc] ?? 0, ts)
            }
        }
        for (p, ts) in remoteSaved {
            for anc in FolderPaths.ancestorsAndSelf(p) {
                expandedSaved[anc] = max(expandedSaved[anc] ?? 0, ts)
            }
        }
        let allPaths = Set(
            Array(expandedSaved.keys) +
                Array(localDeleted.keys) +
                Array(remoteDeleted.keys) +
                Array(liveBookFolders)
        )
        .map { FolderPaths.normalize($0) }
        .filter { !$0.isEmpty }
        .sorted()

        var outSaved: [String: Int64] = [:]
        var outDeleted: [String: Int64] = [:]
        for p in allPaths {
            let sTs = expandedSaved[p] ?? 0
            let dTs = max(localDeleted[p] ?? 0, remoteDeleted[p] ?? 0)
            if liveBookFolders.contains(p) {
                outSaved[p] = max(sTs, max(dTs + 1, 1))
            } else if sTs >= dTs && sTs > 0 {
                outSaved[p] = sTs
            } else if dTs > 0 {
                outDeleted[p] = dTs
            }
        }
        return (outSaved, outDeleted)
    }

    private func mergeOnlineWorks(
        localWorks: [OnlineWorkRecord],
        remoteWorks: [OnlineWorkRecord],
        localDeleted: Set<String>,
        remoteDeleted: Set<String>,
        remoteSupportsFolders: Bool
    ) -> ([OnlineWorkRecord], Set<String>) {
        let localByKey = Dictionary(localWorks.map { ($0.syncKey, $0) }, uniquingKeysWith: { _, last in last })
        let remoteByKey = Dictionary(remoteWorks.map { ($0.syncKey, $0) }, uniquingKeysWith: { _, last in last })
        let allKeys = Set(localByKey.keys).union(remoteByKey.keys).sorted()
        var mergedDeleted = localDeleted.union(remoteDeleted)
        var mergedList: [OnlineWorkRecord] = []

        for key in allKeys {
            let l = localByKey[key]
            let r = remoteByKey[key]
            let merged: OnlineWorkRecord
            if let l, let r {
                let preferRemoteMeta = r.lastUpdate > l.lastUpdate
                let preferRemoteShelf = r.lastReadTime > l.lastReadTime
                let allChUrls = Set(l.chapterProgress.keys).union(r.chapterProgress.keys)
                var mergedProg: [String: OnlineChapterProgress] = [:]
                for chUrl in allChUrls {
                    let lp = l.chapterProgress[chUrl]
                    let rp = r.chapterProgress[chUrl]
                    if let lp, let rp {
                        if rp.lastReadTime > lp.lastReadTime {
                            mergedProg[chUrl] = rp
                        } else if lp.lastReadTime > rp.lastReadTime {
                            mergedProg[chUrl] = lp
                        } else {
                            mergedProg[chUrl] = OnlineChapterProgress(
                                chapterUrl: chUrl,
                                read: lp.read || rp.read,
                                lastPageRead: max(lp.lastPageRead, rp.lastPageRead),
                                pagesLeft: min(lp.pagesLeft, rp.pagesLeft),
                                lastReadTime: lp.lastReadTime
                            )
                        }
                    } else if let lp {
                        mergedProg[chUrl] = lp
                    } else if let rp {
                        mergedProg[chUrl] = rp
                    }
                }
                let chosenChapters: [SourceChapter] = {
                    if preferRemoteMeta && !r.chapters.isEmpty { return r.chapters }
                    if !l.chapters.isEmpty { return l.chapters }
                    return r.chapters
                }()
                let inShelf = preferRemoteShelf ? r.inShelf : l.inShelf
                if inShelf { mergedDeleted.remove(key) }
                let chosenFolder: String = {
                    if !inShelf { return "" }
                    if remoteSupportsFolders && preferRemoteShelf { return FolderPaths.normalize(r.folderPath) }
                    if !remoteSupportsFolders && !l.folderPath.isEmpty { return FolderPaths.normalize(l.folderPath) }
                    return FolderPaths.normalize(preferRemoteShelf ? r.folderPath : l.folderPath)
                }()
                let chosenSourceName = (preferRemoteMeta ? r.sourceName : l.sourceName).isEmpty
                    ? (r.sourceName.isEmpty ? l.sourceName : r.sourceName)
                    : (preferRemoteMeta ? r.sourceName : l.sourceName)
                let chosenTitle = (preferRemoteMeta ? r.title : l.title).isEmpty
                    ? (r.title.isEmpty ? l.title : r.title)
                    : (preferRemoteMeta ? r.title : l.title)
                merged = OnlineWorkRecord(
                    sourceId: l.sourceId,
                    sourceName: chosenSourceName,
                    workUrl: l.workUrl,
                    title: chosenTitle,
                    author: (preferRemoteMeta ? r.author : l.author) ?? l.author ?? r.author,
                    artist: (preferRemoteMeta ? r.artist : l.artist) ?? l.artist ?? r.artist,
                    description: (preferRemoteMeta ? r.description : l.description) ?? l.description ?? r.description,
                    genre: (preferRemoteMeta ? r.genre : l.genre) ?? l.genre ?? r.genre,
                    status: (preferRemoteMeta && r.status != 0) ? r.status : (l.status != 0 ? l.status : r.status),
                    thumbnailUrl: (preferRemoteMeta ? r.thumbnailUrl : l.thumbnailUrl) ?? l.thumbnailUrl ?? r.thumbnailUrl,
                    initialized: l.initialized || r.initialized,
                    updateStrategy: preferRemoteMeta ? r.updateStrategy : l.updateStrategy,
                    memoJson: (preferRemoteMeta && r.memoJson != "{}") ? r.memoJson : l.memoJson,
                    inShelf: inShelf,
                    tags: repository.sanitizeTags(preferRemoteShelf ? r.tags : l.tags),
                    folderPath: chosenFolder,
                    isMarkedRead: preferRemoteShelf ? r.isMarkedRead : l.isMarkedRead,
                    addedTime: min(l.addedTime, r.addedTime),
                    lastReadTime: max(l.lastReadTime, r.lastReadTime),
                    lastUpdate: max(l.lastUpdate, r.lastUpdate),
                    chapters: chosenChapters,
                    chapterProgress: mergedProg
                )
            } else if var l {
                if remoteDeleted.contains(key) && !localDeleted.contains(key) {
                    l.inShelf = false
                }
                l.folderPath = l.inShelf ? FolderPaths.normalize(l.folderPath) : ""
                if l.inShelf { mergedDeleted.remove(key) }
                merged = l
            } else if var rw = r {
                if localDeleted.contains(key) {
                    rw.inShelf = false
                }
                rw.folderPath = rw.inShelf ? FolderPaths.normalize(rw.folderPath) : ""
                if rw.inShelf { mergedDeleted.remove(key) }
                merged = rw
            } else {
                continue
            }
            mergedList.append(merged)
        }
        return (mergedList, mergedDeleted)
    }

    private func parseRemoteOnlineWorks(_ root: [String: Any]?) -> [OnlineWorkRecord] {
        guard let arr = root?["onlineWorks"] as? [[String: Any]] else { return [] }
        let now = BookItem.nowMs()
        return arr.compactMap { obj in
            let sourceId = ((obj["sourceId"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let workUrl = ((obj["workUrl"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            guard !sourceId.isEmpty && !workUrl.isEmpty else { return nil }

            let chapters: [SourceChapter] = ((obj["chapters"] as? [[String: Any]]) ?? []).compactMap { cObj in
                let cUrl = ((cObj["url"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                guard !cUrl.isEmpty else { return nil }
                let scanlatorRaw = ((cObj["scanlator"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                let memoRaw = (cObj["memoJson"] as? String) ?? "{}"
                let decodedMemo: [String: JSONValue] = {
                    guard let d = memoRaw.data(using: .utf8),
                          let m = try? JSONDecoder().decode([String: JSONValue].self, from: d) else {
                        return [:]
                    }
                    return m
                }()
                return SourceChapter(
                    url: cUrl,
                    name: (cObj["name"] as? String) ?? cUrl,
                    dateUpload: (cObj["dateUpload"] as? NSNumber)?.int64Value ?? 0,
                    chapterNumber: (cObj["chapterNumber"] as? NSNumber)?.doubleValue ?? -1,
                    scanlator: scanlatorRaw.isEmpty ? nil : scanlatorRaw,
                    memo: decodedMemo
                )
            }

            var progMap: [String: OnlineChapterProgress] = [:]
            for pObj in ((obj["chapterProgress"] as? [[String: Any]]) ?? []) {
                let chUrl = ((pObj["chapterUrl"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                guard !chUrl.isEmpty else { continue }
                progMap[chUrl] = OnlineChapterProgress(
                    chapterUrl: chUrl,
                    read: (pObj["read"] as? Bool) ?? false,
                    lastPageRead: max(0, (pObj["lastPageRead"] as? NSNumber)?.intValue ?? 0),
                    pagesLeft: max(0, (pObj["pagesLeft"] as? NSNumber)?.intValue ?? 0),
                    lastReadTime: (pObj["lastReadTime"] as? NSNumber)?.int64Value ?? 0
                )
            }

            let tags = repository.sanitizeTags((obj["tags"] as? [String]) ?? [])
            func nonBlank(_ k: String) -> String? {
                let s = ((obj[k] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                return s.isEmpty ? nil : s
            }

            return OnlineWorkRecord(
                sourceId: sourceId,
                sourceName: nonBlank("sourceName") ?? sourceId,
                workUrl: workUrl,
                title: nonBlank("title") ?? workUrl,
                author: nonBlank("author"),
                artist: nonBlank("artist"),
                description: nonBlank("description"),
                genre: nonBlank("genre"),
                status: (obj["status"] as? NSNumber)?.intValue ?? 0,
                thumbnailUrl: nonBlank("thumbnailUrl"),
                initialized: (obj["initialized"] as? Bool) ?? false,
                updateStrategy: nonBlank("updateStrategy") ?? "ALWAYS_UPDATE",
                memoJson: (obj["memoJson"] as? String) ?? "{}",
                inShelf: (obj["inShelf"] as? Bool) ?? false,
                tags: tags,
                folderPath: FolderPaths.normalize((obj["folderPath"] as? String) ?? ""),
                isMarkedRead: (obj["isMarkedRead"] as? Bool) ?? false,
                addedTime: (obj["addedTime"] as? NSNumber)?.int64Value ?? now,
                lastReadTime: (obj["lastReadTime"] as? NSNumber)?.int64Value ?? 0,
                lastUpdate: (obj["lastUpdate"] as? NSNumber)?.int64Value ?? 0,
                chapters: chapters,
                chapterProgress: progMap
            )
        }
    }

    private func parseRemoteDeletedBooks(_ root: [String: Any]?) -> [DeletedBookTombstone] {
        guard let arr = root?["deletedBooks"] as? [[String: Any]] else { return [] }
        return arr.compactMap { obj in
            let id = ((obj["id"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let deletedAt = (obj["deletedAtMs"] as? NSNumber)?.int64Value ?? 0
            guard !id.isEmpty && deletedAt > 0 else { return nil }
            return DeletedBookTombstone(
                id: id,
                contentHash: ((obj["contentHash"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines),
                remoteFileName: ((obj["remoteFileName"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines),
                sourceFileName: ((obj["sourceFileName"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines),
                fileSizeBytes: max(0, (obj["fileSizeBytes"] as? NSNumber)?.int64Value ?? 0),
                deletedAtMs: deletedAt
            )
        }
    }

    private func tombstoneMatchesBook(
        tombstone: DeletedBookTombstone,
        id: String,
        contentHash: String,
        sourceFileName: String,
        fileSizeBytes: Int64
    ) -> Bool {
        if tombstone.id == id { return true }
        if !contentHash.isEmpty && !tombstone.contentHash.isEmpty && tombstone.contentHash == contentHash {
            return true
        }
        if !sourceFileName.isEmpty && fileSizeBytes > 0 &&
            !tombstone.sourceFileName.isEmpty && tombstone.fileSizeBytes > 0 &&
            tombstone.sourceFileName.caseInsensitiveCompare(sourceFileName) == .orderedSame &&
            tombstone.fileSizeBytes == fileSizeBytes {
            return true
        }
        return false
    }

    private func findMatchingTombstone(
        id: String,
        contentHash: String,
        sourceFileName: String,
        fileSizeBytes: Int64,
        tombstones: [DeletedBookTombstone]
    ) -> DeletedBookTombstone? {
        tombstones
            .filter {
                tombstoneMatchesBook(
                    tombstone: $0,
                    id: id,
                    contentHash: contentHash,
                    sourceFileName: sourceFileName,
                    fileSizeBytes: fileSizeBytes
                )
            }
            .max { $0.deletedAtMs < $1.deletedAtMs }
    }

    private func isKilledByTombstone(bookAddedTime: Int64, tombstone: DeletedBookTombstone?) -> Bool {
        guard let tombstone else { return false }
        return bookAddedTime <= tombstone.deletedAtMs
    }

    private func mergeDeletedBookTombstones(
        local: [DeletedBookTombstone],
        remote: [DeletedBookTombstone]
    ) -> [DeletedBookTombstone] {
        var merged: [DeletedBookTombstone] = []
        for candidate in (local + remote) {
            guard !candidate.id.isEmpty && candidate.deletedAtMs > 0 else { continue }
            if let idx = merged.firstIndex(where: { cur in
                cur.id == candidate.id ||
                    (!candidate.contentHash.isEmpty && !cur.contentHash.isEmpty && cur.contentHash == candidate.contentHash)
            }) {
                let prev = merged[idx]
                var newer = candidate.deletedAtMs >= prev.deletedAtMs ? candidate : prev
                let older = candidate.deletedAtMs >= prev.deletedAtMs ? prev : candidate
                if newer.contentHash.isEmpty { newer.contentHash = older.contentHash }
                if newer.remoteFileName.isEmpty { newer.remoteFileName = older.remoteFileName }
                if newer.sourceFileName.isEmpty { newer.sourceFileName = older.sourceFileName }
                if newer.fileSizeBytes <= 0 { newer.fileSizeBytes = older.fileSizeBytes }
                merged[idx] = newer
            } else {
                merged.append(candidate)
            }
        }
        return Array(merged.sorted { $0.deletedAtMs > $1.deletedAtMs }.prefix(5000))
    }

    private func extractUninstalledExtensionApkNames(_ extensionsObj: [String: Any]) -> Set<String> {
        var installedPkgs: Set<String> = []
        if let arr = extensionsObj["installedExtensions"] as? [[String: Any]] {
            for item in arr {
                if let pkg = (item["pkgName"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
                   !pkg.isEmpty {
                    installedPkgs.insert(pkg)
                }
            }
        }
        var out: Set<String> = []
        if let uninstObj = extensionsObj["uninstalledExtensions"] as? [String: Any] {
            for (rawPkg, rawTs) in uninstObj {
                let pkg = rawPkg.trimmingCharacters(in: .whitespacesAndNewlines)
                let ts = (rawTs as? NSNumber)?.int64Value ?? 0
                if !pkg.isEmpty && !installedPkgs.contains(pkg) && ts > 0 {
                    out.insert("\(Self.extApkCloudPrefix)\(pkg).apk")
                }
            }
        }
        return out
    }

    private func buildSyncStateJson(
        books: [RemoteBookRecord],
        deletedBooks: [DeletedBookTombstone] = [],
        bookmarks: [BookmarkItem],
        deletedBookmarkIds: Set<String>,
        onlineWorks: [OnlineWorkRecord],
        deletedOnlineWorkKeys: Set<String>,
        folderTimestamps: [String: Int64],
        deletedFolderTimestamps: [String: Int64],
        deviceSettingsProfiles: [String: [String: Any]]? = nil,
        settingsUpdatedAtMs: Int64,
        extensionsBackup: [String: Any]? = nil
    ) -> [String: Any] {
        let booksArr: [[String: Any]] = books.map { b in
            [
                "id": b.id,
                "title": b.title,
                "author": b.author,
                "format": b.format.rawValue,
                "contentType": b.contentType.rawValue,
                "ext": b.ext,
                "remoteFileName": b.remoteFileName,
                "tags": repository.sanitizeTags(b.tags),
                "folderPath": FolderPaths.normalize(b.folderPath),
                "lastChapterIndex": b.lastChapterIndex,
                "lastCharOffset": b.lastCharOffset,
                "lastPageIndex": b.lastPageIndex,
                "lastReadTime": b.lastReadTime,
                "addedTime": b.addedTime,
                "sourceFileName": b.sourceFileName,
                "fileSizeBytes": b.fileSizeBytes,
                "contentHash": b.contentHash,
                "readingProgress": Double(b.readingProgress),
                "isRead": b.isRead,
                "hasStartedReading": b.hasStartedReading
            ]
        }

        let bmArr: [[String: Any]] = bookmarks.map { bm in
            [
                "id": bm.id,
                "bookId": bm.bookId,
                "chapterIndex": bm.chapterIndex,
                "chapterTitle": bm.chapterTitle,
                "charOffset": bm.charOffset,
                "preview": bm.preview,
                "createdAt": bm.createdAt
            ]
        }

        let onlineArr: [[String: Any]] = onlineWorks.map { w in
            let chaptersArr: [[String: Any]] = w.chapters.map { ch in
                let memoJson: String = {
                    guard !ch.memo.isEmpty,
                          let d = try? JSONEncoder().encode(ch.memo),
                          let s = String(data: d, encoding: .utf8) else {
                        return "{}"
                    }
                    return s
                }()
                return [
                    "url": ch.url,
                    "name": ch.name,
                    "dateUpload": ch.dateUpload,
                    "chapterNumber": ch.chapterNumber,
                    "scanlator": ch.scanlator ?? "",
                    "memoJson": memoJson
                ]
            }
            let progArr: [[String: Any]] = w.chapterProgress.values.map { p in
                [
                    "chapterUrl": p.chapterUrl,
                    "read": p.read,
                    "lastPageRead": p.lastPageRead,
                    "pagesLeft": p.pagesLeft,
                    "lastReadTime": p.lastReadTime
                ]
            }
            return [
                "syncKey": w.syncKey,
                "sourceId": w.sourceId,
                "sourceName": w.sourceName,
                "workUrl": w.workUrl,
                "title": w.title,
                "author": w.author ?? "",
                "artist": w.artist ?? "",
                "description": w.description ?? "",
                "genre": w.genre ?? "",
                "status": w.status,
                "thumbnailUrl": w.thumbnailUrl ?? "",
                "initialized": w.initialized,
                "updateStrategy": w.updateStrategy,
                "memoJson": w.memoJson,
                "inShelf": w.inShelf,
                "tags": repository.sanitizeTags(w.tags),
                "folderPath": FolderPaths.normalize(w.folderPath),
                "isMarkedRead": w.isMarkedRead,
                "addedTime": w.addedTime,
                "lastReadTime": w.lastReadTime,
                "lastUpdate": w.lastUpdate,
                "chapters": chaptersArr,
                "chapterProgress": progArr
            ]
        }

        var cleanFolderTs: [String: Int64] = [:]
        for (p, ts) in folderTimestamps {
            let norm = FolderPaths.normalize(p)
            if !norm.isEmpty && ts > 0 { cleanFolderTs[norm] = ts }
        }

        var cleanDelFolderTs: [String: Int64] = [:]
        for (p, ts) in deletedFolderTimestamps {
            let norm = FolderPaths.normalize(p)
            if !norm.isEmpty && ts > 0 { cleanDelFolderTs[norm] = ts }
        }

        let delBooksArr: [[String: Any]] = deletedBooks.map { t in
            [
                "id": t.id,
                "contentHash": t.contentHash,
                "remoteFileName": t.remoteFileName,
                "sourceFileName": t.sourceFileName,
                "fileSizeBytes": t.fileSizeBytes,
                "deletedAtMs": t.deletedAtMs
            ]
        }

        var root: [String: Any] = [
            "schemaVersion": 2,
            "updatedAtMs": BookItem.nowMs(),
            "books": booksArr,
            "deletedBooks": delBooksArr,
            "bookmarks": bmArr,
            "deletedBookmarkIds": Array(deletedBookmarkIds),
            "onlineWorks": onlineArr,
            "deletedOnlineWorkKeys": Array(deletedOnlineWorkKeys),
            "folderTimestamps": cleanFolderTs,
            "deletedFolderTimestamps": cleanDelFolderTs,
            "settingsUpdatedAtMs": settingsUpdatedAtMs
        ]
        if let deviceSettingsProfiles, !deviceSettingsProfiles.isEmpty {
            root["deviceSettingsProfiles"] = deviceSettingsProfiles
        }
        if let extensionsBackup {
            root["extensionsBackup"] = extensionsBackup
        }
        return root
    }

    // MARK: - Local ZIP Backup Export & Restore (Cross-Platform Compatible with Android)

    private static func addFileToArchive(_ archive: ZIPFoundation.Archive, entryPath: String, fileURL: URL) throws {
        let fh = try FileHandle(forReadingFrom: fileURL)
        defer { try? fh.close() }
        let fileSize = Int64((try? fh.seekToEnd()) ?? 0)
        try? fh.seek(toOffset: 0)
        try archive.addEntry(
            with: entryPath,
            type: .file,
            uncompressedSize: fileSize,
            compressionMethod: .none
        ) { position, size in
            try? fh.seek(toOffset: UInt64(position))
            return (try? fh.read(upToCount: size)) ?? Data()
        }
    }

    func exportLocalBackupZip(
        includeBookFiles: Bool,
        onProgress: @escaping @Sendable (String) async -> Void
    ) async throws -> (URL, String) {
        await CloudSyncGate.shared.acquire()
        do {
            let result = try await performExportLocalBackupZip(includeBookFiles: includeBookFiles, onProgress: onProgress)
            await CloudSyncGate.shared.release()
            return result
        } catch {
            await CloudSyncGate.shared.release()
            throw error
        }
    }

    private func performExportLocalBackupZip(
        includeBookFiles: Bool,
        onProgress: @escaping @Sendable (String) async -> Void
    ) async throws -> (URL, String) {
        await onProgress("正在收集書架、設定、儲存庫與擴充套件資料…")
        let fm = FileManager.default
        let localBooks: [BookItem] = repository.loadBooks()
            .filter { $0.format != .ONLINE }
            .map { book in
                let fileURL = repository.resolveBookFileURL(book)
                if book.contentHash.isEmpty && fm.fileExists(atPath: fileURL.path) {
                    var copy = book
                    copy.contentHash = repository.computeFastFingerprint(fileURL: fileURL)
                    if copy.fileSizeBytes <= 0,
                       let sz = (try? fm.attributesOfItem(atPath: fileURL.path)[.size] as? NSNumber)?.int64Value {
                        copy.fileSizeBytes = sz
                    }
                    return copy
                }
                return book
            }

        let extDict = await extensions.exportBackupDict()
        let onlineWorks = OnlineLibraryStore.shared.getAllWorks()
        let stateObj = buildSyncStateJson(
            books: localBooks.map { toRemoteBookRecord($0) },
            deletedBooks: repository.loadDeletedBookTombstones(),
            bookmarks: repository.loadAllBookmarks(),
            deletedBookmarkIds: repository.loadDeletedBookmarkIds(),
            onlineWorks: onlineWorks,
            deletedOnlineWorkKeys: OnlineLibraryStore.shared.getDeletedWorkKeys(),
            folderTimestamps: repository.loadSavedFolderTimestamps(),
            deletedFolderTimestamps: repository.loadDeletedFolderTimestamps(),
            deviceSettingsProfiles: repository.buildLocalBackupDeviceProfilesDict(),
            settingsUpdatedAtMs: max(repository.loadSettingsUpdatedAtMs(), BookItem.nowMs()),
            extensionsBackup: extDict
        )
        let stateData = try JSONSerialization.data(withJSONObject: stateObj, options: [.prettyPrinted])

        let df = DateFormatter()
        df.dateFormat = "yyyyMMdd-HHmm"
        let stamp = df.string(from: Date())
        let zipURL = fm.temporaryDirectory.appendingPathComponent("Readify-Backup-\(stamp).zip")
        try? fm.removeItem(at: zipURL)

        let archive = try ZIPFoundation.Archive(url: zipURL, accessMode: .create, pathEncoding: .utf8)
        try archive.addEntry(
            with: Self.backupStateFile,
            type: .file,
            uncompressedSize: Int64(stateData.count),
            compressionMethod: .deflate
        ) { pos, size in
            let start = Int(pos)
            let end = min(stateData.count, start + size)
            return stateData.subdata(in: start..<end)
        }

        var packedExts = 0
        let extApks = await extensions.getLocalExtensionApkFiles()
        for (pkg, apkURL) in extApks {
            if fm.fileExists(atPath: apkURL.path) {
                await onProgress("正在打包擴充套件：\(pkg)…")
                try Self.addFileToArchive(archive, entryPath: "extensions/\(pkg).apk", fileURL: apkURL)
                packedExts += 1
            }
        }

        if let coverFiles = try? fm.contentsOfDirectory(at: repository.coversDir, includingPropertiesForKeys: nil) {
            for cf in coverFiles {
                var isDir: ObjCBool = false
                if fm.fileExists(atPath: cf.path, isDirectory: &isDir), !isDir.boolValue {
                    try? Self.addFileToArchive(archive, entryPath: "covers/\(cf.lastPathComponent)", fileURL: cf)
                }
            }
        }

        var packedBooks = 0
        if includeBookFiles {
            for book in localBooks {
                let fileURL = repository.resolveBookFileURL(book)
                if fm.fileExists(atPath: fileURL.path) {
                    await onProgress("正在打包書檔：\(book.title)…")
                    try Self.addFileToArchive(archive, entryPath: "books/\(buildRemoteBookFileName(book))", fileURL: fileURL)
                    packedBooks += 1
                }
            }
        }

        let reposCount = (extDict["repos"] as? [[String: Any]])?.count ?? 0
        let instCount = max((extDict["installedExtensions"] as? [[String: Any]])?.count ?? 0, packedExts)
        let onlineShelfCount = onlineWorks.filter(\.inShelf).count
        let bookPart = includeBookFiles ? "（含 \(packedBooks) 本書檔）" : ""
        let summary = "備份匯出完成：共包含 \(localBooks.count + onlineShelfCount) 本書目\(bookPart)、\(reposCount) 個儲存庫、\(instCount) 個擴充套件與來源瀏覽設定"
        return (zipURL, summary)
    }

    func importLocalBackupURL(
        _ srcURL: URL,
        onProgress: @escaping @Sendable (String) async -> Void
    ) async throws -> String {
        await CloudSyncGate.shared.acquire()
        do {
            let summary = try await performImportLocalBackupURL(srcURL, onProgress: onProgress)
            await CloudSyncGate.shared.release()
            return summary
        } catch {
            await CloudSyncGate.shared.release()
            throw error
        }
    }

    /// What a restore has saved so far. The first thing that cannot be saved stops it, and the error says what was.
    private struct RestoreProgress {
        private var covers = 0
        private var parts: [String] = []

        mutating func save(_ part: String, _ result: Result<Void, Error>) throws {
            try check(part, result)
            parts.append(part)
        }

        mutating func saveCover(_ result: Result<Void, Error>) throws {
            try check("封面", result)
            covers += 1
        }

        func check(_ part: String, _ result: Result<Void, Error>) throws {
            guard case .failure(let error) = result else { return }
            let done = (covers > 0 ? ["\(covers) 張封面"] : []) + parts
            let state = done.isEmpty
                ? "備份裡沒有任何一項還原完成。"
                : "備份只還原了一部分，已完成：\(done.joined(separator: "、"))；其餘沒有完成。"
            throw CloudSyncError(
                "無法寫入\(part)，還原已中止。\(state)請確認儲存空間後，用同一個備份檔重新還原。（\(error.localizedDescription)）"
            )
        }
    }

    /// Copies next to `dst` first, so that a copy that fails leaves neither half a file nor `dst` changed.
    private static func putRestoredFile(_ src: URL, at dst: URL) throws {
        let fm = FileManager.default
        let staged = dst.appendingPathExtension("restoring")
        try? fm.removeItem(at: staged)
        do {
            try fm.copyItem(at: src, to: staged)
            if fm.fileExists(atPath: dst.path) {
                _ = try fm.replaceItemAt(dst, withItemAt: staged)
            } else {
                try fm.moveItem(at: staged, to: dst)
            }
        } catch {
            try? fm.removeItem(at: staged)
            throw error
        }
    }

    /// The shelf of this device merged with a backup. Nothing is changed by making one.
    private struct BackupMerge {
        /// Those on this device, with their id in the backup.
        var books: [BookItem] = []
        /// From the id on this device to the one in the backup, where they differ.
        var idRemap: [String: String] = [:]
        var remoteOnly: [RemoteBookRecord] = []
    }

    private func mergeBackupBooks(
        local: [BookItem],
        remote: [RemoteBookRecord],
        remoteSupportsFolders: Bool
    ) -> BackupMerge {
        var result = BackupMerge()
        var matchedRemoteIds: Set<String> = []
        for local in local {
            guard let match = findMatchingRemoteBook(
                local: local, remoteBooks: remote, alreadyMatchedIds: matchedRemoteIds
            ) else {
                result.books.append(local)
                continue
            }
            matchedRemoteIds.insert(match.id)
            var merged = local
            if local.id != match.id {
                result.idRemap[local.id] = match.id
                merged.id = match.id
            }
            if match.lastReadTime >= local.lastReadTime {
                if !match.tags.isEmpty || remoteSupportsFolders { merged.tags = match.tags }
                if match.hasFolderPathKey { merged.folderPath = match.folderPath }
                merged.lastChapterIndex = match.lastChapterIndex
                merged.lastCharOffset = match.lastCharOffset
                merged.lastPageIndex = match.lastPageIndex
                merged.lastReadTime = match.lastReadTime
                merged.contentType = match.contentType
                merged.readingProgress = match.readingProgress
                merged.isRead = match.isRead
                merged.hasStartedReading = match.hasStartedReading
            }
            result.books.append(merged)
        }
        result.remoteOnly = remote.filter { !matchedRemoteIds.contains($0.id) }
        return result
    }

    private func performImportLocalBackupURL(
        _ srcURL: URL,
        onProgress: @escaping @Sendable (String) async -> Void
    ) async throws -> String {
        let fm = FileManager.default
        let scoped = srcURL.startAccessingSecurityScopedResource()
        defer { if scoped { srcURL.stopAccessingSecurityScopedResource() } }

        let tempDir = fm.temporaryDirectory.appendingPathComponent("restore_\(UUID().uuidString)", isDirectory: true)
        try fm.createDirectory(at: tempDir, withIntermediateDirectories: true)
        defer { try? fm.removeItem(at: tempDir) }

        await onProgress("正在讀取並解壓備份檔案…")
        let headData = try Data(contentsOf: srcURL, options: [.mappedIfSafe])
        guard !headData.isEmpty else {
            throw CloudSyncError("所選的備份檔案是空的")
        }

        let isZip = headData.count >= 4 && headData[0] == 0x50 && headData[1] == 0x4B
        let backupJson: [String: Any]
        if isZip {
            guard let archive = try? ZIPFoundation.Archive(url: srcURL, accessMode: .read, pathEncoding: .utf8) else {
                throw CloudSyncError("無法開啟備份壓縮檔 (.zip)")
            }
            var stateFileURL: URL?
            for entry in archive where entry.type == .file {
                let cleanPath = entry.path.replacingOccurrences(of: "\\", with: "/")
                    .trimmingCharacters(in: CharacterSet(charactersIn: "/"))
                guard !cleanPath.isEmpty && !cleanPath.contains("..") else { continue }
                let outFile = tempDir.appendingPathComponent(cleanPath)
                try fm.createDirectory(at: outFile.deletingLastPathComponent(), withIntermediateDirectories: true)
                try? fm.removeItem(at: outFile)
                _ = try archive.extract(entry, to: outFile)
                if cleanPath == Self.backupStateFile || cleanPath == Self.stateFile {
                    stateFileURL = outFile
                }
            }
            guard let targetJson = stateFileURL,
                  let jsonData = try? Data(contentsOf: targetJson),
                  let parsed = (try? JSONSerialization.jsonObject(with: jsonData)) as? [String: Any] else {
                throw CloudSyncError("備份檔內找不到有效的 \(Self.backupStateFile)")
            }
            backupJson = parsed
        } else {
            guard let parsed = (try? JSONSerialization.jsonObject(with: headData)) as? [String: Any] else {
                throw CloudSyncError("無法解析備份 JSON 內容")
            }
            backupJson = parsed
        }

        var progress = RestoreProgress()

        // Restore covers
        let extractedCoversDir = tempDir.appendingPathComponent("covers", isDirectory: true)
        if let coverFiles = try? fm.contentsOfDirectory(at: extractedCoversDir, includingPropertiesForKeys: nil) {
            for cf in coverFiles {
                let dst = repository.coversDir.appendingPathComponent(cf.lastPathComponent)
                let dstSize = ((try? fm.attributesOfItem(atPath: dst.path))?[.size] as? NSNumber)?.int64Value ?? 0
                if !fm.fileExists(atPath: dst.path) || dstSize <= 0 {
                    try progress.saveCover(Result { try Self.putRestoredFile(cf, at: dst) })
                }
            }
        }

        // Only decides which book files to restore. The user can go on changing things, so everything is read again below.
        let isShelfReadable = (try? repository.checkShelfReadable()) != nil
        let remoteBooks = parseRemoteBooks(backupJson).filter { $0.format != .ONLINE }
        let remoteSupportsFolders = (backupJson["folderTimestamps"] != nil) || (backupJson["deletedFolderTimestamps"] != nil)
        func mergeWithBackup() -> BackupMerge {
            mergeBackupBooks(
                local: repository.loadBooks().filter { $0.format != .ONLINE },
                remote: remoteBooks,
                remoteSupportsFolders: remoteSupportsFolders
            )
        }

        var restoredById: [String: BookItem] = [:]
        // Book files that are not on the shelf would only take up space, so a restore that stops takes them back.
        var addedBookFiles: [URL] = []
        var shelfSaved = false
        defer {
            if !shelfSaved { addedBookFiles.forEach { try? fm.removeItem(at: $0) } }
        }
        for remote in mergeWithBackup().remoteOnly {
            let safeExt = remote.ext.isEmpty ? remote.format.rawValue.lowercased() : remote.ext
            let primaryBundled = tempDir.appendingPathComponent("books/\(remote.remoteFileName)")
            let altBundled = tempDir.appendingPathComponent("books/\(remote.id).\(safeExt)")
            let bundled: URL? = {
                if fm.fileExists(atPath: primaryBundled.path) { return primaryBundled }
                if fm.fileExists(atPath: altBundled.path) { return altBundled }
                return nil
            }()
            if let bundled {
                await onProgress("正在還原書檔：\(remote.title)…")
                let relBookPath = "Books/\(remote.id).\(safeExt)"
                let destURL = repository.booksDir.appendingPathComponent("\(remote.id).\(safeExt)")
                let isNewFile = !fm.fileExists(atPath: destURL.path)
                try progress.check("書檔「\(remote.title)」", Result { try Self.putRestoredFile(bundled, at: destURL) })
                if isNewFile { addedBookFiles.append(destURL) }
                let sizeBytes = ((try? fm.attributesOfItem(atPath: destURL.path))?[.size] as? NSNumber)?.int64Value ?? 0
                let computedHash = remote.contentHash.isEmpty ? repository.computeFastFingerprint(fileURL: destURL) : remote.contentHash

                let coverRel = "Covers/\(remote.id).img"
                let coverURL = repository.appSupportDir.appendingPathComponent(coverRel)
                var resolvedCover: String? = fm.fileExists(atPath: coverURL.path) ? coverRel : nil
                if resolvedCover == nil {
                    let parsed = BookParser.parseMetadataAndCover(
                        fileURL: destURL,
                        format: remote.format,
                        fallbackTitle: remote.title.isEmpty ? remote.sourceFileName : remote.title
                    )
                    if let cb = parsed.coverBytes, !cb.isEmpty {
                        try progress.saveCover(Result { try cb.write(to: coverURL, options: .atomic) })
                        resolvedCover = coverRel
                    }
                }

                restoredById[remote.id] = BookItem(
                    id: remote.id,
                    title: remote.title,
                    author: remote.author,
                    format: remote.format,
                    contentType: remote.contentType,
                    localPath: relBookPath,
                    coverPath: resolvedCover,
                    tags: remote.tags,
                    folderPath: remote.folderPath,
                    lastChapterIndex: remote.lastChapterIndex,
                    lastCharOffset: remote.lastCharOffset,
                    lastPageIndex: remote.lastPageIndex,
                    lastReadTime: remote.lastReadTime,
                    addedTime: remote.addedTime,
                    sourceFileName: remote.sourceFileName,
                    fileSizeBytes: sizeBytes,
                    contentHash: computedHash,
                    readingProgress: remote.readingProgress,
                    isRead: remote.isRead,
                    hasStartedReading: remote.hasStartedReading
                )
            }
        }

        // Merge Per-Device / Per-Platform Settings Profile (auto-matches this device; falls back to legacy backup settings only when no device profiles exist)
        let settingsMerge = repository.resolveAndMergeDeviceSettingsProfiles(
            remoteRootJson: backupJson,
            syncEnabled: true,
            allowLegacyFallback: true
        )
        if settingsMerge.appliedFromRemote { try progress.save("閱讀設定", settingsMerge.saved) }
        try progress.check("各裝置的閱讀設定", settingsMerge.profilesSaved)

        func mergeOnlineWorksWithBackup() -> ([OnlineWorkRecord], Set<String>) {
            mergeOnlineWorks(
                localWorks: OnlineLibraryStore.shared.getAllWorks(),
                remoteWorks: parseRemoteOnlineWorks(backupJson),
                localDeleted: OnlineLibraryStore.shared.getDeletedWorkKeys(),
                remoteDeleted: parseRemoteStringSet(backupJson, key: "deletedOnlineWorkKeys"),
                remoteSupportsFolders: remoteSupportsFolders
            )
        }

        // Merge Extensions, Repos & Source Browse
        let extensionsBackup = backupJson["extensionsBackup"] as? [String: Any]
        let (_, extWarnings, extensionsSaved) = await extensions.mergeAndApplySyncedExtensionsDict(
            remoteObj: extensionsBackup,
            allowAutoInstallPackages: true,
            downloadFallbackApk: { pkgName in
                let bundled = tempDir.appendingPathComponent("extensions/\(pkgName).apk")
                if FileManager.default.fileExists(atPath: bundled.path) {
                    let copy = tempDir.appendingPathComponent("install_\(pkgName)_\(UUID().uuidString).apk")
                    try? FileManager.default.copyItem(at: bundled, to: copy)
                    return copy
                }
                return nil
            },
            onProgress: onProgress
        )
        if extensionsBackup != nil { try progress.save("儲存庫與擴充套件設定", extensionsSaved) }

        for ow in mergeOnlineWorksWithBackup().0 where ow.inShelf {
            guard let thumb = ow.thumbnailUrl, !thumb.isEmpty else { continue }
            let coverURL = repository.coversDir.appendingPathComponent("\(ow.bookId).img")
            let coverSize = ((try? fm.attributesOfItem(atPath: coverURL.path))?[.size] as? NSNumber)?.int64Value ?? 0
            guard !fm.fileExists(atPath: coverURL.path) || coverSize <= 0 else { continue }
            if let coverData = await fetchOnlineWorkCover(sourceId: ow.sourceId, url: thumb), !coverData.isEmpty {
                try progress.saveCover(Result { try coverData.write(to: coverURL, options: .atomic) })
            }
        }

        // Merge what is on this device now with the backup, and save it. Nothing can be saved in between, and nothing here
        // may wait.
        func mergeAndSave() throws -> (shelfCount: Int, restoredBookFiles: Int) {
            // An unreadable shelf looks empty, and saving that would erase it.
            if isShelfReadable { try progress.check("書架", Result { try repository.checkShelfReadable() }) }
            let merge = mergeWithBackup()
            let tombstones = repository.loadDeletedBookTombstones()
            var outdatedTombstoneIds: Set<String> = []
            // Without a restored file, the backup has none, or the user has deleted the book in the meantime.
            let restoredBooks = merge.remoteOnly.compactMap { restoredById[$0.id] }.map { book -> BookItem in
                let matching = tombstones.filter {
                    tombstoneMatchesBook(
                        tombstone: $0,
                        id: book.id,
                        contentHash: book.contentHash,
                        sourceFileName: book.sourceFileName,
                        fileSizeBytes: book.fileSizeBytes
                    )
                }
                outdatedTombstoneIds.formUnion(matching.map(\.id))
                let deletedAt = matching.map(\.deletedAtMs).max() ?? 0
                var newer = book
                if deletedAt > 0 { newer.addedTime = max(book.addedTime, deletedAt + 1) }
                return newer
            }
            let mergedBooks = merge.books + restoredBooks

            let mergedDeletedBookmarks = repository.loadDeletedBookmarkIds()
                .union(parseRemoteStringSet(backupJson, key: "deletedBookmarkIds"))
            var bmMap: [String: BookmarkItem] = [:]
            for bm in parseRemoteBookmarks(backupJson) where !mergedDeletedBookmarks.contains(bm.id) {
                bmMap[bm.id] = bm
            }
            for bm in repository.loadAllBookmarks() where !mergedDeletedBookmarks.contains(bm.id) {
                var copy = bm
                if let mapped = merge.idRemap[bm.bookId] { copy.bookId = mapped }
                bmMap[copy.id] = copy
            }

            let (mergedOnline, mergedDeletedOnline) = mergeOnlineWorksWithBackup()
            let liveFolders = Set(
                (mergedBooks.map(\.folderPath) + mergedOnline.filter(\.inShelf).map(\.folderPath))
                    .flatMap { FolderPaths.ancestorsAndSelf($0) }
            )
            let (mergedSavedFolders, mergedDeletedFolders) = mergeFolderTimestamps(
                localSaved: repository.loadSavedFolderTimestamps(),
                remoteSaved: parseRemoteFolderTimestamps(backupJson, key: "folderTimestamps"),
                localDeleted: repository.loadDeletedFolderTimestamps(),
                remoteDeleted: parseRemoteFolderTimestamps(backupJson, key: "deletedFolderTimestamps"),
                liveBookFolders: liveFolders
            )

            // The order matters if a save fails and the backup is restored again. Bookmarks come before the shelf: once a
            // book has the id from the backup, nothing tells which bookmarks had its old one. Deletion records go after
            // the shelf: a book is only made newer than its deletion while the record is there.
            try progress.save("書籤", repository.saveAllBookmarks(bmMap.values.sorted { $0.createdAt > $1.createdAt }))
            try progress.save("書籤刪除紀錄", repository.saveDeletedBookmarkIds(mergedDeletedBookmarks))
            try progress.save("資料夾", repository.saveSavedFolderTimestamps(mergedSavedFolders))
            try progress.save("資料夾刪除紀錄", repository.saveDeletedFolderTimestamps(mergedDeletedFolders))
            try progress.save("書架", repository.saveBooks(mergedBooks))
            shelfSaved = true
            // The user may have imported a book while its file was being restored.
            let shelfFiles = Set(mergedBooks.map { repository.resolveBookFileURL($0).lastPathComponent })
            for file in addedBookFiles where !shelfFiles.contains(file.lastPathComponent) {
                try? fm.removeItem(at: file)
            }
            if !outdatedTombstoneIds.isEmpty {
                let remaining = tombstones.filter { !outdatedTombstoneIds.contains($0.id) }
                try progress.save("書籍刪除紀錄", repository.saveDeletedBookTombstones(remaining))
            }
            try progress.save(
                "線上書庫",
                OnlineLibraryStore.shared.replaceSyncedState(
                    mergedWorks: mergedOnline,
                    mergedDeletedSyncKeys: mergedDeletedOnline,
                    repository: repository
                )
            )
            return (mergedBooks.count + mergedOnline.filter(\.inShelf).count, restoredBooks.count)
        }
        let restored = try repository.withStateLocked {
            try OnlineLibraryStore.shared.withWorksLocked { try mergeAndSave() }
        }

        let warnSuffix = extWarnings.isEmpty ? "" : "（提示：\(extWarnings.joined(separator: "；"))）"
        let bookPart = restored.restoredBookFiles > 0 ? "（含 \(restored.restoredBookFiles) 本書檔）" : ""
        return "備份還原完成！已還原書架共 \(restored.shelfCount) 本\(bookPart)、儲存庫、擴充套件與來源瀏覽設定\(warnSuffix)"
    }
}

private struct UncheckedSendableClient: @unchecked Sendable {
    let client: CloudStorageClient
}
