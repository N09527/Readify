import CryptoKit
import Foundation
import ZIPFoundation

enum OnlineKeys {
    static let prefix = "/online/"

    static func workKey(_ sourceId: String, _ workUrl: String) -> String {
        "\(prefix)\(sourceId):\(workUrl)"
    }

    static func syncKey(_ sourceId: String, _ workUrl: String) -> String {
        "\(sourceId):\(workUrl)"
    }

    static func bookIdFor(_ sourceId: String, _ workUrl: String) -> String {
        let raw = "\(sourceId):\(workUrl)"
        let hex = SHA256.hash(data: Data(raw.utf8)).map { String(format: "%02x", $0) }.joined()
        return "online_\(hex.prefix(20))"
    }

    static func parseWorkKey(_ key: String) -> (sourceId: String, workUrl: String)? {
        guard key.hasPrefix(prefix) else { return nil }
        let rest = key.dropFirst(prefix.count)
        guard let colon = rest.firstIndex(of: ":"), Int64(rest[..<colon]) != nil else { return nil }
        return (String(rest[..<colon]), String(rest[rest.index(after: colon)...]))
    }
}

struct OnlineChapterProgress: Codable, Sendable, Equatable, Hashable {
    var chapterUrl: String
    var read: Bool = false
    var lastPageRead: Int = 0
    var pagesLeft: Int = 0
    var lastReadTime: Int64 = 0
}

struct OnlineWorkRecord: Codable, Sendable, Equatable, Identifiable, Hashable {
    var sourceId: String
    var sourceName: String
    var workUrl: String
    var title: String
    var author: String?
    var artist: String?
    var description: String?
    var genre: String?
    var status: Int
    var thumbnailUrl: String?
    var initialized: Bool
    var updateStrategy: String
    var memoJson: String
    var inShelf: Bool
    var tags: [String]
    var folderPath: String
    var isMarkedRead: Bool
    var addedTime: Int64
    var lastReadTime: Int64
    var lastUpdate: Int64
    var chapters: [SourceChapter]
    var chapterProgress: [String: OnlineChapterProgress]

    init(
        sourceId: String,
        sourceName: String,
        workUrl: String,
        title: String,
        author: String? = nil,
        artist: String? = nil,
        description: String? = nil,
        genre: String? = nil,
        status: Int = 0,
        thumbnailUrl: String? = nil,
        initialized: Bool = false,
        updateStrategy: String = "ALWAYS_UPDATE",
        memoJson: String = "{}",
        inShelf: Bool = false,
        tags: [String] = [],
        folderPath: String = "",
        isMarkedRead: Bool = false,
        addedTime: Int64 = BookItem.nowMs(),
        lastReadTime: Int64 = 0,
        lastUpdate: Int64 = 0,
        chapters: [SourceChapter] = [],
        chapterProgress: [String: OnlineChapterProgress] = [:]
    ) {
        self.sourceId = sourceId
        self.sourceName = sourceName
        self.workUrl = workUrl
        self.title = title
        self.author = author
        self.artist = artist
        self.description = description
        self.genre = genre
        self.status = status
        self.thumbnailUrl = thumbnailUrl
        self.initialized = initialized
        self.updateStrategy = updateStrategy
        self.memoJson = memoJson
        self.inShelf = inShelf
        self.tags = tags
        self.folderPath = FolderPaths.normalize(folderPath)
        self.isMarkedRead = isMarkedRead
        self.addedTime = addedTime
        self.lastReadTime = lastReadTime
        self.lastUpdate = lastUpdate
        self.chapters = chapters
        self.chapterProgress = chapterProgress
    }

