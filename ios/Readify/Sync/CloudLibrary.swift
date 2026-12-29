import Combine
import Foundation

/// A book in the cloud library that is not on this device's shelf.
struct CloudOnlyBook: Identifiable, Equatable, Sendable {
    var bookId: String
    /// Falls back to the file name when the cloud has only the file and no record of the book.
    var title: String
    var author: String
    var format: BookFormat
    var fileName: String
    var sizeBytes: Int64
    /// False when only the record is in the cloud, e.g. because the other device does not sync book files.
    var fileInCloud: Bool

    var id: String { "\(bookId)/\(fileName)" }
}

enum CloudFileSize: Equatable, Sendable {
    case bytes(Int64)
    case unknown
}

/// The cloud library keeps every book until the user removes it: by deleting it from a shelf, which leaves a deletion
/// record, or by hand in the cloud library list. A book file that no record refers to is never removed by a sync.
/// Same rules as `CloudLibrary.kt` on Android and desktop.
enum CloudLibrary {
    /// The only files a sync may delete: those of books the user deleted, and packages of uninstalled extensions.
    static func filesToDelete(
        deletedBooks: Set<String>,
        live: Set<String>,
        uninstalledExtensions: Set<String>,
        existing: Set<String>
    ) -> [String] {
        deletedBooks.subtracting(live).union(uninstalledExtensions).intersection(existing).sorted()
    }

    /// The sizes of `files` by name, `.unknown` where the cloud did not tell. The largest counts if a name occurs twice.
    static func sizesByName(_ files: [RemoteFileEntry]) -> [String: CloudFileSize] {
        let sizes = files.filter { !$0.isDirectory }.map { ($0.name, $0.sizeBytes.map(CloudFileSize.bytes) ?? .unknown) }
        return Dictionary(sizes) { first, second in
            guard case .bytes(let a) = first, case .bytes(let b) = second else { return .unknown }
            return .bytes(max(a, b))
        }
    }

    /// Whether `name` is not in the cloud, or only a smaller file is. A file of unknown size is left alone.
    static func isMissingOrSmaller(_ name: String, cloudSizes: [String: CloudFileSize], localSize: Int64) -> Bool {
        switch cloudSizes[name] {
        case nil: return true
        case .some(.unknown): return false
        case .some(.bytes(let cloudSize)): return cloudSize < localSize
        }
    }

    enum BookFileAction { case nothing, upload, download, reportDamage }

    /// What to do about the file of a book on this device's shelf. An interrupted transfer leaves a file that is too
    /// small, here or in the cloud. A larger file in the cloud is never overwritten.
    /// - Parameters:
    ///   - localSize: size of the file itself, because the recorded size can come from a device with a damaged copy
    ///   - isIntact: whether the file on this device has the recorded fingerprint; only asked if the sizes differ
    static func bookFileAction(
        _ name: String,
        cloudSizes: [String: CloudFileSize],
        localSize: Int64,
        isIntact: () -> Bool
    ) -> BookFileAction {
        let upload = isMissingOrSmaller(name, cloudSizes: cloudSizes, localSize: localSize)
        var isLargerInCloud = false
        if case .some(.bytes(let cloudSize)) = cloudSizes[name] { isLargerInCloud = cloudSize > localSize }
        if !upload && !isLargerInCloud { return .nothing }
        if isIntact() { return upload ? .upload : .nothing }
        return isLargerInCloud ? .download : .reportDamage
    }

    /// Book files in the cloud that nothing in `known` accounts for.
    static func unrecordedFiles(
        _ files: [RemoteFileEntry],
        known: Set<String>,
        extensionPrefix: String
    ) -> [CloudOnlyBook] {
        files.compactMap { file in
            guard !known.contains(file.name), !file.name.hasPrefix(extensionPrefix),
                  let format = AppRepository.resolveSupportedFormat(fileName: file.name) else { return nil }
            let id = (file.name as NSString).deletingPathExtension
            guard !id.isEmpty else { return nil }
            return CloudOnlyBook(
                bookId: id, title: file.name, author: "", format: format,
                fileName: file.name, sizeBytes: file.sizeBytes ?? 0, fileInCloud: true
            )
        }
    }
}

/// State of the cloud library list. Deleting takes two steps: `askDelete`, then `confirmDelete`.
@MainActor
final class CloudLibraryModel: ObservableObject {
    struct State: Equatable {
        /// nil until the list has been read.
        var books: [CloudOnlyBook]?
        var busy: String?
        var message: String?
        var isError = false
        var pendingDelete: CloudOnlyBook?
    }

    @Published private(set) var state = State()

    private let listBooks: () async throws -> [CloudOnlyBook]
    private let retrieveBook: (CloudOnlyBook) async throws -> BookItem
    private let deleteBook: (CloudOnlyBook) async throws -> Void

    init(
        list: @escaping () async throws -> [CloudOnlyBook],
        retrieve: @escaping (CloudOnlyBook) async throws -> BookItem,
        delete: @escaping (CloudOnlyBook) async throws -> Void
    ) {
        listBooks = list
        retrieveBook = retrieve
        deleteBook = delete
    }

    /// - Parameter quiet: keeps the last message, for a refresh the user did not ask for.
    func refresh(quiet: Bool = false) async {
        await run("正在讀取雲端書庫…", failure: "讀取雲端書庫失敗", keepMessage: quiet) {
            self.state.books = try await self.listBooks()
        }
    }

    func retrieve(_ book: CloudOnlyBook) async {
        await run("正在取回「\(book.title)」…", failure: "取回「\(book.title)」失敗") {
            let added = try await self.retrieveBook(book)
            self.done(book, "已將「\(added.title)」加入這台書架")
        }
    }

    func askDelete(_ book: CloudOnlyBook) {
        if state.busy == nil { state.pendingDelete = book }
    }

    func cancelDelete() {
        state.pendingDelete = nil
    }

    /// Takes the book from the dialog, because SwiftUI may dismiss the dialog, and so clear `pendingDelete`, first.
    func confirmDelete(_ book: CloudOnlyBook) async {
        cancelDelete()
        await run("正在刪除雲端的「\(book.title)」…", failure: "刪除「\(book.title)」失敗") {
            try await self.deleteBook(book)
            self.done(book, "已從雲端書庫刪除「\(book.title)」")
        }
    }

    private func run(
        _ busy: String,
        failure: String,
        keepMessage: Bool = false,
        action: () async throws -> Void
    ) async {
        guard state.busy == nil else { return }
        state.busy = busy
        if !keepMessage {
            state.message = nil
            state.isError = false
        }
        do {
            try await action()
        } catch {
            state.message = "\(failure)：\(error.localizedDescription)"
            state.isError = true
        }
        state.busy = nil
    }

    private func done(_ book: CloudOnlyBook, _ message: String) {
        state.books?.removeAll { $0 == book }
        state.message = message
    }
}
