import SwiftUI
import UIKit

private struct ShelfFolderEntry: Identifiable, Equatable {
    var id: String { path }
    let path: String
    let name: String
    let totalBooksCount: Int
    let matchingBooksCount: Int
    let directSubfolderCount: Int
    let previewBooks: [BookItem]
    let allFinishedRead: Bool
    let latestAddedTime: Int64
}

private struct FolderPathSheetItem: Identifiable {
    let id = UUID()
    let path: String
}

private struct MoveBooksSheetItem: Identifiable {
    let id = UUID()
    let bookIds: Set<String>
    let initialFolderPath: String
}

private extension ShelfCoverSize {
    var targetCoverPixelSize: Int {
        switch self {
        case .COMPACT, .STANDARD: return 380
        case .MEDIUM: return 460
        case .LARGE, .EXTRA_LARGE: return 620
        }
    }
}

struct BookshelfScreen: View {
    let books: [BookItem]
    let savedFolders: Set<String>
    let currentFolderPath: String
    let onCurrentFolderChange: (String) -> Void
    let repository: AppRepository
    let appThemeMode: AppThemeMode
    let eInkMode: Bool
    let sortField: ShelfSortField
    let sortAscending: Bool
    let coverSize: ShelfCoverSize
    let isImporting: Bool
    let importStatusMessage: String?
    let onDismissStatus: () -> Void
    let onImportFilesClick: () -> Void
    let onImportFolderClick: () -> Void
    let onScanFilesAppClick: () -> Void
    let onOpenBook: (BookItem) -> Void
    let onDeleteBook: (BookItem) -> Void
    let onBatchDeleteBooks: (Set<String>) -> Void
    let onUpdateBookTags: (BookItem, [String]) -> Void
    let onBatchAddTags: (Set<String>, [String]) -> Void
    let onBatchRemoveTags: (Set<String>, [String]) -> Void
    let onCreateFolder: (String) -> Void
    let onMoveBooksToFolder: (Set<String>, String) -> Void
    let onRenameFolder: (String, String) -> Void
    let onMoveFolder: (String, String) -> Void
    let onDeleteFolder: (String, Bool) -> Void
    let onSetBookReadStatus: (BookItem, Bool) -> Void
    let onBatchSetReadStatus: (Set<String>, Bool) -> Void
    let onUpdateBookContentType: (BookItem, BookContentType) -> Void
    let onSortChange: (ShelfSortField, Bool) -> Void
    let onCoverSizeChange: (ShelfCoverSize) -> Void
    let onAppThemeChange: (AppThemeMode, Bool) -> Void
    let onOpenExtensions: () -> Void
    let shelfSource: ShelfSource
    let onShelfSourceChange: (ShelfSource) -> Void
    @ObservedObject var cloudLibrary: CloudLibraryModel
    let onRefreshCloudLibrary: () -> Void
    let onRetrieveCloudBook: (CloudOnlyBook) -> Void
    /// Called after the user has confirmed the deletion.
    let onDeleteCloudBook: (CloudOnlyBook) -> Void
    let continueReadingPosition: (BookItem) -> String

    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.verticalSizeClass) private var verticalSizeClass
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    @State private var isGridView = true
    @State private var selectedStatus: ReadStatusFilter = .ALL
    @State private var selectedTags: Set<String> = []
    @State private var isSearchActive = false
    @State private var searchQuery = ""
    @State private var showEmptySpaceMenu = false

    @State private var editingBook: BookItem?
    @State private var contextDeleteBookTarget: BookItem?
    @State private var showSingleDeleteConfirm = false
    @State private var isSelectionMode = false
    @State private var selectedBookIds: Set<String> = []
    @State private var showBatchTagSheet = false
    @State private var showBatchDeleteConfirm = false
    @State private var showImportSheet = false

    @State private var createFolderTarget: FolderPathSheetItem?
    @State private var managingFolderItem: FolderPathSheetItem?
    @State private var renamingFolderItem: FolderPathSheetItem?
    @State private var movingFolderItem: FolderPathSheetItem?
    @State private var movingBooksItem: MoveBooksSheetItem?
    @State private var hardDeleteFolderPath: String?
    @State private var showHardDeleteFolderConfirm = false

    @State private var zoomToastText: String?
    @State private var zoomToastTask: Task<Void, Never>?

    private var palette: ReadifyPalette {
        ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
    }

    private var normalizedCurrentFolder: String {
        FolderPaths.normalize(currentFolderPath)
    }

    private var allFolderPaths: [String] {
        Array(
            Set(
                savedFolders.flatMap { FolderPaths.ancestorsAndSelf($0) } +
                    books.flatMap { FolderPaths.ancestorsAndSelf($0.folderPath) }
            )
        ).sorted(by: NaturalSort.lessThan)
    }

    private var allAvailableTags: [String] {
        Array(
            Set(
                books.flatMap { $0.tags }
                    .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
                    .filter { !$0.isEmpty && $0 != "未分類" }
            )
        ).sorted(by: NaturalSort.lessThan)
    }

    private var filteredBooksAllLevels: [BookItem] {
        let q = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        let filtered = books.filter { book in
            let statusMatches: Bool = {
                switch selectedStatus {
                case .ALL: return true
                case .UNREAD: return book.isUnread
                case .READING: return book.isInProgress
                case .FINISHED: return book.isMarkedOrFinishedRead
                }
            }()
            let tagsMatch = selectedTags.isEmpty || selectedTags.allSatisfy { book.tags.contains($0) }
            let queryMatches = q.isEmpty ||
                book.title.localizedCaseInsensitiveContains(q) ||
                book.author.localizedCaseInsensitiveContains(q) ||
                FolderPaths.nameOf(book.folderPath).localizedCaseInsensitiveContains(q)
            return statusMatches && tagsMatch && queryMatches
        }

        let isDefaultUnfiltered = (selectedStatus == .ALL && selectedTags.isEmpty && q.isEmpty)

        return filtered.sorted { a, b in
            if isDefaultUnfiltered && sortField == .ADDED_TIME {
                let tierA = a.isInProgress ? 0 : (a.isUnread ? 1 : 2)
                let tierB = b.isInProgress ? 0 : (b.isUnread ? 1 : 2)
                if tierA != tierB {
                    return tierA < tierB
                }
                if tierA == 0 && a.lastReadTime != b.lastReadTime {
                    return a.lastReadTime > b.lastReadTime
                }
                if a.addedTime != b.addedTime {
                    return sortAscending ? (a.addedTime < b.addedTime) : (a.addedTime > b.addedTime)
                }
                return a.id < b.id
            }

            let aRead = a.isMarkedOrFinishedRead
            let bRead = b.isMarkedOrFinishedRead
            if selectedStatus == .ALL && aRead != bRead {
                return !aRead
            }

            let cmp: Int = {
                switch sortField {
                case .ADDED_TIME:
                    if selectedStatus == .READING {
                        if a.lastReadTime == b.lastReadTime { return 0 }
                        return a.lastReadTime < b.lastReadTime ? -1 : 1
                    }
                    if a.addedTime == b.addedTime { return 0 }
                    return a.addedTime < b.addedTime ? -1 : 1
                case .TITLE:
                    return NaturalSort.compareNatural(a.title.lowercased(), b.title.lowercased())
                case .AUTHOR:
                    let c = NaturalSort.compareNatural(a.author.lowercased(), b.author.lowercased())
                    return c != 0 ? c : NaturalSort.compareNatural(a.title.lowercased(), b.title.lowercased())
                }
            }()
            let ordered = sortAscending ? cmp : -cmp
            if ordered != 0 { return ordered < 0 }
            return a.id < b.id
        }
    }

    private var hasActiveBookFilter: Bool {
        selectedStatus != .ALL || !selectedTags.isEmpty
    }

    private var trimmedQuery: String {
        searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var visibleFolders: [ShelfFolderEntry] {
        let candidateFolders: [String]
        if trimmedQuery.isEmpty {
            candidateFolders = allFolderPaths.filter { FolderPaths.parentOf($0) == normalizedCurrentFolder }
        } else {
            candidateFolders = allFolderPaths.filter { path in
                FolderPaths.isStrictDescendant(path, normalizedCurrentFolder) &&
                    FolderPaths.nameOf(path).localizedCaseInsensitiveContains(trimmedQuery)
            }
        }

        let entries: [ShelfFolderEntry] = candidateFolders.compactMap { folderPath in
            let descendantBooks = books.filter { FolderPaths.isInsideOrEqual($0.folderPath, folderPath) }
            let matchingBooks = filteredBooksAllLevels.filter { FolderPaths.isInsideOrEqual($0.folderPath, folderPath) }
            if hasActiveBookFilter && matchingBooks.isEmpty {
                return nil
            }
            let directSubfolders = allFolderPaths.filter { FolderPaths.parentOf($0) == folderPath }.count
            let previewSource = matchingBooks.isEmpty ? descendantBooks : matchingBooks
            let withCovers = previewSource.filter { repository.resolveCoverFileURL($0) != nil }
            let withoutCovers = previewSource.filter { repository.resolveCoverFileURL($0) == nil }
            let previews = Array((withCovers + withoutCovers).prefix(4))
            let allRead = !descendantBooks.isEmpty && descendantBooks.allSatisfy(\.isMarkedOrFinishedRead)
            let latestAdded = descendantBooks.map(\.addedTime).max() ?? 0
            return ShelfFolderEntry(
                path: folderPath,
                name: FolderPaths.nameOf(folderPath),
                totalBooksCount: descendantBooks.count,
                matchingBooksCount: matchingBooks.count,
                directSubfolderCount: directSubfolders,
                previewBooks: previews,
                allFinishedRead: allRead,
                latestAddedTime: latestAdded
            )
        }

        return entries.sorted { a, b in
            if a.allFinishedRead != b.allFinishedRead {
                return !a.allFinishedRead
            }
            let cmp: Int = {
                switch sortField {
                case .ADDED_TIME:
                    if a.latestAddedTime == b.latestAddedTime { return 0 }
                    return a.latestAddedTime < b.latestAddedTime ? -1 : 1
                case .TITLE, .AUTHOR:
                    return NaturalSort.compareNatural(a.name.lowercased(), b.name.lowercased())
                }
            }()
            let ordered = sortAscending ? cmp : -cmp
            if ordered != 0 { return ordered < 0 }
            return NaturalSort.lessThan(a.path, b.path)
        }
    }

    private var visibleBooks: [BookItem] {
        if trimmedQuery.isEmpty {
            return filteredBooksAllLevels.filter { FolderPaths.normalize($0.folderPath) == normalizedCurrentFolder }
        } else {
            return filteredBooksAllLevels.filter { FolderPaths.isInsideOrEqual($0.folderPath, normalizedCurrentFolder) }
        }
    }

    private var isCloudOnly: Bool { shelfSource == .cloud }

    /// Too low for a fixed header, e.g. a phone held sideways: the header then scrolls with the books.
    private var isLowScreen: Bool { verticalSizeClass == .compact }

    private var canUseCloud: Bool { cloudLibrary.state.busy == nil && !isSelectionMode }

    private var visibleCloudBooks: [CloudOnlyBook] {
        ShelfSources.visibleCloudBooks(
            source: shelfSource,
            cloudBooks: cloudLibrary.state.books ?? [],
            localIds: Set(books.map(\.id)),
            hasTagFilter: !selectedTags.isEmpty,
            query: trimmedQuery
        )
    }

    private var shelfEntries: [ShelfEntry] {
        ShelfSources.merge(
            source: shelfSource,
            localBooks: isCloudOnly ? [] : visibleBooks,
            cloudBooks: visibleCloudBooks,
            sortField: sortField,
            ascending: sortAscending,
            finishedLast: selectedStatus == .ALL
        )
    }

    private var allVisibleSelected: Bool {
        !visibleBooks.isEmpty && visibleBooks.allSatisfy { selectedBookIds.contains($0.id) }
    }

    private var isAnyModalActive: Bool {
        showImportSheet ||
            showBatchTagSheet ||
            editingBook != nil ||
            createFolderTarget != nil ||
            managingFolderItem != nil ||
            renamingFolderItem != nil ||
            movingFolderItem != nil ||
            movingBooksItem != nil
    }

    var body: some View {
        let p = palette
        ZStack(alignment: .bottomTrailing) {
            p.background.ignoresSafeArea()

            VStack(spacing: 6) {
                bookshelfHeaderBar

                if isSearchActive && !isSelectionMode {
                    searchInputBar
                }

                if let msg = importStatusMessage {
                    importStatusBanner(msg)
                }

                if !isLowScreen {
                    shelfHeader
                }

                shelfContent
            }
            .cloudDeleteConfirmation(cloudLibrary, onConfirm: onDeleteCloudBook)

            if !isSelectionMode {
                floatingImportButton
            }
        }
        .safeAreaInset(edge: .bottom) {
            if isSelectionMode {
                batchBottomBar
            }
        }
        .onChange(of: allAvailableTags) { valid in
            selectedTags = selectedTags.intersection(Set(valid))
        }
        .confirmationDialog(
            "書櫃操作",
            isPresented: $showEmptySpaceMenu,
            titleVisibility: .hidden
        ) {
            Button(normalizedCurrentFolder.isEmpty ? "新增資料夾…" : "新增子資料夾…") {
                createFolderTarget = FolderPathSheetItem(path: normalizedCurrentFolder)
            }
            Button("取消", role: .cancel) {}
        }
        .onChange(of: allFolderPaths) { known in
            let knownSet = Set(known)
            if !normalizedCurrentFolder.isEmpty && !knownSet.contains(normalizedCurrentFolder) {
                var candidate = FolderPaths.parentOf(normalizedCurrentFolder)
                while !candidate.isEmpty && !knownSet.contains(candidate) {
                    candidate = FolderPaths.parentOf(candidate)
                }
                onCurrentFolderChange(candidate)
            }
        }
        .onChange(of: books) { newBooks in
            let validIds = Set(newBooks.map { $0.id })
            selectedBookIds = selectedBookIds.intersection(validIds)
            if newBooks.isEmpty { isSelectionMode = false }
        }
        .sheet(isPresented: $showImportSheet) {
            importMethodSheet
        }
        .sheet(isPresented: $showBatchTagSheet) {
            BatchTagEditorSheet(
                selectedCount: selectedBookIds.count,
                allAvailableTags: allAvailableTags,
                eInkMode: eInkMode,
                onAddTags: { tags in
                    onBatchAddTags(selectedBookIds, tags)
                    exitSelectionMode()
                },
                onRemoveTags: { tags in
                    onBatchRemoveTags(selectedBookIds, tags)
                    exitSelectionMode()
                }
            )
        }
        .sheet(item: $createFolderTarget) { item in
            CreateFolderSheet(
                parentFolderPath: item.path,
                eInkMode: eInkMode,
                onCreate: { fullPath in
                    onCreateFolder(fullPath)
                }
            )
        }
        .sheet(item: $managingFolderItem) { item in
            let folderPath = item.path
            let booksInside = books.filter { FolderPaths.isInsideOrEqual($0.folderPath, folderPath) }.count
            let subCount = allFolderPaths.filter { FolderPaths.isStrictDescendant($0, folderPath) }.count
            FolderManageSheet(
                folderPath: folderPath,
                booksInsideCount: booksInside,
                subfolderCount: subCount,
                eInkMode: eInkMode,
                onAddSubfolder: {
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.18) {
                        createFolderTarget = FolderPathSheetItem(path: folderPath)
                    }
                },
                onRename: {
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.18) {
                        renamingFolderItem = FolderPathSheetItem(path: folderPath)
                    }
                },
                onMoveFolder: {
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.18) {
                        movingFolderItem = FolderPathSheetItem(path: folderPath)
                    }
                },
                onDissolve: {
                    dissolveFolder(folderPath)
                },
                onHardDelete: {
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.18) {
                        hardDeleteFolderPath = folderPath
                        showHardDeleteFolderConfirm = true
                    }
                }
            )
        }
        .sheet(item: $renamingFolderItem) { item in
            RenameFolderSheet(
                folderPath: item.path,
                eInkMode: eInkMode,
                onSave: { newName in
                    let expectedNew = FolderPaths.joinSegment(FolderPaths.parentOf(item.path), newName)
                    onRenameFolder(item.path, newName)
                    if FolderPaths.isInsideOrEqual(normalizedCurrentFolder, item.path) {
                        onCurrentFolderChange(
                            FolderPaths.rewritePrefix(normalizedCurrentFolder, oldPrefix: item.path, newPrefix: expectedNew)
                        )
                    }
                }
            )
        }
        .sheet(item: $movingFolderItem) { item in
            FolderDestinationPickerSheet(
                title: "將「\(FolderPaths.nameOf(item.path))」移至…",
                allFolderPaths: allFolderPaths,
                initialSelectedPath: FolderPaths.parentOf(item.path),
                excludedSubtreePrefix: item.path,
                eInkMode: eInkMode,
                onCreateFolder: onCreateFolder,
                onConfirmDestination: { newParent in
                    let expectedNew = FolderPaths.joinSegment(newParent, FolderPaths.nameOf(item.path))
                    onMoveFolder(item.path, newParent)
                    if FolderPaths.isInsideOrEqual(normalizedCurrentFolder, item.path) {
                        onCurrentFolderChange(
                            FolderPaths.rewritePrefix(normalizedCurrentFolder, oldPrefix: item.path, newPrefix: expectedNew)
                        )
                    }
                }
            )
        }
        .sheet(item: $movingBooksItem) { item in
            FolderDestinationPickerSheet(
                title: "移動 \(item.bookIds.count) 本書至資料夾",
                allFolderPaths: allFolderPaths,
                initialSelectedPath: item.initialFolderPath,
                excludedSubtreePrefix: nil,
                eInkMode: eInkMode,
                onCreateFolder: onCreateFolder,
                onConfirmDestination: { dest in
                    onMoveBooksToFolder(item.bookIds, dest)
                    if isSelectionMode {
                        exitSelectionMode()
                    }
                }
            )
        }
        .sheet(item: $editingBook) { book in
            SingleBookManageSheet(
                book: book,
                allAvailableTags: allAvailableTags,
                allFolderPaths: allFolderPaths,
                eInkMode: eInkMode,
                onCreateFolder: onCreateFolder,
                onMoveToFolder: { dest in
                    onMoveBooksToFolder([book.id], dest)
                },
                onSetReadStatus: { isRead in onSetBookReadStatus(book, isRead) },
                onUpdateTags: { tags in onUpdateBookTags(book, tags) },
                onUpdateContentType: { ct in onUpdateBookContentType(book, ct) },
                onDeleteBook: { onDeleteBook(book) }
            )
        }
        .alert(
            "確定刪除資料夾「\(FolderPaths.nameOf(hardDeleteFolderPath ?? ""))」？",
            isPresented: $showHardDeleteFolderConfirm
        ) {
            Button("取消", role: .cancel) {
                hardDeleteFolderPath = nil
            }
            Button("確定一併刪除", role: .destructive) {
                if let target = hardDeleteFolderPath {
                    let stepUp = FolderPaths.isInsideOrEqual(normalizedCurrentFolder, target)
                        ? FolderPaths.parentOf(target)
                        : nil
                    onDeleteFolder(target, true)
                    if let stepUp {
                        onCurrentFolderChange(stepUp)
                    }
                }
                hardDeleteFolderPath = nil
            }
        } message: {
            let countInside = hardDeleteFolderPath.map { target in
                books.filter { FolderPaths.isInsideOrEqual($0.folderPath, target) }.count
            } ?? 0
            Text(
                countInside > 0
                    ? "此操作將一併刪除資料夾（含子資料夾）內的 \(countInside) 本書檔與書籤。若想保留書籍，請改用「解散資料夾」。"
                    : "此空資料夾（及其空子資料夾）將從書架移除。"
            )
        }
        .alert("確定要刪除 \(selectedBookIds.count) 本書嗎？", isPresented: $showBatchDeleteConfirm) {
            Button("取消", role: .cancel) {}
            Button("確定刪除", role: .destructive) {
                onBatchDeleteBooks(selectedBookIds)
                exitSelectionMode()
            }
        } message: {
            Text("刪除後會移除 App 內匯入的書檔與對應書籤（不會影響「檔案」App 其他資料夾裡的原始檔）。")
        }
        .alert(
            "確定刪除「\(contextDeleteBookTarget?.title ?? "")」？",
            isPresented: $showSingleDeleteConfirm
        ) {
            Button("取消", role: .cancel) {
                contextDeleteBookTarget = nil
            }
            Button("刪除書籍", role: .destructive) {
                if let target = contextDeleteBookTarget {
                    onDeleteBook(target)
                }
                contextDeleteBookTarget = nil
            }
        } message: {
            Text("將會從書架移除此書與書籤紀錄。")
        }
    }

    // MARK: - Shelf Header & Content

    /// Everything between the title bar and the books.
    private var shelfHeader: some View {
        let p = palette
        return VStack(spacing: 6) {
            if let book = findLatestUnfinishedBook(books) {
                ContinueReadingCard(
                    book: book,
                    position: continueReadingPosition(book),
                    coverURL: repository.resolveCoverFileURL(book),
                    palette: p,
                    onContinue: { onOpenBook(book) }
                )
                .padding(.horizontal, 16)
            }

            ShelfSourceTabs(selected: shelfSource, palette: p) { source in
                // Only books on this device can be selected.
                if source == .cloud { exitSelectionMode() }
                onShelfSourceChange(source)
            }
            .padding(.horizontal, 16)

            if isCloudOnly {
                CloudShelfStatusRow(state: cloudLibrary.state, palette: p, onRetry: onRefreshCloudLibrary)
                    .padding(.horizontal, 16)
            } else {
                if !normalizedCurrentFolder.isEmpty {
                    folderBreadcrumbBar
                }

                consolidatedFilterStrip

                if !allAvailableTags.isEmpty {
                    tagFilterDrawerBar
                }
            }
        }
    }

    @ViewBuilder
    private var shelfContent: some View {
        let folders = isCloudOnly ? [] : visibleFolders
        let entries = shelfEntries
        if !folders.isEmpty || !entries.isEmpty {
            if isGridView {
                gridShelfContent(folders: folders, entries: entries)
            } else {
                listShelfContent(folders: folders, entries: entries)
            }
        } else if isLowScreen {
            ScrollView {
                shelfHeader
                emptyContent
                    .frame(maxWidth: .infinity, minHeight: 160)
                    .padding(.bottom, dynamicTypeSize.isAccessibilitySize ? 132 : 96)
                    .contentShape(Rectangle())
                    .onLongPressGesture(minimumDuration: 0.45, perform: openEmptySpaceMenu)
            }
        } else {
            ScrollView {
                emptyContent
                    .frame(maxWidth: .infinity, minHeight: 280)
                    .padding(.bottom, dynamicTypeSize.isAccessibilitySize ? 132 : 96)
                    .contentShape(Rectangle())
                    .onLongPressGesture(minimumDuration: 0.45, perform: openEmptySpaceMenu)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    @ViewBuilder
    private var emptyContent: some View {
        if !isCloudOnly {
            emptyShelfView
        } else if cloudLibrary.state.books != nil {
            ReadifyEmptyStateView(
                systemImage: "icloud",
                title: trimmedQuery.isEmpty ? "目前沒有只存在雲端的書。" : "找不到符合「\(trimmedQuery)」的雲端書",
                eInkMode: eInkMode,
                palette: palette
            )
        }
        // Until the list has been read, the status row says why there is nothing here.
    }

    private func openEmptySpaceMenu() {
        guard !isSelectionMode && !isCloudOnly else { return }
        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
        showEmptySpaceMenu = true
    }

    // MARK: - Top Header & Sub-bars

    @ViewBuilder
    private var bookshelfHeaderBar: some View {
        let p = palette
        if isSelectionMode {
            HStack(spacing: 10) {
                HeaderIconButton(
                    systemImage: "xmark",
                    accessibilityTitle: "結束批次選取",
                    eInkMode: eInkMode,
                    palette: p,
                    size: 40,
                    action: exitSelectionMode
                )

                Text("已選取 \(selectedBookIds.count) 本")
                    .font(.headline.weight(.bold))
                    .foregroundStyle(p.textPrimary)
                    .lineLimit(1)

                Spacer(minLength: 8)

                Button {
                    let visibleIds = Set(visibleBooks.map { $0.id })
                    if allVisibleSelected {
                        selectedBookIds.subtract(visibleIds)
                    } else {
                        selectedBookIds.formUnion(visibleIds)
                    }
                } label: {
                    Text(allVisibleSelected ? "取消全選" : "全選本層")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(allVisibleSelected ? p.onControlTint : p.textPrimary)
                        .padding(.horizontal, 14)
                        .frame(minHeight: 38)
                        .background(allVisibleSelected ? p.controlTint : p.surfaceContainer)
                        .clipShape(Capsule())
                        .overlay(
                            Capsule()
                                .strokeBorder(allVisibleSelected ? p.controlTint : p.border, lineWidth: p.borderWidth)
                        )
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 16)
            .padding(.top, 8)
            .padding(.bottom, 4)
        } else {
            let countText: String = {
                if isCloudOnly {
                    return cloudLibrary.state.books == nil ? "雲端" : "雲端 \(visibleCloudBooks.count) 本"
                }
                if !normalizedCurrentFolder.isEmpty {
                    return "📁 \(FolderPaths.nameOf(normalizedCurrentFolder)) · \(visibleBooks.count) 本"
                }
                return filteredBooksAllLevels.count != books.count
                    ? "\(filteredBooksAllLevels.count)/\(books.count) 本"
                    : "\(books.count) 本"
            }()
            let arrow = sortAscending ? "↑" : "↓"
            let btnSize: CGFloat = horizontalSizeClass == .regular ? 42 : 40

            HStack(alignment: .center, spacing: 8) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Readify")
                        .font(.system(size: horizontalSizeClass == .regular ? 24 : 22, weight: .bold, design: .serif))
                        .foregroundStyle(p.textPrimary)
                        .lineLimit(1)

                    let themeSuffix: String = {
                        if eInkMode { return " · 電子紙" }
                        if appThemeMode != .SYSTEM { return " · \(appThemeMode.label)" }
                        return ""
                    }()
                    Text("\(countText) · \(sortField.label)\(arrow)\(themeSuffix)")
                        .font(.caption)
                        .foregroundStyle(p.textSecondary)
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                }
                .layoutPriority(1)

                Spacer(minLength: 6)

                HStack(spacing: horizontalSizeClass == .regular ? 8 : 6) {
                    HeaderIconButton(
                        systemImage: "magnifyingglass",
                        accessibilityTitle: "搜尋書籍",
                        isActive: isSearchActive,
                        eInkMode: eInkMode,
                        palette: p,
                        size: btnSize
                    ) {
                        if isSearchActive {
                            isSearchActive = false
                            searchQuery = ""
                        } else {
                            isSearchActive = true
                        }
                    }

                    if horizontalSizeClass == .regular {
                        HeaderIconButton(
                            systemImage: isGridView ? "list.bullet" : "square.grid.2x2",
                            accessibilityTitle: isGridView ? "切換為清單檢視" : "切換為網格書封檢視",
                            eInkMode: eInkMode,
                            palette: p,
                            size: btnSize
                        ) {
                            isGridView.toggle()
                        }

                        if !books.isEmpty && !isCloudOnly {
                            HeaderIconButton(
                                systemImage: "checkmark.circle",
                                accessibilityTitle: "批次選取管理",
                                eInkMode: eInkMode,
                                palette: p,
                                size: btnSize
                            ) {
                                isSelectionMode = true
                                selectedBookIds = []
                            }
                        }
                    }

                    viewAndAppearanceMenu(buttonSize: btnSize, palette: p)
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 8)
            .padding(.bottom, 4)
        }
    }

    private func viewAndAppearanceMenu(buttonSize: CGFloat, palette p: ReadifyPalette) -> some View {
        Menu {
            Section("檢視模式") {
                Button {
                    isGridView = true
                } label: {
                    Label("網格書封檢視", systemImage: isGridView ? "checkmark" : "square.grid.2x2")
                }

                Button {
                    isGridView = false
                } label: {
                    Label("清單卡片檢視", systemImage: !isGridView ? "checkmark" : "list.bullet")
                }

                if !books.isEmpty && !isCloudOnly {
                    Button {
                        isSelectionMode = true
                        selectedBookIds = []
                    } label: {
                        Label("批次選取管理…", systemImage: "checkmark.circle")
                    }
                }
            }

            Section("書封尺寸（亦支援雙指縮放）") {
                ForEach(ShelfCoverSize.allCases) { sizeOpt in
                    let labelText = sizeOpt == .STANDARD ? "\(sizeOpt.label)（預設）" : sizeOpt.label
                    Button {
                        isGridView = true
                        applyCoverSize(sizeOpt, withHaptic: true)
                    } label: {
                        if isGridView && coverSize == sizeOpt {
                            Label(labelText, systemImage: "checkmark")
                        } else {
                            Text(labelText)
                        }
                    }
                }
            }

            Section("排序方式") {
                ForEach(ShelfSortField.allCases) { field in
                    Button {
                        let defaultAsc = (field != .ADDED_TIME)
                        let nextAsc = (sortField == field) ? sortAscending : defaultAsc
                        onSortChange(field, nextAsc)
                    } label: {
                        if sortField == field {
                            Label("依\(field.label)", systemImage: "checkmark")
                        } else {
                            Text("依\(field.label)")
                        }
                    }
                }

                Button {
                    onSortChange(sortField, true)
                } label: {
                    if sortAscending {
                        Label("升序排列（↑）", systemImage: "checkmark")
                    } else {
                        Text("升序排列（↑）")
                    }
                }

                Button {
                    onSortChange(sortField, false)
                } label: {
                    if !sortAscending {
                        Label("降序排列（↓）", systemImage: "checkmark")
                    } else {
                        Text("降序排列（↓）")
                    }
                }
            }

            Section("外觀主題與電子紙") {
                ForEach(AppThemeMode.allCases) { mode in
                    let selected = !eInkMode && appThemeMode == mode
                    Button {
                        onAppThemeChange(mode, false)
                    } label: {
                        if selected {
                            Label(mode.label, systemImage: "checkmark")
                        } else {
                            Text(mode.label)
                        }
                    }
                }

                Button {
                    onAppThemeChange(appThemeMode, !eInkMode)
                } label: {
                    Label(
                        "電子紙模式（E-Ink 高對比）",
                        systemImage: eInkMode ? "checkmark" : "circle.lefthalf.filled"
                    )
                }
            }
        } label: {
            Image(systemName: "slider.horizontal.3")
                .font(.system(size: 16.5, weight: .medium))
                .foregroundStyle(p.textPrimary)
                .frame(width: buttonSize, height: buttonSize)
                .background(p.surfaceContainer)
                .clipShape(Circle())
                .overlay(
                    Circle()
                        .strokeBorder(p.border, lineWidth: p.isEInk ? 1.25 : 0.8)
                )
                .contentShape(Rectangle())
        }
        .accessibilityLabel("檢視、排序與外觀設定")
    }

    private var searchInputBar: some View {
        let p = palette
        return HStack(spacing: 8) {
            Image(systemName: "magnifyingglass")
                .foregroundStyle(p.textSecondary)
            TextField(
                normalizedCurrentFolder.isEmpty
                    ? "搜尋書名、作者或資料夾…"
                    : "在「\(FolderPaths.nameOf(normalizedCurrentFolder))」及子資料夾搜尋…",
                text: $searchQuery
            )
            .textFieldStyle(.plain)
            .foregroundStyle(p.textPrimary)
            .submitLabel(.search)

            Button {
                if !searchQuery.isEmpty {
                    searchQuery = ""
                } else {
                    isSearchActive = false
                }
            } label: {
                Image(systemName: "xmark.circle.fill")
                    .foregroundStyle(p.textSecondary)
                    .frame(width: 32, height: 32)
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 5)
        .background(p.surface)
        .clipShape(Capsule())
        .overlay(Capsule().strokeBorder(p.border, lineWidth: p.borderWidth))
        .padding(.horizontal, 16)
    }

    private func importStatusBanner(_ msg: String) -> some View {
        let p = palette
        return VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 8) {
                Image(systemName: isImporting ? "tray.and.arrow.down.fill" : "info.circle.fill")
                    .font(.footnote)
                    .foregroundStyle(p.isEInk ? p.textPrimary : p.primary)
                Text(msg)
                    .font(.footnote.weight(.medium))
                    .foregroundStyle(p.textPrimary)
                Spacer()
                if !isImporting {
                    Button(action: onDismissStatus) {
                        Image(systemName: "xmark")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(p.textSecondary)
                            .frame(width: 28, height: 28)
                    }
                    .buttonStyle(.plain)
                }
            }
            if isImporting {
                ProgressView()
                    .progressViewStyle(.linear)
                    .tint(p.controlTint)
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 9)
        .background(p.isEInk ? p.surfaceContainer : p.primaryContainer.opacity(0.65))
        .clipShape(RoundedRectangle(cornerRadius: 10))
        .overlay(
            RoundedRectangle(cornerRadius: 10)
                .strokeBorder(p.border, lineWidth: p.borderWidth)
        )
        .padding(.horizontal, 16)
    }

    private var folderBreadcrumbBar: some View {
        let p = palette
        let breadcrumbs = FolderPaths.ancestorsAndSelf(normalizedCurrentFolder)
        return ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 6) {
                SelectableChip(
                    label: "上一層",
                    systemImage: "arrow.up",
                    selected: false,
                    eInkMode: eInkMode,
                    palette: p
                ) {
                    onCurrentFolderChange(FolderPaths.parentOf(normalizedCurrentFolder))
                }

                SelectableChip(
                    label: "書架",
                    systemImage: "books.vertical",
                    selected: false,
                    eInkMode: eInkMode,
                    palette: p
                ) {
                    onCurrentFolderChange("")
                }

                ForEach(breadcrumbs, id: \.self) { ancPath in
                    let isCurrent = ancPath == normalizedCurrentFolder
                    HStack(spacing: 4) {
                        Image(systemName: "chevron.right")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(p.textSecondary.opacity(0.65))
                        SelectableChip(
                            label: FolderPaths.nameOf(ancPath),
                            systemImage: "folder.fill",
                            selected: isCurrent,
                            eInkMode: eInkMode,
                            palette: p
                        ) {
                            if !isCurrent {
                                onCurrentFolderChange(ancPath)
                            }
                        }
                    }
                }

                if !isSelectionMode {
                    HeaderIconButton(
                        systemImage: "ellipsis",
                        accessibilityTitle: "管理目前資料夾",
                        eInkMode: eInkMode,
                        palette: p,
                        size: 34
                    ) {
                        managingFolderItem = FolderPathSheetItem(path: normalizedCurrentFolder)
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 2)
        }
    }

    private var consolidatedFilterStrip: some View {
        let p = palette
        return ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 7) {
                ForEach(ReadStatusFilter.allCases) { status in
                    SelectableChip(
                        label: status.label,
                        selected: selectedStatus == status,
                        eInkMode: eInkMode,
                        palette: p
                    ) {
                        selectedStatus = status
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 2)
        }
    }

    private var tagFilterDrawerBar: some View {
        let p = palette
        return ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 6) {
                Image(systemName: "tag")
                    .font(.caption)
                    .foregroundStyle(p.textSecondary)

                if !selectedTags.isEmpty {
                    SelectableChip(
                        label: "清除標籤 (\(selectedTags.count))",
                        systemImage: "xmark",
                        selected: false,
                        eInkMode: eInkMode,
                        palette: p
                    ) {
                        selectedTags.removeAll()
                    }
                }

                ForEach(allAvailableTags, id: \.self) { tag in
                    let active = selectedTags.contains(tag)
                    SelectableChip(
                        label: "#\(tag)",
                        selected: active,
                        eInkMode: eInkMode,
                        palette: p
                    ) {
                        if active { selectedTags.remove(tag) }
                        else { selectedTags.insert(tag) }
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 2)
        }
    }

    // MARK: - Grid & List Content

    private func gridShelfContent(folders: [ShelfFolderEntry], entries: [ShelfEntry]) -> some View {
        GeometryReader { geo in
            ZStack(alignment: .top) {
                ScrollView {
                    if isLowScreen {
                        shelfHeader
                    }
                    ZStack(alignment: .top) {
                        Color.clear
                            .frame(maxWidth: .infinity, minHeight: max(1, geo.size.height))
                            .contentShape(Rectangle())
                            .onLongPressGesture(minimumDuration: 0.45, perform: openEmptySpaceMenu)

                        LazyVGrid(
                            columns: [GridItem(.adaptive(minimum: coverSize.minWidth), spacing: coverSize.gridSpacing)],
                            spacing: coverSize.gridSpacing + 4
                        ) {
                            ForEach(folders) { folder in
                                FolderGridCardView(
                                    folder: folder,
                                    repository: repository,
                                    coverSize: coverSize,
                                    eInkMode: eInkMode,
                                    palette: palette,
                                    showMenuButton: !isSelectionMode,
                                    onTap: { openFolderCard(folder) },
                                    onMoreTap: { managingFolderItem = FolderPathSheetItem(path: folder.path) }
                                )
                                .contextMenu {
                                    if !isSelectionMode {
                                        folderContextMenuItems(for: folder.path)
                                    }
                                }
                            }

                            ForEach(entries) { entry in
                                switch entry {
                                case .local(let book):
                                    localGridCard(book)
                                case .cloud(let book):
                                    CloudBookGridCard(
                                        book: book,
                                        coverSize: coverSize,
                                        palette: palette,
                                        enabled: canUseCloud,
                                        onRetrieve: { onRetrieveCloudBook(book) },
                                        onDelete: { cloudLibrary.askDelete(book) }
                                    )
                                }
                            }
                        }
                        .padding(.horizontal, 16)
                        .padding(.top, 6)
                        .padding(.bottom, 96)
                    }
                }
                .background(
                    BookshelfPinchDetector(
                        isEnabled: isGridView && !isAnyModalActive,
                        onStepLarger: {
                            let next = coverSize.stepLarger()
                            if next != coverSize {
                                applyCoverSize(next, withHaptic: true)
                            }
                        },
                        onStepSmaller: {
                            let prev = coverSize.stepSmaller()
                            if prev != coverSize {
                                applyCoverSize(prev, withHaptic: true)
                            }
                        }
                    )
                )

                if let toast = zoomToastText {
                    ToastBannerView(message: toast, eInkMode: eInkMode)
                        .padding(.top, 10)
                }
            }
        }
    }

    private func listShelfContent(folders: [ShelfFolderEntry], entries: [ShelfEntry]) -> some View {
        let columns: [GridItem] = horizontalSizeClass == .regular
            ? [GridItem(.flexible(), spacing: 14), GridItem(.flexible(), spacing: 14)]
            : [GridItem(.flexible(), spacing: 10)]

        return GeometryReader { geo in
            ScrollView {
                if isLowScreen {
                    shelfHeader
                }
                ZStack(alignment: .top) {
                    Color.clear
                        .frame(maxWidth: .infinity, minHeight: max(1, geo.size.height))
                        .contentShape(Rectangle())
                        .onLongPressGesture(minimumDuration: 0.45, perform: openEmptySpaceMenu)

                    LazyVGrid(columns: columns, spacing: 11) {
                        ForEach(folders) { folder in
                            FolderListRowView(
                                folder: folder,
                                repository: repository,
                                eInkMode: eInkMode,
                                palette: palette,
                                showMenuButton: !isSelectionMode,
                                onTap: { openFolderCard(folder) },
                                onMoreTap: { managingFolderItem = FolderPathSheetItem(path: folder.path) }
                            )
                            .contextMenu {
                                if !isSelectionMode {
                                    folderContextMenuItems(for: folder.path)
                                }
                            }
                        }

                        ForEach(entries) { entry in
                            switch entry {
                            case .local(let book):
                                localListRow(book)
                            case .cloud(let book):
                                CloudBookListRow(
                                    book: book,
                                    palette: palette,
                                    enabled: canUseCloud,
                                    onRetrieve: { onRetrieveCloudBook(book) },
                                    onDelete: { cloudLibrary.askDelete(book) }
                                )
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 6)
                    .padding(.bottom, 96)
                }
            }
        }
    }

    private func localGridCard(_ book: BookItem) -> some View {
        let selected = selectedBookIds.contains(book.id)
        let folderHint: String? = (!trimmedQuery.isEmpty && book.folderPath != normalizedCurrentFolder && !book.folderPath.isEmpty)
            ? "📁 \(book.folderPath) · \(book.author.isEmpty ? "未知作者" : book.author)"
            : nil
        return BookGridCardView(
            book: book,
            subtitleOverride: folderHint,
            coverURL: repository.resolveCoverFileURL(book),
            coverSize: coverSize,
            eInkMode: eInkMode,
            palette: palette,
            isSelectionMode: isSelectionMode,
            isSelected: selected,
            onTap: {
                if isSelectionMode { toggleSelection(book.id) }
                else { onOpenBook(book) }
            },
            onMoreTap: { editingBook = book }
        )
        .contextMenu {
            bookContextMenuItems(for: book)
        }
    }

    private func localListRow(_ book: BookItem) -> some View {
        let selected = selectedBookIds.contains(book.id)
        return BookListRowView(
            book: book,
            showFolderBadge: !trimmedQuery.isEmpty && book.folderPath != normalizedCurrentFolder,
            coverURL: repository.resolveCoverFileURL(book),
            eInkMode: eInkMode,
            palette: palette,
            isSelectionMode: isSelectionMode,
            isSelected: selected,
            onTap: {
                if isSelectionMode { toggleSelection(book.id) }
                else { onOpenBook(book) }
            },
            onMoreTap: { editingBook = book }
        )
        .contextMenu {
            bookContextMenuItems(for: book)
        }
    }

    private var floatingImportButton: some View {
        let p = palette
        return Button {
            if !isImporting { showImportSheet = true }
        } label: {
            HStack(spacing: 8) {
                if isImporting {
                    if !ReadifyMotion(eInkMode: eInkMode, reduceMotion: reduceMotion).isOn {
                        Image(systemName: "hourglass")
                            .font(.subheadline.weight(.bold))
                    } else {
                        ProgressView()
                            .tint(p.onControlTint)
                    }
                } else {
                    Image(systemName: "plus")
                        .font(.headline.weight(.bold))
                }
                Text(isImporting ? "匯入中…" : "匯入")
                    .font(.subheadline.weight(.semibold))
            }
            .foregroundStyle(p.onControlTint)
            .padding(.horizontal, 18)
            .padding(.vertical, 13)
            .background(p.controlTint)
            .clipShape(Capsule())
            .overlay(
                Capsule()
                    .strokeBorder(p.isEInk ? Color.black : Color.white.opacity(0.14), lineWidth: p.isEInk ? 1.25 : 0.6)
            )
            .shadow(color: p.isEInk ? .clear : .black.opacity(0.22), radius: 8, y: 4)
        }
        .buttonStyle(.plain)
        .padding(.trailing, 18)
        .padding(.bottom, 18)
    }

    // MARK: - Context Menus & Actions

    private func openFolderCard(_ folder: ShelfFolderEntry) {
        guard !isSelectionMode else { return }
        if !trimmedQuery.isEmpty {
            searchQuery = ""
            isSearchActive = false
        }
        onCurrentFolderChange(folder.path)
    }

    private func dissolveFolder(_ folderPath: String) {
        let stepUp = FolderPaths.isInsideOrEqual(normalizedCurrentFolder, folderPath)
            ? FolderPaths.parentOf(folderPath)
            : nil
        onDeleteFolder(folderPath, false)
        if let stepUp {
            onCurrentFolderChange(stepUp)
        }
    }

    @ViewBuilder
    private func bookContextMenuItems(for book: BookItem) -> some View {
        Button {
            onOpenBook(book)
        } label: {
            Label("開啟閱讀", systemImage: "book")
        }

        Button {
            onSetBookReadStatus(book, !book.isMarkedOrFinishedRead)
        } label: {
            if book.isMarkedOrFinishedRead {
                Label("標記為未讀", systemImage: "arrow.counterclockwise")
            } else {
                Label("標記為已讀", systemImage: "checkmark.circle")
            }
        }

        Button {
            createFolderTarget = FolderPathSheetItem(path: normalizedCurrentFolder)
        } label: {
            Label(normalizedCurrentFolder.isEmpty ? "新增資料夾…" : "新增子資料夾…", systemImage: "folder.badge.plus")
        }

        Button {
            movingBooksItem = MoveBooksSheetItem(
                bookIds: [book.id],
                initialFolderPath: book.folderPath
            )
        } label: {
            Label("移至資料夾…", systemImage: "folder")
        }

        Button {
            editingBook = book
        } label: {
            Label("編輯標籤與資訊…", systemImage: "tag")
        }

        if [.EPUB, .MOBI, .AZW3].contains(book.format) {
            let nextIsComic = (book.contentType != .COMIC)
            Button {
                onUpdateBookContentType(book, nextIsComic ? .COMIC : .TEXT)
            } label: {
                Label(
                    nextIsComic ? "切換為漫畫圖片模式" : "切換為文字排版模式",
                    systemImage: nextIsComic ? "photo.on.rectangle" : "doc.plaintext"
                )
            }
        }

        Button {
            isSelectionMode = true
            selectedBookIds.insert(book.id)
        } label: {
            Label("批次選取", systemImage: "checkmark.circle")
        }

        Divider()

        Button(role: .destructive) {
            contextDeleteBookTarget = book
            showSingleDeleteConfirm = true
        } label: {
            Label("刪除此書", systemImage: "trash")
        }
    }

    @ViewBuilder
    private func folderContextMenuItems(for folderPath: String) -> some View {
        Button {
            onCurrentFolderChange(folderPath)
        } label: {
            Label("開啟資料夾", systemImage: "folder")
        }

        Button {
            createFolderTarget = FolderPathSheetItem(path: folderPath)
        } label: {
            Label("新增子資料夾…", systemImage: "folder.badge.plus")
        }

        Button {
            renamingFolderItem = FolderPathSheetItem(path: folderPath)
        } label: {
            Label("重新命名…", systemImage: "pencil")
        }

        Button {
            movingFolderItem = FolderPathSheetItem(path: folderPath)
        } label: {
            Label("移動資料夾位置…", systemImage: "arrow.up.and.down.and.arrow.left.and.right")
        }

        Divider()

        Button {
            dissolveFolder(folderPath)
        } label: {
            Label("解散資料夾（保留書籍）", systemImage: "arrow.up.doc")
        }

        Button(role: .destructive) {
            hardDeleteFolderPath = folderPath
            showHardDeleteFolderConfirm = true
        } label: {
            Label("刪除資料夾與內部書籍", systemImage: "trash")
        }
    }

    private var motion: ReadifyMotion {
        ReadifyMotion(eInkMode: eInkMode, reduceMotion: reduceMotion)
    }

    private func applyCoverSize(_ newSize: ShelfCoverSize, withHaptic: Bool) {
        if withHaptic && !eInkMode {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
        }
        motion.perform(.spring(response: 0.25, dampingFraction: 0.88)) {
            onCoverSizeChange(newSize)
            zoomToastText = "書封尺寸：\(newSize.label)"
        }
        zoomToastTask?.cancel()
        zoomToastTask = Task {
            try? await Task.sleep(nanoseconds: 1_250_000_000)
            guard !Task.isCancelled else { return }
            await MainActor.run {
                motion.perform(.easeOut(duration: 0.18)) {
                    zoomToastText = nil
                }
            }
        }
    }

    private func toggleSelection(_ id: String) {
        if selectedBookIds.contains(id) {
            selectedBookIds.remove(id)
        } else {
            selectedBookIds.insert(id)
        }
    }

    private func exitSelectionMode() {
        isSelectionMode = false
        selectedBookIds.removeAll()
    }

    @ViewBuilder
    private var emptyShelfView: some View {
        let p = palette
        if books.isEmpty && allFolderPaths.isEmpty {
            ReadifyEmptyStateView(
                systemImage: "books.vertical",
                title: "書架目前尚無藏書",
                subtitle: "支援 TXT · EPUB（文字與漫畫）· PDF · CBZ · CBR · ZIP · MOBI · AZW3",
                footnote: "點擊下方按鈕匯入檔案或整個資料夾，亦可前往擴充中心探索線上作品",
                eInkMode: eInkMode,
                palette: p
            ) {
                let actions = Group {
                    Button {
                        onOpenExtensions()
                    } label: {
                        Label("擴充來源", systemImage: "puzzlepiece.extension")
                    }
                    .buttonStyle(.bordered)

                    Button {
                        showImportSheet = true
                    } label: {
                        Label("匯入書籍", systemImage: "plus")
                            .foregroundStyle(p.onControlTint)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(p.controlTint)
                }
                if dynamicTypeSize.isAccessibilitySize {
                    VStack(spacing: 10) { actions }
                } else {
                    HStack(spacing: 10) { actions }
                }
            }
        } else if !hasActiveBookFilter && trimmedQuery.isEmpty && !normalizedCurrentFolder.isEmpty {
            ReadifyEmptyStateView(
                systemImage: "folder",
                title: "資料夾「\(FolderPaths.nameOf(normalizedCurrentFolder))」是空的",
                subtitle: "可直接在此匯入書籍、長按空白處建立子資料夾，或從外層書架將書籍移入",
                eInkMode: eInkMode,
                palette: p
            ) {
                Button {
                    showImportSheet = true
                } label: {
                    Label("匯入至此資料夾", systemImage: "plus")
                        .foregroundStyle(p.onControlTint)
                }
                .buttonStyle(.borderedProminent)
                .tint(p.controlTint)
            }
        } else {
            ReadifyEmptyStateView(
                systemImage: "magnifyingglass",
                title: hasActiveBookFilter || !trimmedQuery.isEmpty ? "找不到符合篩選條件的書籍" : "此層目前沒有未歸檔書籍",
                subtitle: hasActiveBookFilter || !trimmedQuery.isEmpty ? "試著調整關鍵字、閱讀狀態或標籤篩選條件" : nil,
                eInkMode: eInkMode,
                palette: p
            ) {
                if hasActiveBookFilter || !trimmedQuery.isEmpty {
                    Button("重設篩選條件") {
                        selectedStatus = .ALL
                        selectedTags.removeAll()
                        searchQuery = ""
                    }
                    .buttonStyle(.bordered)
                }
            }
        }
    }

    private var batchBottomBar: some View {
        let p = palette
        let hasSelection = !selectedBookIds.isEmpty
        let tint: Color = p.textPrimary
        return HStack {
            Spacer()
            BottomMenuActionButton(
                systemImage: "checkmark.circle",
                label: "設為已讀",
                tint: hasSelection ? tint : tint.opacity(0.35)
            ) {
                guard hasSelection else { return }
                onBatchSetReadStatus(selectedBookIds, true)
                exitSelectionMode()
            }
            Spacer()
            BottomMenuActionButton(
                systemImage: "circle",
                label: "設為未讀",
                tint: hasSelection ? tint : tint.opacity(0.35)
            ) {
                guard hasSelection else { return }
                onBatchSetReadStatus(selectedBookIds, false)
                exitSelectionMode()
            }
            Spacer()
            BottomMenuActionButton(
                systemImage: "folder",
                label: "移至資料夾",
                tint: hasSelection ? tint : tint.opacity(0.35)
            ) {
                guard hasSelection else { return }
                movingBooksItem = MoveBooksSheetItem(
                    bookIds: selectedBookIds,
                    initialFolderPath: normalizedCurrentFolder
                )
            }
            Spacer()
            BottomMenuActionButton(
                systemImage: "tag",
                label: "批次標籤",
                tint: hasSelection ? tint : tint.opacity(0.35)
            ) {
                guard hasSelection else { return }
                showBatchTagSheet = true
            }
            Spacer()
            BottomMenuActionButton(
                systemImage: "trash",
                label: "刪除選取",
                tint: hasSelection ? p.danger : tint.opacity(0.35)
            ) {
                guard hasSelection else { return }
                showBatchDeleteConfirm = true
            }
            Spacer()
        }
        .padding(.vertical, 8)
        .background(p.surface.ignoresSafeArea(edges: .bottom))
        .overlay(alignment: .top) {
            Rectangle()
                .fill(p.border)
                .frame(height: p.borderWidth)
        }
    }

    private var importMethodSheet: some View {
        let p = palette
        return NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    Text(
                        normalizedCurrentFolder.isEmpty
                            ? "支援 TXT、EPUB（文字與漫畫）、PDF、CBZ、CBR（RAR4/RAR5）、ZIP、MOBI、AZW3，以及 Tachiyomi / Mihon 相容擴充來源"
                            : "目前位於「📁 \(normalizedCurrentFolder)」，匯入的書籍將自動歸入此處"
                    )
                    .font(.footnote)
                    .foregroundStyle(p.textSecondary)

                    importOptionRow(
                        icon: "puzzlepiece.extension.fill",
                        title: "從擴充來源新增線上作品",
                        subtitle: "管理來源套件庫、安裝擴充套件、瀏覽與收藏線上漫畫並支援離線下載",
                        palette: p
                    ) {
                        showImportSheet = false
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) {
                            onOpenExtensions()
                        }
                    }

                    importOptionRow(
                        icon: "doc.badge.plus",
                        title: "選擇檔案匯入（支援單選 / 多選）",
                        subtitle: normalizedCurrentFolder.isEmpty
                            ? "從「檔案」App、iCloud Drive 或外接隨身碟一次選取多本電子書"
                            : "匯入後將自動放入「\(FolderPaths.nameOf(normalizedCurrentFolder))」",
                        palette: p
                    ) {
                        showImportSheet = false
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) {
                            onImportFilesClick()
                        }
                    }

                    importOptionRow(
                        icon: "folder.badge.plus",
                        title: "選擇整個資料夾匯入",
                        subtitle: "自動依該資料夾與內部子資料夾名稱建立對應書櫃資料夾，並自動略過重複書籍",
                        palette: p
                    ) {
                        showImportSheet = false
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) {
                            onImportFolderClick()
                        }
                    }

                    importOptionRow(
                        icon: "arrow.triangle.2.circlepath.doc.on.clipboard",
                        title: "掃描「檔案 → Readify」資料夾",
                        subtitle: "透過 Mac Finder 檔案共享或「檔案」App 放入 Readify 根目錄的書籍可一鍵匯入",
                        palette: p
                    ) {
                        showImportSheet = false
                        onScanFilesAppClick()
                    }
                }
                .padding(20)
            }
            .background(p.background.ignoresSafeArea())
            .navigationTitle("匯入電子書與漫畫")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("關閉") { showImportSheet = false }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }

    private func importOptionRow(
        icon: String,
        title: String,
        subtitle: String,
        palette p: ReadifyPalette,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(spacing: 14) {
                Image(systemName: icon)
                    .font(.title3.weight(.semibold))
                    .foregroundStyle(p.isEInk ? p.textPrimary : p.primary)
                    .frame(width: 40, height: 40)
                    .background(p.surfaceContainer)
                    .clipShape(RoundedRectangle(cornerRadius: 10))
                VStack(alignment: .leading, spacing: 3) {
                    Text(title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(p.textPrimary)
                    Text(subtitle)
                        .font(.caption)
                        .foregroundStyle(p.textSecondary)
                }
                Spacer(minLength: 4)
                Image(systemName: "chevron.right")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(p.textSecondary)
            }
            .padding(14)
            .background(p.surface)
            .clipShape(RoundedRectangle(cornerRadius: 12))
            .overlay(
                RoundedRectangle(cornerRadius: 12)
                    .strokeBorder(p.border, lineWidth: p.borderWidth)
            )
        }
        .buttonStyle(.plain)
    }
}