    private enum CodingKeys: String, CodingKey {
        case sourceId, sourceName, workUrl, title, author, artist, description, genre
        case status, thumbnailUrl, initialized, updateStrategy, memoJson
        case inShelf, tags, folderPath, isMarkedRead
        case addedTime, lastReadTime, lastUpdate, chapters, chapterProgress
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        sourceId = try c.decode(String.self, forKey: .sourceId)
        sourceName = try c.decodeIfPresent(String.self, forKey: .sourceName) ?? sourceId
        workUrl = try c.decode(String.self, forKey: .workUrl)
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? workUrl
        author = try c.decodeIfPresent(String.self, forKey: .author)
        artist = try c.decodeIfPresent(String.self, forKey: .artist)
        description = try c.decodeIfPresent(String.self, forKey: .description)
        genre = try c.decodeIfPresent(String.self, forKey: .genre)
        status = try c.decodeIfPresent(Int.self, forKey: .status) ?? 0
        thumbnailUrl = try c.decodeIfPresent(String.self, forKey: .thumbnailUrl)
        initialized = try c.decodeIfPresent(Bool.self, forKey: .initialized) ?? false
        updateStrategy = try c.decodeIfPresent(String.self, forKey: .updateStrategy) ?? "ALWAYS_UPDATE"
        memoJson = try c.decodeIfPresent(String.self, forKey: .memoJson) ?? "{}"
        inShelf = try c.decodeIfPresent(Bool.self, forKey: .inShelf) ?? false
        tags = try c.decodeIfPresent([String].self, forKey: .tags) ?? []
        folderPath = FolderPaths.normalize(try c.decodeIfPresent(String.self, forKey: .folderPath) ?? "")
        isMarkedRead = try c.decodeIfPresent(Bool.self, forKey: .isMarkedRead) ?? false
        addedTime = try c.decodeIfPresent(Int64.self, forKey: .addedTime) ?? BookItem.nowMs()
        lastReadTime = try c.decodeIfPresent(Int64.self, forKey: .lastReadTime) ?? 0
        lastUpdate = try c.decodeIfPresent(Int64.self, forKey: .lastUpdate) ?? 0
        chapters = try c.decodeIfPresent([SourceChapter].self, forKey: .chapters) ?? []
        chapterProgress = try c.decodeIfPresent([String: OnlineChapterProgress].self, forKey: .chapterProgress) ?? [:]
    }

    var id: String { workKey }
    var workKey: String { OnlineKeys.workKey(sourceId, workUrl) }
    var syncKey: String { OnlineKeys.syncKey(sourceId, workUrl) }
    var bookId: String { OnlineKeys.bookIdFor(sourceId, workUrl) }

    func toSourceManga() -> SourceManga {
        let decodedMemo: [String: JSONValue] = {
            guard let data = memoJson.data(using: .utf8),
                  let m = try? JSONDecoder().decode([String: JSONValue].self, from: data) else {
                return [:]
            }
            return m
        }()
        return SourceManga(
            url: workUrl,
            title: title,
            artist: artist,
            author: author,
            description: description,
            genre: genre,
            status: status,
            thumbnailUrl: thumbnailUrl,
            updateStrategy: updateStrategy,
            initialized: initialized,
            memo: decodedMemo
        )
    }

    func mergedWithSourceManga(_ manga: SourceManga, newChapters: [SourceChapter]? = nil) -> OnlineWorkRecord {
        var next = self
        if !manga.title.isEmpty { next.title = manga.title }
        if let a = manga.author, !a.isEmpty { next.author = a }
        if let ar = manga.artist, !ar.isEmpty { next.artist = ar }
        if let d = manga.description, !d.isEmpty { next.description = d }
        if let g = manga.genre, !g.isEmpty { next.genre = g }
        if manga.status != 0 { next.status = manga.status }
        if let thumb = manga.thumbnailUrl, !thumb.isEmpty { next.thumbnailUrl = thumb }
        next.initialized = manga.initialized || initialized
        next.updateStrategy = manga.updateStrategy
        if !manga.memo.isEmpty,
           let encoded = try? JSONEncoder().encode(manga.memo),
           let str = String(data: encoded, encoding: .utf8) {
            next.memoJson = str
        }
        if let newChapters {
            next.chapters = newChapters
            next.lastUpdate = BookItem.nowMs()
        }
        return next
    }

    var unreadChapterCount: Int {
        chapters.filter { !(chapterProgress[$0.url]?.read ?? false) }.count
    }

