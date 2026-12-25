import Foundation

/// Where the books in the shelf grid come from. Independent of the folder, tag and reading status filters.
enum ShelfSource: CaseIterable, Identifiable {
    case all
    case local
    case cloud

    var id: Self { self }

    var label: String {
        switch self {
        case .all: return "全部"
        case .local: return "本機"
        case .cloud: return "雲端"
        }
    }
}

/// One book in the shelf grid.
enum ShelfEntry: Identifiable, Equatable {
    case local(BookItem)
    case cloud(CloudOnlyBook)

    /// Unique in the grid, also when a cloud book has the id of a local one.
    var id: String {
        switch self {
        case .local(let book): return book.id
        case .cloud(let book): return "cloud_\(book.id)"
        }
    }
}

/// Filtering, merging and sorting behind the source tabs. The rules are those of `ShelfSources.kt` on Android.
enum ShelfSources {
    /// The cloud books to list under `source`.
    /// The folder and reading status filters do not apply to them. A tag filter hides them from `.all`;
    /// under `.cloud` the filter row is hidden, so it has no effect there.
    ///
    /// - Parameter localIds: every book on this device. One that has just been retrieved or synced is no longer
    ///   cloud-only, even if the cloud list has not been read again yet.
    static func visibleCloudBooks(
        source: ShelfSource,
        cloudBooks: [CloudOnlyBook],
        localIds: Set<String>,
        hasTagFilter: Bool,
        query: String
    ) -> [CloudOnlyBook] {
        if source == .local || (source == .all && hasTagFilter) { return [] }
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
        var seen: Set<String> = []
        return cloudBooks.filter { book in
            !localIds.contains(book.bookId) &&
                (q.isEmpty || book.title.localizedCaseInsensitiveContains(q) ||
                    book.author.localizedCaseInsensitiveContains(q)) &&
                seen.insert(book.id).inserted
        }
    }

    /// Cloud books have no added time, so `.ADDED_TIME` lists them by title, in either direction.
    static func sortCloudBooks(
        _ books: [CloudOnlyBook],
        sortField: ShelfSortField,
        ascending: Bool
    ) -> [CloudOnlyBook] {
        books.sorted { a, b in
            let c: Int
            if sortField == .ADDED_TIME {
                c = compareText(a.title, b.title)
            } else {
                let byField = compareKeys(sortKey(a, sortField), sortKey(b, sortField))
                c = ascending ? byField : -byField
            }
            if c != 0 { return c < 0 }
            return a.bookId != b.bookId ? a.bookId < b.bookId : a.fileName < b.fileName
        }
    }

    /// The books of the grid, in order.
    ///
    /// - Parameters:
    ///   - localBooks: already filtered and sorted by the shelf; their order is never changed.
    ///   - cloudBooks: the result of `visibleCloudBooks`.
    ///   - finishedLast: whether `localBooks` has the finished books at the end, as it does without a status filter.
    ///     Cloud books then go before them, because nobody has finished them on this device.
    static func merge(
        source: ShelfSource,
        localBooks: [BookItem],
        cloudBooks: [CloudOnlyBook],
        sortField: ShelfSortField,
        ascending: Bool,
        finishedLast: Bool
    ) -> [ShelfEntry] {
        if source == .local { return localBooks.map(ShelfEntry.local) }
        let cloud = sortCloudBooks(cloudBooks, sortField: sortField, ascending: ascending)
        if source == .cloud { return cloud.map(ShelfEntry.cloud) }
        if sortField == .ADDED_TIME { return localBooks.map(ShelfEntry.local) + cloud.map(ShelfEntry.cloud) }

        var result: [ShelfEntry] = []
        result.reserveCapacity(localBooks.count + cloud.count)
        var next = 0
        for book in localBooks {
            while next < cloud.count,
                  goesBefore(cloud[next], book, sortField: sortField, ascending: ascending, finishedLast: finishedLast) {
                result.append(.cloud(cloud[next]))
                next += 1
            }
            result.append(.local(book))
        }
        return result + cloud[next...].map(ShelfEntry.cloud)
    }

    private static func goesBefore(
        _ cloud: CloudOnlyBook,
        _ local: BookItem,
        sortField: ShelfSortField,
        ascending: Bool,
        finishedLast: Bool
    ) -> Bool {
        if finishedLast && local.isMarkedOrFinishedRead { return true }
        let localKey = sortField == .AUTHOR ? [local.author, local.title] : [local.title]
        let c = compareKeys(sortKey(cloud, sortField), localKey)
        return ascending ? c < 0 : c > 0
    }

    /// A missing author is replaced by the title.
    private static func sortKey(_ book: CloudOnlyBook, _ sortField: ShelfSortField) -> [String] {
        guard sortField == .AUTHOR else { return [book.title] }
        let hasAuthor = !book.author.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        return [hasAuthor ? book.author : book.title, book.title]
    }

    private static func compareKeys(_ a: [String], _ b: [String]) -> Int {
        for (x, y) in zip(a, b) {
            let c = compareText(x, y)
            if c != 0 { return c }
        }
        return 0
    }

    private static func compareText(_ a: String, _ b: String) -> Int {
        NaturalSort.compareNatural(a.lowercased(), b.lowercased())
    }
}

/// Identifies the cloud library `config` points at. A list read from one library must not be shown for another.
/// Access tokens are left out: they are renewed all the time.
func cloudLibraryIdentity(_ config: CloudSyncConfig) -> [String] {
    let account: [String]
    switch config.activeProvider {
    case .WEBDAV:
        account = [config.webDav.serverUrl, config.webDav.username, config.webDav.remoteFolder]
    case .GOOGLE_DRIVE:
        account = [config.googleDrive.clientId, config.googleDrive.remoteFolder]
    case .ONEDRIVE:
        account = [config.oneDrive.clientId, config.oneDrive.tenantId, config.oneDrive.remoteFolder]
    }
    return [config.activeProvider.rawValue, String(config.isActiveProviderConfigured)] + account
}

/// Where the user left off in `book`: "第 3 章 · 42%".
///
/// - Parameter onlineChapterName: the chapter an online work continues with, as its own page shows it. The stored
///   chapter index says nothing here, because sources usually list the newest chapter first.
func continueReadingPosition(_ book: BookItem, pdfReflowMode: Bool, onlineChapterName: String?) -> String {
    let percent = "\(book.displayProgressPercent)%"
    let place: String
    if book.format == .ONLINE {
        let name = onlineChapterName ?? ""
        if name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return percent }
        place = name
    } else if book.contentType == .COMIC || (book.contentType == .PDF && !pdfReflowMode) {
        place = "第 \(book.lastPageIndex + 1) 頁"
    } else {
        place = "第 \(book.lastChapterIndex + 1) 章"
    }
    return "\(place) · \(percent)"
}