// MARK: - Editorial Grid Cards & List Rows

private struct FolderGridCardView: View {
    let folder: ShelfFolderEntry
    let repository: AppRepository
    let coverSize: ShelfCoverSize
    let eInkMode: Bool
    let palette: ReadifyPalette
    let showMenuButton: Bool
    let onTap: () -> Void
    let onMoreTap: () -> Void

    private var titleFont: Font {
        switch coverSize {
        case .COMPACT: return .caption.weight(.semibold)
        case .STANDARD, .MEDIUM: return .footnote.weight(.semibold)
        case .LARGE, .EXTRA_LARGE: return .subheadline.weight(.bold)
        }
    }

    private var subtitleFont: Font {
        switch coverSize {
        case .LARGE, .EXTRA_LARGE: return .caption
        default: return .caption2
        }
    }

    var body: some View {
        let radius = coverSize.cornerRadius
        VStack(alignment: .leading, spacing: 6) {
            Color.clear
                .aspectRatio(0.70, contentMode: .fit)
                .overlay {
                    ZStack {
                        palette.surfaceContainer

                        FolderCoverCollageView(
                            previewBooks: folder.previewBooks,
                            repository: repository,
                            eInkMode: eInkMode,
                            palette: palette,
                            compact: false
                        )
                        .padding(8)

                        // Top-left folder badge
                        VStack {
                            HStack {
                                HStack(spacing: 3) {
                                    Image(systemName: "folder.fill")
                                        .font(.system(size: 9, weight: .bold))
                                    Text(folder.directSubfolderCount > 0 ? "資料夾·\(folder.directSubfolderCount)" : "資料夾")
                                        .font(.system(size: coverSize == .EXTRA_LARGE ? 11 : 10, weight: .semibold))
                                }
                                .foregroundStyle(eInkMode ? Color.white : Color.white)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2.5)
                                .background(eInkMode ? Color.black : palette.accentAmber)
                                .clipShape(RoundedRectangle(cornerRadius: 5))
                                Spacer()
                            }
                            Spacer()
                        }
                        .padding(5)

                        // Bottom-right count / all-read badge
                        VStack {
                            Spacer()
                            HStack {
                                Spacer()
                                Text(folder.allFinishedRead ? "已讀 · \(folder.totalBooksCount) 本" : "\(folder.totalBooksCount) 本")
                                    .font(.system(size: 10, weight: .semibold))
                                    .foregroundStyle((eInkMode && !folder.allFinishedRead) ? Color.black : Color.white)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2.5)
                                    .background(
                                        folder.allFinishedRead
                                            ? (eInkMode ? Color.black : palette.controlTint)
                                            : (eInkMode ? Color.white : Color.black.opacity(0.72))
                                    )
                                    .clipShape(RoundedRectangle(cornerRadius: 5))
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 5)
                                            .strokeBorder((eInkMode && !folder.allFinishedRead) ? Color.black : Color.clear, lineWidth: 1)
                                    )
                                    .padding(5)
                            }
                        }

