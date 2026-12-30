import XCTest
@testable import Readify

/// Which folders are left without books. Folders exist only as records in `sync_meta.json`; all book files are in one
/// directory. A record does not say whether the user made the folder or an import did, so an empty folder is only removed
/// when the user removes it.
@MainActor
final class EmptyFolderTests: XCTestCase {
    private let repo = AppRepository.shared

    override func setUp() async throws { clear() }
    override func tearDown() async throws { clear() }

    private func bookURL(_ id: String) -> URL { repo.booksDir.appendingPathComponent("\(id).txt") }

    private func clear() {
        repo.saveBooks([])
        repo.saveAllBookmarks([])
        repo.saveDeletedBookTombstones([])
        repo.saveSavedFolderTimestamps([:])
        repo.saveDeletedFolderTimestamps([:])
        for id in ["A", "B"] { try? FileManager.default.removeItem(at: bookURL(id)) }
    }

    /// Books A and B in the folder "小說/舊".
    private func fillFolder() throws {
        clear()
        repo.saveBooks(try ["A", "B"].map { id in
            try Data(id.utf8).write(to: bookURL(id))
            var book = BookItem(id: id, title: id, format: .TXT, localPath: "Books/\(id).txt")
            book.folderPath = "小說/舊"
            return book
        })
        repo.createFolder("小說/舊")
    }

    /// `repo` on a device where the saves of `sync_meta.json` with these numbers fail.
    private func repo(failing failingSaves: Set<Int>) -> AppRepository {
        var saves = 0
        return AppRepository(stateWriter: { data, url in
            if url.lastPathComponent == "sync_meta.json" {
                saves += 1
                if failingSaves.contains(saves) { throw CocoaError(.fileWriteOutOfSpace) }
            }
            try data.write(to: url, options: .atomic)
        })
    }

    func testAFolderStaysWhenItsLastBookIsDeletedOrMoved() async throws {
        try fillFolder()
        repo.deleteBook("A")
        repo.moveBooksToFolder(["B"], targetFolderPath: "")
        XCTAssertEqual(repo.loadSavedFolders(), ["小說", "小說/舊"])

        repo.deleteFolder("小說/舊", deleteBooksInside: true)
        XCTAssertEqual(repo.loadSavedFolders(), ["小說"])
        XCTAssertEqual(Set(repo.loadDeletedFolderTimestamps().keys), ["小說/舊"])
        XCTAssertEqual(repo.loadBooks().map(\.id), ["B"])
    }

    func testAFolderDeletedWithItsBooksIsNotLeftEmptyIfOneSaveFails() async throws {
        for save in 1...4 {
            try fillFolder()
            _ = repo(failing: [save]).deleteFolder("小說/舊", deleteBooksInside: true)
            XCTAssertEqual(repo.loadBooks(), [], "\(save)")
            XCTAssertEqual(repo.loadSavedFolders(), ["小說"], "\(save)")
            XCTAssertEqual(Set(repo.loadDeletedFolderTimestamps().keys), ["小說/舊"], "\(save)")
        }
    }

    /// The folder must not be gone here and still be in the cloud: the next sync would bring it back, empty.
    func testARenamedFolderIsRecordedAsAWhole() async throws {
        for save in 1...2 {
            try fillFolder()
            repo(failing: [save]).renameFolder(oldFolderPath: "小說/舊", newSegmentName: "新")
            let folder = try XCTUnwrap(repo.loadBooks().first).folderPath
            XCTAssertEqual(repo.loadSavedFolders(), ["小說", folder], "\(save)")
            XCTAssertEqual(
                Set(repo.loadDeletedFolderTimestamps().keys), folder == "小說/新" ? ["小說/舊"] : [], "\(save)"
            )
        }
    }

    func testTheUserIsToldIfTheBooksAreDeletedButNotTheirFolder() async throws {
        try fillFolder()
        guard case .failure(let error) = repo(failing: Set(1...9)).deleteFolder("小說/舊", deleteBooksInside: true) else {
            return XCTFail("not reported")
        }
        XCTAssertEqual(repo.loadBooks(), [])
        XCTAssertEqual(repo.loadSavedFolders(), ["小說", "小說/舊"])
        XCTAssertTrue(error.localizedDescription.contains("資料夾還在"), error.localizedDescription)
    }
}
