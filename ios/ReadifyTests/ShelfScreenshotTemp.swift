import SwiftUI
import XCTest
@testable import Readify

/// Temporary: prints the shelf to the CI log. Removed before the PR is handed over.
@MainActor
final class ShelfScreenshotTemp: XCTestCase {
    private func book(_ id: String, _ title: String, author: String = "作者", progress: Float = 0, read: Bool = false, folder: String = "", tags: [String] = []) -> BookItem {
        BookItem(id: id, title: title, author: author, format: .EPUB, localPath: "Books/\(id).epub", tags: tags, folderPath: folder,
                 lastChapterIndex: 2, lastReadTime: Int64(progress * 100), addedTime: 1, readingProgress: progress, isRead: read, hasStartedReading: progress > 0)
    }

    private func shot(_ name: String, source: ShelfSource, eInk: Bool = false, dark: Bool = false, size: CGSize = CGSize(width: 393, height: 760), low: Bool = false, fail: Bool = false, empty: Bool = false, sort: ShelfSortField = .TITLE) async throws {
        let books = empty ? [] : [
            book("1", "第1集 出發", progress: 0.42, tags: ["科幻"]), book("3", "第3集 歸途", tags: ["科幻"]),
            book("9", "已讀完的書", read: true), book("f", "資料夾內的書", folder: "漫畫")
        ]
        let cloudBooks = [
            CloudOnlyBook(bookId: "c2", title: "第2集 只在雲端", author: "雲端作者", format: .EPUB, fileName: "c2.epub", sizeBytes: 2_400_000, fileInCloud: true),
            CloudOnlyBook(bookId: "c4", title: "第4集 沒有書檔", author: "", format: .PDF, fileName: "c4.pdf", sizeBytes: 0, fileInCloud: false)
        ]
        let model = CloudLibraryModel(
            list: { if fail { throw CloudSyncError("尚未完成 WebDAV 連線設定") }; return cloudBooks },
            retrieve: { _ in throw CloudSyncError("x") }, delete: { _ in }
        )
        await model.refresh()
        let view = BookshelfScreen(
            books: books, savedFolders: [], currentFolderPath: "", onCurrentFolderChange: { _ in }, repository: .shared,
            appThemeMode: .SYSTEM, eInkMode: eInk, sortField: sort, sortAscending: true, coverSize: .STANDARD,
            isImporting: false, importStatusMessage: nil, onDismissStatus: {}, onImportFilesClick: {}, onImportFolderClick: {},
            onScanFilesAppClick: {}, onOpenBook: { _ in }, onDeleteBook: { _ in }, onBatchDeleteBooks: { _ in },
            onUpdateBookTags: { _, _ in }, onBatchAddTags: { _, _ in }, onBatchRemoveTags: { _, _ in }, onCreateFolder: { _ in },
            onMoveBooksToFolder: { _, _ in }, onRenameFolder: { _, _ in }, onMoveFolder: { _, _ in }, onDeleteFolder: { _, _ in },
            onSetBookReadStatus: { _, _ in }, onBatchSetReadStatus: { _, _ in }, onUpdateBookContentType: { _, _ in },
            onSortChange: { _, _ in }, onCoverSizeChange: { _ in }, onAppThemeChange: { _, _ in }, onOpenCloudSync: {},
            onOpenExtensions: {}, shelfSource: source, onShelfSourceChange: { _ in }, cloudLibrary: model,
            onRefreshCloudLibrary: {}, onRetrieveCloudBook: { _ in }, onDeleteCloudBook: { _ in },
            continueReadingPosition: { continueReadingPosition($0, pdfReflowMode: false, onlineChapterName: nil) }
        )
        .environment(\.verticalSizeClass, low ? .compact : .regular)
        .environment(\.horizontalSizeClass, size.width > 600 && !low ? .regular : .compact)
        try await emit(name, AnyView(view), size: size, dark: dark)
    }

    private func emit(_ name: String, _ view: AnyView, size: CGSize, dark: Bool = false) async throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(origin: .zero, size: size)
        window.overrideUserInterfaceStyle = dark ? .dark : .light
        window.rootViewController = UIHostingController(rootView: view)
        window.makeKeyAndVisible()
        try await Task.sleep(nanoseconds: 1_500_000_000)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.5
        let image = UIGraphicsImageRenderer(size: size, format: format).image { _ in
            window.drawHierarchy(in: CGRect(origin: .zero, size: size), afterScreenUpdates: true)
        }
        window.isHidden = true
        let text = Array(try XCTUnwrap(image.jpegData(compressionQuality: 0.6)).base64EncodedString())
        for (i, start) in stride(from: 0, to: text.count, by: 2000).enumerated() {
            print("SHOT|\(name)|\(i)|\(String(text[start..<min(start + 2000, text.count)]))|")
        }
    }

    func testShots() async throws {
        try await shot("all", source: .all)
        try await shot("all-added", source: .all, sort: .ADDED_TIME)
        try await shot("cloud-dark", source: .cloud, dark: true)
        try await shot("all-eink", source: .all, eInk: true)
        try await shot("cloud-error-eink", source: .cloud, eInk: true, fail: true)
        try await shot("cloud-error", source: .cloud, fail: true)
        try await shot("low", source: .all, size: CGSize(width: 852, height: 330), low: true)
        try await shot("pad", source: .all, size: CGSize(width: 820, height: 1000))
        try await shot("empty", source: .all, fail: true, empty: true)
        let books = [CloudOnlyBook(bookId: "c2", title: "第2集 只在雲端", author: "雲端作者", format: .EPUB, fileName: "c2.epub", sizeBytes: 2_400_000, fileInCloud: true),
                     CloudOnlyBook(bookId: "c4", title: "第4集 沒有書檔", author: "", format: .PDF, fileName: "c4.pdf", sizeBytes: 0, fileInCloud: false)]
        try await emit("rows", AnyView(VStack {
            ForEach(books) { CloudBookListRow(book: $0, palette: .light, enabled: true, onRetrieve: {}, onDelete: {}) }
            ForEach(books) { CloudBookListRow(book: $0, palette: .eInk, enabled: true, onRetrieve: {}, onDelete: {}) }
        }.padding()), size: CGSize(width: 393, height: 500))
    }
}
