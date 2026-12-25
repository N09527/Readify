import Foundation

/// Reads the downloaded cloud state file, separating "no file yet" from "a file we cannot fully read".
///
/// The sync uploads its merged result over the cloud file, so anything skipped while reading would be erased
/// for every device. A file that is damaged in any way the parsers would skip therefore stops the sync.
enum CloudStateReader {
    /// Lists of records, with the fields that identify each record. Without them the record cannot be kept.
    private static let recordLists: [(key: String, fields: [String])] = [
        ("books", ["id"]),
        ("deletedBooks", ["id"]),
        ("bookmarks", ["id", "bookId"]),
        ("onlineWorks", ["sourceId", "workUrl"])
    ]
    private static let stringLists = ["deletedBookmarkIds", "deletedOnlineWorkKeys"]
    private static let dictionaries = [
        "folderTimestamps", "deletedFolderTimestamps", "deviceSettingsProfiles", "extensionsBackup"
    ]

    /// Returns nil only when `bytes` is nil, meaning the cloud has no state file (first sync).
    static func read(_ bytes: Data?, fileName: String) throws -> [String: Any]? {
        guard let bytes else { return nil }
        guard let root = (try? JSONSerialization.jsonObject(with: bytes)) as? [String: Any],
              isComplete(root) else {
            throw CloudSyncError("雲端同步紀錄 (\(fileName)) 損壞或下載不完整，無法解析；已中止同步，未寫入本機與雲端，請稍後再試")
        }
        return root
    }

    private static func isComplete(_ root: [String: Any]) -> Bool {
        // Every version has written "books"; the other keys were added later and may be absent.
        guard root["books"] != nil else { return false }

        for (key, fields) in recordLists where !areRecords(root[key], fields: fields) { return false }
        for key in stringLists where root[key] != nil && !(root[key] is [String]) { return false }
        for key in dictionaries where root[key] != nil && !(root[key] is [String: Any]) { return false }

        let deletedBooks = root["deletedBooks"] as? [[String: Any]] ?? []
        guard deletedBooks.allSatisfy({ $0["deletedAtMs"] is NSNumber }) else { return false }

        let works = root["onlineWorks"] as? [[String: Any]] ?? []
        return works.allSatisfy {
            areRecords($0["chapters"], fields: ["url"]) && areRecords($0["chapterProgress"], fields: ["chapterUrl"])
        }
    }

    /// True when the list is absent, or is a list of objects that all carry `fields` as strings.
    private static func areRecords(_ value: Any?, fields: [String]) -> Bool {
        guard let value else { return true }
        guard let records = value as? [[String: Any]] else { return false }
        return records.allSatisfy { record in fields.allSatisfy { record[$0] is String } }
    }
}