                        // Top-right folder menu button (scrimmed, 38pt touch area)
                        if showMenuButton {
                            VStack {
                                HStack {
                                    Spacer()
                                    Button(action: onMoreTap) {
                                        Image(systemName: "ellipsis")
                                            .font(.system(size: 13, weight: .bold))
                                            .foregroundStyle(eInkMode ? Color.black : Color.white)
                                            .frame(width: 28, height: 28)
                                            .background(eInkMode ? Color.white : Color.black.opacity(0.62))
                                            .clipShape(Circle())
                                            .overlay(
                                                Circle().strokeBorder(
                                                    eInkMode ? Color.black : Color.white.opacity(0.28),
                                                    lineWidth: eInkMode ? 1.2 : 0.7
                                                )
                                            )
                                            .frame(width: 38, height: 38)
                                            .contentShape(Rectangle())
                                    }
                                    .buttonStyle(.plain)
                                }
                                Spacer()
                            }
                        }
                    }
                }
                .clipShape(RoundedRectangle(cornerRadius: radius))
                .overlay(
                    RoundedRectangle(cornerRadius: radius)
                        .strokeBorder(palette.border, lineWidth: eInkMode ? 1.35 : 0.9)
                )
                .shadow(color: eInkMode ? .clear : .black.opacity(0.08), radius: 5, y: 2)

            Text(folder.name)
                .font(titleFont)
                .foregroundStyle(palette.textPrimary)
                .lineLimit(2)
                .multilineTextAlignment(.leading)

            Text(
                folder.directSubfolderCount > 0
                    ? "\(folder.totalBooksCount) 本 · \(folder.directSubfolderCount) 個子資料夾"
                    : "\(folder.totalBooksCount) 本書"
            )
            .font(subtitleFont)
            .foregroundStyle(palette.textSecondary)
            .lineLimit(1)
        }
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
    }
}