    var computedReadingProgress: Float {
        if isMarkedRead { return 1.0 }
        if chapters.isEmpty {
            return chapterProgress.values.contains(where: { $0.read || $0.lastPageRead > 0 }) ? 0.05 : 0.0
        }
        let readCount = chapters.filter { chapterProgress[$0.url]?.read == true }.count
        if readCount >= chapters.count { return 1.0 }
        let partial = chapters.contains { ch in
            if let p = chapterProgress[ch.url] {
                return !p.read && p.lastPageRead > 0
            }
            return false
        }
        let base = Float(readCount) / Float(chapters.count)
        return (base == 0 && partial) ? 0.02 : min(1.0, max(0.0, base))
    }

    func nextChapterToRead() -> SourceChapter? {
        guard !chapters.isEmpty else { return nil }
        return chapters.last(where: { chapterProgress[$0.url]?.read != true }) ?? chapters.first
    }

    static func statusLabel(_ status: Int) -> String {
        switch status {
        case 1: return "連載中"
        case 2: return "已完結"
        case 3: return "已授權"
        case 4: return "出版完畢"
        case 5: return "已腰斬"
        case 6: return "休刊中"
        default: return "狀態未知"
        }
    }
}

private struct OnlineLibraryDiskPayload: Codable {
    var works: [OnlineWorkRecord] = []
    var deletedWorkKeys: Set<String> = []
}

final class OnlineLibraryStore: @unchecked Sendable {
    static let shared = OnlineLibraryStore()

    private let lock = NSRecursiveLock()
    private let fileURL: URL
    private var worksByKey: [String: OnlineWorkRecord] = [:]
    private var deletedKeys: Set<String> = []

    private init() {
        let support = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("Readify", isDirectory: true)
        try? FileManager.default.createDirectory(at: support, withIntermediateDirectories: true)
        fileURL = support.appendingPathComponent("online_library.json")
        if let data = try? Data(contentsOf: fileURL),
           let decoded = try? JSONDecoder().decode(OnlineLibraryDiskPayload.self, from: data) {
            worksByKey = Dictionary(decoded.works.map { ($0.workKey, $0) }, uniquingKeysWith: { _, last in last })
            deletedKeys = decoded.deletedWorkKeys
        }
    }

    @discardableResult
    private func saveLocked() -> Result<Void, Error> {
        let payload = OnlineLibraryDiskPayload(
            works: worksByKey.values.sorted { $0.workKey < $1.workKey },
            deletedWorkKeys: deletedKeys
        )
        return Result { try JSONEncoder().encode(payload).write(to: fileURL, options: .atomic) }
    }

    /// Nothing else can change the works while `action` runs.
    func withWorksLocked<T>(_ action: () throws -> T) rethrows -> T {
        try lock.withLock(action)
    }

    func getAllWorks() -> [OnlineWorkRecord] {
        lock.withLock { Array(worksByKey.values) }
    }

    func getDeletedWorkKeys() -> Set<String> {
        lock.withLock { deletedKeys }
    }

    func getWork(_ workKey: String) -> OnlineWorkRecord? {
        lock.withLock { worksByKey[workKey] }
    }

    func getWorkByBookId(_ bookId: String) -> OnlineWorkRecord? {
        lock.withLock { worksByKey.values.first { $0.bookId == bookId } }
    }

    @discardableResult
    func upsertWork(_ work: OnlineWorkRecord, repository: AppRepository? = nil) -> OnlineWorkRecord {
        lock.withLock {
            worksByKey[work.workKey] = work
            if work.inShelf {
                deletedKeys.remove(work.syncKey)
            }
            saveLocked()
        }
        if let repository {
            syncToBookshelf(work, repository: repository)
        }
        return work
    }

