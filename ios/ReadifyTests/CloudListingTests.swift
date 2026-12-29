import XCTest
@testable import Readify

/// A list that cannot be read must never look like an empty folder.
final class CloudListingTests: XCTestCase {
    private let folder = URL(string: "https://dav.example.com/dav/Readify/books/")!

    private func webDav(_ body: String) throws -> [RemoteFileEntry] {
        try WebDavClient.parseListing(Data(body.utf8), targetURL: folder)
    }

    private func drive(_ body: String) throws -> [RemoteFileEntry] {
        try GoogleDriveClient.parseFiles(Data(body.utf8))
    }

    private func response(_ href: String, _ inner: String = "") -> String {
        "<d:response><d:href>\(href)</d:href><d:propstat><d:prop>\(inner)</d:prop></d:propstat></d:response>"
    }

    private func multistatus(_ responses: String...) -> String {
        "<?xml version=\"1.0\"?><d:multistatus xmlns:d=\"DAV:\">\(responses.joined())</d:multistatus>"
    }

    private var folderItself: String { response("/dav/Readify/books/", "<d:resourcetype><d:collection/></d:resourcetype>") }
    private var bookA: String { response("/dav/Readify/books/A.txt", "<d:getcontentlength>12</d:getcontentlength>") }

    func testAWebDavFolderIsReadAlsoWhenItIsReallyEmpty() throws {
        let listed = try webDav(multistatus(folderItself, bookA))
        XCTAssertEqual(listed.map(\.name), ["A.txt"])
        XCTAssertEqual(listed.map(\.sizeBytes), [12])
        XCTAssertEqual(try webDav(multistatus(folderItself)), [])
        XCTAssertEqual(try webDav("<multistatus xmlns=\"DAV:\"/>"), [])
    }

    func testAWebDavFileWithoutASizeIsNotTakenForAnEmptyOne() throws {
        let listed = try webDav(multistatus(
            folderItself,
            response("/dav/Readify/books/empty", "<d:getcontentlength>0</d:getcontentlength>"),
            response("/dav/Readify/books/none"),
            response("/dav/Readify/books/blank", "<d:getcontentlength/>"),
            response("/dav/Readify/books/negative", "<d:getcontentlength>-1</d:getcontentlength>")
        ))
        XCTAssertEqual(listed.map(\.sizeBytes), [0, nil, nil, nil])
    }

    func testAWebDavAnswerThatIsNotACompleteListIsAnError() {
        let whole = multistatus(folderItself, bookA)
        let answers = [
            "empty": "",
            "sign-in page": "<html><body>Sign in</body></html>",
            "other XML": "<?xml version=\"1.0\"?><d:error xmlns:d=\"DAV:\"/>",
            "JSON": "{\"error\":\"busy\"}",
            "cut off between two files": String(whole[..<whole.range(of: bookA)!.lowerBound]),
            "cut off in a file": String(whole.dropLast("</d:prop></d:propstat></d:response></d:multistatus>".count)),
            "file without a path": multistatus(folderItself, "<d:response><d:propstat/></d:response>")
        ]
        for (label, body) in answers { XCTAssertThrowsError(try webDav(body), label) }
    }

    func testAGoogleDriveFolderIsReadAlsoWhenItIsReallyEmpty() throws {
        let listed = try drive("""
        {"files":[{"id":"1","name":"A.txt","size":"12","mimeType":"text/plain"},
        {"id":"2","name":"sub","mimeType":"application/vnd.google-apps.folder"}]}
        """)
        XCTAssertEqual(listed.map(\.name), ["A.txt", "sub"])
        XCTAssertEqual(listed.map(\.sizeBytes), [12, nil])
        XCTAssertEqual(listed.map(\.isDirectory), [false, true])
        XCTAssertEqual(listed.map(\.remoteId), ["1", "2"])
        XCTAssertEqual(try drive("{ \"files\": [] }"), [])
    }

    func testAGoogleDriveAnswerWithoutAFileListIsAnError() {
        for (label, body) in Self.unreadableDriveAnswers { XCTAssertThrowsError(try drive(body), label) }
    }

    /// Taken for a missing file, an unreadable answer would make the sync start over and replace the cloud record.
    func testAGoogleDriveFileIsNotMissingWhenTheAnswerIsUnreadable() async {
        URLProtocol.registerClass(DriveStub.self)
        defer { URLProtocol.unregisterClass(DriveStub.self) }
        for (label, body) in Self.unreadableDriveAnswers {
            DriveStub.requests = []
            // The two folders are found; the question for the file itself gets the unreadable answer.
            DriveStub.answers = ["{\"files\":[{\"id\":\"root\"}]}", "{\"files\":[{\"id\":\"books\"}]}", body]
            let client = GoogleDriveClient(initialConfig: GoogleDriveConfig(accessToken: "token")) { _ in }
            do {
                let data = try await client.downloadBytes(remotePath: "sync_state.json")
                XCTFail("\(label): read as \(data == nil ? "a missing file" : "a file")")
            } catch {}

            // The same question before the record is replaced: it must not be stored a second time.
            DriveStub.requests = []
            DriveStub.answers = ["{\"files\":[{\"id\":\"root\"}]}", "{\"files\":[{\"id\":\"books\"}]}", body]
            let writer = GoogleDriveClient(initialConfig: GoogleDriveConfig(accessToken: "token")) { _ in }
            do {
                try await writer.uploadBytes(remotePath: "sync_state.json", data: Data("{}".utf8), contentType: "application/json")
                XCTFail("\(label): uploaded without knowing whether the file exists")
            } catch {}
            XCTAssertEqual(DriveStub.requests, ["GET", "GET", "GET"], label)

            // Without an answer about the folder no second folder may be created.
            DriveStub.requests = []
            DriveStub.answers = [body]
            let other = GoogleDriveClient(initialConfig: GoogleDriveConfig(accessToken: "token")) { _ in }
            do {
                try await other.ensureRootFolder()
                XCTFail("\(label): the folder was taken for a missing one")
            } catch {}
            XCTAssertFalse(DriveStub.requests.contains("POST"), label)
        }
    }

    private static let unreadableDriveAnswers = [
        "empty": "",
        "sign-in page": "<html><body>Sign in</body></html>",
        "no list": "{}",
        "error with HTTP 200": "{\"error\":{\"code\":500}}",
        "list of another type": "{\"files\":\"A.txt\"}",
        "null": "{\"files\":null}",
        "cut off": "{\"files\":[{\"id\":\"1\",\"name\":\"A.txt\"}",
        "file without an id": "{\"files\":[{\"name\":\"A.txt\"}]}",
        "not a file": "{\"files\":[\"A.txt\"]}"
    ]
}

/// Answers Google Drive requests in the order given, all with HTTP 200.
private final class DriveStub: URLProtocol {
    static var answers: [String] = []
    static var requests: [String] = []

    override class func canInit(with request: URLRequest) -> Bool { request.url?.host == "www.googleapis.com" }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        Self.requests.append(request.httpMethod ?? "")
        let body = Self.answers.isEmpty ? "{\"id\":\"created\"}" : Self.answers.removeFirst()
        let response = HTTPURLResponse(url: request.url!, statusCode: 200, httpVersion: nil, headerFields: nil)!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}