private struct FolderListRowView: View {
    let folder: ShelfFolderEntry
    let repository: AppRepository
    let eInkMode: Bool
    let palette: ReadifyPalette
    let showMenuButton: Bool
    let onTap: () -> Void
    let onMoreTap: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            ZStack {
                palette.surfaceContainer
                FolderCoverCollageView(
                    previewBooks: folder.previewBooks,
                    repository: repository,
                    eInkMode: eInkMode,
                    palette: palette,
                    compact: true
                )
                .padding(3)
            }
            .frame(width: 50, height: 68)
            .clipShape(RoundedRectangle(cornerRadius: 6))
            .overlay(
                RoundedRectangle(cornerRadius: 6)
                    .strokeBorder(palette.border, lineWidth: palette.borderWidth)
            )

            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 5) {
                    Image(systemName: "folder.fill")
                        .font(.subheadline)
                        .foregroundStyle(eInkMode ? Color.black : palette.accentAmber)
                    Text(folder.name)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(palette.textPrimary)
                        .lineLimit(1)
                }

                let subText = folder.directSubfolderCount > 0
                    ? "資料夾 · 共 \(folder.totalBooksCount) 本 · \(folder.directSubfolderCount) 個子資料夾"
                    : "資料夾 · 共 \(folder.totalBooksCount) 本"
                Text(subText)
                    .font(.caption)
                    .foregroundStyle(palette.textSecondary)
                    .lineLimit(1)
            }

            Spacer(minLength: 4)

            if folder.allFinishedRead {
                Text("已讀")
                    .font(.caption2.weight(.bold))
                    .foregroundStyle(palette.onPrimaryContainer)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(palette.primaryContainer)
                    .clipShape(Capsule())
                    .overlay(
                        Capsule().strokeBorder(eInkMode ? Color.black : Color.clear, lineWidth: 1)
                    )
            }

            if showMenuButton {
                Button(action: onMoreTap) {
                    Image(systemName: "ellipsis")
                        .font(.body.weight(.medium))
                        .foregroundStyle(palette.textSecondary)
                        .frame(width: 40, height: 40)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(11)
        .background(palette.surface)
        .clipShape(RoundedRectangle(cornerRadius: 12))
        .overlay(
            RoundedRectangle(cornerRadius: 12)
                .strokeBorder(palette.border, lineWidth: palette.borderWidth)
        )
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
    }
}