    /// `saved` is about the works only; what the shelf misses is put right when the app is reopened.
    @discardableResult
    func setInShelf(
        work: OnlineWorkRecord,
        inShelf: Bool,
        tags: [String]? = nil,
        folderPath: String? = nil,
        coverData: Data? = nil,
        repository: AppRepository
    ) -> (work: OnlineWorkRecord, saved: Result<Void, Error>) {
        let now = BookItem.nowMs()
        var updated = work
        updated.inShelf = inShelf
        if let tags {
            updated.tags = repository.sanitizeTags(tags)
        }
        if inShelf {
            if let folderPath {
                updated.folderPath = FolderPaths.normalize(folderPath)
            } else {
                updated.folderPath = FolderPaths.normalize(work.folderPath)
            }
        } else {
            updated.folderPath = ""
        }
        if inShelf && !work.inShelf {
            updated.addedTime = now
        }
        updated.lastReadTime = max(work.lastReadTime, now)

        let saved = lock.withLock { () -> Result<Void, Error> in
            if !inShelf { return removeFromShelfLocked([updated]) }
            worksByKey[updated.workKey] = updated
            deletedKeys.remove(updated.syncKey)
            return saveLocked()
        }
        // Still on the shelf.
        if !inShelf, case .failure = saved { return (work, saved) }

        if inShelf, let coverData, !coverData.isEmpty {
            let coverURL = repository.coversDir.appendingPathComponent("\(updated.bookId).img")
            try? coverData.write(to: coverURL, options: .atomic)
        }
        syncToBookshelf(updated, repository: repository)
        if inShelf != work.inShelf {
            Task { @MainActor in
                _ = CloudSyncCoordinator.shared.enqueueAutoSyncIfConfigured(fullBookFiles: true)
            }
        }
        return (updated, saved)
    }

    @discardableResult
    func saveChapterProgress(
        workKey: String,
        chapterUrl: String,
        pageIndex: Int,
        pageCount: Int,
        repository: AppRepository
    ) -> (work: OnlineWorkRecord, saved: Result<Void, Error>)? {
        let result: (work: OnlineWorkRecord, saved: Result<Void, Error>)? = lock.withLock {
            guard var current = worksByKey[workKey] else { return nil }
            let now = BookItem.nowMs()
            let prev = current.chapterProgress[chapterUrl]
            let completed = (prev?.read == true) || (pageCount > 0 && pageIndex >= pageCount - 1)
            current.chapterProgress[chapterUrl] = OnlineChapterProgress(
                chapterUrl: chapterUrl,
                read: completed,
                lastPageRead: max(0, pageIndex),
                pagesLeft: completed ? 0 : max(0, pageCount - pageIndex - 1),
                lastReadTime: now
            )
            current.lastReadTime = now
            current.isMarkedRead = !current.chapters.isEmpty && current.chapters.allSatisfy {
                current.chapterProgress[$0.url]?.read == true
            }
            worksByKey[workKey] = current
            return (current, saveLocked())
        }
        if let updated = result?.work {
            let chapterIdx = max(0, updated.chapters.firstIndex(where: { $0.url == chapterUrl }) ?? 0)
            syncToBookshelf(updated, repository: repository, lastChapterIndexOverride: chapterIdx, lastPageOverride: pageIndex)
        }
        return result
    }

    @discardableResult
    func setChapterReadStatus(
        workKey: String,
        chapterUrl: String,
        read: Bool,
        repository: AppRepository
    ) -> (work: OnlineWorkRecord, saved: Result<Void, Error>)? {
        let result: (work: OnlineWorkRecord, saved: Result<Void, Error>)? = lock.withLock {
            guard var current = worksByKey[workKey] else { return nil }
            let now = BookItem.nowMs()
            let prev = current.chapterProgress[chapterUrl]
            current.chapterProgress[chapterUrl] = OnlineChapterProgress(
                chapterUrl: chapterUrl,
                read: read,
                lastPageRead: read ? (prev?.lastPageRead ?? 0) : 0,
                pagesLeft: 0,
                lastReadTime: now
            )
            current.lastReadTime = now
            current.isMarkedRead = read && !current.chapters.isEmpty && current.chapters.allSatisfy {
                current.chapterProgress[$0.url]?.read == true
            }
            worksByKey[workKey] = current
            return (current, saveLocked())
        }
        if let updated = result?.work {
            syncToBookshelf(updated, repository: repository)
        }
        return result
    }

