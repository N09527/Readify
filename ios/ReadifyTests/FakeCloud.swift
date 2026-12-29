import Foundation
@testable import Readify

extension AppRepository {
    /// The fingerprint of a book file with this content.
    func fingerprint(of content: Data) -> String {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: url) }
        do { try content.write(to: url) } catch { fatalError("\(error)") }
        return computeFastFingerprint(fileURL: url)
    }
}

/// In-memory cloud that records every call that would change it.
final class FakeCloud: CloudStorageClient {
    let providerType: CloudProviderType = .WEBDAV
    var files: [String: Data] = [:]
    var writes: [String] = []
    var failList = false
    var failUpload = false
    var failDelete = false
    /// Fails every call it returns true for, given as "method path".
    var fails: (String) -> Bool = { _ in false }
    private(set) var failedCalls = 0
    /// Called before and after every call that is answered, given as "method path".
    var onCall: (_ call: String, _ isDone: Bool) -> Void = { _, _ in }
    /// Number of bytes after which a download ends without an error.
    var cutDownloadsAt: Int?
    /// Changes the answer to the question for the files in a folder.
    var listing: ([RemoteFileEntry]) throws -> [RemoteFileEntry] = { $0 }

    var deletions: [String] { writes.filter { $0.hasPrefix("deleteFile") } }

    func testConnection() async throws -> String { "ok" }
    func ensureRootFolder() async throws {
        try check("ensureRootFolder")
        onCall("ensureRootFolder", true)
    }

    private func check(_ call: String) throws {
        guard fails(call) else {
            onCall(call, false)
            return
        }
        failedCalls += 1
        throw CloudSyncError("\(call) failed")
    }

    func listFiles(subFolder: String) async throws -> [RemoteFileEntry] {
        if failList { throw CloudSyncError("list failed") }
        try check("listFiles \(subFolder)")
        defer { onCall("listFiles \(subFolder)", true) }
        let prefix = subFolder.isEmpty ? "" : "\(subFolder)/"
        let entries = files
            .filter { $0.key.hasPrefix(prefix) && !$0.key.dropFirst(prefix.count).contains("/") }
            .map { RemoteFileEntry(name: String($0.key.dropFirst(prefix.count)), sizeBytes: Int64($0.value.count)) }
        return try listing(entries)
    }

    func downloadBytes(remotePath: String) async throws -> Data? {
        try check("downloadBytes \(remotePath)")
        defer { onCall("downloadBytes \(remotePath)", true) }
        return files[remotePath]
    }

    func uploadBytes(remotePath: String, data: Data, contentType: String) async throws {
        if failUpload { throw CloudSyncError("upload failed") }
        try check("uploadBytes \(remotePath)")
        defer { onCall("uploadBytes \(remotePath)", true) }
        writes.append("uploadBytes \(remotePath)")
        files[remotePath] = data
    }

    func downloadFile(remotePath: String, destURL: URL) async throws -> Bool {
        try check("downloadFile \(remotePath)")
        defer { onCall("downloadFile \(remotePath)", true) }
        guard let data = files[remotePath] else { return false }
        try data.prefix(cutDownloadsAt ?? data.count).write(to: destURL)
        return true
    }

    func uploadFile(remotePath: String, sourceURL: URL, contentType: String) async throws {
        try check("uploadFile \(remotePath)")
        defer { onCall("uploadFile \(remotePath)", true) }
        writes.append("uploadFile \(remotePath)")
        files[remotePath] = try Data(contentsOf: sourceURL)
    }

    func deleteFile(remotePath: String) async throws {
        if failDelete { throw CloudSyncError("delete failed") }
        try check("deleteFile \(remotePath)")
        defer { onCall("deleteFile \(remotePath)", true) }
        writes.append("deleteFile \(remotePath)")
        files[remotePath] = nil
    }
}
