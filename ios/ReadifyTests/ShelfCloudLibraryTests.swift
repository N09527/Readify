import XCTest
@testable import Readify

/// The cloud books on the shelf, against an in-memory cloud. A is recorded and has a file, B has only a record,
/// C has only a file.
@MainActor
final class ShelfCloudLibraryTests: XCTestCase {
    private let repo = AppRepository.shared
    private var cloud = FakeCloud()

    override func setUp() async throws {
        for id in ["A", "B", "C"] {
            try? FileManager.default.removeItem(at: repo.booksDir.appendingPathComponent("\(id).txt"))
        }
        repo.saveBooks([])
        repo.saveDeletedBookTombstones([])
        repo.saveCloudSyncConfig(config())
        cloud = FakeCloud()
        for id in ["A", "C"] {
            cloud.files["books/\(id).txt"] = Data(String(repeating: "第一章 \(id)\n內文\n", count: 40).utf8)
        }
        cloud.files["sync_state.json"] = try JSONSerialization.data(withJSONObject: [
            "schemaVersion": 2, "deletedBooks": [Any](), "bookmarks": [Any](),
            "books": ["A", "B"].map { id in
                [
                    "id": id, "title": "書 \(id)", "author": "x", "format": "TXT", "contentType": "TEXT", "ext": "txt",
                    "remoteFileName": "\(id).txt", "addedTime": 1000, "lastReadTime": 1000, "contentHash": cloud.files["books/\(id).txt"].map { repo.fingerprint(of: $0) } ?? "hash-\(id)"
                ] as [String: Any]
            }
        ] as [String: Any])
    }

    override func tearDown() async throws {
        repo.saveBooks([])
        repo.saveCloudSyncConfig(CloudSyncConfig())
    }

    private func config(server: String = "https://dav.example.com") -> CloudSyncConfig {
        var cfg = CloudSyncConfig()
        cfg.autoSyncOnBookOpenClose = false
        cfg.webDav.serverUrl = server
        return cfg
    }

    private func library() -> ShelfCloudLibrary {
        let cloud = self.cloud
        return ShelfCloudLibrary(
            repository: repo, manager: CloudSyncManager(repository: repo, clientFactory: { _ in cloud })
        )
    }

    private func shown(_ library: ShelfCloudLibrary, _ source: ShelfSource) -> [String] {
        let books = repo.loadBooks()
        let cloudBooks = ShelfSources.visibleCloudBooks(
            source: source, cloudBooks: library.model.state.books ?? [], localIds: Set(books.map(\.id)),
            hasTagFilter: false, query: ""
        )
        return ShelfSources.merge(
            source: source, localBooks: books, cloudBooks: cloudBooks, sortField: .TITLE, ascending: true,
            finishedLast: true
        ).map {
            switch $0 {
            case .local(let book): return "local \(book.id)"
            case .cloud(let book): return "cloud \(book.bookId)"
            }
        }
    }

    func testARetrievedBookMovesFromTheCloudBooksToTheLocalOnes() async throws {
        let library = library()
        await library.refreshInBackground()
        XCTAssertEqual(Set(shown(library, .cloud)), ["cloud A", "cloud B", "cloud C"])
        XCTAssertEqual(shown(library, .local), [])

        let book = try XCTUnwrap(library.model.state.books?.first { $0.bookId == "A" })
        await library.model.retrieve(book)
        XCTAssertFalse(library.model.state.isError, library.model.state.message ?? "")
        XCTAssertEqual(Set(shown(library, .cloud)), ["cloud B", "cloud C"])
        XCTAssertEqual(shown(library, .local), ["local A"])
        XCTAssertEqual(Set(shown(library, .all)), ["local A", "cloud B", "cloud C"])
        XCTAssertEqual(cloud.writes, [], "retrieving leaves the cloud as it is")
    }

    func testOnlyAConfirmedDeletionRemovesABookFromTheCloud() async throws {
        let library = library()
        for _ in 1...3 { await library.refreshInBackground() }
        let book = try XCTUnwrap(library.model.state.books?.first { $0.bookId == "C" })
        library.model.askDelete(book)
        library.model.cancelDelete()
        library.use(config(server: "https://other.example.com"))
        await library.refreshInBackground()
        XCTAssertEqual(cloud.writes, [])

        library.model.askDelete(book)
        await library.model.confirmDelete(book)
        XCTAssertEqual(cloud.writes, ["deleteFile books/C.txt"])
        XCTAssertEqual(Set(shown(library, .cloud)), ["cloud A", "cloud B"])
    }

    func testAnUnreadableCloudLibraryLeavesTheLocalBooksAlone() async throws {
        cloud.failList = true
        repo.saveBooks([BookItem(id: "online", title: "線上", format: .ONLINE, localPath: "1#/work")])
        let library = library()
        await library.refreshInBackground()
        XCTAssertNil(library.model.state.books)
        XCTAssertTrue(library.model.state.isError)
        XCTAssertEqual(shown(library, .all), ["local online"])

        cloud.failList = false
        await library.refreshInBackground()
        XCTAssertFalse(library.model.state.isError)
        XCTAssertNil(library.model.state.message, "the old error must not stay")
        XCTAssertEqual(library.model.state.books?.count, 3)
    }

    func testWithoutAProviderTheListSaysSoAndNothingIsContacted() async {
        repo.saveCloudSyncConfig(CloudSyncConfig())
        let library = library()
        await library.refreshInBackground()
        XCTAssertNil(library.model.state.books)
        XCTAssertTrue(library.model.state.message?.contains("尚未完成 WebDAV 連線設定") ?? false)
        XCTAssertEqual(cloud.writes, [])
    }

    func testAnotherAccountStartsWithAnUnreadList() async {
        let library = library()
        await library.refreshInBackground()
        var synced = config()
        synced.lastSyncTimeMs = 5
        XCTAssertFalse(library.use(synced))
        XCTAssertNotNil(library.model.state.books)
        XCTAssertTrue(library.use(config(server: "https://other.example.com")))
        XCTAssertNil(library.model.state.books)
    }
}
