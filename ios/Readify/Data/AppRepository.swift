import CryptoKit
import Foundation
import Security
import UIKit

struct DeviceSettingsIdentity: Equatable {
    let deviceId: String
    let platform: String
    let formFactor: String
    let deviceModel: String
}

struct DeviceSettingsMergeResult {
    let effectiveSettings: ReaderSettings
    let effectiveUpdatedAtMs: Int64
    let appliedFromRemote: Bool
    let mergedProfilesDict: [String: [String: Any]]
    /// Whether settings from the cloud could be saved on this device.
    var saved: Result<Void, Error> = .success(())
    /// Whether the settings of all devices could be saved on this one. A sync goes on without them but reports it.
    var profilesSaved: Result<Void, Error> = .success(())
    /// Whether the id of this device could be saved. A sync goes on without it but reports it.
    var identitySaved: Result<Void, Error> = .success(())
}

/// Where the id of this device is kept so that it survives a reinstallation. Tests replace it.
struct DeviceIdKeychain {
    var load: () -> String?
    /// Returns whether the id was saved.
    var save: (String) -> Bool

    static var system: DeviceIdKeychain {
        let item: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "com.inkflow.reader.device",
            kSecAttrAccount as String: "device_profile_id"
        ]
        return DeviceIdKeychain(
            load: {
                var query = item
                query[kSecReturnData as String] = true
                query[kSecMatchLimit as String] = kSecMatchLimitOne
                var found: CFTypeRef?
                guard SecItemCopyMatching(query as CFDictionary, &found) == errSecSuccess,
                      let data = found as? Data else { return nil }
                return String(data: data, encoding: .utf8)
            },
            save: { id in
                var new = item
                new[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
                new[kSecValueData as String] = Data(id.utf8)
                return SecItemAdd(new as CFDictionary, nil) == errSecSuccess
            }
        )
    }
}

extension Result where Success == Void, Failure == Error {
    /// The first failure of two saves that have both been tried.
    func and(_ other: Result<Void, Error>) -> Result<Void, Error> {
        flatMap { other }
    }
}

/// Nothing was deleted, because the online works would have come back when the app is reopened.
struct WorkDeletionNotSavedError: LocalizedError {
    var errorDescription: String? { "線上書庫沒有存到，請確認儲存空間後再試一次" }
}

/// The folder and its books were changed, but the online works among them were not saved in their new folder.
struct WorkFoldersNotSavedError: LocalizedError {
    var errorDescription: String? { "線上書庫沒有存到，請確認儲存空間" }
}

/// Nothing was deleted, because the next sync would have brought it back.
struct DeletionNotRecordedError: LocalizedError {
    var errorDescription: String? { "刪除紀錄沒有存到，請確認儲存空間後再試一次" }
}

final class AppRepository: @unchecked Sendable {
    static let shared = AppRepository()

    let documentsDir: URL
    let appSupportDir: URL
    let booksDir: URL
    let coversDir: URL

    private let booksJsonURL: URL
    private let bookmarksJsonURL: URL
    private let settingsJsonURL: URL
    private let cloudSyncConfigURL: URL
    private let syncMetaURL: URL
    private let deviceIdentityURL: URL
    private let deviceProfilesCacheURL: URL
    private let ioLock = NSRecursiveLock()
    private let deviceIdKeychain: DeviceIdKeychain
    private let stateWriter: (Data, URL) throws -> Void

    private struct FolderFileCandidate {
        var url: URL
        var displayName: String
        var sizeBytes: Int64
        var relativePath: String
    }

    /// Tests replace how the state files are written to see what a full disk does.
    init(
        deviceIdKeychain: DeviceIdKeychain = .system,
        stateWriter: @escaping (Data, URL) throws -> Void = { try $0.write(to: $1, options: .atomic) }
    ) {
        self.deviceIdKeychain = deviceIdKeychain
        self.stateWriter = stateWriter
        let fm = FileManager.default
        self.documentsDir = fm.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let baseSupport = fm.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        self.appSupportDir = baseSupport.appendingPathComponent("Readify", isDirectory: true)
        self.booksDir = documentsDir.appendingPathComponent("Books", isDirectory: true)
        self.coversDir = appSupportDir.appendingPathComponent("Covers", isDirectory: true)

        try? fm.createDirectory(at: appSupportDir, withIntermediateDirectories: true)
        try? fm.createDirectory(at: booksDir, withIntermediateDirectories: true)
        try? fm.createDirectory(at: coversDir, withIntermediateDirectories: true)
        // Ensure Fonts folder exists so Readify immediately appears in iOS Files app
        _ = FontManager.publicFontsDirectory

        self.booksJsonURL = appSupportDir.appendingPathComponent("bookshelf.json")
        self.bookmarksJsonURL = appSupportDir.appendingPathComponent("bookmarks.json")
        self.settingsJsonURL = appSupportDir.appendingPathComponent("reader_settings.json")
        self.cloudSyncConfigURL = appSupportDir.appendingPathComponent("cloud_sync_config.json")
        self.syncMetaURL = appSupportDir.appendingPathComponent("sync_meta.json")
        self.deviceIdentityURL = appSupportDir.appendingPathComponent("device_identity.json")
        self.deviceProfilesCacheURL = appSupportDir.appendingPathComponent("device_settings_profiles.json")
    }

    // MARK: - Container-Resilient Path Resolution

    func resolveBookFileURL(_ book: BookItem) -> URL {
        resolveStoredPath(book.localPath, defaultBase: documentsDir)
    }

    func resolveCoverFileURL(_ book: BookItem) -> URL? {
        guard let raw = book.coverPath, !raw.isEmpty else { return nil }
        let url = resolveStoredPath(raw, defaultBase: appSupportDir)
        return FileManager.default.fileExists(atPath: url.path) ? url : nil
    }

    private func resolveStoredPath(_ rawPath: String, defaultBase: URL) -> URL {
        let fm = FileManager.default
        if rawPath.hasPrefix("/") {
            if fm.fileExists(atPath: rawPath) {
                return URL(fileURLWithPath: rawPath)
            }
            if let r = rawPath.range(of: "/Documents/") {
                let rel = String(rawPath[r.upperBound...])
                let cand = documentsDir.appendingPathComponent(rel)
                if fm.fileExists(atPath: cand.path) { return cand }
            }
            if let r = rawPath.range(of: "/Application Support/Readify/") {
                let rel = String(rawPath[r.upperBound...])
                let cand = appSupportDir.appendingPathComponent(rel)
                if fm.fileExists(atPath: cand.path) { return cand }
            }
            return URL(fileURLWithPath: rawPath)
        }
        let primary = defaultBase.appendingPathComponent(rawPath)
        if fm.fileExists(atPath: primary.path) { return primary }
        let altDoc = documentsDir.appendingPathComponent(rawPath)
        if fm.fileExists(atPath: altDoc.path) { return altDoc }
        let altSup = appSupportDir.appendingPathComponent(rawPath)
        return altSup
    }

    // MARK: - Fast Content Fingerprint

    func computeFastFingerprint(fileURL: URL) -> String {
        guard let fh = try? FileHandle(forReadingFrom: fileURL) else { return "" }
        defer { try? fh.close() }

        let len = (try? fh.seekToEnd()) ?? 0
        var hasher = SHA256()
        if let lenData = "\(len)".data(using: .utf8) {
            hasher.update(data: lenData)
        }

        let chunk: UInt64 = 64 * 1024
        let headLen = Int(min(chunk, len))
        if headLen > 0 {
            try? fh.seek(toOffset: 0)
            if let d1 = try? fh.read(upToCount: headLen) {
                hasher.update(data: d1)
            }
        }
        if len > chunk {
            let tailLen = min(chunk, len - chunk)
            try? fh.seek(toOffset: len - tailLen)
            if let d2 = try? fh.read(upToCount: Int(tailLen)) {
                hasher.update(data: d2)
            }
        }
        let digest = hasher.finalize()
        let hex = digest.map { String(format: "%02x", $0) }.joined()
        return String(hex.prefix(24))
    }

    func sanitizeTags(_ rawTags: [String]) -> [String] {
        var seen = Set<String>()
        var out: [String] = []
        for raw in rawTags {
            let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty && trimmed != "未分類" && seen.insert(trimmed).inserted {
                out.append(trimmed)
            }
        }
        return out
    }

    static func resolveSupportedFormat(fileName: String) -> BookFormat? {
        let ext = URL(fileURLWithPath: fileName).pathExtension.lowercased()
        switch ext {
        case "txt": return .TXT
        case "epub": return .EPUB
        case "pdf": return .PDF
        case "cbz": return .CBZ
        case "cbr", "rar": return .CBR
        case "zip": return .ZIP
        case "mobi", "prc": return .MOBI
        case "azw3", "kf8": return .AZW3
        default: return nil
        }
    }

    // MARK: - State Files

    /// Replaces the file as a whole; if that fails, it stays as it was. A sync must check the result of every save.
    private func writeState(_ object: Any, to url: URL) -> Result<Void, Error> {
        Result {
            let data = try JSONSerialization.data(withJSONObject: object, options: [.prettyPrinted])
            try stateWriter(data, url)
        }
    }

    /// Nothing else can read or save a state file while `action` runs, so what it reads is still true when it saves.
    /// Take this lock before the one of `OnlineLibraryStore`, never after it.
    func withStateLocked<T>(_ action: () throws -> T) rethrows -> T {
        ioLock.lock()
        defer { ioLock.unlock() }
        return try action()
    }

    // MARK: - Bookshelf Persistence