private struct FolderCoverCollageView: View {
    let previewBooks: [BookItem]
    let repository: AppRepository
    let eInkMode: Bool
    let palette: ReadifyPalette
    let compact: Bool

    var body: some View {
        if previewBooks.isEmpty {
            ZStack {
                Color.clear
                Image(systemName: "folder.fill")
                    .font(.system(size: compact ? 22 : 38))
                    .foregroundStyle(eInkMode ? Color.black.opacity(0.5) : palette.accentAmber)
            }
        } else {
            let gap: CGFloat = compact ? 2 : 4.5
            let cellRadius: CGFloat = compact ? 2 : 4
            VStack(spacing: gap) {
                ForEach(0..<2, id: \.self) { row in
                    HStack(spacing: gap) {
                        ForEach(0..<2, id: \.self) { col in
                            let idx = row * 2 + col
                            GeometryReader { geo in
                                if idx < previewBooks.count {
                                    let b = previewBooks[idx]
                                    BookCoverArtworkView(
                                        title: b.title,
                                        author: b.author,
                                        coverURL: repository.resolveCoverFileURL(b),
                                        eInkMode: eInkMode,
                                        maxPixelSize: compact ? 140 : 240,
                                        showSpineCrease: false,
                                        compact: true
                                    )
                                    .frame(width: geo.size.width, height: geo.size.height)
                                    .clipped()
                                } else {
                                    palette.background.opacity(eInkMode ? 1.0 : 0.65)
                                }
                            }
                            .clipShape(RoundedRectangle(cornerRadius: cellRadius))
                            .overlay(
                                RoundedRectangle(cornerRadius: cellRadius)
                                    .strokeBorder(eInkMode ? Color.black.opacity(0.6) : palette.border.opacity(0.5), lineWidth: 0.6)
                            )
                        }
                    }
                }
            }
        }
    }
}