    /// If this cannot be saved, all of the works stay on the shelf.
    @discardableResult
    func handleShelfBooksDeleted(_ deletedBookIds: Set<String>) -> Result<Void, Error> {
        lock.withLock {
            let removed = worksByKey.values
                .filter { deletedBookIds.contains($0.bookId) && $0.inShelf }
                .map { work -> OnlineWorkRecord in
                    var work = work
                    work.inShelf = false
                    work.folderPath = ""
                    work.lastReadTime = BookItem.nowMs()
                    return work
                }
            return removed.isEmpty ? .success(()) : removeFromShelfLocked(removed)
        }
    }

    /// Changes nothing if it cannot be saved: a work that is only gone from memory comes back when the app is reopened.
    private func removeFromShelfLocked(_ removed: [OnlineWorkRecord]) -> Result<Void, Error> {
        let before = (worksByKey, deletedKeys)
        for work in removed {
            worksByKey[work.workKey] = work
            deletedKeys.insert(work.syncKey)
        }
        let saved = saveLocked()
        if case .failure = saved { (worksByKey, deletedKeys) = before }
        return saved
    }

    @discardableResult
    func handleShelfBookTagsUpdated(_ bookIds: Set<String>, repository: AppRepository) -> Result<Void, Error> {
        guard !bookIds.isEmpty else { return .success(()) }
        let shelfById = Dictionary(uniqueKeysWithValues: repository.loadBooks().map { ($0.id, $0) })
        return lock.withLock {
            var changed = false
            for (key, var work) in worksByKey where bookIds.contains(work.bookId) {
                if let shelf = shelfById[work.bookId], shelf.tags != work.tags {
                    work.tags = shelf.tags
                    work.lastReadTime = BookItem.nowMs()
                    worksByKey[key] = work
                    changed = true
                }
            }
            return changed ? saveLocked() : .success(())
        }
    }

    @discardableResult
    func handleShelfBookFoldersUpdated(_ bookIds: Set<String>, repository: AppRepository) -> Result<Void, Error> {
        guard !bookIds.isEmpty else { return .success(()) }
        let shelfById = Dictionary(uniqueKeysWithValues: repository.loadBooks().map { ($0.id, $0) })
        let now = BookItem.nowMs()
        return lock.withLock {
            var changed = false
            for (key, var work) in worksByKey where bookIds.contains(work.bookId) {
                if let shelf = shelfById[work.bookId] {
                    let normFolder = FolderPaths.normalize(shelf.folderPath)
                    if normFolder != FolderPaths.normalize(work.folderPath) {
                        work.folderPath = normFolder
                        work.lastReadTime = now
                        worksByKey[key] = work
                        changed = true
                    }
                }
            }
            return changed ? saveLocked() : .success(())
        }
    }

    @discardableResult
    func handleShelfBookReadStatusUpdated(_ bookIds: Set<String>, isRead: Bool) -> Result<Void, Error> {
        guard !bookIds.isEmpty else { return .success(()) }
        let now = BookItem.nowMs()
        return lock.withLock {
            var changed = false
            for (key, var work) in worksByKey where bookIds.contains(work.bookId) {
                work.isMarkedRead = isRead
                if isRead {
                    var prog: [String: OnlineChapterProgress] = [:]
                    for ch in work.chapters {
                        prog[ch.url] = OnlineChapterProgress(
                            chapterUrl: ch.url,
                            read: true,
                            lastPageRead: work.chapterProgress[ch.url]?.lastPageRead ?? 0,
                            pagesLeft: 0,
                            lastReadTime: now
                        )
                    }
                    work.chapterProgress = prog
                } else {
                    work.chapterProgress = [:]
                }
                work.lastReadTime = now
                worksByKey[key] = work
                changed = true
            }
            return changed ? saveLocked() : .success(())
        }
    }