    func loadBooks() -> [BookItem] {
        ioLock.lock()
        defer { ioLock.unlock() }

        guard FileManager.default.fileExists(atPath: booksJsonURL.path),
              let data = try? Data(contentsOf: booksJsonURL),
              let arr = (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] else {
            return []
        }

        var items: [BookItem] = []
        for obj in arr {
            guard let id = obj["id"] as? String,
                  let title = obj["title"] as? String,
                  let localPath = obj["localPath"] as? String else { continue }

            let fmtRaw = (obj["format"] as? String) ?? "TXT"
            let fmt = BookFormat(rawValue: fmtRaw) ?? .TXT
            let defaultContentType: BookContentType = {
                switch fmt {
                case .PDF: return .PDF
                case .CBZ, .CBR, .ZIP, .ONLINE: return .COMIC
                default: return .TEXT
                }
            }()
            let ctRaw = (obj["contentType"] as? String) ?? ""
            let contentType = BookContentType(rawValue: ctRaw) ?? defaultContentType

            let lastCh = max(0, (obj["lastChapterIndex"] as? NSNumber)?.intValue ?? 0)
            let lastOff = max(0, (obj["lastCharOffset"] as? NSNumber)?.intValue ?? 0)
            let lastPg = max(0, (obj["lastPageIndex"] as? NSNumber)?.intValue ?? 0)
            let rawProg = (obj["readingProgress"] as? NSNumber)?.floatValue ?? 0
            let progress = min(1.0, max(0.0, rawProg))
            let isRead = (obj["isRead"] as? Bool) ?? (progress >= 0.99)
            let hasStarted = (obj["hasStartedReading"] as? Bool)
                ?? (isRead || progress > 0 || lastCh > 0 || lastOff > 0 || lastPg > 0)

            let parsedTags: [String]
            if let tagsArr = obj["tags"] as? [String] {
                parsedTags = sanitizeTags(tagsArr)
            } else if let legacy = (obj["groupName"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
                      !legacy.isEmpty && legacy != "未分類" {
                parsedTags = [legacy]
            } else {
                parsedTags = []
            }

            let parsedFolderPath = FolderPaths.normalize((obj["folderPath"] as? String) ?? "")
            let coverRaw = (obj["coverPath"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
            let now = BookItem.nowMs()

            let item = BookItem(
                id: id,
                title: title,
                author: (obj["author"] as? String) ?? "未知作者",
                format: fmt,
                contentType: contentType,
                localPath: localPath,
                coverPath: (coverRaw?.isEmpty == false) ? coverRaw : nil,
                tags: parsedTags,
                folderPath: parsedFolderPath,
                lastChapterIndex: lastCh,
                lastCharOffset: lastOff,
                lastPageIndex: lastPg,
                lastReadTime: (obj["lastReadTime"] as? NSNumber)?.int64Value ?? now,
                addedTime: (obj["addedTime"] as? NSNumber)?.int64Value ?? now,
                sourceFileName: (obj["sourceFileName"] as? String) ?? "",
                fileSizeBytes: (obj["fileSizeBytes"] as? NSNumber)?.int64Value ?? 0,
                contentHash: (obj["contentHash"] as? String) ?? "",
                readingProgress: progress,
                isRead: isRead,
                hasStartedReading: hasStarted
            )

            let resolvedURL = resolveBookFileURL(item)
            if item.format == .ONLINE || FileManager.default.fileExists(atPath: resolvedURL.path) {
                items.append(item)
            }
        }
        return items
    }

    @discardableResult
    func saveBooks(_ books: [BookItem]) -> Result<Void, Error> {
        ioLock.lock()
        defer { ioLock.unlock() }

        let arr: [[String: Any]] = books.map { b in
            [
                "id": b.id,
                "title": b.title,
                "author": b.author,
                "format": b.format.rawValue,
                "contentType": b.contentType.rawValue,
                "localPath": b.localPath,
                "coverPath": b.coverPath ?? "",
                "tags": sanitizeTags(b.tags),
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
        return writeState(arr, to: booksJsonURL)
    }

    /// `loadBooks` returns an empty shelf when the file cannot be read; this tells the two apart.
    func checkShelfReadable() throws {
        ioLock.lock()
        defer { ioLock.unlock() }
        guard FileManager.default.fileExists(atPath: booksJsonURL.path) else { return }
        guard let data = try? Data(contentsOf: booksJsonURL),
              (try? JSONSerialization.jsonObject(with: data)) is [[String: Any]] else {
            throw CloudSyncError("無法讀取這台裝置的書架")
        }
    }

    /// Puts a book that was retrieved from the cloud on the shelf. Its file must already be in `booksDir`.
    func addDownloadedBook(_ book: BookItem) throws {
        ioLock.lock()
        defer { ioLock.unlock() }
        try checkShelfReadable()
        let current = loadBooks()
        // An entry whose file was missing is hidden by `loadBooks` and returns with the file; keep its progress.
        if current.contains(where: { $0.id == book.id }) { return }
        saveBooks([book] + current)
        guard loadBooks().contains(where: { $0.id == book.id }) else { throw CloudSyncError("無法寫入這台裝置的書架") }
    }

    /// The shelf could not be saved, so a new book was not added.
    struct ShelfNotSavedError: LocalizedError {
        var errorDescription: String? { "沒有存到書架，請確認儲存空間" }
    }

    /// Puts a book that was just created on this device on the shelf. Its file must already be in `booksDir`.
    /// If the shelf cannot be saved, no file stays behind without an entry: a file that was moved here goes back to
    /// `origin`, a copy is deleted.
    func addNewBook(_ book: BookItem, movedFrom origin: URL? = nil) throws {
        ioLock.lock()
        defer { ioLock.unlock() }
        guard case .failure = saveBooks([book] + loadBooks()) else { return }
        let fm = FileManager.default
        let file = documentsDir.appendingPathComponent(book.localPath)
        if let origin {
            // It can be the only copy: if it cannot go back, it is better left here than deleted.
            try? fm.moveItem(at: file, to: origin)
        } else {
            try? fm.removeItem(at: file)
        }
        if let coverPath = book.coverPath {
            try? fm.removeItem(at: appSupportDir.appendingPathComponent(coverPath))
        }
        throw ShelfNotSavedError()
    }

    // MARK: - Import Books (Files, Folders, AirDrop / Open-In, & Finder File Sharing)

    private func isDuplicateBook(existing: [BookItem], displayName: String, sizeBytes: Int64) -> Bool {
        guard !displayName.isEmpty else { return false }
        return existing.contains { item in
            item.sourceFileName.caseInsensitiveCompare(displayName) == .orderedSame &&
                (sizeBytes <= 0 || item.fileSizeBytes <= 0 || item.fileSizeBytes == sizeBytes)
        }
    }

    /// Copies or moves a file into the app and puts it on the shelf.
    private func importBook(
        sourceURL: URL,
        displayName: String,
        sizeBytes: Int64,
        format: BookFormat,
        folderPath: String = "",
        moveInsteadOfCopy: Bool = false
    ) throws -> BookItem {
        var book = try copyAndParseBook(
            sourceURL: sourceURL,
            displayName: displayName,
            sizeBytes: sizeBytes,
            format: format,
            folderPath: folderPath,
            moveInsteadOfCopy: moveInsteadOfCopy
        )
        ioLock.lock()
        defer { ioLock.unlock() }
        let deletions = matchDeletedBooks(
            id: book.id,
            contentHash: book.contentHash,
            sourceFileName: book.sourceFileName,
            fileSizeBytes: book.fileSizeBytes
        )
        book.addedTime = deletions.importTimestamp
        book.lastReadTime = deletions.importTimestamp
        try addNewBook(book, movedFrom: moveInsteadOfCopy ? sourceURL : nil)
        // Only now: if the import fails, the earlier deletion of the same book still has to reach the cloud.
        if let remaining = deletions.remaining {
            saveDeletedBookTombstones(remaining)
        }
        return book
    }

    private func copyAndParseBook(
        sourceURL: URL,
        displayName: String,
        sizeBytes: Int64,
        format: BookFormat,
        folderPath: String = "",
        moveInsteadOfCopy: Bool = false
    ) throws -> BookItem {
        let rawExt = URL(fileURLWithPath: displayName).pathExtension.lowercased()
        let ext = rawExt.isEmpty ? format.rawValue.lowercased() : rawExt
        let id = UUID().uuidString.lowercased()
        let relativeBookPath = "Books/\(id).\(ext)"
        let destURL = documentsDir.appendingPathComponent(relativeBookPath)

        let fm = FileManager.default
        if fm.fileExists(atPath: destURL.path) {
            try? fm.removeItem(at: destURL)
        }

        // Trigger download if file is an evicted iCloud Ubiquitous item
        try? fm.startDownloadingUbiquitousItem(at: sourceURL)

        if moveInsteadOfCopy {
            try fm.moveItem(at: sourceURL, to: destURL)
        } else {
            var coordError: NSError?
            var copyErr: Error?
            let coordinator = NSFileCoordinator()
            coordinator.coordinate(readingItemAt: sourceURL, options: .withoutChanges, error: &coordError) { coordURL in
                do {
                    try fm.copyItem(at: coordURL, to: destURL)
                } catch {
                    copyErr = error
                }
            }
            if let copyErr { throw copyErr }
            if !fm.fileExists(atPath: destURL.path) {
                try fm.copyItem(at: sourceURL, to: destURL)
            }
        }

        let attrs = try? fm.attributesOfItem(atPath: destURL.path)
        let actualSize = (attrs?[.size] as? NSNumber)?.int64Value ?? sizeBytes
        let hash = computeFastFingerprint(fileURL: destURL)
        let baseTitle = URL(fileURLWithPath: displayName).deletingPathExtension().lastPathComponent
        let fallbackTitle = baseTitle.isEmpty ? displayName : baseTitle

        let parsed = BookParser.parseMetadataAndCover(fileURL: destURL, format: format, fallbackTitle: fallbackTitle)

        var relativeCoverPath: String?
        if let coverBytes = parsed.coverBytes, !coverBytes.isEmpty {
            let relCover = "Covers/\(id).img"
            let coverURL = appSupportDir.appendingPathComponent(relCover)
            if (try? coverBytes.write(to: coverURL, options: .atomic)) != nil {
                relativeCoverPath = relCover
            }
        }

        let finalTitle = parsed.title.trimmingCharacters(in: .whitespacesAndNewlines)
        let finalAuthor = parsed.author.trimmingCharacters(in: .whitespacesAndNewlines)

        return BookItem(
            id: id,
            title: finalTitle.isEmpty ? fallbackTitle : finalTitle,
            author: finalAuthor.isEmpty ? "未知作者" : finalAuthor,
            format: format,
            contentType: parsed.contentType,
            localPath: relativeBookPath,
            coverPath: relativeCoverPath,
            tags: [],
            folderPath: FolderPaths.normalize(folderPath),
            sourceFileName: displayName,
            fileSizeBytes: actualSize,
            contentHash: hash
        )
    }

    func importBooksFromURLs(
        _ urls: [URL],
        targetFolderPath: String = "",
        onProgress: @escaping @Sendable (Int, Int, String) async -> Void
    ) async -> BatchImportResult {
        guard !urls.isEmpty else {
            return BatchImportResult(importedCount: 0, skippedDuplicateCount: 0, unsupportedCount: 0, failedCount: 0)
        }

        let normTargetFolder = FolderPaths.normalize(targetFolderPath)
        return await Task.detached(priority: .userInitiated) { [self] in
            var currentBooks = self.loadBooks()
            var imported = 0
            var skippedDup = 0
            var unsupported = 0
            var failed = 0
            var shelfNotSaved = false
            var lastTitle: String?

            for (idx, url) in urls.enumerated() {
                let scoped = url.startAccessingSecurityScopedResource()
                defer { if scoped { url.stopAccessingSecurityScopedResource() } }

                let displayName = url.lastPathComponent.isEmpty ? "未命名書籍" : url.lastPathComponent
                await onProgress(idx + 1, urls.count, displayName)

                guard let format = Self.resolveSupportedFormat(fileName: displayName) else {
                    unsupported += 1
                    continue
                }

                let resVals = try? url.resourceValues(forKeys: [.fileSizeKey])
                let sizeBytes = Int64(resVals?.fileSize ?? 0)
                if self.isDuplicateBook(existing: currentBooks, displayName: displayName, sizeBytes: sizeBytes) {
                    skippedDup += 1
                    continue
                }

                let isInboxItem = url.path.contains("/Documents/Inbox/")
                do {
                    let item = try self.importBook(
                        sourceURL: url,
                        displayName: displayName,
                        sizeBytes: sizeBytes,
                        format: format,
                        folderPath: normTargetFolder,
                        moveInsteadOfCopy: isInboxItem
                    )
                    currentBooks.insert(item, at: 0)
                    imported += 1
                    lastTitle = item.title
                } catch {
                    failed += 1
                    if error is ShelfNotSavedError { shelfNotSaved = true }
                }
            }

            if imported > 0 && !normTargetFolder.isEmpty {
                self.registerFolders([normTargetFolder])
            }
            return BatchImportResult(
                importedCount: imported,
                skippedDuplicateCount: skippedDup,
                unsupportedCount: unsupported,
                failedCount: failed,
                lastImportedTitle: lastTitle,
                shelfNotSaved: shelfNotSaved
            )
        }.value
    }

    func importBooksFromFolderURL(
        _ folderURL: URL,
        targetParentFolder: String = "",
        onProgress: @escaping @Sendable (Int, Int, String) async -> Void
    ) async -> BatchImportResult {
        await Task.detached(priority: .userInitiated) { [self] in
            let scoped = folderURL.startAccessingSecurityScopedResource()
            defer { if scoped { folderURL.stopAccessingSecurityScopedResource() } }

            let rawRootName = folderURL.lastPathComponent.trimmingCharacters(in: .whitespacesAndNewlines)
            let rootFolderName = FolderPaths.sanitizeSegmentName(rawRootName.isEmpty ? "匯入資料夾" : rawRootName)
            let baseFolderPath = FolderPaths.joinSegment(targetParentFolder, rootFolderName)

            var candidates: [FolderFileCandidate] = []
            self.collectFolderBooksRecursively(
                dirURL: folderURL,
                relativePrefix: "",
                maxDepth: 6,
                out: &candidates
            )

            guard !candidates.isEmpty else {
                return BatchImportResult(importedCount: 0, skippedDuplicateCount: 0, unsupportedCount: 0, failedCount: 0)
            }
            candidates.sort { NaturalSort.lessThan($0.relativePath, $1.relativePath) }

            var currentBooks = self.loadBooks()
            var touchedFolders: Set<String> = baseFolderPath.isEmpty ? [] : [baseFolderPath]
            var imported = 0
            var skippedDup = 0
            var failed = 0
            var shelfNotSaved = false
            var lastTitle: String?

            for (idx, candidate) in candidates.enumerated() {
                await onProgress(idx + 1, candidates.count, candidate.displayName)
                guard let format = Self.resolveSupportedFormat(fileName: candidate.displayName) else { continue }
                let relativeSubDir: String = {
                    guard let slash = candidate.relativePath.lastIndex(of: "/") else { return "" }
                    return String(candidate.relativePath[..<slash])
                }()
                let itemFolderPath = FolderPaths.join(baseFolderPath, relativeSubDir)
                if !itemFolderPath.isEmpty {
                    touchedFolders.insert(itemFolderPath)
                }

                if self.isDuplicateBook(existing: currentBooks, displayName: candidate.displayName, sizeBytes: candidate.sizeBytes) {
                    if let dupIdx = currentBooks.firstIndex(where: { item in
                        item.sourceFileName.caseInsensitiveCompare(candidate.displayName) == .orderedSame &&
                            (candidate.sizeBytes <= 0 || item.fileSizeBytes <= 0 || item.fileSizeBytes == candidate.sizeBytes)
                    }), currentBooks[dupIdx].folderPath.isEmpty && !itemFolderPath.isEmpty {
                        currentBooks[dupIdx].folderPath = itemFolderPath
                        currentBooks[dupIdx].lastReadTime = BookItem.nowMs()
                        self.saveBooks(currentBooks)
                    }
                    skippedDup += 1
                    continue
                }

                let fileScoped = candidate.url.startAccessingSecurityScopedResource()
                defer { if fileScoped { candidate.url.stopAccessingSecurityScopedResource() } }

                do {
                    let item = try self.importBook(
                        sourceURL: candidate.url,
                        displayName: candidate.displayName,
                        sizeBytes: candidate.sizeBytes,
                        format: format,
                        folderPath: itemFolderPath
                    )
                    currentBooks.insert(item, at: 0)
                    imported += 1
                    lastTitle = item.title
                } catch {
                    failed += 1
                    if error is ShelfNotSavedError { shelfNotSaved = true }
                }
            }

            if !touchedFolders.isEmpty && (imported > 0 || skippedDup > 0) {
                self.registerFolders(Array(touchedFolders))
            }
            return BatchImportResult(
                importedCount: imported,
                skippedDuplicateCount: skippedDup,
                unsupportedCount: 0,
                failedCount: failed,
                lastImportedTitle: lastTitle,
                shelfNotSaved: shelfNotSaved
            )
        }.value
    }

    private func collectFolderBooksRecursively(
        dirURL: URL,
        relativePrefix: String,
        maxDepth: Int,
        out: inout [FolderFileCandidate]
    ) {
        guard maxDepth >= 0 else { return }
        let fm = FileManager.default
        guard let children = try? fm.contentsOfDirectory(
            at: dirURL,
            includingPropertiesForKeys: [.isDirectoryKey, .isRegularFileKey, .fileSizeKey],
            options: [.skipsHiddenFiles]
        ) else { return }

        for child in children {
            let name = child.lastPathComponent
            if name.isEmpty || name.hasPrefix(".") { continue }
            let vals = try? child.resourceValues(forKeys: [.isDirectoryKey, .fileSizeKey])
            let relPath = relativePrefix.isEmpty ? name : "\(relativePrefix)/\(name)"

            if vals?.isDirectory == true {
                if name.caseInsensitiveCompare("__MACOSX") != .orderedSame {
                    collectFolderBooksRecursively(dirURL: child, relativePrefix: relPath, maxDepth: maxDepth - 1, out: &out)
                }
            } else if Self.resolveSupportedFormat(fileName: name) != nil {
                let size = Int64(vals?.fileSize ?? 0)
                out.append(FolderFileCandidate(url: child, displayName: name, sizeBytes: size, relativePath: relPath))
            }
        }
    }

    /// Auto-imports any book files dropped directly into the `Readify` folder via iOS Files app or Mac Finder File Sharing.
    func scanDroppedFilesInDocuments() async -> BatchImportResult {
        await Task.detached(priority: .utility) { [self] in
            let fm = FileManager.default
            guard let items = try? fm.contentsOfDirectory(
                at: self.documentsDir,
                includingPropertiesForKeys: [.isRegularFileKey, .fileSizeKey],
                options: [.skipsHiddenFiles]
            ) else {
                return BatchImportResult(importedCount: 0, skippedDuplicateCount: 0, unsupportedCount: 0, failedCount: 0)
            }

            var currentBooks = self.loadBooks()
            var imported = 0
            var notSaved = 0
            for url in items {
                let vals = try? url.resourceValues(forKeys: [.isRegularFileKey, .fileSizeKey])
                guard vals?.isRegularFile == true else { continue }
                let name = url.lastPathComponent
                guard let format = Self.resolveSupportedFormat(fileName: name) else { continue }
                let size = Int64(vals?.fileSize ?? 0)
                if !self.isDuplicateBook(existing: currentBooks, displayName: name, sizeBytes: size) {
                    do {
                        let book = try self.importBook(
                            sourceURL: url,
                            displayName: name,
                            sizeBytes: size,
                            format: format,
                            moveInsteadOfCopy: true
                        )
                        currentBooks.insert(book, at: 0)
                        imported += 1
                    } catch is ShelfNotSavedError {
                        notSaved += 1
                    } catch {
                        // Another scan may have taken the file already.
                    }
                } else {
                    try? fm.removeItem(at: url)
                }
            }
            return BatchImportResult(
                importedCount: imported,
                skippedDuplicateCount: 0,
                unsupportedCount: 0,
                failedCount: notSaved,
                shelfNotSaved: notSaved > 0
            )
        }.value
    }

    // MARK: - Book Mutations & Progress

    func refreshContentTypeIfNeeded(book: BookItem) async -> BookItem {
        guard book.format == .EPUB && book.contentType == .TEXT else { return book }
        return await Task.detached(priority: .userInitiated) { [self] in
            let url = self.resolveBookFileURL(book)
            let info = BookParser.inspectEpubComic(fileURL: url, fallbackTitle: book.title)
            if info.isComic {
                var updated = book
                updated.contentType = .COMIC
                let list = self.loadBooks().map { $0.id == book.id ? updated : $0 }
                self.saveBooks(list)
                return updated
            }
            return book
        }.value
    }

    func repairMissingMobiCovers() async -> Bool {
        await Task.detached(priority: .utility) { [self] in
            let current = self.loadBooks()
            var anyChanged = false
            let updated: [BookItem] = current.map { book in
                guard book.format == .MOBI || book.format == .AZW3 else { return book }
                let missingCover = self.resolveCoverFileURL(book) == nil
                guard missingCover else { return book }
                let fileURL = self.resolveBookFileURL(book)
                guard FileManager.default.fileExists(atPath: fileURL.path) else { return book }

                let parsed = BookParser.parseMetadataAndCover(fileURL: fileURL, format: book.format, fallbackTitle: book.title)
                var copy = book
                if let coverBytes = parsed.coverBytes, !coverBytes.isEmpty {
                    let relCover = "Covers/\(book.id).img"
                    let coverURL = self.appSupportDir.appendingPathComponent(relCover)
                    if (try? coverBytes.write(to: coverURL, options: .atomic)) != nil {
                        copy.coverPath = relCover
                        anyChanged = true
                    }
                }
                if (copy.author == "未知作者" || copy.author == "Kindle 電子書") &&
                    !parsed.author.isEmpty && parsed.author != "Kindle 電子書" {
                    copy.author = parsed.author
                    anyChanged = true
                }
                return copy
            }
            if anyChanged {
                self.saveBooks(updated)
            }
            return anyChanged
        }.value
    }

    func buildCanonicalRemoteBookFileName(_ book: BookItem) -> String {
        let rawExt = URL(fileURLWithPath: book.localPath).pathExtension.lowercased()
        let ext = rawExt.isEmpty ? book.format.rawValue.lowercased() : rawExt
        return "\(book.id).\(ext)"
    }

    @discardableResult
    func deleteBook(_ bookId: String) -> Result<Void, Error> {
        deleteBooks([bookId])
    }

    /// Records the deletion first: a book deleted without a record comes back with the next sync.
    /// If that fails and there is a cloud, none of the books is deleted. Nor is any if there are online works among
    /// them whose deletion cannot be saved.
    @discardableResult
    func deleteBooks(_ bookIds: Set<String>) -> Result<Void, Error> {
        guard !bookIds.isEmpty else { return .success(()) }
        ioLock.lock()
        defer { ioLock.unlock() }
        let fm = FileManager.default
        let current = loadBooks()
        let nowMs = BookItem.nowMs()
        let targets = current.filter { bookIds.contains($0.id) }
        var newTombstones: [DeletedBookTombstone] = []
        for target in targets {
            if target.format != .ONLINE {
                let fileURL = resolveBookFileURL(target)
                let fileExists = fm.fileExists(atPath: fileURL.path)
                let effectiveHash: String = {
                    if !target.contentHash.isEmpty { return target.contentHash }
                    return fileExists ? computeFastFingerprint(fileURL: fileURL) : ""
                }()
                let effectiveSize: Int64 = {
                    if target.fileSizeBytes > 0 { return target.fileSizeBytes }
                    guard fileExists,
                          let attrs = try? fm.attributesOfItem(atPath: fileURL.path),
                          let sz = (attrs[.size] as? NSNumber)?.int64Value else {
                        return 0
                    }
                    return sz
                }()
                newTombstones.append(
                    DeletedBookTombstone(
                        id: target.id,
                        contentHash: effectiveHash,
                        remoteFileName: buildCanonicalRemoteBookFileName(target),
                        sourceFileName: target.sourceFileName,
                        fileSizeBytes: effectiveSize,
                        deletedAtMs: max(nowMs, target.addedTime)
                    )
                )
            }
        }
        let allBm = loadAllBookmarks()
        let removedBmIds = Set(allBm.filter { bookIds.contains($0.bookId) }.map { $0.id })
        let recordedBefore = (books: loadDeletedBookTombstones(), bookmarkIds: loadDeletedBookmarkIds())
        var recorded = recordDeletions(books: newTombstones, bookmarkIds: removedBmIds)
        if case .failure = recorded {
            // The disk may be full. These pages can be extracted again if the books have to stay.
            removeExtractedPages(of: bookIds)
            recorded = recordDeletions(books: newTombstones, bookmarkIds: removedBmIds)
        }
        if case .failure = recorded, loadCloudSyncConfig().hasAnyProviderConfigured {
            return .failure(DeletionNotRecordedError())
        }
        if case .failure = OnlineLibraryStore.shared.handleShelfBooksDeleted(bookIds) {
            if case .success = recorded {
                // Otherwise the next sync would delete the books that stay.
                saveDeletedBookTombstones(recordedBefore.books)
                saveDeletedBookmarkIds(recordedBefore.bookmarkIds)
            }
            return .failure(WorkDeletionNotSavedError())
        }

        for target in targets {
            if target.format != .ONLINE {
                try? fm.removeItem(at: resolveBookFileURL(target))
            }
            if let coverURL = resolveCoverFileURL(target) {
                try? fm.removeItem(at: coverURL)
            }
        }
        removeExtractedPages(of: bookIds)
        if case .failure = recorded {
            // No cloud needs the record now, but one may be set up later, and there may be room for it now.
            _ = recordDeletions(books: newTombstones, bookmarkIds: removedBmIds)
        }
        saveBooks(current.filter { !bookIds.contains($0.id) })
        saveAllBookmarks(allBm.filter { !bookIds.contains($0.bookId) })
        return .success(())
    }

    private func removeExtractedPages(of bookIds: Set<String>) {
        let fm = FileManager.default
        let cache = fm.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("cbr_cache")
        for id in bookIds { try? fm.removeItem(at: cache.appendingPathComponent(id)) }
    }

    func updateBookProgress(bookId: String, chapterIndex: Int, charOffset: Int, progressFraction: Float) {
        let clamped = min(1.0, max(0.0, progressFraction))
        let now = BookItem.nowMs()
        let updated = loadBooks().map { book -> BookItem in
            guard book.id == bookId else { return book }
            var copy = book
            let nowRead = book.isRead || clamped >= 0.99
            let newProgress: Float = (nowRead && clamped < 0.99) ? max(book.readingProgress, clamped) : clamped
            let unchanged = book.hasStartedReading &&
                book.lastChapterIndex == chapterIndex &&
                book.lastCharOffset == charOffset &&
                book.isRead == nowRead &&
                abs(book.readingProgress - newProgress) < 0.0005
            copy.lastChapterIndex = chapterIndex
            copy.lastCharOffset = charOffset
            copy.readingProgress = newProgress
            copy.isRead = nowRead
            copy.hasStartedReading = true
            copy.lastReadTime = unchanged ? book.lastReadTime : now
            return copy
        }
        saveBooks(updated)
    }

    func updateVisualBookProgress(bookId: String, pageIndex: Int, progressFraction: Float) {
        let clamped = min(1.0, max(0.0, progressFraction))
        let now = BookItem.nowMs()
        let updated = loadBooks().map { book -> BookItem in
            guard book.id == bookId else { return book }
            var copy = book
            let nowRead = book.isRead || clamped >= 0.99
            let newProgress: Float = (nowRead && clamped < 0.99) ? max(book.readingProgress, clamped) : clamped
            let unchanged = book.hasStartedReading &&
                book.lastPageIndex == pageIndex &&
                book.isRead == nowRead &&
                abs(book.readingProgress - newProgress) < 0.0005
            copy.lastPageIndex = pageIndex
            copy.readingProgress = newProgress
            copy.isRead = nowRead
            copy.hasStartedReading = true
            copy.lastReadTime = unchanged ? book.lastReadTime : now
            return copy
        }
        saveBooks(updated)
    }

    @discardableResult
    func markBookOpened(bookId: String) -> BookItem? {
        let now = BookItem.nowMs()
        var openedBook: BookItem?
        var mutated = false
        let updated = loadBooks().map { book -> BookItem in
            guard book.id == bookId else { return book }
            let shouldUpdate = (book.format == .ONLINE) ? book.isInProgress : true
            guard shouldUpdate else {
                openedBook = book
                return book
            }
            var copy = book
            if book.format != .ONLINE && !book.isMarkedOrFinishedRead {
                copy.hasStartedReading = true
            }
            copy.lastReadTime = now
            openedBook = copy
            mutated = true
            return copy
        }
        if mutated {
            saveBooks(updated)
        }
        return openedBook
    }

    @discardableResult
    func setBookReadStatus(bookId: String, isRead: Bool) -> Result<Void, Error> {
        setBooksReadStatus([bookId], isRead: isRead)
    }

    @discardableResult
    func setBooksReadStatus(_ bookIds: Set<String>, isRead: Bool) -> Result<Void, Error> {
        guard !bookIds.isEmpty else { return .success(()) }
        let now = BookItem.nowMs()
        let updated = loadBooks().map { book -> BookItem in
            guard bookIds.contains(book.id) else { return book }
            var copy = book
            if isRead {
                copy.isRead = true
                copy.hasStartedReading = true
                copy.readingProgress = 1.0
                copy.lastReadTime = now
            } else {
                copy.isRead = false
                copy.hasStartedReading = false
                copy.readingProgress = 0.0
                copy.lastChapterIndex = 0
                copy.lastCharOffset = 0
                copy.lastPageIndex = 0
                copy.lastReadTime = now
            }
            return copy
        }
        return saveBooks(updated)
            .and(OnlineLibraryStore.shared.handleShelfBookReadStatusUpdated(bookIds, isRead: isRead))
    }

    @discardableResult
    func updateBookTags(bookId: String, newTags: [String]) -> Result<Void, Error> {
        let clean = sanitizeTags(newTags)
        let now = BookItem.nowMs()
        let updated = loadBooks().map { book -> BookItem in
            guard book.id == bookId else { return book }
            var copy = book
            copy.tags = clean
            copy.lastReadTime = now
            return copy
        }
        return saveBooks(updated)
            .and(OnlineLibraryStore.shared.handleShelfBookTagsUpdated([bookId], repository: self))
    }

    @discardableResult
    func addTagsToBooks(_ bookIds: Set<String>, tagsToAdd: [String]) -> Result<Void, Error> {
        let clean = sanitizeTags(tagsToAdd)
        guard !bookIds.isEmpty && !clean.isEmpty else { return .success(()) }
        let now = BookItem.nowMs()
        let updated = loadBooks().map { book -> BookItem in
            guard bookIds.contains(book.id) else { return book }
            var copy = book
            copy.tags = sanitizeTags(book.tags + clean)
            copy.lastReadTime = now
            return copy
        }
        return saveBooks(updated)
            .and(OnlineLibraryStore.shared.handleShelfBookTagsUpdated(bookIds, repository: self))
    }

    @discardableResult
    func removeTagsFromBooks(_ bookIds: Set<String>, tagsToRemove: [String]) -> Result<Void, Error> {
        let removeSet = Set(sanitizeTags(tagsToRemove))
        guard !bookIds.isEmpty && !removeSet.isEmpty else { return .success(()) }
        let now = BookItem.nowMs()
        let updated = loadBooks().map { book -> BookItem in
            guard bookIds.contains(book.id) else { return book }
            var copy = book
            copy.tags = book.tags.filter { !removeSet.contains($0) }
            copy.lastReadTime = now
            return copy
        }
        return saveBooks(updated)
            .and(OnlineLibraryStore.shared.handleShelfBookTagsUpdated(bookIds, repository: self))
    }

    @discardableResult
    func updateBookContentType(bookId: String, newType: BookContentType) -> Result<Void, Error> {
        let updated = loadBooks().map { book -> BookItem in
            guard book.id == bookId else { return book }
            var copy = book
            copy.contentType = newType
            return copy
        }
        return saveBooks(updated)
    }

    // MARK: - Bookshelf Multi-Level Folders

    func loadSavedFolderTimestamps() -> [String: Int64] {
        ioLock.lock()
        defer { ioLock.unlock() }
        let meta = loadSyncMetaDict()
        var out: [String: Int64] = [:]
        if let dict = meta["savedFolderTimestamps"] as? [String: Any] {
            for (raw, val) in dict {
                let norm = FolderPaths.normalize(raw)
                let ts = (val as? NSNumber)?.int64Value ?? 1
                if !norm.isEmpty {
                    out[norm] = max(out[norm] ?? 0, max(1, ts))
                }
            }
        }
        if let legacy = meta["savedFolders"] as? [String] {
            for raw in legacy {
                let norm = FolderPaths.normalize(raw)
                if !norm.isEmpty && out[norm] == nil {
                    out[norm] = 1
                }
            }
        }
        return out
    }

    @discardableResult
    func saveSavedFolderTimestamps(_ map: [String: Int64]) -> Result<Void, Error> {
        saveFolderTimestamps(saved: map)
    }

    /// In a single write, so either both are saved or neither. What is nil stays as it is.
    @discardableResult
    private func saveFolderTimestamps(
        saved: [String: Int64]? = nil, deleted: [String: Int64]? = nil
    ) -> Result<Void, Error> {
        func clean(_ map: [String: Int64]) -> [String: Int64] {
            var clean: [String: Int64] = [:]
            for (path, ts) in map {
                let norm = FolderPaths.normalize(path)
                if !norm.isEmpty && ts > 0 {
                    clean[norm] = ts
                }
            }
            return clean
        }
        ioLock.lock()
        defer { ioLock.unlock() }
        var meta = loadSyncMetaDict()
        if let saved {
            meta["savedFolderTimestamps"] = clean(saved)
            meta.removeValue(forKey: "savedFolders")
        }
        if let deleted { meta["deletedFolderTimestamps"] = clean(deleted) }
        return saveSyncMetaDict(meta)
    }

    func loadDeletedFolderTimestamps() -> [String: Int64] {
        ioLock.lock()
        defer { ioLock.unlock() }
        guard let dict = loadSyncMetaDict()["deletedFolderTimestamps"] as? [String: Any] else {
            return [:]
        }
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

    @discardableResult
    func saveDeletedFolderTimestamps(_ map: [String: Int64]) -> Result<Void, Error> {
        saveFolderTimestamps(deleted: map)
    }

    func loadSavedFolders() -> Set<String> {
        Set(loadSavedFolderTimestamps().keys)
    }

    @discardableResult
    func registerFolders(_ paths: [String]) -> Result<Void, Error> {
        let expanded = Array(Set(paths.flatMap { FolderPaths.ancestorsAndSelf($0) }))
        guard !expanded.isEmpty else { return .success(()) }
        ioLock.lock()
        defer { ioLock.unlock() }
        let now = BookItem.nowMs()
        var saved = loadSavedFolderTimestamps()
        var deleted = loadDeletedFolderTimestamps()
        for p in expanded {
            saved[p] = now
            deleted.removeValue(forKey: p)
        }
        return saveSavedFolderTimestamps(saved).and(saveDeletedFolderTimestamps(deleted))
    }

    @discardableResult
    func createFolder(_ folderPath: String) -> Result<String, Error> {
        let norm = FolderPaths.normalize(folderPath)
        guard !norm.isEmpty else { return .success("") }
        return registerFolders([norm]).map { norm }
    }

    @discardableResult
    func moveBooksToFolder(_ bookIds: Set<String>, targetFolderPath: String) -> Result<Void, Error> {
        guard !bookIds.isEmpty else { return .success(()) }
        let normTarget = FolderPaths.normalize(targetFolderPath)
        let now = BookItem.nowMs()
        let updated = loadBooks().map { book -> BookItem in
            guard bookIds.contains(book.id) else { return book }
            var copy = book
            copy.folderPath = normTarget
            copy.lastReadTime = now
            return copy
        }
        // Without the books, a new folder would stay behind empty.
        let booksSaved = saveBooks(updated)
        guard case .success = booksSaved else { return booksSaved }
        return registerFolders([normTarget])
            .and(OnlineLibraryStore.shared.handleShelfBookFoldersUpdated(bookIds, repository: self))
    }

    @discardableResult
    func renameFolder(oldFolderPath: String, newSegmentName: String) -> Result<String, Error> {
        let oldNorm = FolderPaths.normalize(oldFolderPath)
        let cleanSeg = FolderPaths.sanitizeSegmentName(newSegmentName)
        guard !oldNorm.isEmpty && !cleanSeg.isEmpty else { return .success(oldNorm) }
        let newNorm = FolderPaths.joinSegment(FolderPaths.parentOf(oldNorm), cleanSeg)
        guard newNorm != oldNorm else { return .success(oldNorm) }
        return rewriteFolderPrefixInternal(oldNorm: oldNorm, newNorm: newNorm).map { newNorm }
    }

    @discardableResult
    func moveFolder(oldFolderPath: String, newParentFolderPath: String) -> Result<String, Error> {
        let oldNorm = FolderPaths.normalize(oldFolderPath)
        let parentNorm = FolderPaths.normalize(newParentFolderPath)
        guard !oldNorm.isEmpty else { return .success("") }
        if parentNorm == oldNorm || FolderPaths.isStrictDescendant(parentNorm, oldNorm) {
            return .success(oldNorm)
        }
        let newNorm = FolderPaths.joinSegment(parentNorm, FolderPaths.nameOf(oldNorm))
        guard newNorm != oldNorm else { return .success(oldNorm) }
        return rewriteFolderPrefixInternal(oldNorm: oldNorm, newNorm: newNorm).map { newNorm }
    }

    /// Leaves the folder and its books as they are if the change cannot be saved.
    /// Only after a `WorkFoldersNotSavedError` they are changed.
    @discardableResult
    func deleteFolder(_ folderPath: String, deleteBooksInside: Bool) -> Result<Void, Error> {
        let oldNorm = FolderPaths.normalize(folderPath)
        guard !oldNorm.isEmpty else { return .success(()) }
        if !deleteBooksInside {
            return rewriteFolderPrefixInternal(oldNorm: oldNorm, newNorm: FolderPaths.parentOf(oldNorm))
        }
        ioLock.lock()
        defer { ioLock.unlock() }
        let currentBooks = loadBooks()
        let targetBookIds = Set(
            currentBooks
                .filter { FolderPaths.isInsideOrEqual($0.folderPath, oldNorm) }
                .map(\.id)
        )
        let now = BookItem.nowMs()
        func deleteFolders(thenBooks: () -> Result<Void, Error>) -> Result<Void, Error> {
            changeFolders({ saved, deleted in
                for f in knownSubtree(of: oldNorm, saved: saved, books: currentBooks) {
                    saved.removeValue(forKey: f)
                    deleted[f] = now
                }
            }, thenBooks: thenBooks)
        }
        // As in `deleteBooks`: make room and try again, and without a cloud, delete the books anyway.
        var triedBooks = false
        for _ in 1...2 {
            let result = deleteFolders(thenBooks: {
                triedBooks = true
                return deleteBooks(targetBookIds)
            })
            if triedBooks { return result }
            removeExtractedPages(of: targetBookIds)
        }
        if loadCloudSyncConfig().hasAnyProviderConfigured { return .failure(DeletionNotRecordedError()) }
        let result = deleteBooks(targetBookIds)
        if case .success = result {
            // There may be room for it now.
            _ = deleteFolders(thenBooks: { .success(()) })
        }
        return result
    }

    private func rewriteFolderPrefixInternal(oldNorm: String, newNorm: String) -> Result<Void, Error> {
        ioLock.lock()
        defer { ioLock.unlock() }
        let now = BookItem.nowMs()
        let currentBooks = loadBooks()
        var affectedIds: Set<String> = []
        let updatedBooks = currentBooks.map { book -> BookItem in
            guard FolderPaths.isInsideOrEqual(book.folderPath, oldNorm) else { return book }
            affectedIds.insert(book.id)
            var copy = book
            copy.folderPath = FolderPaths.rewritePrefix(book.folderPath, oldPrefix: oldNorm, newPrefix: newNorm)
            copy.lastReadTime = now
            return copy
        }

        let result = changeFolders({ saved, deleted in
            let previousSubtree = knownSubtree(of: oldNorm, saved: saved, books: currentBooks)
            for f in previousSubtree {
                saved.removeValue(forKey: f)
                deleted[f] = now
            }
            for f in previousSubtree {
                let rewritten = FolderPaths.rewritePrefix(f, oldPrefix: oldNorm, newPrefix: newNorm)
                for anc in FolderPaths.ancestorsAndSelf(rewritten) {
                    saved[anc] = now + 1
                    deleted.removeValue(forKey: anc)
                }
            }
            for anc in FolderPaths.ancestorsAndSelf(newNorm) {
                saved[anc] = now + 1
                deleted.removeValue(forKey: anc)
            }
        }, thenBooks: { affectedIds.isEmpty ? .success(()) : saveBooks(updatedBooks) })
        guard case .success = result, !affectedIds.isEmpty else { return result }
        return OnlineLibraryStore.shared.handleShelfBookFoldersUpdated(affectedIds, repository: self)
            .mapError { _ -> Error in WorkFoldersNotSavedError() }
    }

    private func knownSubtree(of folder: String, saved: [String: Int64], books: [BookItem]) -> Set<String> {
        Set(Array(saved.keys) + books.flatMap { FolderPaths.ancestorsAndSelf($0.folderPath) } + [folder])
            .filter { FolderPaths.isInsideOrEqual($0, folder) }
    }

    /// Saves both changes or neither: with only one of them, the old or the new folder would stay behind empty.
    private func changeFolders(
        _ change: (_ saved: inout [String: Int64], _ deleted: inout [String: Int64]) -> Void,
        thenBooks saveBooks: () -> Result<Void, Error>
    ) -> Result<Void, Error> {
        ioLock.lock()
        defer { ioLock.unlock() }
        let before = (saved: loadSavedFolderTimestamps(), deleted: loadDeletedFolderTimestamps())
        var after = before
        change(&after.saved, &after.deleted)
        let foldersSaved = saveFolderTimestamps(saved: after.saved, deleted: after.deleted)
        guard case .success = foldersSaved else { return foldersSaved }
        let booksSaved = saveBooks()
        if case .failure = booksSaved {
            saveFolderTimestamps(saved: before.saved, deleted: before.deleted)
        }
        return booksSaved
    }

    // MARK: - Bookmarks

    func loadAllBookmarks() -> [BookmarkItem] {
        ioLock.lock()
        defer { ioLock.unlock() }

        guard FileManager.default.fileExists(atPath: bookmarksJsonURL.path),
              let data = try? Data(contentsOf: bookmarksJsonURL),
              let arr = (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] else {
            return []
        }

        let now = BookItem.nowMs()
        return arr.compactMap { obj in
            guard let id = obj["id"] as? String,
                  let bookId = obj["bookId"] as? String,
                  let chIdx = (obj["chapterIndex"] as? NSNumber)?.intValue,
                  let off = (obj["charOffset"] as? NSNumber)?.intValue else {
                return nil
            }
            return BookmarkItem(
                id: id,
                bookId: bookId,
                chapterIndex: chIdx,
                chapterTitle: (obj["chapterTitle"] as? String) ?? "",
                charOffset: off,
                preview: (obj["preview"] as? String) ?? "",
                createdAt: (obj["createdAt"] as? NSNumber)?.int64Value ?? now
            )
        }
    }

    @discardableResult
    func saveAllBookmarks(_ items: [BookmarkItem]) -> Result<Void, Error> {
        ioLock.lock()
        defer { ioLock.unlock() }

        let arr: [[String: Any]] = items.map { bm in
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
        return writeState(arr, to: bookmarksJsonURL)
    }

    func loadBookmarksForBook(_ bookId: String) -> [BookmarkItem] {
        loadAllBookmarks()
            .filter { $0.bookId == bookId }
            .sorted { $0.createdAt > $1.createdAt }
    }

    @discardableResult
    func addBookmark(_ bookmark: BookmarkItem) -> Result<Void, Error> {
        var list = loadAllBookmarks()
        list.insert(bookmark, at: 0)
        return saveAllBookmarks(list)
    }

    /// Like `deleteBooks`, deletes nothing if there is a cloud and the deletion cannot be recorded.
    @discardableResult
    func deleteBookmarks(_ bookmarkIds: Set<String>) -> Result<Void, Error> {
        if case .failure = recordDeletions(books: [], bookmarkIds: bookmarkIds),
           loadCloudSyncConfig().hasAnyProviderConfigured {
            return .failure(DeletionNotRecordedError())
        }
        saveAllBookmarks(loadAllBookmarks().filter { !bookmarkIds.contains($0.id) })
        return .success(())
    }

    // MARK: - Sync Metadata (Tombstones & Settings Timestamp)

    private func loadSyncMetaDict() -> [String: Any] {
        guard FileManager.default.fileExists(atPath: syncMetaURL.path),
              let data = try? Data(contentsOf: syncMetaURL),
              let obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else {
            return [:]
        }
        return obj
    }

    @discardableResult
    private func saveSyncMetaDict(_ obj: [String: Any]) -> Result<Void, Error> {
        return writeState(obj, to: syncMetaURL)
    }

    func loadDeletedBookmarkIds() -> Set<String> {
        ioLock.lock()
        defer { ioLock.unlock() }
        guard let arr = loadSyncMetaDict()["deletedBookmarkIds"] as? [String] else { return [] }
        return Set(arr.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty })
    }

    @discardableResult
    func saveDeletedBookmarkIds(_ ids: Set<String>) -> Result<Void, Error> {
        ioLock.lock()
        defer { ioLock.unlock() }
        var meta = loadSyncMetaDict()
        meta["deletedBookmarkIds"] = Array(ids)
        return saveSyncMetaDict(meta)
    }

    func loadDeletedBookTombstones() -> [DeletedBookTombstone] {
        ioLock.lock()
        defer { ioLock.unlock() }
        guard let arr = loadSyncMetaDict()["deletedBooks"] as? [[String: Any]] else { return [] }
        let parsed: [DeletedBookTombstone] = arr.compactMap { obj in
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
        return Self.deduplicateDeletedBookTombstones(parsed)
    }

    @discardableResult
    func saveDeletedBookTombstones(_ items: [DeletedBookTombstone]) -> Result<Void, Error> {
        ioLock.lock()
        defer { ioLock.unlock() }
        var meta = loadSyncMetaDict()
        meta["deletedBooks"] = Self.encodeDeletedBookTombstones(items)
        return saveSyncMetaDict(meta)
    }

    private static func encodeDeletedBookTombstones(_ items: [DeletedBookTombstone]) -> [[String: Any]] {
        deduplicateDeletedBookTombstones(items).prefix(5000).map { item in
            [
                "id": item.id,
                "contentHash": item.contentHash,
                "remoteFileName": item.remoteFileName,
                "sourceFileName": item.sourceFileName,
                "fileSizeBytes": item.fileSizeBytes,
                "deletedAtMs": item.deletedAtMs
            ]
        }
    }

    /// Adds these deletions to the recorded ones in a single write, so either all of them are recorded or none.
    private func recordDeletions(books: [DeletedBookTombstone], bookmarkIds: Set<String>) -> Result<Void, Error> {
        guard !books.isEmpty || !bookmarkIds.isEmpty else { return .success(()) }
        ioLock.lock()
        defer { ioLock.unlock() }
        var meta = loadSyncMetaDict()
        if !books.isEmpty {
            meta["deletedBooks"] = Self.encodeDeletedBookTombstones(loadDeletedBookTombstones() + books)
        }
        if !bookmarkIds.isEmpty {
            meta["deletedBookmarkIds"] = Array(loadDeletedBookmarkIds().union(bookmarkIds))
        }
        return saveSyncMetaDict(meta)
    }

    func resolveImportTimestampAndPruneTombstones(
        id: String,
        contentHash: String,
        sourceFileName: String,
        fileSizeBytes: Int64
    ) -> Int64 {
        ioLock.lock()
        defer { ioLock.unlock() }
        let deletions = matchDeletedBooks(
            id: id,
            contentHash: contentHash,
            sourceFileName: sourceFileName,
            fileSizeBytes: fileSizeBytes
        )
        if let remaining = deletions.remaining {
            saveDeletedBookTombstones(remaining)
        }
        return deletions.importTimestamp
    }

    /// A time for a new book that is later than any earlier deletion of the same book, and the recorded deletions
    /// without those of this book, or nil if there are none of this book.
    private func matchDeletedBooks(
        id: String,
        contentHash: String,
        sourceFileName: String,
        fileSizeBytes: Int64
    ) -> (importTimestamp: Int64, remaining: [DeletedBookTombstone]?) {
        let existing = loadDeletedBookTombstones()
        guard !existing.isEmpty else { return (BookItem.nowMs(), nil) }
        var maxMatchedTs: Int64 = 0
        let remaining = existing.filter { t in
            let matched = t.id == id ||
                (!contentHash.isEmpty && !t.contentHash.isEmpty && t.contentHash == contentHash) ||
                (!sourceFileName.isEmpty && fileSizeBytes > 0 &&
                    !t.sourceFileName.isEmpty && t.fileSizeBytes > 0 &&
                    t.sourceFileName.caseInsensitiveCompare(sourceFileName) == .orderedSame &&
                    t.fileSizeBytes == fileSizeBytes)
            if matched {
                maxMatchedTs = max(maxMatchedTs, t.deletedAtMs)
            }
            return !matched
        }
        let timestamp = max(BookItem.nowMs(), maxMatchedTs > 0 ? (maxMatchedTs + 1) : 0)
        return (timestamp, remaining.count != existing.count ? remaining : nil)
    }

    private static func deduplicateDeletedBookTombstones(_ items: [DeletedBookTombstone]) -> [DeletedBookTombstone] {
        guard !items.isEmpty else { return [] }
        var byId: [String: DeletedBookTombstone] = [:]
        for item in items {
            guard !item.id.isEmpty && item.deletedAtMs > 0 else { continue }
            if let prev = byId[item.id] {
                var newer = item.deletedAtMs >= prev.deletedAtMs ? item : prev
                let older = item.deletedAtMs >= prev.deletedAtMs ? prev : item
                if newer.contentHash.isEmpty { newer.contentHash = older.contentHash }
                if newer.remoteFileName.isEmpty { newer.remoteFileName = older.remoteFileName }
                if newer.sourceFileName.isEmpty { newer.sourceFileName = older.sourceFileName }
                if newer.fileSizeBytes <= 0 { newer.fileSizeBytes = older.fileSizeBytes }
                byId[item.id] = newer
            } else {
                byId[item.id] = item
            }
        }
        return byId.values.sorted { $0.deletedAtMs > $1.deletedAtMs }
    }

    func loadSettingsUpdatedAtMs() -> Int64 {
        ioLock.lock()
        defer { ioLock.unlock() }
        return (loadSyncMetaDict()["settingsUpdatedAtMs"] as? NSNumber)?.int64Value ?? 0
    }

    @discardableResult
    private func saveSettingsUpdatedAtMs(_ ts: Int64) -> Result<Void, Error> {
        var meta = loadSyncMetaDict()
        meta["settingsUpdatedAtMs"] = ts
        return saveSyncMetaDict(meta)
    }

    // MARK: - Cloud Sync Config

    func loadCloudSyncConfig() -> CloudSyncConfig {
        ioLock.lock()
        defer { ioLock.unlock() }

        guard FileManager.default.fileExists(atPath: cloudSyncConfigURL.path),
              let data = try? Data(contentsOf: cloudSyncConfigURL),
              let obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else {
            return CloudSyncConfig()
        }

        let wd = obj["webDav"] as? [String: Any]
        let gd = obj["googleDrive"] as? [String: Any]
        let od = obj["oneDrive"] as? [String: Any]

        return CloudSyncConfig(
            activeProvider: CloudProviderType(rawValue: (obj["activeProvider"] as? String) ?? "") ?? .WEBDAV,
            autoSyncOnBookOpenClose: (obj["autoSyncOnBookOpenClose"] as? Bool) ?? true,
            syncBookFiles: (obj["syncBookFiles"] as? Bool) ?? true,
            syncReaderSettings: (obj["syncReaderSettings"] as? Bool) ?? true,
            syncExtensions: (obj["syncExtensions"] as? Bool) ?? true,
            lastSyncTimeMs: (obj["lastSyncTimeMs"] as? NSNumber)?.int64Value ?? 0,
            lastSyncSummary: (obj["lastSyncSummary"] as? String) ?? "",
            webDav: WebDavConfig(
                serverUrl: (wd?["serverUrl"] as? String) ?? "",
                username: (wd?["username"] as? String) ?? "",
                password: (wd?["password"] as? String) ?? "",
                remoteFolder: (wd?["remoteFolder"] as? String) ?? "Readify"
            ),
            googleDrive: GoogleDriveConfig(
                clientId: (gd?["clientId"] as? String) ?? "",
                clientSecret: (gd?["clientSecret"] as? String) ?? "",
                redirectUri: (gd?["redirectUri"] as? String) ?? "http://127.0.0.1:48123/callback",
                accessToken: (gd?["accessToken"] as? String) ?? "",
                refreshToken: (gd?["refreshToken"] as? String) ?? "",
                tokenExpiresAtMs: (gd?["tokenExpiresAtMs"] as? NSNumber)?.int64Value ?? 0,
                remoteFolder: (gd?["remoteFolder"] as? String) ?? "Readify"
            ),
            oneDrive: OneDriveConfig(
                clientId: (od?["clientId"] as? String) ?? "",
                tenantId: (od?["tenantId"] as? String) ?? "common",
                redirectUri: (od?["redirectUri"] as? String) ?? "com.inkflow.reader://oauth/onedrive",
                accessToken: (od?["accessToken"] as? String) ?? "",
                refreshToken: (od?["refreshToken"] as? String) ?? "",
                tokenExpiresAtMs: (od?["tokenExpiresAtMs"] as? NSNumber)?.int64Value ?? 0,
                remoteFolder: (od?["remoteFolder"] as? String) ?? "Readify"
            )
        )
    }

    @discardableResult
    func saveCloudSyncConfig(_ config: CloudSyncConfig) -> Result<Void, Error> {
        ioLock.lock()
        defer { ioLock.unlock() }

        let obj: [String: Any] = [
            "activeProvider": config.activeProvider.rawValue,
            "autoSyncOnBookOpenClose": config.autoSyncOnBookOpenClose,
            "syncBookFiles": config.syncBookFiles,
            "syncReaderSettings": config.syncReaderSettings,
            "syncExtensions": config.syncExtensions,
            "lastSyncTimeMs": config.lastSyncTimeMs,
            "lastSyncSummary": config.lastSyncSummary,
            "webDav": [
                "serverUrl": config.webDav.serverUrl,
                "username": config.webDav.username,
                "password": config.webDav.password,
                "remoteFolder": config.webDav.remoteFolder
            ],
            "googleDrive": [
                "clientId": config.googleDrive.clientId,
                "clientSecret": config.googleDrive.clientSecret,
                "redirectUri": config.googleDrive.redirectUri,
                "accessToken": config.googleDrive.accessToken,
                "refreshToken": config.googleDrive.refreshToken,
                "tokenExpiresAtMs": config.googleDrive.tokenExpiresAtMs,
                "remoteFolder": config.googleDrive.remoteFolder
            ],
            "oneDrive": [
                "clientId": config.oneDrive.clientId,
                "tenantId": config.oneDrive.tenantId,
                "redirectUri": config.oneDrive.redirectUri,
                "accessToken": config.oneDrive.accessToken,
                "refreshToken": config.oneDrive.refreshToken,
                "tokenExpiresAtMs": config.oneDrive.tokenExpiresAtMs,
                "remoteFolder": config.oneDrive.remoteFolder
            ]
        ]

        return writeState(obj, to: cloudSyncConfigURL)
    }

    // MARK: - Settings Persistence

    func loadSettings() -> ReaderSettings {
        ioLock.lock()
        defer { ioLock.unlock() }

        guard FileManager.default.fileExists(atPath: settingsJsonURL.path),
              let data = try? Data(contentsOf: settingsJsonURL),
              let obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else {
            return ReaderSettings()
        }

        let tapZones: [TapAction] = {
            if let arr = obj["tapZones"] as? [String], arr.count == 9 {
                let mapped = arr.compactMap { TapAction(rawValue: $0) }
                if mapped.count == 9 { return mapped }
            }
            return ReaderSettings.defaultVerticalTapZones()
        }()

        let rawFontPath = (obj["customFontPath"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
        let validFontPath: String? = {
            guard let p = rawFontPath, !p.isEmpty else { return nil }
            return FontManager.resolveFontFileURL(p) != nil ? p : nil
        }()

        let rawFontName = (obj["customFontName"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
        let rawBookmark = (obj["customFontFolderBookmark"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)

        return ReaderSettings(
            writingMode: WritingMode(rawValue: (obj["writingMode"] as? String) ?? "") ?? .VERTICAL,
            verticalNaturalSwipe: (obj["verticalNaturalSwipe"] as? Bool) ?? true,
            dualPageMode: DualPageMode(rawValue: (obj["dualPageMode"] as? String) ?? "") ?? .AUTO,
            showSpineShadow: (obj["showSpineShadow"] as? Bool) ?? true,
            pageTurnAnimation: PageTurnAnimation(rawValue: (obj["pageTurnAnimation"] as? String) ?? "") ?? .SIMULATION,
            eInkMode: (obj["eInkMode"] as? Bool) ?? false,
            appThemeMode: AppThemeMode(rawValue: (obj["appThemeMode"] as? String) ?? "") ?? .SYSTEM,
            theme: ReaderTheme(rawValue: (obj["theme"] as? String) ?? "") ?? .SYSTEM,
            fontSizeSp: (obj["fontSizeSp"] as? NSNumber)?.floatValue ?? 20,
            fontBold: (obj["fontBold"] as? Bool) ?? false,
            letterSpacingEm: (obj["letterSpacingEm"] as? NSNumber)?.floatValue ?? 0.04,
            lineSpacingMultiplier: (obj["lineSpacingMultiplier"] as? NSNumber)?.floatValue ?? 1.65,
            paragraphSpacingEm: (obj["paragraphSpacingEm"] as? NSNumber)?.floatValue ?? 0.45,
            paragraphIndentChars: min(6, max(0, (obj["paragraphIndentChars"] as? NSNumber)?.intValue ?? 2)),
            marginHorizontalDp: (obj["marginHorizontalDp"] as? NSNumber)?.floatValue ?? 20,
            marginVerticalDp: (obj["marginVerticalDp"] as? NSNumber)?.floatValue ?? 24,
            customFontPath: validFontPath,
            customFontName: (validFontPath != nil && rawFontName?.isEmpty == false) ? rawFontName : nil,
            customFontFolderBookmark: (rawBookmark?.isEmpty == false) ? rawBookmark : nil,
            chineseConvertMode: ChineseConvertMode(rawValue: (obj["chineseConvertMode"] as? String) ?? "") ?? .ORIGINAL,
            volumeKeyPageTurn: (obj["volumeKeyPageTurn"] as? Bool) ?? true,
            comicRtl: (obj["comicRtl"] as? Bool) ?? true,
            pdfAutoCrop: (obj["pdfAutoCrop"] as? Bool) ?? false,
            pdfReflowMode: (obj["pdfReflowMode"] as? Bool) ?? false,
            pdfNightInvert: (obj["pdfNightInvert"] as? Bool) ?? false,
            shelfSortField: ShelfSortField(rawValue: (obj["shelfSortField"] as? String) ?? "") ?? .ADDED_TIME,
            shelfSortAscending: (obj["shelfSortAscending"] as? Bool) ?? false,
            shelfCoverSize: ShelfCoverSize(rawValue: (obj["shelfCoverSize"] as? String) ?? "") ?? .STANDARD,
            tapZones: tapZones
        )
    }

    /// Succeeds without the time of the change as well: the settings are kept, and a sync still uploads them.
    @discardableResult
    func saveSettings(_ settings: ReaderSettings) -> Result<Void, Error> {
        ioLock.lock()
        defer { ioLock.unlock() }
        let saved = writeSettings(settings)
        if case .success = saved { saveSettingsUpdatedAtMs(BookItem.nowMs()) }
        return saved
    }

    @discardableResult
    func saveSettingsWithTimestamp(_ settings: ReaderSettings, timestampMs: Int64) -> Result<Void, Error> {
        ioLock.lock()
        defer { ioLock.unlock() }
        // The time without the settings would make this device look up to date, and the newer ones would never arrive.
        return writeSettings(settings).flatMap { saveSettingsUpdatedAtMs(timestampMs) }
    }

    private func writeSettings(_ settings: ReaderSettings) -> Result<Void, Error> {
        var obj = serializePortableSettings(settings)
        obj["customFontPath"] = settings.customFontPath ?? ""
        obj["customFontName"] = settings.customFontName ?? ""
        obj["customFontFolderBookmark"] = settings.customFontFolderBookmark ?? ""
        obj["shelfCoverSize"] = settings.shelfCoverSize.rawValue
        return writeState(obj, to: settingsJsonURL)
    }

    func serializePortableSettings(_ settings: ReaderSettings) -> [String: Any] {
        [
            "writingMode": settings.writingMode.rawValue,
            "verticalNaturalSwipe": settings.verticalNaturalSwipe,
            "dualPageMode": settings.dualPageMode.rawValue,
            "showSpineShadow": settings.showSpineShadow,
            "pageTurnAnimation": settings.pageTurnAnimation.rawValue,
            "eInkMode": settings.eInkMode,
            "appThemeMode": settings.appThemeMode.rawValue,
            "theme": settings.theme.rawValue,
            "fontSizeSp": Double(settings.fontSizeSp),
            "fontBold": settings.fontBold,
            "letterSpacingEm": Double(settings.letterSpacingEm),
            "lineSpacingMultiplier": Double(settings.lineSpacingMultiplier),
            "paragraphSpacingEm": Double(settings.paragraphSpacingEm),
            "paragraphIndentChars": settings.paragraphIndentChars,
            "marginHorizontalDp": Double(settings.marginHorizontalDp),
            "marginVerticalDp": Double(settings.marginVerticalDp),
            "chineseConvertMode": settings.chineseConvertMode.rawValue,
            "volumeKeyPageTurn": settings.volumeKeyPageTurn,
            "comicRtl": settings.comicRtl,
            "pdfAutoCrop": settings.pdfAutoCrop,
            "pdfReflowMode": settings.pdfReflowMode,
            "pdfNightInvert": settings.pdfNightInvert,
            "shelfSortField": settings.shelfSortField.rawValue,
            "shelfSortAscending": settings.shelfSortAscending,
            "shelfCoverSize": settings.shelfCoverSize.rawValue,
            "tapZones": settings.tapZones.map { $0.rawValue }
        ]
    }

    func applySyncedSettingsJson(local: ReaderSettings, obj: [String: Any]) -> ReaderSettings {
        let tapZones: [TapAction] = {
            if let arr = obj["tapZones"] as? [String], arr.count == 9 {
                let mapped = arr.compactMap { TapAction(rawValue: $0) }
                if mapped.count == 9 { return mapped }
            }
            return local.tapZones
        }()

        var copy = local
        if let s = obj["writingMode"] as? String, let v = WritingMode(rawValue: s) { copy.writingMode = v }
        if let v = obj["verticalNaturalSwipe"] as? Bool { copy.verticalNaturalSwipe = v }
        if let s = obj["dualPageMode"] as? String, let v = DualPageMode(rawValue: s) { copy.dualPageMode = v }
        if let v = obj["showSpineShadow"] as? Bool { copy.showSpineShadow = v }
        if let s = obj["pageTurnAnimation"] as? String, let v = PageTurnAnimation(rawValue: s) { copy.pageTurnAnimation = v }
        if let v = obj["eInkMode"] as? Bool { copy.eInkMode = v }
        if let s = obj["appThemeMode"] as? String, let v = AppThemeMode(rawValue: s) { copy.appThemeMode = v }
        if let s = obj["theme"] as? String, let v = ReaderTheme(rawValue: s) { copy.theme = v }
        if let n = obj["fontSizeSp"] as? NSNumber { copy.fontSizeSp = n.floatValue }
        if let v = obj["fontBold"] as? Bool { copy.fontBold = v }
        if let n = obj["letterSpacingEm"] as? NSNumber { copy.letterSpacingEm = n.floatValue }
        if let n = obj["lineSpacingMultiplier"] as? NSNumber { copy.lineSpacingMultiplier = n.floatValue }
        if let n = obj["paragraphSpacingEm"] as? NSNumber { copy.paragraphSpacingEm = n.floatValue }
        if let n = obj["paragraphIndentChars"] as? NSNumber { copy.paragraphIndentChars = min(6, max(0, n.intValue)) }
        if let n = obj["marginHorizontalDp"] as? NSNumber { copy.marginHorizontalDp = n.floatValue }
        if let n = obj["marginVerticalDp"] as? NSNumber { copy.marginVerticalDp = n.floatValue }
        if let s = obj["chineseConvertMode"] as? String, let v = ChineseConvertMode(rawValue: s) { copy.chineseConvertMode = v }
        if let v = obj["volumeKeyPageTurn"] as? Bool { copy.volumeKeyPageTurn = v }
        if let v = obj["comicRtl"] as? Bool { copy.comicRtl = v }
        if let v = obj["pdfAutoCrop"] as? Bool { copy.pdfAutoCrop = v }
        if let v = obj["pdfReflowMode"] as? Bool { copy.pdfReflowMode = v }
        if let v = obj["pdfNightInvert"] as? Bool { copy.pdfNightInvert = v }
        if let s = obj["shelfSortField"] as? String, let v = ShelfSortField(rawValue: s) { copy.shelfSortField = v }
        if let v = obj["shelfSortAscending"] as? Bool { copy.shelfSortAscending = v }
        if let s = obj["shelfCoverSize"] as? String, let v = ShelfCoverSize(rawValue: s) { copy.shelfCoverSize = v }
        copy.tapZones = tapZones
        return copy
    }

    // MARK: - Per-Device / Per-Platform Layout & Reader Settings Profiles

    private static func hardwareMachineIdentifier() -> String {
        var sysinfo = utsname()
        uname(&sysinfo)
        let machine = withUnsafePointer(to: &sysinfo.machine) { ptr in
            ptr.withMemoryRebound(to: CChar.self, capacity: 1) {
                String(validatingUTF8: $0)
            }
        }
        let trimmed = (machine ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? "iOS_Device" : trimmed
    }

    /// `saved` is a failure only if a new id could be saved neither in the keychain nor in the file: either is enough.
    private func loadOrCreatePersistentDeviceRawId() -> (id: String, saved: Result<Void, Error>) {
        if let existing = deviceIdKeychain.load()?.trimmingCharacters(in: .whitespacesAndNewlines), !existing.isEmpty {
            return (existing, .success(()))
        }

        if let data = try? Data(contentsOf: deviceIdentityURL),
           let obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
           let fileId = (obj["rawId"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
           !fileId.isEmpty {
            _ = deviceIdKeychain.save(fileId)
            return (fileId, .success(()))
        }

        let generated = UUID().uuidString.lowercased()
        let isInKeychain = deviceIdKeychain.save(generated)
        let fileSaved = writeState(["rawId": generated], to: deviceIdentityURL)
        return (generated, isInKeychain ? .success(()) : fileSaved)
    }

    func getDeviceSettingsIdentity() -> DeviceSettingsIdentity { resolveDeviceSettingsIdentity().identity }

    private func resolveDeviceSettingsIdentity() -> (identity: DeviceSettingsIdentity, saved: Result<Void, Error>) {
        ioLock.lock()
        defer { ioLock.unlock() }

        let (rawId, saved) = loadOrCreatePersistentDeviceRawId()
        let hwMachine = Self.hardwareMachineIdentifier()
        let isMacApp = ProcessInfo.processInfo.isiOSAppOnMac
        let isPadHardware = hwMachine.lowercased().hasPrefix("ipad")

        let platform: String
        let formFactor: String
        if isMacApp {
            platform = "macos"
            formFactor = "desktop"
        } else if isPadHardware {
            platform = "ipados"
            formFactor = "ipad"
        } else {
            platform = "ios"
            formFactor = "iphone"
        }

        let identity = DeviceSettingsIdentity(
            deviceId: "\(platform)_\(rawId)",
            platform: platform,
            formFactor: formFactor,
            deviceModel: hwMachine
        )
        return (identity, saved)
    }

    func loadCachedDeviceSettingsProfiles() -> [String: [String: Any]] {
        ioLock.lock()
        defer { ioLock.unlock() }
        guard let data = try? Data(contentsOf: deviceProfilesCacheURL),
              let raw = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else {
            return [:]
        }
        var out: [String: [String: Any]] = [:]
        for (k, v) in raw {
            if let dict = v as? [String: Any], dict["settings"] is [String: Any] {
                out[k] = dict
            }
        }
        return out
    }

    @discardableResult
    func saveCachedDeviceSettingsProfiles(_ profiles: [String: [String: Any]]) -> Result<Void, Error> {
        ioLock.lock()
        defer { ioLock.unlock() }
        return writeState(profiles, to: deviceProfilesCacheURL)
    }

    func buildLocalBackupDeviceProfilesDict() -> [String: [String: Any]] {
        ioLock.lock()
        defer { ioLock.unlock() }
        var merged = loadCachedDeviceSettingsProfiles()
        let me = getDeviceSettingsIdentity()
        let localTs = loadSettingsUpdatedAtMs()
        let nowTs = localTs > 0 ? localTs : BookItem.nowMs()
        merged[me.deviceId] = [
            "deviceId": me.deviceId,
            "platform": me.platform,
            "formFactor": me.formFactor,
            "deviceModel": me.deviceModel,
            "updatedAtMs": nowTs,
            "settings": serializePortableSettings(loadSettings())
        ]
        saveCachedDeviceSettingsProfiles(merged)
        return merged
    }

    func resolveAndMergeDeviceSettingsProfiles(
        remoteRootJson: [String: Any]?,
        syncEnabled: Bool,
        allowLegacyFallback: Bool = false
    ) -> DeviceSettingsMergeResult {
        ioLock.lock()
        defer { ioLock.unlock() }

        let localCached = loadCachedDeviceSettingsProfiles()
        var remoteProfiles: [String: [String: Any]] = [:]
        if let rawRemote = remoteRootJson?["deviceSettingsProfiles"] as? [String: Any] {
            for (k, v) in rawRemote {
                if let dict = v as? [String: Any], dict["settings"] is [String: Any] {
                    remoteProfiles[k] = dict
                }
            }
        }

        var mergedMap: [String: [String: Any]] = [:]
        let allKeys = Set(localCached.keys).union(remoteProfiles.keys)
        for key in allKeys where !key.isEmpty {
            let lObj = localCached[key]
            let rObj = remoteProfiles[key]
            if let lObj, let rObj {
                let lTs = (lObj["updatedAtMs"] as? NSNumber)?.int64Value ?? 0
                let rTs = (rObj["updatedAtMs"] as? NSNumber)?.int64Value ?? 0
                mergedMap[key] = (rTs >= lTs) ? rObj : lObj
            } else if let rObj {
                mergedMap[key] = rObj
            } else if let lObj {
                mergedMap[key] = lObj
            }
        }

        let currentLocalSettings = loadSettings()
        let currentLocalUpdatedAt = loadSettingsUpdatedAtMs()
        guard syncEnabled else {
            return DeviceSettingsMergeResult(
                effectiveSettings: currentLocalSettings,
                effectiveUpdatedAtMs: currentLocalUpdatedAt,
                appliedFromRemote: false,
                mergedProfilesDict: mergedMap,
                profilesSaved: saveCachedDeviceSettingsProfiles(mergedMap)
            )
        }

        let (me, identitySaved) = resolveDeviceSettingsIdentity()
        var effectiveSettings = currentLocalSettings
        var effectiveUpdatedAt = currentLocalUpdatedAt
        var appliedFromRemote = false
        var saved: Result<Void, Error> = .success(())

        if let exactRemote = remoteProfiles[me.deviceId],
           let remoteSettingsObj = exactRemote["settings"] as? [String: Any] {
            let remoteTs = (exactRemote["updatedAtMs"] as? NSNumber)?.int64Value ?? 0
            if remoteTs > currentLocalUpdatedAt {
                effectiveSettings = applySyncedSettingsJson(local: currentLocalSettings, obj: remoteSettingsObj)
                effectiveUpdatedAt = remoteTs
                saved = saveSettingsWithTimestamp(effectiveSettings, timestampMs: effectiveUpdatedAt)
                appliedFromRemote = true
            } else if effectiveUpdatedAt <= 0 {
                effectiveUpdatedAt = max(remoteTs, BookItem.nowMs())
            }
        } else if currentLocalUpdatedAt == 0 {
            let candidates = remoteProfiles.values.filter { obj in
                guard obj["settings"] is [String: Any],
                      let plat = obj["platform"] as? String,
                      let ff = obj["formFactor"] as? String else { return false }
                return plat.caseInsensitiveCompare(me.platform) == .orderedSame &&
                    ff.caseInsensitiveCompare(me.formFactor) == .orderedSame
            }
            let exactModelCandidate = candidates
                .filter { (($0["deviceModel"] as? String) ?? "").caseInsensitiveCompare(me.deviceModel) == .orderedSame }
                .max { (($0["updatedAtMs"] as? NSNumber)?.int64Value ?? 0) < (($1["updatedAtMs"] as? NSNumber)?.int64Value ?? 0) }
            let fallbackCandidate = exactModelCandidate ?? candidates.max {
                (($0["updatedAtMs"] as? NSNumber)?.int64Value ?? 0) < (($1["updatedAtMs"] as? NSNumber)?.int64Value ?? 0)
            }

            if let fallbackCandidate,
               let fallbackSettings = fallbackCandidate["settings"] as? [String: Any] {
                let rawTs = (fallbackCandidate["updatedAtMs"] as? NSNumber)?.int64Value ?? 0
                let remoteTs = rawTs > 0 ? rawTs : BookItem.nowMs()
                effectiveSettings = applySyncedSettingsJson(local: currentLocalSettings, obj: fallbackSettings)
                effectiveUpdatedAt = remoteTs
                saved = saveSettingsWithTimestamp(effectiveSettings, timestampMs: effectiveUpdatedAt)
                appliedFromRemote = true
            } else if allowLegacyFallback,
                      remoteProfiles.isEmpty,
                      let legacyObj = remoteRootJson?["settings"] as? [String: Any] {
                let rawTs = (remoteRootJson?["settingsUpdatedAtMs"] as? NSNumber)?.int64Value ?? 0
                let legacyTs = rawTs > 0 ? rawTs : BookItem.nowMs()
                effectiveSettings = applySyncedSettingsJson(local: currentLocalSettings, obj: legacyObj)
                effectiveUpdatedAt = legacyTs
                saved = saveSettingsWithTimestamp(effectiveSettings, timestampMs: effectiveUpdatedAt)
                appliedFromRemote = true
            } else {
                effectiveUpdatedAt = BookItem.nowMs()
            }
        }

        let myTimestamp = effectiveUpdatedAt > 0 ? effectiveUpdatedAt : BookItem.nowMs()
        mergedMap[me.deviceId] = [
            "deviceId": me.deviceId,
            "platform": me.platform,
            "formFactor": me.formFactor,
            "deviceModel": me.deviceModel,
            "updatedAtMs": myTimestamp,
            "settings": serializePortableSettings(effectiveSettings)
        ]

        let profilesSaved = saveCachedDeviceSettingsProfiles(mergedMap)
        return DeviceSettingsMergeResult(
            effectiveSettings: effectiveSettings,
            effectiveUpdatedAtMs: myTimestamp,
            appliedFromRemote: appliedFromRemote,
            mergedProfilesDict: mergedMap,
            saved: saved,
            profilesSaved: profilesSaved,
            identitySaved: identitySaved
        )
    }
}