private struct BookGridCardView: View {
    let book: BookItem
    var subtitleOverride: String? = nil
    let coverURL: URL?
    let coverSize: ShelfCoverSize
    let eInkMode: Bool
    let palette: ReadifyPalette
    let isSelectionMode: Bool
    let isSelected: Bool
    let onTap: () -> Void
    let onMoreTap: () -> Void

    private var formatBadgeLabel: String {
        if book.contentType == .COMIC && [.EPUB, .MOBI, .AZW3].contains(book.format) {
            return "\(book.format.label)·漫"
        }
        return book.format.label
    }

    private var titleFont: Font {
        switch coverSize {
        case .COMPACT: return .caption.weight(.semibold)
        case .STANDARD, .MEDIUM: return .footnote.weight(.semibold)
        case .LARGE, .EXTRA_LARGE: return .subheadline.weight(.semibold)
        }
    }

    private var authorFont: Font {
        switch coverSize {
        case .LARGE, .EXTRA_LARGE: return .caption
        default: return .caption2
        }
    }

    var body: some View {
        let radius = coverSize.cornerRadius
        VStack(alignment: .leading, spacing: 6) {
            Color.clear
                .aspectRatio(0.70, contentMode: .fit)
                .overlay {
                    ZStack {
                        BookCoverArtworkView(
                            title: book.title,
                            author: book.author,
                            formatLabel: formatBadgeLabel,
                            coverURL: coverURL,
                            eInkMode: eInkMode,
                            maxPixelSize: coverSize.targetCoverPixelSize,
                            showSpineCrease: true,
                            compact: false
                        )

                        if isSelected && !eInkMode {
                            palette.controlTint.opacity(0.22)
                        }

                        // Top-left format badge
                        VStack {
                            HStack {
                                Text(formatBadgeLabel)
                                    .font(.system(size: coverSize == .EXTRA_LARGE ? 11 : 9.5, weight: .semibold))
                                    .foregroundStyle(eInkMode ? Color.black : Color.white)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(eInkMode ? Color.white : Color.black.opacity(0.68))
                                    .clipShape(RoundedRectangle(cornerRadius: 4))
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 4)
                                            .strokeBorder(eInkMode ? Color.black : Color.white.opacity(0.18), lineWidth: eInkMode ? 1 : 0.5)
                                    )
                                Spacer()
                            }
                            Spacer()
                        }
                        .padding(5)

                        // Bottom status badge + linear reading progress strip
                        VStack(spacing: 0) {
                            Spacer()
                            HStack {
                                Spacer()
                                ReadStatusBadgeView(book: book, eInkMode: eInkMode, palette: palette)
                            }
                            .padding(.bottom, book.isInProgress ? 3 : 0)

                            if book.isInProgress {
                                GeometryReader { barGeo in
                                    let ratio = CGFloat(min(1.0, max(0.04, book.readingProgress)))
                                    ZStack(alignment: .leading) {
                                        (eInkMode ? Color.white : Color.black.opacity(0.45))
                                        (eInkMode ? Color.black : Color(uiColor: UIColor(hex: 0x5EC4B8)))
                                            .frame(width: barGeo.size.width * ratio)
                                    }
                                    .overlay(alignment: .top) {
                                        if eInkMode {
                                            Rectangle().fill(Color.black).frame(height: 0.8)
                                        }
                                    }
                                }
                                .frame(height: 3.5)
                            }
                        }

                        // Top-right selection or scrimmed menu button (38×38pt hit area)
                        VStack {
                            HStack {
                                Spacer()
                                if isSelectionMode {
                                    Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                                        .font(.system(size: 21, weight: .semibold))
                                        .foregroundStyle(isSelected ? palette.controlTint : Color.gray)
                                        .padding(2)
                                        .background(isSelected ? palette.onControlTint : Color.white.opacity(0.95))
                                        .clipShape(Circle())
                                        .padding(5)
                                } else {
                                    Button(action: onMoreTap) {
                                        Image(systemName: "ellipsis")
                                            .font(.system(size: 13, weight: .bold))
                                            .foregroundStyle(eInkMode ? Color.black : Color.white)
                                            .frame(width: 28, height: 28)
                                            .background(eInkMode ? Color.white : Color.black.opacity(0.62))
                                            .clipShape(Circle())
                                            .overlay(
                                                Circle().strokeBorder(
                                                    eInkMode ? Color.black : Color.white.opacity(0.28),
                                                    lineWidth: eInkMode ? 1.2 : 0.7
                                                )
                                            )
                                            .frame(width: 38, height: 38)
                                            .contentShape(Rectangle())
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                            Spacer()
                        }
                    }
                }
                .clipShape(RoundedRectangle(cornerRadius: radius))
                .overlay(
                    RoundedRectangle(cornerRadius: radius)
                        .strokeBorder(borderColor, lineWidth: isSelected ? 2.5 : (eInkMode ? 1.25 : 0.8))
                )
                .shadow(color: eInkMode ? .clear : .black.opacity(0.10), radius: 6, y: 3)

            Text(book.title)
                .font(titleFont)
                .foregroundStyle(palette.textPrimary)
                .lineLimit(2)
                .multilineTextAlignment(.leading)

            Text(subtitleOverride ?? (book.author.isEmpty ? "未知作者" : book.author))
                .font(authorFont)
                .foregroundStyle(palette.textSecondary)
                .lineLimit(1)
        }
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
    }

    private var borderColor: Color {
        if isSelected { return palette.controlTint }
        return palette.border
    }
}

struct BookshelfPinchDetector: UIViewRepresentable {
    var isEnabled: Bool
    var onStepLarger: () -> Void
    var onStepSmaller: () -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(onStepLarger: onStepLarger, onStepSmaller: onStepSmaller)
    }

    func makeUIView(context: Context) -> PinchAttachmentView {
        let view = PinchAttachmentView()
        view.coordinator = context.coordinator
        view.isPinchEnabled = isEnabled
        return view
    }