    /// Also when the works cannot be saved, the shelf gets its online books back, which the sync left out of it.
    @discardableResult
    func replaceSyncedState(
        mergedWorks: [OnlineWorkRecord],
        mergedDeletedSyncKeys: Set<String>,
        repository: AppRepository
    ) -> Result<Void, Error> {
        let worksSaved = lock.withLock { () -> Result<Void, Error> in
            worksByKey = Dictionary(mergedWorks.map { ($0.workKey, $0) }, uniquingKeysWith: { _, last in last })
            deletedKeys = mergedDeletedSyncKeys
            return saveLocked()
        }
        let shelfSaved = reconcileAllWithBookshelf(repository: repository)
        return worksSaved.flatMap { shelfSaved }
    }

    @discardableResult
    func reconcileAllWithBookshelf(repository: AppRepository) -> Result<Void, Error> {
        let currentBooks = repository.loadBooks()
        let nonOnlineBooks = currentBooks.filter { $0.format != .ONLINE }
        let existingOnlineById = Dictionary(
            uniqueKeysWithValues: currentBooks.filter { $0.format == .ONLINE }.map { ($0.id, $0) }
        )
        let shelfWorks = lock.withLock { worksByKey.values.filter(\.inShelf) }
        let onlineShelfBooks = shelfWorks.map { work in
            buildBookItem(for: work, existing: existingOnlineById[work.bookId], repository: repository)
        }
        return repository.saveBooks(onlineShelfBooks + nonOnlineBooks)
    }

    private func syncToBookshelf(
        _ work: OnlineWorkRecord,
        repository: AppRepository,
        lastChapterIndexOverride: Int? = nil,
        lastPageOverride: Int? = nil
    ) {
        var current = repository.loadBooks()
        let idx = current.firstIndex { $0.id == work.bookId }
        if !work.inShelf {
            if let idx {
                current.remove(at: idx)
                repository.saveBooks(current)
            }
            return
        }
        let existing = idx.map { current[$0] }
        let built = buildBookItem(
            for: work,
            existing: existing,
            repository: repository,
            lastChapterIndexOverride: lastChapterIndexOverride,
            lastPageOverride: lastPageOverride
        )
        if let idx {
            current[idx] = built
        } else {
            current.insert(built, at: 0)
        }
        repository.saveBooks(current)
    }

    private func buildBookItem(
        for work: OnlineWorkRecord,
        existing: BookItem?,
        repository: AppRepository,
        lastChapterIndexOverride: Int? = nil,
        lastPageOverride: Int? = nil
    ) -> BookItem {
        let relCoverPath = "Covers/\(work.bookId).img"
        let coverURL = repository.coversDir.appendingPathComponent("\(work.bookId).img")
        let resolvedCover: String? = {
            if FileManager.default.fileExists(atPath: coverURL.path) {
                return relCoverPath
            }
            return existing?.coverPath
        }()
        let prog = work.computedReadingProgress
        let started = prog > 0 || work.chapterProgress.values.contains(where: { $0.read || $0.lastPageRead > 0 })
        let authorText = (work.author?.isEmpty == false) ? work.author! : work.sourceName
        let resolvedFolder = FolderPaths.normalize(
            work.folderPath.isEmpty ? (existing?.folderPath ?? "") : work.folderPath
        )
        return BookItem(
            id: work.bookId,
            title: work.title,
            author: authorText,
            format: .ONLINE,
            contentType: .COMIC,
            localPath: work.workKey,
            coverPath: resolvedCover,
            tags: repository.sanitizeTags(work.tags),
            folderPath: resolvedFolder,
            lastChapterIndex: lastChapterIndexOverride ?? existing?.lastChapterIndex ?? 0,
            lastCharOffset: 0,
            lastPageIndex: lastPageOverride ?? existing?.lastPageIndex ?? 0,
            lastReadTime: work.lastReadTime > 0 ? work.lastReadTime : (existing?.lastReadTime ?? work.addedTime),
            addedTime: work.addedTime,
            sourceFileName: work.syncKey,
            fileSizeBytes: 0,
            contentHash: work.bookId,
            readingProgress: prog,
            isRead: work.isMarkedRead || prog >= 0.99,
            hasStartedReading: started
        )
    }

