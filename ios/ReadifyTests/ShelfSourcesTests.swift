import XCTest
@testable import Readify

/// The rules behind the source tabs, case by case as in Android's `ShelfSourcesTest`.
final class ShelfSourcesTests: XCTestCase {
    private func local(
        _ id: String, _ title: String? = nil, author: String = "", folder: String = "", read: Bool = false,
        started: Bool = false
    ) -> BookItem {
        BookItem(
            id: id, title: title ?? id, author: author, format: .TXT, localPath: "Books/\(id).txt", folderPath: folder,
            lastReadTime: 0, addedTime: 0, isRead: read, hasStartedReading: started
        )
    }

    private func cloud(
        _ id: String, _ title: String? = nil, author: String = "", fileName: String? = nil
    ) -> CloudOnlyBook {
        CloudOnlyBook(
            bookId: id, title: title ?? id, author: author, format: .EPUB, fileName: fileName ?? "\(id).epub",
            sizeBytes: 1, fileInCloud: true
        )
    }

    private func ids(_ entries: [ShelfEntry]) -> [String] {
        entries.map {
            switch $0 {
            case .local(let book): return book.id
            case .cloud(let book): return book.bookId
            }
        }
    }

    private func merged(
        _ source: ShelfSource, _ local: [BookItem], _ cloud: [CloudOnlyBook], _ field: ShelfSortField,
        ascending: Bool = true, finishedLast: Bool = true
    ) -> [String] {
        ids(ShelfSources.merge(
            source: source, localBooks: local, cloudBooks: cloud, sortField: field, ascending: ascending,
            finishedLast: finishedLast
        ))
    }

    private func visible(
        _ source: ShelfSource, _ cloud: [CloudOnlyBook], localIds: Set<String> = [], hasTagFilter: Bool = false,
        query: String = ""
    ) -> [String] {
        ShelfSources.visibleCloudBooks(
            source: source, cloudBooks: cloud, localIds: localIds, hasTagFilter: hasTagFilter, query: query
        ).map(\.bookId)
    }

    // MARK: - Sources

    func testLocalSourceIsTheShelfAsItWas() {
        let books = [local("z"), local("a"), local("m", read: true)]
        XCTAssertEqual(visible(.local, [cloud("c")]), [])
        for field in ShelfSortField.allCases {
            XCTAssertEqual(merged(.local, books, [cloud("c")], field), ["z", "a", "m"])
        }
    }

    func testCloudSourceHasCloudBooksOnly() {
        for field in ShelfSortField.allCases {
            XCTAssertEqual(merged(.cloud, [local("a")], [cloud("c2"), cloud("c1")], field), ["c1", "c2"])
        }
    }

    /// Online works are books of the local shelf, so they are under 全部 and 本機, never under 雲端.
    func testOnlineWorksBelongToTheLocalBooks() {
        var online = local("online")
        online.format = .ONLINE
        XCTAssertEqual(merged(.all, [online], [cloud("c")], .ADDED_TIME), ["online", "c"])
        XCTAssertEqual(merged(.local, [online], [cloud("c")], .ADDED_TIME), ["online"])
        XCTAssertEqual(merged(.cloud, [online], [cloud("c")], .ADDED_TIME), ["c"])
    }

    func testAllHandlesAnEmptySide() {
        XCTAssertEqual(merged(.all, [local("l2", "B"), local("l1", "A")], [], .TITLE), ["l2", "l1"])
        XCTAssertEqual(merged(.all, [], [cloud("c2", "2"), cloud("c1", "1")], .TITLE), ["c1", "c2"])
        XCTAssertEqual(merged(.all, [], [], .ADDED_TIME), [])
    }

    // MARK: - Sorting

    func testTitleSortsBothKindsTogetherInNaturalOrder() {
        let books = [cloud("c10", "第10集"), cloud("c2", "第2集")]
        XCTAssertEqual(
            merged(.all, [local("l1", "第1集"), local("l3", "第3集")], books, .TITLE), ["l1", "c2", "l3", "c10"]
        )
        XCTAssertEqual(
            merged(.all, [local("l3", "第3集"), local("l1", "第1集")], books, .TITLE, ascending: false),
            ["c10", "l3", "c2", "l1"]
        )
    }

    func testAuthorSortsByAuthorThenTitleWithTheTitleStandingInForAMissingAuthor() {
        let books = [cloud("noAuthor", "c"), cloud("d", "1", author: "D"), cloud("b2", "2", author: "B")]
        let shelf = [local("b1", "1", author: "b"), local("b3", "3", author: "b"), local("e", "0", author: "e")]
        XCTAssertEqual(merged(.all, shelf, books, .AUTHOR), ["b1", "b2", "b3", "noAuthor", "d", "e"])
        XCTAssertEqual(
            merged(.all, shelf.reversed(), books, .AUTHOR, ascending: false), ["e", "d", "noAuthor", "b3", "b2", "b1"]
        )
    }

    func testAddedTimePutsCloudBooksAfterEveryLocalOneByTitleInBothDirections() {
        let shelf = [local("z"), local("y", read: true)]
        let books = [cloud("c10", "a10"), cloud("c2", "a2")]
        for ascending in [true, false] {
            XCTAssertEqual(merged(.all, shelf, books, .ADDED_TIME, ascending: ascending), ["z", "y", "c2", "c10"])
            XCTAssertEqual(merged(.cloud, shelf, books, .ADDED_TIME, ascending: ascending), ["c2", "c10"])
        }
    }