    func updateUIView(_ uiView: PinchAttachmentView, context: Context) {
        context.coordinator.onStepLarger = onStepLarger
        context.coordinator.onStepSmaller = onStepSmaller
        uiView.isPinchEnabled = isEnabled
    }

    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        var onStepLarger: () -> Void
        var onStepSmaller: () -> Void
        private var anchorScale: CGFloat = 1.0

        init(onStepLarger: @escaping () -> Void, onStepSmaller: @escaping () -> Void) {
            self.onStepLarger = onStepLarger
            self.onStepSmaller = onStepSmaller
        }

        @objc func handlePinch(_ recognizer: UIPinchGestureRecognizer) {
            switch recognizer.state {
            case .began:
                anchorScale = max(0.1, recognizer.scale)
            case .changed:
                guard recognizer.numberOfTouches >= 2 else { return }
                let ratio = recognizer.scale / anchorScale
                if ratio >= 1.28 {
                    anchorScale = recognizer.scale
                    onStepLarger()
                } else if ratio <= 0.78 {
                    anchorScale = recognizer.scale
                    onStepSmaller()
                }
            default:
                anchorScale = 1.0
            }
        }

        func gestureRecognizer(
            _ gestureRecognizer: UIGestureRecognizer,
            shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer
        ) -> Bool {
            true
        }
    }
}

final class PinchAttachmentView: UIView {
    weak var coordinator: BookshelfPinchDetector.Coordinator?
    private weak var attachedView: UIView?
    private var pinchRecognizer: UIPinchGestureRecognizer?

    var isPinchEnabled: Bool = true {
        didSet {
            pinchRecognizer?.isEnabled = isPinchEnabled
        }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .clear
        isUserInteractionEnabled = false
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        detachRecognizer()
        guard let window, let coord = coordinator else { return }
        let pinch = UIPinchGestureRecognizer(target: coord, action: #selector(BookshelfPinchDetector.Coordinator.handlePinch(_:)))
        pinch.cancelsTouchesInView = false
        pinch.delaysTouchesBegan = false
        pinch.delaysTouchesEnded = false
        pinch.delegate = coord
        pinch.isEnabled = isPinchEnabled
        window.addGestureRecognizer(pinch)
        attachedView = window
        pinchRecognizer = pinch
    }

    override func willMove(toWindow newWindow: UIWindow?) {
        if newWindow == nil {
            detachRecognizer()
        }
        super.willMove(toWindow: newWindow)
    }

    private func detachRecognizer() {
        if let pinch = pinchRecognizer, let view = attachedView {
            view.removeGestureRecognizer(pinch)
        }
        pinchRecognizer = nil
        attachedView = nil
    }
}

private struct BookListRowView: View {
    let book: BookItem
    var showFolderBadge: Bool = false
    let coverURL: URL?
    let eInkMode: Bool
    let palette: ReadifyPalette
    let isSelectionMode: Bool
    let isSelected: Bool
    let onTap: () -> Void
    let onMoreTap: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            if isSelectionMode {
                Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                    .font(.title3)
                    .foregroundStyle(isSelected ? palette.primary : palette.textSecondary)
            }

            BookCoverArtworkView(
                title: book.title,
                author: book.author,
                formatLabel: book.format.label,
                coverURL: coverURL,
                eInkMode: eInkMode,
                maxPixelSize: 220,
                showSpineCrease: true,
                compact: true
            )
            .frame(width: 50, height: 70)
            .clipShape(RoundedRectangle(cornerRadius: 5))
            .overlay(
                RoundedRectangle(cornerRadius: 5)
                    .strokeBorder(palette.border, lineWidth: eInkMode ? 1.0 : 0.6)
            )

            VStack(alignment: .leading, spacing: 5) {
                Text(book.title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(palette.textPrimary)
                    .lineLimit(1)

                let folderPrefix = (showFolderBadge && !book.folderPath.isEmpty) ? "📁 \(book.folderPath) · " : ""
                let tagsSuffix = book.tags.isEmpty ? "" : " · " + book.tags.map { "#\($0)" }.joined(separator: " ")
                Text("\(folderPrefix)\(book.author.isEmpty ? "未知作者" : book.author) · \(book.format.label)\(tagsSuffix)")
                    .font(.caption)
                    .foregroundStyle(palette.textSecondary)
                    .lineLimit(1)

                if book.isInProgress {
                    GeometryReader { geo in
                        let ratio = CGFloat(min(1.0, max(0.03, book.readingProgress)))
                        ZStack(alignment: .leading) {
                            Capsule().fill(palette.surfaceContainer)
                            Capsule().fill(palette.controlTint)
                                .frame(width: geo.size.width * ratio)
                        }
                        .overlay {
                            if eInkMode {
                                Capsule().strokeBorder(Color.black, lineWidth: 0.7)
                            }
                        }
                    }
                    .frame(maxWidth: 140)
                    .frame(height: 4)
                }
            }

            Spacer(minLength: 4)

            if book.isMarkedOrFinishedRead {
                Text("已讀")
                    .font(.caption2.weight(.bold))
                    .foregroundStyle(palette.onPrimaryContainer)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(palette.primaryContainer)
                    .clipShape(Capsule())
                    .overlay(
                        Capsule().strokeBorder(eInkMode ? Color.black : Color.clear, lineWidth: 1)
                    )
            } else if book.isInProgress {
                Text("\(book.displayProgressPercent)%")
                    .font(.caption2.monospacedDigit().weight(.semibold))
                    .foregroundStyle(palette.textPrimary)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(palette.surfaceContainer)
                    .clipShape(Capsule())
                    .overlay(
                        Capsule().strokeBorder(palette.border, lineWidth: eInkMode ? 1 : 0.6)
                    )
            }

            if !isSelectionMode {
                Button(action: onMoreTap) {
                    Image(systemName: "ellipsis")
                        .font(.body.weight(.medium))
                        .foregroundStyle(palette.textSecondary)
                        .frame(width: 40, height: 40)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(11)
        .background(
            isSelected
                ? (eInkMode ? palette.surfaceContainer : palette.primaryContainer.opacity(0.55))
                : palette.surface
        )
        .clipShape(RoundedRectangle(cornerRadius: 12))
        .overlay(
            RoundedRectangle(cornerRadius: 12)
                .strokeBorder(
                    isSelected ? palette.controlTint : palette.border,
                    lineWidth: isSelected ? 2 : palette.borderWidth
                )
        )
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
    }
}

private struct ReadStatusBadgeView: View {
    let book: BookItem
    let eInkMode: Bool
    let palette: ReadifyPalette

    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    var body: some View {
        if book.isMarkedOrFinishedRead {
            HStack(spacing: 2) {
                Image(systemName: "checkmark.circle.fill")
                    .font(.system(size: 10))
                Text("已讀")
                    .font(.system(size: 10, weight: .bold))
            }
            .foregroundStyle(palette.onControlTint)
            .padding(.horizontal, 6)
            .padding(.vertical, 2.5)
            .background(eInkMode ? Color.black : palette.controlTint.opacity(reduceTransparency ? 1.0 : 0.95))
            .clipShape(RoundedRectangle(cornerRadius: 5))
            .padding(5)
        } else if book.isInProgress {
            Text("\(book.displayProgressPercent)%")
                .font(.system(size: 10, weight: .semibold, design: .rounded).monospacedDigit())
                .foregroundStyle(eInkMode ? Color.black : Color.white)
                .padding(.horizontal, 6)
                .padding(.vertical, 2)
                .background(eInkMode ? Color.white : Color.black.opacity(0.74))
                .clipShape(RoundedRectangle(cornerRadius: 5))
                .overlay(
                    RoundedRectangle(cornerRadius: 5)
                        .strokeBorder(eInkMode ? Color.black : Color.white.opacity(0.16), lineWidth: eInkMode ? 1 : 0.5)
                )
                .padding(5)
        }
    }
}

// MARK: - Dialog Sheets (E-Ink & ReadifyTheme Harmonized)

private struct CreateFolderSheet: View {
    let parentFolderPath: String
    let eInkMode: Bool
    let onCreate: (String) -> Void

    @State private var folderNameInput = ""
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    private var sanitizedSegment: String {
        FolderPaths.sanitizeSegmentName(folderNameInput)
    }

    var body: some View {
        let p = ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
        NavigationStack {
            Form {
                Section(parentFolderPath.isEmpty ? "建立於：書架根目錄" : "建立於：📁 \(parentFolderPath)") {
                    TextField("例如：漫畫收藏、第一部", text: $folderNameInput)
                }
            }
            .scrollContentBackground(.hidden)
            .background(p.background.ignoresSafeArea())
            .navigationTitle(parentFolderPath.isEmpty ? "建立新資料夾" : "新增子資料夾")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("建立") {
                        let full = FolderPaths.joinSegment(parentFolderPath, sanitizedSegment)
                        if !full.isEmpty {
                            onCreate(full)
                        }
                        dismiss()
                    }
                    .fontWeight(.semibold)
                    .disabled(sanitizedSegment.isEmpty)
                }
            }
        }
        .presentationDetents([.medium])
        .presentationDragIndicator(.visible)
    }
}

private struct RenameFolderSheet: View {
    let folderPath: String
    let eInkMode: Bool
    let onSave: (String) -> Void

    @State private var newNameInput = ""
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    private var sanitizedSegment: String {
        FolderPaths.sanitizeSegmentName(newNameInput)
    }

    var body: some View {
        let p = ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
        NavigationStack {
            Form {
                Section("新資料夾名稱") {
                    TextField("輸入名稱", text: $newNameInput)
                }
            }
            .scrollContentBackground(.hidden)
            .background(p.background.ignoresSafeArea())
            .navigationTitle("重新命名資料夾")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("儲存") {
                        onSave(sanitizedSegment)
                        dismiss()
                    }
                    .fontWeight(.semibold)
                    .disabled(sanitizedSegment.isEmpty)
                }
            }
            .onAppear {
                newNameInput = FolderPaths.nameOf(folderPath)
            }
        }
        .presentationDetents([.medium])
        .presentationDragIndicator(.visible)
    }
}

private struct FolderManageSheet: View {
    let folderPath: String
    let booksInsideCount: Int
    let subfolderCount: Int
    let eInkMode: Bool
    let onAddSubfolder: () -> Void
    let onRename: () -> Void
    let onMoveFolder: () -> Void
    let onDissolve: () -> Void
    let onHardDelete: () -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let p = ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
        NavigationStack {
            Form {
                Section {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("📁 \(FolderPaths.nameOf(folderPath))")
                            .font(.headline)
                            .foregroundStyle(p.textPrimary)
                        Text("完整路徑：\(folderPath)")
                            .font(.caption)
                            .foregroundStyle(p.textSecondary)
                        Text(
                            subfolderCount > 0
                                ? "包含 \(booksInsideCount) 本書籍 · \(subfolderCount) 個子資料夾"
                                : "包含 \(booksInsideCount) 本書籍"
                        )
                        .font(.caption)
                        .foregroundStyle(p.textSecondary)
                    }
                }

                Section("資料夾操作") {
                    Button {
                        dismiss()
                        onAddSubfolder()
                    } label: {
                        Label("在此新增子資料夾", systemImage: "folder.badge.plus")
                    }

                    Button {
                        dismiss()
                        onRename()
                    } label: {
                        Label("重新命名資料夾", systemImage: "pencil")
                    }

                    Button {
                        dismiss()
                        onMoveFolder()
                    } label: {
                        Label("移動資料夾位置…", systemImage: "folder")
                    }
                }

                Section {
                    Button {
                        dismiss()
                        onDissolve()
                    } label: {
                        Label("解散資料夾（保留書籍移至上一層）", systemImage: "arrow.up.doc")
                    }

                    Button(role: .destructive) {
                        dismiss()
                        onHardDelete()
                    } label: {
                        Label("刪除資料夾與內部所有書籍", systemImage: "trash")
                    }
                }
            }
            .scrollContentBackground(.hidden)
            .background(p.background.ignoresSafeArea())
            .navigationTitle("管理資料夾")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("關閉") { dismiss() }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}