    func downloadChapterAsLocalCbz(
        work: OnlineWorkRecord,
        chapter: SourceChapter,
        repository: AppRepository,
        onProgress: @Sendable (Int, Int) -> Void
    ) async throws -> BookItem {
        try await ExtensionRuntime.shared.start()
        let pages = try await ExtensionRuntime.shared.client.pages(work.sourceId, chapter: chapter)
        guard !pages.isEmpty else {
            throw HostError(code: "NOT_FOUND", message: "此章節沒有可下載的頁面")
        }

        let bookId = UUID().uuidString.lowercased()
        let fileName = "\(bookId).cbz"
        let cbzURL = repository.booksDir.appendingPathComponent(fileName)
        try? FileManager.default.removeItem(at: cbzURL)

        let archive = try ZIPFoundation.Archive(url: cbzURL, accessMode: .create, pathEncoding: nil)
        var firstPageData: Data?

        do {
            for (idx, page) in pages.enumerated() {
                onProgress(idx + 1, pages.count)
                let imgFile = try await ExtensionRuntime.shared.client.fetchImage(work.sourceId, page: page)
                let data = try Data(contentsOf: URL(fileURLWithPath: imgFile.path))
                try? FileManager.default.removeItem(atPath: imgFile.path)
                if idx == 0 { firstPageData = data }
                let ext = Self.guessImageExt(data)
                let entryName = String(format: "%04d.%@", idx + 1, ext)
                try archive.addEntry(with: entryName, type: .file, uncompressedSize: Int64(data.count), compressionMethod: .none) { pos, size in
                    let start = Int(pos)
                    let end = min(data.count, start + size)
                    return data.subdata(in: start..<end)
                }
            }
        } catch {
            try? FileManager.default.removeItem(at: cbzURL)
            throw error
        }

        var coverRelPath: String?
        var coverBytes: Data? = firstPageData
        if let thumbUrl = work.thumbnailUrl, !thumbUrl.isEmpty,
           let fetched = try? await ExtensionRuntime.shared.client.fetchCover(work.sourceId, url: thumbUrl),
           let thumbData = try? Data(contentsOf: URL(fileURLWithPath: fetched.path)) {
            try? FileManager.default.removeItem(atPath: fetched.path)
            if !thumbData.isEmpty { coverBytes = thumbData }
        }
        if let coverBytes, !coverBytes.isEmpty {
            let name = "\(bookId).img"
            try? coverBytes.write(to: repository.coversDir.appendingPathComponent(name), options: .atomic)
            coverRelPath = "Covers/\(name)"
        }

        let safeTitle = "\(work.title) - \(chapter.name)"
        let fileSize = (try? cbzURL.resourceValues(forKeys: [.fileSizeKey]).fileSize).map(Int64.init) ?? 0
        let newBook = BookItem(
            id: bookId,
            title: safeTitle,
            author: (work.author?.isEmpty == false) ? work.author! : work.sourceName,
            format: .CBZ,
            contentType: .COMIC,
            localPath: "Books/\(fileName)",
            coverPath: coverRelPath,
            tags: repository.sanitizeTags(work.tags),
            folderPath: FolderPaths.normalize(work.folderPath),
            lastReadTime: BookItem.nowMs(),
            addedTime: BookItem.nowMs(),
            sourceFileName: "\(safeTitle).cbz",
            fileSizeBytes: fileSize,
            contentHash: repository.computeFastFingerprint(fileURL: cbzURL)
        )
        try repository.addNewBook(newBook)
        return newBook
    }

    private static func guessImageExt(_ data: Data) -> String {
        let bytes = [UInt8](data.prefix(12))
        if bytes.count >= 4 {
            if bytes[0] == 0xFF && bytes[1] == 0xD8 { return "jpg" }
            if bytes[0] == 0x89 && bytes[1] == 0x50 { return "png" }
            if bytes[0] == 0x47 && bytes[1] == 0x49 { return "gif" }
            if bytes.count >= 12 && bytes[0] == 0x52 && bytes[1] == 0x49 && bytes[8] == 0x57 && bytes[9] == 0x45 {
                return "webp"
            }
        }
        return "jpg"
    }
}