    func testFinishedLocalBooksStayLastUnlessAStatusFilterIsOn() {
        XCTAssertEqual(merged(.all, [local("b"), local("a", read: true)], [cloud("c")], .TITLE), ["b", "c", "a"])
        XCTAssertEqual(
            merged(.all, [local("a", read: true)], [cloud("c")], .TITLE, finishedLast: false), ["a", "c"]
        )
    }

    func testTitleTiesAreBrokenByIdThenFileName() {
        let books = [
            cloud("b", "同名書"), cloud("a", "同名書", fileName: "z.epub"), cloud("a", "同名書", fileName: "a.epub")
        ]
        for ascending in [true, false] {
            XCTAssertEqual(
                ShelfSources.sortCloudBooks(books, sortField: .TITLE, ascending: ascending).map(\.id),
                ["a/a.epub", "a/z.epub", "b/b.epub"]
            )
        }
    }

    // MARK: - Filters

    func testATagFilterHidesCloudBooksFromAllButNotFromCloud() {
        XCTAssertEqual(visible(.all, [cloud("c")]), ["c"])
        XCTAssertEqual(visible(.all, [cloud("c")], hasTagFilter: true), [])
        XCTAssertEqual(visible(.cloud, [cloud("c")], hasTagFilter: true), ["c"])
    }

    /// The shelf applies both filters to the local books before merging. Whatever they leave, the cloud books stay.
    func testFolderAndStatusFiltersDoNotApplyToCloudBooks() {
        let books = [
            local("inFolder", folder: "漫畫"), local("root"), local("read", read: true), local("reading", started: true)
        ]
        let filters: [(BookItem) -> Bool] = [
            { $0.folderPath == "漫畫" }, { $0.folderPath == "空的" },
            { $0.isUnread }, { $0.isInProgress }, { $0.isMarkedOrFinishedRead }
        ]
        for filter in filters {
            let left = books.filter(filter)
            for field in ShelfSortField.allCases {
                let result = merged(.all, left, [cloud("x")], field, finishedLast: false)
                XCTAssertEqual(result.count, left.count + 1)
                XCTAssertEqual(Set(result), Set(left.map(\.id)).union(["x"]))
            }
        }
    }

    func testSearchMatchesTitleAndAuthorOfCloudBooks() {
        let books = [cloud("a", "三體", author: "劉慈欣"), cloud("b", "Dune", author: "Herbert")]
        XCTAssertEqual(visible(.all, books, query: "三"), ["a"])
        XCTAssertEqual(visible(.cloud, books, query: " herb "), ["b"])
    }

    func testABookThatIsOnTheShelfIsNotListedTwiceWhileTheCloudListIsOutOfDate() {
        for source in [ShelfSource.all, .cloud] {
            XCTAssertEqual(visible(source, [cloud("a"), cloud("b")], localIds: ["a"]), ["b"])
        }
    }

    func testGridIdsAreUnique() {
        let books = ShelfSources.visibleCloudBooks(
            source: .all, cloudBooks: [cloud("a"), cloud("a"), cloud("a", fileName: "a.txt")], localIds: [],
            hasTagFilter: false, query: ""
        )
        let entries = ShelfSources.merge(
            source: .all, localBooks: [local("a")], cloudBooks: books, sortField: .TITLE, ascending: true,
            finishedLast: true
        )
        XCTAssertEqual(entries.count, 3)
        XCTAssertEqual(Set(entries.map(\.id)).count, 3)
    }

    // MARK: - Cloud library identity

    func testAnotherAccountIsAnotherCloudLibraryButARenewedTokenIsNot() {
        var dav = CloudSyncConfig()
        dav.webDav.serverUrl = "https://a.example"
        dav.webDav.username = "u"
        var synced = dav
        synced.lastSyncTimeMs = 5
        var otherUser = dav
        otherUser.webDav.username = "v"
        XCTAssertEqual(cloudLibraryIdentity(dav), cloudLibraryIdentity(synced))
        XCTAssertNotEqual(cloudLibraryIdentity(dav), cloudLibraryIdentity(otherUser))
        XCTAssertNotEqual(cloudLibraryIdentity(dav), cloudLibraryIdentity(CloudSyncConfig()))

        var drive = CloudSyncConfig()
        drive.activeProvider = .GOOGLE_DRIVE
        drive.googleDrive.accessToken = "1"
        drive.googleDrive.refreshToken = "r"
        var renewed = drive
        renewed.googleDrive.accessToken = "2"
        renewed.googleDrive.tokenExpiresAtMs = 9
        XCTAssertEqual(cloudLibraryIdentity(drive), cloudLibraryIdentity(renewed))
        XCTAssertNotEqual(cloudLibraryIdentity(drive), cloudLibraryIdentity(dav))
    }

    // MARK: - Continue reading

    func testContinueReadingPositionDependsOnTheKindOfBook() {
        func position(_ book: BookItem, reflow: Bool = false, chapter: String? = nil) -> String {
            continueReadingPosition(book, pdfReflowMode: reflow, onlineChapterName: chapter)
        }
        var book = local("a")
        book.lastChapterIndex = 2
        book.lastPageIndex = 9
        book.readingProgress = 0.425
        XCTAssertEqual(position(book), "第 3 章 · 42%")
        book.contentType = .COMIC
        XCTAssertEqual(position(book), "第 10 頁 · 42%")
        book.contentType = .PDF
        XCTAssertEqual(position(book), "第 10 頁 · 42%")
        XCTAssertEqual(position(book, reflow: true), "第 3 章 · 42%")
        book.contentType = .COMIC
        book.format = .ONLINE
        XCTAssertEqual(position(book, chapter: "第 7 話"), "第 7 話 · 42%")
        XCTAssertEqual(position(book), "42%")
        book.readingProgress = 0
        XCTAssertEqual(position(book, chapter: "   "), "1%")
    }
}
