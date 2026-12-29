import Foundation
@testable import Readify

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

    var deletions: [String] { writes.filter { $0.hasPrefix("deleteFile") } }

    func testConnection() async throws -> String { "ok" }
    func ensureRootFolder() async throws { try check("ensureRootFolder") }

    private func check(_ call: String) throws {
        guard fails(call) else { return }
        failedCalls += 1
        throw CloudSyncError("\(call) failed")
    }

    func listFiles(subFolder: String) async throws -> [RemoteFileEntry] {
        if failList { throw CloudSyncError("list failed") }
        try check("listFiles \(subFolder)")
        let prefix = subFolder.isEmpty ? "" : "\(subFolder)/"
        return files
            .filter { $0.key.hasPrefix(prefix) && !$0.key.dropFirst(prefix.count).contains("/") }
            .map { RemoteFileEntry(name: String($0.key.dropFirst(prefix.count)), sizeBytes: Int64($0.value.count)) }
    }

    func downloadBytes(remotePath: String) async throws -> Data? {
        try check("downloadBytes \(remotePath)")
        return files[remotePath]
    }

    func uploadBytes(remotePath: String, data: Data, contentType: String) async throws {
        if failUpload { throw CloudSyncError("upload failed") }
        try check("uploadBytes \(remotePath)")
        writes.append("uploadBytes \(remotePath)")
        files[remotePath] = data
    }

    func downloadFile(remotePath: String, destURL: URL) async throws -> Bool {
        try check("downloadFile \(remotePath)")
        guard let data = files[remotePath] else { return false }
        try data.write(to: destURL)
        return true
    }

    func uploadFile(remotePath: String, sourceURL: URL, contentType: String) async throws {
        try check("uploadFile \(remotePath)")
        writes.append("uploadFile \(remotePath)")
        files[remotePath] = try Data(contentsOf: sourceURL)
    }

    func deleteFile(remotePath: String) async throws {
        if failDelete { throw CloudSyncError("delete failed") }
        try check("deleteFile \(remotePath)")
        writes.append("deleteFile \(remotePath)")
        files[remotePath] = nil
    }
}