private struct FolderDestinationPickerSheet: View {
    let title: String
    let allFolderPaths: [String]
    let initialSelectedPath: String
    let excludedSubtreePrefix: String?
    let eInkMode: Bool
    let onCreateFolder: (String) -> Void
    let onConfirmDestination: (String) -> Void

    @State private var selectedDest: String = ""
    @State private var createdLocally: [String] = []
    @State private var newChildName: String = ""
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    private var allowedFolders: [String] {
        let merged = Array(Set(allFolderPaths + createdLocally)).sorted(by: NaturalSort.lessThan)
        guard let excluded = excludedSubtreePrefix, !excluded.isEmpty else {
            return merged
        }
        return merged.filter { !FolderPaths.isInsideOrEqual($0, excluded) }
    }

    private var cleanNewChild: String {
        FolderPaths.sanitizeSegmentName(newChildName)
    }

    var body: some View {
        let p = ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
        NavigationStack {
            Form {
                Section(selectedDest.isEmpty ? "目前選取：書架根目錄" : "目前選取：📁 \(selectedDest)") {
                    Button {
                        selectedDest = ""
                    } label: {
                        HStack {
                            Image(systemName: "books.vertical.fill")
                                .foregroundStyle(selectedDest.isEmpty ? p.primary : p.textSecondary)
                            Text("書架根目錄（外層書架）")
                                .foregroundStyle(p.textPrimary)
                                .fontWeight(selectedDest.isEmpty ? .semibold : .regular)
                            Spacer()
                            if selectedDest.isEmpty {
                                Image(systemName: "checkmark")
                                    .foregroundStyle(p.primary)
                            }
                        }
                    }

                    ForEach(allowedFolders, id: \.self) { path in
                        let isPicked = selectedDest == path
                        let depth = FolderPaths.depthOf(path)
                        Button {
                            selectedDest = path
                        } label: {
                            HStack(spacing: 6) {
                                if depth > 1 {
                                    Color.clear.frame(width: CGFloat(depth - 1) * 14, height: 1)
                                    Image(systemName: "arrow.turn.down.right")
                                        .font(.caption2)
                                        .foregroundStyle(p.textSecondary)
                                }
                                Image(systemName: "folder.fill")
                                    .foregroundStyle(isPicked ? p.primary : p.accentAmber)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(FolderPaths.nameOf(path))
                                        .foregroundStyle(p.textPrimary)
                                        .fontWeight(isPicked ? .semibold : .regular)
                                    if depth > 1 {
                                        Text(path)
                                            .font(.caption2)
                                            .foregroundStyle(p.textSecondary)
                                    }
                                }
                                Spacer()
                                if isPicked {
                                    Image(systemName: "checkmark")
                                        .foregroundStyle(p.primary)
                                }
                            }
                        }
                    }
                }

                Section(selectedDest.isEmpty ? "在根目錄新增資料夾" : "在「\(FolderPaths.nameOf(selectedDest))」下新增子資料夾") {
                    HStack {
                        TextField("輸入新資料夾名稱", text: $newChildName)
                        Button("新增") {
                            let created = FolderPaths.joinSegment(selectedDest, cleanNewChild)
                            if !created.isEmpty {
                                onCreateFolder(created)
                                createdLocally.append(contentsOf: FolderPaths.ancestorsAndSelf(created))
                                selectedDest = created
                                newChildName = ""
                            }
                        }
                        .disabled(cleanNewChild.isEmpty)
                    }
                }
            }
            .scrollContentBackground(.hidden)
            .background(p.background.ignoresSafeArea())
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("移至此處") {
                        let finalDest: String
                        if !cleanNewChild.isEmpty {
                            let created = FolderPaths.joinSegment(selectedDest, cleanNewChild)
                            onCreateFolder(created)
                            finalDest = created
                        } else {
                            finalDest = selectedDest
                        }
                        onConfirmDestination(finalDest)
                        dismiss()
                    }
                    .fontWeight(.semibold)
                }
            }
            .onAppear {
                let norm = FolderPaths.normalize(initialSelectedPath)
                selectedDest = allowedFolders.contains(norm) ? norm : ""
            }
        }
        .showsSaveNotice(eInkMode: eInkMode)
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}

private struct BatchTagEditorSheet: View {
    let selectedCount: Int
    let allAvailableTags: [String]
    let eInkMode: Bool
    let onAddTags: ([String]) -> Void
    let onRemoveTags: ([String]) -> Void

    @State private var newTagInput = ""
    @State private var pickedTags: Set<String> = []
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    private var combinedTags: [String] {
        let typed = newTagInput
            .components(separatedBy: CharacterSet(charactersIn: ",，、;；"))
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "#", with: "") }
            .filter { !$0.isEmpty && $0 != "未分類" }
        return Array(pickedTags.union(typed))
    }

    var body: some View {
        let p = ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
        NavigationStack {
            Form {
                Section("輸入新標籤（多個可用逗號分隔）") {
                    TextField("例如：科幻, 最愛", text: $newTagInput)
                }

                if !allAvailableTags.isEmpty {
                    Section("點選現有標籤（可複選）") {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(allAvailableTags, id: \.self) { tag in
                                    let active = pickedTags.contains(tag)
                                    SelectableChip(label: "#\(tag)", selected: active, eInkMode: eInkMode, palette: p) {
                                        if active { pickedTags.remove(tag) }
                                        else { pickedTags.insert(tag) }
                                    }
                                }
                            }
                            .padding(.vertical, 4)
                        }
                    }
                }

                Section {
                    Button {
                        onAddTags(combinedTags)
                        dismiss()
                    } label: {
                        Text("加入標籤至選取書籍")
                            .frame(maxWidth: .infinity, alignment: .center)
                            .fontWeight(.semibold)
                    }
                    .disabled(combinedTags.isEmpty)

                    Button(role: .destructive) {
                        onRemoveTags(combinedTags)
                        dismiss()
                    } label: {
                        Text("從選取書籍移除這些標籤")
                            .frame(maxWidth: .infinity, alignment: .center)
                    }
                    .disabled(combinedTags.isEmpty)
                }
            }
            .scrollContentBackground(.hidden)
            .background(p.background.ignoresSafeArea())
            .navigationTitle("批次標籤（\(selectedCount) 本）")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}

private struct SingleBookManageSheet: View {
    let book: BookItem
    let allAvailableTags: [String]
    let allFolderPaths: [String]
    let eInkMode: Bool
    let onCreateFolder: (String) -> Void
    let onMoveToFolder: (String) -> Void
    let onSetReadStatus: (Bool) -> Void
    let onUpdateTags: ([String]) -> Void
    let onUpdateContentType: (BookContentType) -> Void
    let onDeleteBook: () -> Void

    @State private var currentTags: [String] = []
    @State private var currentFolder: String = ""
    @State private var showFolderPicker = false
    @State private var tagInput: String = ""
    @State private var isReadState: Bool = false
    @State private var isComicMode: Bool = false
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    private func appendTypedTags() {
        let added = tagInput
            .components(separatedBy: CharacterSet(charactersIn: ",，、;；"))
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "#", with: "") }
            .filter { !$0.isEmpty && $0 != "未分類" }
        for t in added where !currentTags.contains(t) {
            currentTags.append(t)
        }
        tagInput = ""
    }

    var body: some View {
        let p = ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
        NavigationStack {
            Form {
                Section {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(book.title)
                            .font(.headline)
                            .foregroundStyle(p.textPrimary)
                        Text("作者：\(book.author.isEmpty ? "未知作者" : book.author) · \(book.format.label)")
                            .font(.caption)
                            .foregroundStyle(p.textSecondary)
                    }
                    HStack(spacing: 10) {
                        Button {
                            isReadState = true
                            onSetReadStatus(true)
                        } label: {
                            Label("標記已讀", systemImage: isReadState ? "checkmark.circle.fill" : "circle")
                                .foregroundStyle(isReadState ? p.onControlTint : Color.white)
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(isReadState ? p.controlTint : Color.gray)

                        Button {
                            isReadState = false
                            onSetReadStatus(false)
                        } label: {
                            Label("重設未讀", systemImage: !isReadState && book.isUnread ? "checkmark.circle.fill" : "arrow.counterclockwise")
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.bordered)
                    }
                }

                Section("所在資料夾") {
                    HStack {
                        Label(
                            currentFolder.isEmpty ? "書架根目錄（未歸檔）" : currentFolder,
                            systemImage: currentFolder.isEmpty ? "books.vertical" : "folder.fill"
                        )
                        .font(.subheadline)
                        Spacer()
                        Button("移動…") {
                            showFolderPicker = true
                        }
                        .buttonStyle(.bordered)
                    }
                }

                Section("標籤分類（可設定多個 Tag）") {
                    if currentTags.isEmpty {
                        Text("目前無標籤")
                            .font(.footnote)
                            .foregroundStyle(p.textSecondary)
                    } else {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 6) {
                                ForEach(currentTags, id: \.self) { tag in
                                    Button {
                                        currentTags.removeAll { $0 == tag }
                                    } label: {
                                        HStack(spacing: 4) {
                                            Text("#\(tag)")
                                            Image(systemName: "xmark.circle.fill")
                                        }
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(p.onPrimaryContainer)
                                        .padding(.horizontal, 10)
                                        .padding(.vertical, 5)
                                        .background(p.primaryContainer)
                                        .clipShape(Capsule())
                                        .overlay(
                                            Capsule().strokeBorder(eInkMode ? Color.black : Color.clear, lineWidth: 1)
                                        )
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                    }

                    HStack {
                        TextField("新增標籤（例：推理, 收藏）", text: $tagInput)
                        Button("加入") {
                            appendTypedTags()
                        }
                        .disabled(tagInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }

                    let suggested = allAvailableTags.filter { !currentTags.contains($0) }
                    if !suggested.isEmpty {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 6) {
                                ForEach(suggested, id: \.self) { tag in
                                    SelectableChip(label: "+#\(tag)", selected: false, eInkMode: eInkMode, palette: p) {
                                        if !currentTags.contains(tag) {
                                            currentTags.append(tag)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if [.EPUB, .MOBI, .AZW3].contains(book.format) {
                    Section("閱讀模式") {
                        Toggle("以漫畫圖片模式閱讀", isOn: $isComicMode)
                            .tint(p.controlTint)
                            .onChange(of: isComicMode) { val in
                                onUpdateContentType(val ? .COMIC : .TEXT)
                            }
                    }
                }

                Section {
                    Button(role: .destructive) {
                        onDeleteBook()
                        dismiss()
                    } label: {
                        Label("刪除此書", systemImage: "trash")
                    }
                }
            }
            .scrollContentBackground(.hidden)
            .background(p.background.ignoresSafeArea())
            .scrollDismissesKeyboard(.interactively)
            .navigationTitle("書籍管理")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("儲存") {
                        appendTypedTags()
                        onUpdateTags(currentTags)
                        dismiss()
                    }
                    .fontWeight(.semibold)
                }
            }
            .sheet(isPresented: $showFolderPicker) {
                FolderDestinationPickerSheet(
                    title: "移動書籍至資料夾",
                    allFolderPaths: allFolderPaths,
                    initialSelectedPath: currentFolder,
                    excludedSubtreePrefix: nil,
                    eInkMode: eInkMode,
                    onCreateFolder: onCreateFolder,
                    onConfirmDestination: { dest in
                        currentFolder = dest
                        onMoveToFolder(dest)
                    }
                )
            }
            .onAppear {
                currentTags = book.tags
                currentFolder = book.folderPath
                isReadState = book.isMarkedOrFinishedRead
                isComicMode = (book.contentType == .COMIC)
            }
        }
        .showsSaveNotice(eInkMode: eInkMode)
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}
