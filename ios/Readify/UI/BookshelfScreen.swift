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
    let onOpenCloudSync: () -> Void
    let onOpenExtensions: () -> Void

    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    @State private var isGridView = true
    @State private var selectedStatus: ReadStatusFilter = .ALL
    @State private var selectedTags: Set<String> = []
    @State private var isSearchActive = false
    @State private var searchQuery = ""

    @State private var editingBook: BookItem?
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

        return filtered.sorted { a, b in
            let aRead = a.isMarkedOrFinishedRead
            let bRead = b.isMarkedOrFinishedRead
            if aRead != bRead {
                return !aRead
            }

            let cmp: Int = {
                switch sortField {
                case .ADDED_TIME:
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

    private var bgColor: Color {
        eInkMode ? .white : Color(uiColor: .systemBackground)
    }

    private var fgColor: Color {
        eInkMode ? .black : .primary
    }

    var body: some View {
        ZStack(alignment: .bottomTrailing) {
            bgColor.ignoresSafeArea()

            VStack(spacing: 6) {
                bookshelfHeaderBar

                if isSearchActive && !isSelectionMode {
                    HStack(spacing: 8) {
                        Image(systemName: "magnifyingglass")
                            .foregroundStyle(.secondary)
                        TextField(
                            normalizedCurrentFolder.isEmpty
                                ? "搜尋書名、作者或資料夾…"
                                : "在「\(FolderPaths.nameOf(normalizedCurrentFolder))」及子資料夾搜尋…",
                            text: $searchQuery
                        )
                        .textFieldStyle(.plain)
                        Button {
                            if !searchQuery.isEmpty {
                                searchQuery = ""
                            } else {
                                isSearchActive = false
                            }
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(Color(uiColor: .secondarySystemFill))
                    .clipShape(RoundedRectangle(cornerRadius: 10))
                    .padding(.horizontal, 14)
                    .padding(.top, 4)
                }

                if let msg = importStatusMessage {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text(msg)
                                .font(.footnote)
                                .foregroundStyle(fgColor)
                            Spacer()
                            if !isImporting {
                                Button(action: onDismissStatus) {
                                    Image(systemName: "xmark")
                                        .font(.caption.weight(.bold))
                                        .foregroundStyle(fgColor)
                                }
                            }
                        }
                        if isImporting {
                            ProgressView()
                                .progressViewStyle(.linear)
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(eInkMode ? Color(white: 0.93) : Color.accentColor.opacity(0.12))
                    .clipShape(RoundedRectangle(cornerRadius: 8))
                    .padding(.horizontal, 14)
                }

                // Breadcrumb Bar when inside a folder
                if !normalizedCurrentFolder.isEmpty {
                    folderBreadcrumbBar
                }

                // Row 1: Reading Status Filter + Quick New Folder
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(ReadStatusFilter.allCases) { status in
                            SelectableChip(
                                label: status.label,
                                selected: selectedStatus == status,
                                eInkMode: eInkMode
                            ) {
                                selectedStatus = status
                            }
                        }

                        if !isSelectionMode && normalizedCurrentFolder.isEmpty {
                            Button {
                                createFolderTarget = FolderPathSheetItem(path: "")
                            } label: {
                                HStack(spacing: 4) {
                                    Image(systemName: "folder.badge.plus")
                                    Text("新資料夾")
                                }
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(fgColor)
                                .padding(.horizontal, 11)
                                .padding(.vertical, 6)
                                .background(eInkMode ? Color.white : Color(uiColor: .tertiarySystemFill))
                                .clipShape(Capsule())
                                .overlay {
                                    if eInkMode {
                                        Capsule().strokeBorder(Color.black, lineWidth: 1)
                                    }
                                }
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 2)
                }

                // Row 2: Multi-Tag Filter
                if !allAvailableTags.isEmpty {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 6) {
                            Image(systemName: "tag")
                                .font(.caption)
                                .foregroundStyle(fgColor.opacity(0.6))
                            if !selectedTags.isEmpty {
                                Button {
                                    selectedTags.removeAll()
                                } label: {
                                    HStack(spacing: 4) {
                                        Image(systemName: "xmark")
                                        Text("清除標籤 (\(selectedTags.count))")
                                    }
                                    .font(.caption)
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 5)
                                    .background(Color(uiColor: .tertiarySystemFill))
                                    .clipShape(Capsule())
                                }
                                .buttonStyle(.plain)
                            }
                            ForEach(allAvailableTags, id: \.self) { tag in
                                let active = selectedTags.contains(tag)
                                SelectableChip(
                                    label: "#\(tag)",
                                    selected: active,
                                    eInkMode: eInkMode
                                ) {
                                    if active { selectedTags.remove(tag) }
                                    else { selectedTags.insert(tag) }
                                }
                            }
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 2)
                    }
                }

                // Main Content (Folders + Books)
                if visibleFolders.isEmpty && visibleBooks.isEmpty {
                    Spacer()
                    emptyShelfView
                    Spacer()
                } else if isGridView {
                    ZStack(alignment: .top) {
                        ScrollView {
                            LazyVGrid(
                                columns: [GridItem(.adaptive(minimum: coverSize.minWidth), spacing: coverSize.gridSpacing)],
                                spacing: coverSize.gridSpacing + 2
                            ) {
                                ForEach(visibleFolders) { folder in
                                    FolderGridCardView(
                                        folder: folder,
                                        repository: repository,
                                        coverSize: coverSize,
                                        eInkMode: eInkMode,
                                        showMenuButton: !isSelectionMode,
                                        onTap: {
                                            guard !isSelectionMode else { return }
                                            if !trimmedQuery.isEmpty {
                                                searchQuery = ""
                                                isSearchActive = false
                                            }
                                            onCurrentFolderChange(folder.path)
                                        },
                                        onLongPress: {
                                            guard !isSelectionMode else { return }
                                            managingFolderItem = FolderPathSheetItem(path: folder.path)
                                        },
                                        onMoreTap: {
                                            managingFolderItem = FolderPathSheetItem(path: folder.path)
                                        }
                                    )
                                }

                                ForEach(visibleBooks) { book in
                                    let selected = selectedBookIds.contains(book.id)
                                    let folderHint: String? = (!trimmedQuery.isEmpty && book.folderPath != normalizedCurrentFolder && !book.folderPath.isEmpty)
                                        ? "📁 \(book.folderPath) · \(book.author.isEmpty ? "未知作者" : book.author)"
                                        : nil
                                    BookGridCardView(
                                        book: book,
                                        subtitleOverride: folderHint,
                                        coverURL: repository.resolveCoverFileURL(book),
                                        coverSize: coverSize,
                                        eInkMode: eInkMode,
                                        isSelectionMode: isSelectionMode,
                                        isSelected: selected,
                                        onTap: {
                                            if isSelectionMode { toggleSelection(book.id) }
                                            else { onOpenBook(book) }
                                        },
                                        onLongPress: {
                                            if !isSelectionMode {
                                                isSelectionMode = true
                                                selectedBookIds = [book.id]
                                            } else {
                                                toggleSelection(book.id)
                                            }
                                        },
                                        onMoreTap: { editingBook = book }
                                    )
                                }
                            }
                            .padding(.horizontal, 14)
                            .padding(.top, 6)
                            .padding(.bottom, 96)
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
                            ToastBannerView(message: toast)
                                .padding(.top, 10)
                                .transition(.opacity)
                        }
                    }
                } else {
                    ScrollView {
                        LazyVStack(spacing: 10) {
                            ForEach(visibleFolders) { folder in
                                FolderListRowView(
                                    folder: folder,
                                    repository: repository,
                                    eInkMode: eInkMode,
                                    showMenuButton: !isSelectionMode,
                                    onTap: {
                                        guard !isSelectionMode else { return }
                                        if !trimmedQuery.isEmpty {
                                            searchQuery = ""
                                            isSearchActive = false
                                        }
                                        onCurrentFolderChange(folder.path)
                                    },
                                    onLongPress: {
                                        guard !isSelectionMode else { return }
                                        managingFolderItem = FolderPathSheetItem(path: folder.path)
                                    },
                                    onMoreTap: {
                                        managingFolderItem = FolderPathSheetItem(path: folder.path)
                                    }
                                )
                            }

                            ForEach(visibleBooks) { book in
                                let selected = selectedBookIds.contains(book.id)
                                BookListRowView(
                                    book: book,
                                    showFolderBadge: !trimmedQuery.isEmpty && book.folderPath != normalizedCurrentFolder,
                                    coverURL: repository.resolveCoverFileURL(book),
                                    eInkMode: eInkMode,
                                    isSelectionMode: isSelectionMode,
                                    isSelected: selected,
                                    onTap: {
                                        if isSelectionMode { toggleSelection(book.id) }
                                        else { onOpenBook(book) }
                                    },
                                    onLongPress: {
                                        if !isSelectionMode {
                                            isSelectionMode = true
                                            selectedBookIds = [book.id]
                                        } else {
                                            toggleSelection(book.id)
                                        }
                                    },
                                    onMoreTap: { editingBook = book }
                                )
                            }
                        }
                        .padding(.horizontal, 14)
                        .padding(.top, 6)
                        .padding(.bottom, 96)
                    }
                }
            }

            // Floating Import / Folder Button
            if !isSelectionMode {
                Button {
                    if !isImporting { showImportSheet = true }
                } label: {
                    HStack(spacing: 8) {
                        if isImporting {
                            ProgressView()
                                .tint(.white)
                        } else {
                            Image(systemName: "plus")
                                .font(.headline)
                        }
                        Text(isImporting ? "匯入中…" : "匯入 / 新增")
                            .font(.subheadline.weight(.semibold))
                    }
                    .foregroundStyle(.white)
                    .padding(.horizontal, 18)
                    .padding(.vertical, 13)
                    .background(eInkMode ? Color.black : Color.accentColor)
                    .clipShape(Capsule())
                    .shadow(color: eInkMode ? .clear : .black.opacity(0.22), radius: 6, y: 3)
                }
                .padding(.trailing, 18)
                .padding(.bottom, 18)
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
                    let stepUp = FolderPaths.isInsideOrEqual(normalizedCurrentFolder, folderPath)
                        ? FolderPaths.parentOf(folderPath)
                        : nil
                    onDeleteFolder(folderPath, false)
                    if let stepUp {
                        onCurrentFolderChange(stepUp)
                    }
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
    }

    private var folderBreadcrumbBar: some View {
        let breadcrumbs = FolderPaths.ancestorsAndSelf(normalizedCurrentFolder)
        return ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 6) {
                Button {
                    onCurrentFolderChange(FolderPaths.parentOf(normalizedCurrentFolder))
                } label: {
                    HStack(spacing: 4) {
                        Image(systemName: "arrow.up")
                        Text("上一層")
                    }
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(fgColor)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(eInkMode ? Color.white : Color(uiColor: .tertiarySystemFill))
                    .clipShape(Capsule())
                    .overlay {
                        if eInkMode {
                            Capsule().strokeBorder(Color.black, lineWidth: 1)
                        }
                    }
                }
                .buttonStyle(.plain)

                SelectableChip(label: "🏠 書架", selected: false, eInkMode: eInkMode) {
                    onCurrentFolderChange("")
                }

                ForEach(breadcrumbs, id: \.self) { ancPath in
                    let isCurrent = ancPath == normalizedCurrentFolder
                    HStack(spacing: 4) {
                        Image(systemName: "chevron.right")
                            .font(.caption2)
                            .foregroundStyle(fgColor.opacity(0.45))
                        SelectableChip(
                            label: "📁 \(FolderPaths.nameOf(ancPath))",
                            selected: isCurrent,
                            eInkMode: eInkMode
                        ) {
                            if !isCurrent {
                                onCurrentFolderChange(ancPath)
                            }
                        }
                    }
                }

                if !isSelectionMode {
                    Button {
                        createFolderTarget = FolderPathSheetItem(path: normalizedCurrentFolder)
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: "folder.badge.plus")
                            Text("新增子資料夾")
                        }
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(fgColor)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(eInkMode ? Color.white : Color(uiColor: .tertiarySystemFill))
                        .clipShape(Capsule())
                        .overlay {
                            if eInkMode {
                                Capsule().strokeBorder(Color.black, lineWidth: 1)
                            }
                        }
                    }
                    .buttonStyle(.plain)

                    Button {
                        managingFolderItem = FolderPathSheetItem(path: normalizedCurrentFolder)
                    } label: {
                        Image(systemName: "ellipsis.circle")
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundStyle(fgColor)
                            .padding(.horizontal, 4)
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 2)
        }
    }

    @ViewBuilder
    private var bookshelfHeaderBar: some View {
        if isSelectionMode {
            HStack(spacing: 10) {
                Button(action: exitSelectionMode) {
                    Image(systemName: "xmark")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(fgColor)
                        .frame(width: 36, height: 36)
                        .background(
                            eInkMode
                                ? Color.white
                                : Color(uiColor: .tertiarySystemFill)
                        )
                        .clipShape(Circle())
                        .overlay {
                            if eInkMode {
                                Circle().strokeBorder(Color.black, lineWidth: 1)
                            }
                        }
                }

                Text("已選取 \(selectedBookIds.count) 本")
                    .font(.headline.weight(.bold))
                    .foregroundStyle(fgColor)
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
                        .foregroundStyle(fgColor)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 7)
                        .background(
                            eInkMode
                                ? Color.white
                                : Color(uiColor: .tertiarySystemFill)
                        )
                        .clipShape(Capsule())
                        .overlay {
                            if eInkMode {
                                Capsule().strokeBorder(Color.black, lineWidth: 1)
                            }
                        }
                }
            }
            .padding(.horizontal, 14)
            .padding(.top, 6)
            .padding(.bottom, 4)
        } else {
            let countText: String = {
                if !normalizedCurrentFolder.isEmpty {
                    return "📁 \(FolderPaths.nameOf(normalizedCurrentFolder)) · \(visibleBooks.count) 本"
                }
                return filteredBooksAllLevels.count != books.count
                    ? "\(filteredBooksAllLevels.count)/\(books.count) 本"
                    : "\(books.count) 本"
            }()
            let arrow = sortAscending ? "↑" : "↓"
            let btnW: CGFloat = horizontalSizeClass == .regular ? 36 : 28
            let btnH: CGFloat = 35
            let iconPt: CGFloat = horizontalSizeClass == .regular ? 16 : 14

            HStack(alignment: .center, spacing: 6) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Readify 書架")
                        .font(.title3.weight(.bold))
                        .foregroundStyle(fgColor)
                        .lineLimit(1)
                        .minimumScaleFactor(0.85)
                        .fixedSize(horizontal: true, vertical: false)

                    let themeSuffix: String = {
                        if eInkMode { return " · 電子紙" }
                        if appThemeMode != .SYSTEM { return " · \(appThemeMode.label)" }
                        return ""
                    }()
                    Text("\(countText) · \(sortField.label)\(arrow)\(themeSuffix)")
                        .font(.caption)
                        .foregroundStyle(fgColor.opacity(0.65))
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)
                }
                .layoutPriority(1)

                Spacer(minLength: 4)

                HStack(spacing: horizontalSizeClass == .regular ? 3 : 0) {
                    Button {
                        if isSearchActive {
                            isSearchActive = false
                            searchQuery = ""
                        } else {
                            isSearchActive = true
                        }
                    } label: {
                        Image(systemName: isSearchActive ? "magnifyingglass.circle.fill" : "magnifyingglass")
                            .font(.system(size: iconPt, weight: .medium))
                            .foregroundStyle(fgColor)
                            .frame(width: btnW, height: btnH)
                    }

                    Menu {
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
                        Divider()
                        Button {
                            onSortChange(sortField, true)
                        } label: {
                            if sortAscending {
                                Label("升序（↑）", systemImage: "checkmark")
                            } else {
                                Text("升序（↑）")
                            }
                        }
                        Button {
                            onSortChange(sortField, false)
                        } label: {
                            if !sortAscending {
                                Label("降序（↓）", systemImage: "checkmark")
                            } else {
                                Text("降序（↓）")
                            }
                        }
                    } label: {
                        Image(systemName: "arrow.up.arrow.down")
                            .font(.system(size: iconPt, weight: .medium))
                            .foregroundStyle(fgColor)
                            .frame(width: btnW, height: btnH)
                    }

                    if !books.isEmpty {
                        Button {
                            isSelectionMode = true
                            selectedBookIds = []
                        } label: {
                            Image(systemName: "checkmark.circle")
                                .font(.system(size: iconPt, weight: .medium))
                                .foregroundStyle(fgColor)
                                .frame(width: btnW, height: btnH)
                        }
                    }

                    Button(action: onOpenExtensions) {
                        Image(systemName: "puzzlepiece.extension")
                            .font(.system(size: iconPt, weight: .medium))
                            .foregroundStyle(fgColor)
                            .frame(width: btnW, height: btnH)
                    }
                    .accessibilityLabel("擴充來源")

                    Button(action: onOpenCloudSync) {
                        Image(systemName: "arrow.triangle.2.circlepath.icloud")
                            .font(.system(size: iconPt, weight: .medium))
                            .foregroundStyle(fgColor)
                            .frame(width: btnW, height: btnH)
                    }

                    Menu {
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
                        Divider()
                        Button {
                            onAppThemeChange(appThemeMode, !eInkMode)
                        } label: {
                            if eInkMode {
                                Label("電子紙模式（E-Ink 高對比）", systemImage: "checkmark")
                            } else {
                                Label("電子紙模式（E-Ink 高對比）", systemImage: "circle.lefthalf.filled")
                            }
                        }
                    } label: {
                        let themeIcon: String = {
                            if eInkMode { return "circle.lefthalf.filled.inverse" }
                            switch appThemeMode {
                            case .DARK: return "moon.fill"
                            case .LIGHT: return "sun.max.fill"
                            case .SYSTEM: return "circle.lefthalf.filled"
                            }
                        }()
                        Image(systemName: themeIcon)
                            .font(.system(size: iconPt, weight: .medium))
                            .foregroundStyle(fgColor)
                            .frame(width: btnW, height: btnH)
                    }
                    .accessibilityLabel("主題與電子紙設定")

                    Menu {
                        Button {
                            isGridView = true
                        } label: {
                            if isGridView {
                                Label("網格書封檢視", systemImage: "checkmark")
                            } else {
                                Label("網格書封檢視", systemImage: "square.grid.2x2")
                            }
                        }

                        Button {
                            isGridView = false
                        } label: {
                            if !isGridView {
                                Label("清單檢視", systemImage: "checkmark")
                            } else {
                                Label("清單檢視", systemImage: "list.bullet")
                            }
                        }

                        Divider()

                        Section("書封大小（亦支援雙指縮放）") {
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
                    } label: {
                        Image(systemName: isGridView ? "square.grid.2x2" : "list.bullet")
                            .font(.system(size: iconPt, weight: .medium))
                            .foregroundStyle(fgColor)
                            .frame(width: btnW, height: btnH)
                    }
                }
                .padding(.horizontal, 4)
                .padding(.vertical, 2)
                .background(
                    eInkMode
                        ? Color.white
                        : Color(uiColor: .secondarySystemFill)
                )
                .clipShape(Capsule())
                .overlay {
                    Capsule()
                        .strokeBorder(
                            eInkMode ? Color.black : Color.primary.opacity(0.12),
                            lineWidth: eInkMode ? 1 : 0.5
                        )
                }
            }
            .padding(.horizontal, 14)
            .padding(.top, 6)
            .padding(.bottom, 4)
        }
    }

    private func applyCoverSize(_ newSize: ShelfCoverSize, withHaptic: Bool) {
        if withHaptic {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
        }
        withAnimation(.spring(response: 0.26, dampingFraction: 0.86)) {
            onCoverSizeChange(newSize)
            zoomToastText = "書封尺寸：\(newSize.label)"
        }
        zoomToastTask?.cancel()
        zoomToastTask = Task {
            try? await Task.sleep(nanoseconds: 1_300_000_000)
            guard !Task.isCancelled else { return }
            await MainActor.run {
                withAnimation(.easeOut(duration: 0.2)) {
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

    private var emptyShelfView: some View {
        VStack(spacing: 10) {
            Image(systemName: normalizedCurrentFolder.isEmpty ? "books.vertical" : "folder")
                .font(.system(size: 48))
                .foregroundStyle(fgColor.opacity(0.35))
            if books.isEmpty && allFolderPaths.isEmpty {
                Text("書架目前是空的")
                    .font(.headline)
                    .foregroundStyle(fgColor)
                Text("支援 TXT / EPUB(文字+漫畫) / PDF / CBZ / CBR / ZIP / MOBI / AZW3")
                    .font(.caption)
                    .foregroundStyle(fgColor.opacity(0.65))
                    .multilineTextAlignment(.center)
                Text("可點右下角選擇單檔、多檔、整個資料夾匯入，或建立資料夾整理書籍")
                    .font(.caption2)
                    .foregroundStyle(fgColor.opacity(0.5))
                    .multilineTextAlignment(.center)
            } else if !hasActiveBookFilter && trimmedQuery.isEmpty && !normalizedCurrentFolder.isEmpty {
                Text("資料夾「\(FolderPaths.nameOf(normalizedCurrentFolder))」目前是空的")
                    .font(.headline)
                    .foregroundStyle(fgColor)
                Text("可直接在此匯入書籍、建立子資料夾，或從外層書架將書籍移入")
                    .font(.caption)
                    .foregroundStyle(fgColor.opacity(0.65))
                    .multilineTextAlignment(.center)
                HStack(spacing: 10) {
                    Button {
                        createFolderTarget = FolderPathSheetItem(path: normalizedCurrentFolder)
                    } label: {
                        Label("新增子資料夾", systemImage: "folder.badge.plus")
                    }
                    .buttonStyle(.bordered)

                    Button {
                        showImportSheet = true
                    } label: {
                        Label("匯入至此資料夾", systemImage: "plus")
                    }
                    .buttonStyle(.borderedProminent)
                }
                .padding(.top, 4)
            } else {
                Text(hasActiveBookFilter || !trimmedQuery.isEmpty ? "符合目前篩選條件的項目為 0 個" : "此層目前沒有未歸檔書籍")
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(fgColor)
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
        .padding(24)
    }

    private var batchBottomBar: some View {
        let hasSelection = !selectedBookIds.isEmpty
        let tint: Color = eInkMode ? .black : .primary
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
                tint: hasSelection ? (eInkMode ? .black : .red) : .gray.opacity(0.35)
            ) {
                guard hasSelection else { return }
                showBatchDeleteConfirm = true
            }
            Spacer()
        }
        .padding(.vertical, 8)
        .background(eInkMode ? Color.white : Color(uiColor: .secondarySystemBackground))
        .overlay(alignment: .top) {
            Divider()
        }
    }

    private var importMethodSheet: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Text(
                        normalizedCurrentFolder.isEmpty
                            ? "支援 TXT、EPUB（文字與漫畫）、PDF、CBZ、CBR（RAR4/RAR5）、ZIP、MOBI、AZW3，以及 Tachiyomi / Mihon 相容擴充來源"
                            : "目前位於「📁 \(normalizedCurrentFolder)」，匯入或建立的子資料夾將自動歸入此處"
                    )
                    .font(.footnote)
                    .foregroundStyle(.secondary)

                    Button {
                        showImportSheet = false
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) {
                            createFolderTarget = FolderPathSheetItem(path: normalizedCurrentFolder)
                        }
                    } label: {
                        HStack(spacing: 14) {
                            Image(systemName: "folder.fill.badge.plus")
                                .font(.title2)
                                .foregroundStyle(Color.accentColor)
                                .frame(width: 34)
                            VStack(alignment: .leading, spacing: 3) {
                                Text(normalizedCurrentFolder.isEmpty ? "建立新資料夾" : "在此建立新子資料夾")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.primary)
                                Text("支援多層巢狀子資料夾整理書籍與漫畫系列")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                        }
                        .padding(14)
                        .background(Color(uiColor: .secondarySystemFill))
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                    }
                    .buttonStyle(.plain)

                    Button {
                        showImportSheet = false
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) {
                            onOpenExtensions()
                        }
                    } label: {
                        HStack(spacing: 14) {
                            Image(systemName: "puzzlepiece.extension.fill")
                                .font(.title2)
                                .foregroundStyle(Color.accentColor)
                                .frame(width: 34)
                            VStack(alignment: .leading, spacing: 3) {
                                Text("從擴充來源新增線上作品")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.primary)
                                Text("管理來源套件庫、安裝擴充套件、瀏覽與收藏線上漫畫作品並支援離線下載")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                        }
                        .padding(14)
                        .background(Color(uiColor: .secondarySystemFill))
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                    }
                    .buttonStyle(.plain)

                    Button {
                        showImportSheet = false
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) {
                            onImportFilesClick()
                        }
                    } label: {
                        HStack(spacing: 14) {
                            Image(systemName: "doc.badge.plus")
                                .font(.title2)
                                .foregroundStyle(Color.accentColor)
                                .frame(width: 34)
                            VStack(alignment: .leading, spacing: 3) {
                                Text("選擇檔案匯入（支援單選 / 多選）")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.primary)
                                Text(
                                    normalizedCurrentFolder.isEmpty
                                        ? "從「檔案」App、iCloud Drive 或外接隨身碟一次選取多本電子書"
                                        : "匯入後將自動放入「\(FolderPaths.nameOf(normalizedCurrentFolder))」"
                                )
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            }
                            Spacer()
                        }
                        .padding(14)
                        .background(Color(uiColor: .secondarySystemFill))
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                    }
                    .buttonStyle(.plain)

                    Button {
                        showImportSheet = false
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.15) {
                            onImportFolderClick()
                        }
                    } label: {
                        HStack(spacing: 14) {
                            Image(systemName: "folder.badge.plus")
                                .font(.title2)
                                .foregroundStyle(Color.accentColor)
                                .frame(width: 34)
                            VStack(alignment: .leading, spacing: 3) {
                                Text("選擇整個資料夾匯入")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.primary)
                                Text("自動依該資料夾與內部子資料夾名稱建立對應書櫃資料夾，並自動略過重複書籍")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                        }
                        .padding(14)
                        .background(Color(uiColor: .secondarySystemFill))
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                    }
                    .buttonStyle(.plain)

                    Button {
                        showImportSheet = false
                        onScanFilesAppClick()
                    } label: {
                        HStack(spacing: 14) {
                            Image(systemName: "arrow.triangle.2.circlepath.doc.on.clipboard")
                                .font(.title2)
                                .foregroundStyle(Color.accentColor)
                                .frame(width: 34)
                            VStack(alignment: .leading, spacing: 3) {
                                Text("掃描「檔案 → Readify」資料夾")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.primary)
                                Text("透過 Mac Finder 檔案共享或「檔案」App 放入 Readify 根目錄的書籍可一鍵匯入")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                        }
                        .padding(14)
                        .background(Color(uiColor: .secondarySystemFill))
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                    }
                    .buttonStyle(.plain)
                }
                .padding(20)
            }
            .navigationTitle("匯入電子書 / 管理資料夾")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("關閉") { showImportSheet = false }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }
}

// MARK: - Grid Card & List Row

private struct FolderGridCardView: View {
    let folder: ShelfFolderEntry
    let repository: AppRepository
    let coverSize: ShelfCoverSize
    let eInkMode: Bool
    let showMenuButton: Bool
    let onTap: () -> Void
    let onLongPress: () -> Void
    let onMoreTap: () -> Void

    private var titleFont: Font {
        switch coverSize {
        case .COMPACT:
            return .caption.weight(.semibold)
        case .STANDARD, .MEDIUM:
            return .footnote.weight(.semibold)
        case .LARGE, .EXTRA_LARGE:
            return .subheadline.weight(.bold)
        }
    }

    private var subtitleFont: Font {
        switch coverSize {
        case .LARGE, .EXTRA_LARGE:
            return .caption
        default:
            return .caption2
        }
    }

    var body: some View {
        let radius = coverSize.cornerRadius
        VStack(alignment: .leading, spacing: 6) {
            Color.clear
                .aspectRatio(0.70, contentMode: .fit)
                .overlay {
                    ZStack {
                        (eInkMode ? Color.white : Color(uiColor: UIColor(hex: 0x1E293B)))

                        FolderCoverCollageView(
                            previewBooks: folder.previewBooks,
                            repository: repository,
                            eInkMode: eInkMode,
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
                                .foregroundStyle(.white)
                                .padding(.horizontal, 6)
                                .padding(.vertical, 2)
                                .background(eInkMode ? Color.black : Color(uiColor: UIColor(hex: 0xD97706)).opacity(0.92))
                                .clipShape(RoundedRectangle(cornerRadius: 4))
                                Spacer()
                            }
                            Spacer()
                        }
                        .padding(4)

                        // Bottom-right count / all-read badge
                        VStack {
                            Spacer()
                            HStack {
                                Spacer()
                                Text(folder.allFinishedRead ? "已讀 · \(folder.totalBooksCount) 本" : "\(folder.totalBooksCount) 本")
                                    .font(.system(size: 10, weight: .semibold))
                                    .foregroundStyle((eInkMode && !folder.allFinishedRead) ? .black : .white)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(
                                        folder.allFinishedRead
                                            ? (eInkMode ? Color.black : Color(uiColor: UIColor(hex: 0x15803D)).opacity(0.92))
                                            : (eInkMode ? Color.white : Color.black.opacity(0.76))
                                    )
                                    .clipShape(RoundedRectangle(cornerRadius: 5))
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 5)
                                            .stroke((eInkMode && !folder.allFinishedRead) ? Color.black : .clear, lineWidth: 1)
                                    )
                                    .padding(4)
                            }
                        }

                        // Top-right folder menu button
                        if showMenuButton {
                            VStack {
                                HStack {
                                    Spacer()
                                    Button(action: onMoreTap) {
                                        Image(systemName: "ellipsis")
                                            .font(.system(size: 13, weight: .bold))
                                            .foregroundStyle(.white)
                                            .frame(width: 26, height: 26)
                                            .background(Color.black.opacity(0.55))
                                            .clipShape(Circle())
                                    }
                                    .buttonStyle(.plain)
                                    .padding(5)
                                }
                                Spacer()
                            }
                        }
                    }
                }
                .clipShape(RoundedRectangle(cornerRadius: radius))
                .overlay(
                    RoundedRectangle(cornerRadius: radius)
                        .stroke(eInkMode ? Color.black : Color.secondary.opacity(0.32), lineWidth: eInkMode ? 1.5 : 0.8)
                )

            Text(folder.name)
                .font(titleFont)
                .foregroundStyle(eInkMode ? .black : .primary)
                .lineLimit(2)
                .multilineTextAlignment(.leading)

            Text(
                folder.directSubfolderCount > 0
                    ? "\(folder.totalBooksCount) 本 · \(folder.directSubfolderCount) 個子資料夾"
                    : "\(folder.totalBooksCount) 本書"
            )
            .font(subtitleFont)
            .foregroundStyle(eInkMode ? .black.opacity(0.7) : .secondary)
            .lineLimit(1)
        }
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
        .onLongPressGesture(perform: onLongPress)
    }
}

private struct FolderListRowView: View {
    let folder: ShelfFolderEntry
    let repository: AppRepository
    let eInkMode: Bool
    let showMenuButton: Bool
    let onTap: () -> Void
    let onLongPress: () -> Void
    let onMoreTap: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            ZStack {
                (eInkMode ? Color.white : Color(uiColor: UIColor(hex: 0x1E293B)))
                FolderCoverCollageView(
                    previewBooks: folder.previewBooks,
                    repository: repository,
                    eInkMode: eInkMode,
                    compact: true
                )
                .padding(3)
            }
            .frame(width: 48, height: 66)
            .clipShape(RoundedRectangle(cornerRadius: 6))
            .overlay(
                RoundedRectangle(cornerRadius: 6)
                    .stroke(eInkMode ? Color.black : Color.clear, lineWidth: 1)
            )

            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 5) {
                    Image(systemName: "folder.fill")
                        .font(.subheadline)
                        .foregroundStyle(eInkMode ? .black : Color(uiColor: UIColor(hex: 0xD97706)))
                    Text(folder.name)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(eInkMode ? .black : .primary)
                        .lineLimit(1)
                }

                let subText = folder.directSubfolderCount > 0
                    ? "資料夾 · 共 \(folder.totalBooksCount) 本 · \(folder.directSubfolderCount) 個子資料夾"
                    : "資料夾 · 共 \(folder.totalBooksCount) 本"
                Text(subText)
                    .font(.caption)
                    .foregroundStyle(eInkMode ? .black.opacity(0.7) : .secondary)
                    .lineLimit(1)
            }

            Spacer()

            if folder.allFinishedRead {
                Text("已讀")
                    .font(.caption2.weight(.bold))
                    .foregroundStyle(eInkMode ? .white : Color(uiColor: UIColor(hex: 0x166534)))
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(eInkMode ? Color.black : Color(uiColor: UIColor(hex: 0xDCFCE7)))
                    .clipShape(Capsule())
            }

            if showMenuButton {
                Button(action: onMoreTap) {
                    Image(systemName: "ellipsis")
                        .font(.body)
                        .foregroundStyle(.secondary)
                        .frame(width: 32, height: 32)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(10)
        .background(eInkMode ? Color.white : Color(uiColor: .secondarySystemGroupedBackground))
        .clipShape(RoundedRectangle(cornerRadius: 12))
        .overlay(
            RoundedRectangle(cornerRadius: 12)
                .stroke(eInkMode ? Color.black : Color.secondary.opacity(0.2), lineWidth: 1)
        )
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
        .onLongPressGesture(perform: onLongPress)
    }
}

private struct FolderCoverCollageView: View {
    let previewBooks: [BookItem]
    let repository: AppRepository
    let eInkMode: Bool
    let compact: Bool

    var body: some View {
        if previewBooks.isEmpty {
            ZStack {
                Color.clear
                Image(systemName: "folder.fill")
                    .font(.system(size: compact ? 22 : 40))
                    .foregroundStyle(eInkMode ? Color.black.opacity(0.45) : Color(uiColor: UIColor(hex: 0xFBBF24)))
            }
        } else {
            let gap: CGFloat = compact ? 2 : 5
            let cellRadius: CGFloat = compact ? 2 : 4
            VStack(spacing: gap) {
                ForEach(0..<2, id: \.self) { row in
                    HStack(spacing: gap) {
                        ForEach(0..<2, id: \.self) { col in
                            let idx = row * 2 + col
                            GeometryReader { geo in
                                if idx < previewBooks.count {
                                    let b = previewBooks[idx]
                                    BookCoverView(
                                        title: b.title,
                                        coverURL: repository.resolveCoverFileURL(b),
                                        eInkMode: eInkMode
                                    )
                                    .frame(width: geo.size.width, height: geo.size.height)
                                    .clipped()
                                } else {
                                    eInkMode ? Color(white: 0.94) : Color.white.opacity(0.08)
                                }
                            }
                            .clipShape(RoundedRectangle(cornerRadius: cellRadius))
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
    let isSelectionMode: Bool
    let isSelected: Bool
    let onTap: () -> Void
    let onLongPress: () -> Void
    let onMoreTap: () -> Void

    private var formatBadgeLabel: String {
        if book.contentType == .COMIC && [.EPUB, .MOBI, .AZW3].contains(book.format) {
            return "\(book.format.label)·漫"
        }
        return book.format.label
    }

    private var titleFont: Font {
        switch coverSize {
        case .COMPACT:
            return .caption.weight(.medium)
        case .STANDARD, .MEDIUM:
            return .footnote.weight(.medium)
        case .LARGE, .EXTRA_LARGE:
            return .subheadline.weight(.semibold)
        }
    }

    private var authorFont: Font {
        switch coverSize {
        case .LARGE, .EXTRA_LARGE:
            return .caption
        default:
            return .caption2
        }
    }

    var body: some View {
        let radius = coverSize.cornerRadius
        VStack(alignment: .leading, spacing: 6) {
            Color.clear
                .aspectRatio(0.70, contentMode: .fit)
                .overlay {
                    ZStack {
                        BookCoverView(title: book.title, coverURL: coverURL, eInkMode: eInkMode)

                        if isSelected && !eInkMode {
                            Color.accentColor.opacity(0.22)
                        }

                        // Top-left format badge
                        VStack {
                            HStack {
                                Text(formatBadgeLabel)
                                    .font(.system(size: coverSize == .EXTRA_LARGE ? 11 : 10, weight: .semibold))
                                    .foregroundStyle(.white)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(Color.black.opacity(0.72))
                                    .clipShape(RoundedRectangle(cornerRadius: 4))
                                Spacer()
                            }
                            Spacer()
                        }
                        .padding(4)

                        // Bottom-right read status badge
                        VStack {
                            Spacer()
                            HStack {
                                Spacer()
                                ReadStatusBadgeView(book: book, eInkMode: eInkMode)
                            }
                        }

                        // Top-right selection or menu button
                        VStack {
                            HStack {
                                Spacer()
                                if isSelectionMode {
                                    Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                                        .font(.system(size: 20))
                                        .foregroundStyle(isSelected ? (eInkMode ? .black : Color.accentColor) : .gray)
                                        .padding(2)
                                        .background(Color.white.opacity(0.92))
                                        .clipShape(Circle())
                                        .padding(5)
                                } else {
                                    Button(action: onMoreTap) {
                                        Image(systemName: "ellipsis")
                                            .font(.system(size: 13, weight: .bold))
                                            .foregroundStyle(.white)
                                            .frame(width: 26, height: 26)
                                            .background(Color.black.opacity(0.50))
                                            .clipShape(Circle())
                                    }
                                    .buttonStyle(.plain)
                                    .padding(5)
                                }
                            }
                            Spacer()
                        }
                    }
                }
                .clipShape(RoundedRectangle(cornerRadius: radius))
                .overlay(
                    RoundedRectangle(cornerRadius: radius)
                        .stroke(borderColor, lineWidth: isSelected ? 2.5 : (eInkMode ? 1 : 0.4))
                )

            Text(book.title)
                .font(titleFont)
                .foregroundStyle(eInkMode ? .black : .primary)
                .lineLimit(2)
                .multilineTextAlignment(.leading)

            Text(subtitleOverride ?? (book.author.isEmpty ? "未知作者" : book.author))
                .font(authorFont)
                .foregroundStyle(eInkMode ? .black.opacity(0.7) : .secondary)
                .lineLimit(1)
        }
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
        .onLongPressGesture(perform: onLongPress)
    }

    private var borderColor: Color {
        if isSelected { return eInkMode ? .black : Color.accentColor }
        return eInkMode ? .black : Color.secondary.opacity(0.25)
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
    let isSelectionMode: Bool
    let isSelected: Bool
    let onTap: () -> Void
    let onLongPress: () -> Void
    let onMoreTap: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            if isSelectionMode {
                Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                    .font(.title3)
                    .foregroundStyle(isSelected ? (eInkMode ? .black : Color.accentColor) : .gray)
            }

            BookCoverView(title: book.title, coverURL: coverURL, eInkMode: eInkMode)
                .frame(width: 48, height: 66)
                .clipShape(RoundedRectangle(cornerRadius: 4))

            VStack(alignment: .leading, spacing: 4) {
                Text(book.title)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(eInkMode ? .black : .primary)
                    .lineLimit(1)

                let folderPrefix = (showFolderBadge && !book.folderPath.isEmpty) ? "📁 \(book.folderPath) · " : ""
                let tagsSuffix = book.tags.isEmpty ? "" : " · " + book.tags.map { "#\($0)" }.joined(separator: " ")
                Text("\(folderPrefix)\(book.author.isEmpty ? "未知作者" : book.author) · \(book.format.label)\(tagsSuffix)")
                    .font(.caption)
                    .foregroundStyle(eInkMode ? .black.opacity(0.7) : .secondary)
                    .lineLimit(1)
            }

            Spacer()

            if book.isMarkedOrFinishedRead {
                Text("已讀")
                    .font(.caption2.weight(.bold))
                    .foregroundStyle(eInkMode ? .white : Color(uiColor: UIColor(hex: 0x166534)))
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(eInkMode ? Color.black : Color(uiColor: UIColor(hex: 0xDCFCE7)))
                    .clipShape(Capsule())
            } else if book.isInProgress {
                Text("\(book.displayProgressPercent)%")
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(.primary)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(Color(uiColor: .secondarySystemFill))
                    .clipShape(Capsule())
            }

            if !isSelectionMode {
                Button(action: onMoreTap) {
                    Image(systemName: "ellipsis")
                        .font(.body)
                        .foregroundStyle(.secondary)
                        .frame(width: 32, height: 32)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(10)
        .background(
            isSelected
                ? (eInkMode ? Color(white: 0.93) : Color.accentColor.opacity(0.12))
                : (eInkMode ? Color.white : Color(uiColor: .secondarySystemGroupedBackground))
        )
        .clipShape(RoundedRectangle(cornerRadius: 12))
        .overlay(
            RoundedRectangle(cornerRadius: 12)
                .stroke(
                    isSelected ? (eInkMode ? Color.black : Color.accentColor) : (eInkMode ? Color.black : Color.secondary.opacity(0.2)),
                    lineWidth: isSelected ? 2 : 1
                )
        )
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
        .onLongPressGesture(perform: onLongPress)
    }
}

private struct ReadStatusBadgeView: View {
    let book: BookItem
    let eInkMode: Bool

    var body: some View {
        if book.isMarkedOrFinishedRead {
            HStack(spacing: 2) {
                Image(systemName: "checkmark.circle.fill")
                    .font(.system(size: 10))
                Text("已讀")
                    .font(.system(size: 10, weight: .bold))
            }
            .foregroundStyle(.white)
            .padding(.horizontal, 6)
            .padding(.vertical, 3)
            .background(eInkMode ? Color.black : Color(uiColor: UIColor(hex: 0x15803D)).opacity(0.92))
            .clipShape(RoundedRectangle(cornerRadius: 5))
            .padding(4)
        } else if book.isInProgress {
            Text("\(book.displayProgressPercent)%")
                .font(.system(size: 10, weight: .semibold))
                .foregroundStyle(eInkMode ? .black : .white)
                .padding(.horizontal, 6)
                .padding(.vertical, 2)
                .background(eInkMode ? Color.white : Color.black.opacity(0.76))
                .clipShape(RoundedRectangle(cornerRadius: 5))
                .overlay(
                    RoundedRectangle(cornerRadius: 5)
                        .stroke(eInkMode ? Color.black : .clear, lineWidth: 1)
                )
                .padding(4)
        }
    }
}

private struct BookCoverView: View {
    let title: String
    let coverURL: URL?
    let eInkMode: Bool

    var body: some View {
        if let url = coverURL, let uiImg = UIImage(contentsOfFile: url.path) {
            Image(uiImage: uiImg)
                .resizable()
                .scaledToFill()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .clipped()
        } else {
            ZStack {
                (eInkMode ? Color.white : Color(uiColor: UIColor(hex: 0x334155)))
                Text(title)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(eInkMode ? .black : Color(uiColor: UIColor(hex: 0xF8FAFC)))
                    .multilineTextAlignment(.center)
                    .lineLimit(4)
                    .padding(8)
            }
        }
    }
}

// MARK: - Dialog Sheets

private struct CreateFolderSheet: View {
    let parentFolderPath: String
    let onCreate: (String) -> Void

    @State private var folderNameInput = ""
    @Environment(\.dismiss) private var dismiss

    private var sanitizedSegment: String {
        FolderPaths.sanitizeSegmentName(folderNameInput)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section(parentFolderPath.isEmpty ? "建立於：書架根目錄" : "建立於：📁 \(parentFolderPath)") {
                    TextField("例如：漫畫收藏、第一部", text: $folderNameInput)
                }
            }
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
                    .disabled(sanitizedSegment.isEmpty)
                }
            }
        }
        .presentationDetents([.medium])
    }
}

private struct RenameFolderSheet: View {
    let folderPath: String
    let onSave: (String) -> Void

    @State private var newNameInput = ""
    @Environment(\.dismiss) private var dismiss

    private var sanitizedSegment: String {
        FolderPaths.sanitizeSegmentName(newNameInput)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("新資料夾名稱") {
                    TextField("輸入名稱", text: $newNameInput)
                }
            }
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
                    .disabled(sanitizedSegment.isEmpty)
                }
            }
            .onAppear {
                newNameInput = FolderPaths.nameOf(folderPath)
            }
        }
        .presentationDetents([.medium])
    }
}

private struct FolderManageSheet: View {
    let folderPath: String
    let booksInsideCount: Int
    let subfolderCount: Int
    let onAddSubfolder: () -> Void
    let onRename: () -> Void
    let onMoveFolder: () -> Void
    let onDissolve: () -> Void
    let onHardDelete: () -> Void

    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("📁 \(FolderPaths.nameOf(folderPath))")
                            .font(.headline)
                        Text("完整路徑：\(folderPath)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        Text(
                            subfolderCount > 0
                                ? "包含 \(booksInsideCount) 本書籍 · \(subfolderCount) 個子資料夾"
                                : "包含 \(booksInsideCount) 本書籍"
                        )
                        .font(.caption)
                        .foregroundStyle(.secondary)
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
            .navigationTitle("管理資料夾")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("關閉") { dismiss() }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }
}

private struct FolderDestinationPickerSheet: View {
    let title: String
    let allFolderPaths: [String]
    let initialSelectedPath: String
    let excludedSubtreePrefix: String?
    let onCreateFolder: (String) -> Void
    let onConfirmDestination: (String) -> Void

    @State private var selectedDest: String = ""
    @State private var createdLocally: [String] = []
    @State private var newChildName: String = ""
    @Environment(\.dismiss) private var dismiss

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
        NavigationStack {
            Form {
                Section(selectedDest.isEmpty ? "目前選取：🏠 書架根目錄" : "目前選取：📁 \(selectedDest)") {
                    Button {
                        selectedDest = ""
                    } label: {
                        HStack {
                            Image(systemName: "house.fill")
                                .foregroundStyle(selectedDest.isEmpty ? Color.accentColor : .secondary)
                            Text("書架根目錄（外層書架）")
                                .foregroundStyle(.primary)
                                .fontWeight(selectedDest.isEmpty ? .semibold : .regular)
                            Spacer()
                            if selectedDest.isEmpty {
                                Image(systemName: "checkmark")
                                    .foregroundStyle(Color.accentColor)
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
                                        .foregroundStyle(.secondary)
                                }
                                Image(systemName: "folder.fill")
                                    .foregroundStyle(isPicked ? Color.accentColor : Color(uiColor: UIColor(hex: 0xD97706)))
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(FolderPaths.nameOf(path))
                                        .foregroundStyle(.primary)
                                        .fontWeight(isPicked ? .semibold : .regular)
                                    if depth > 1 {
                                        Text(path)
                                            .font(.caption2)
                                            .foregroundStyle(.secondary)
                                    }
                                }
                                Spacer()
                                if isPicked {
                                    Image(systemName: "checkmark")
                                        .foregroundStyle(Color.accentColor)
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
                }
            }
            .onAppear {
                let norm = FolderPaths.normalize(initialSelectedPath)
                selectedDest = allowedFolders.contains(norm) ? norm : ""
            }
        }
        .presentationDetents([.medium, .large])
    }
}

private struct BatchTagEditorSheet: View {
    let selectedCount: Int
    let allAvailableTags: [String]
    let onAddTags: ([String]) -> Void
    let onRemoveTags: ([String]) -> Void

    @State private var newTagInput = ""
    @State private var pickedTags: Set<String> = []
    @Environment(\.dismiss) private var dismiss

    private var combinedTags: [String] {
        let typed = newTagInput
            .components(separatedBy: CharacterSet(charactersIn: ",，、;；"))
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "#", with: "") }
            .filter { !$0.isEmpty && $0 != "未分類" }
        return Array(pickedTags.union(typed))
    }

    var body: some View {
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
                                    SelectableChip(label: "#\(tag)", selected: active) {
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
            .navigationTitle("批次標籤（\(selectedCount) 本）")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
            }
        }
        .presentationDetents([.medium])
    }
}

private struct SingleBookManageSheet: View {
    let book: BookItem
    let allAvailableTags: [String]
    let allFolderPaths: [String]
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
        NavigationStack {
            Form {
                Section {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(book.title)
                            .font(.headline)
                        Text("作者：\(book.author.isEmpty ? "未知作者" : book.author) · \(book.format.label)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    HStack(spacing: 10) {
                        Button {
                            isReadState = true
                            onSetReadStatus(true)
                        } label: {
                            Label("標記已讀", systemImage: isReadState ? "checkmark.circle.fill" : "circle")
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(isReadState ? .green : .gray)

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
                            systemImage: currentFolder.isEmpty ? "house" : "folder.fill"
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
                            .foregroundStyle(.secondary)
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
                                        .font(.caption.weight(.medium))
                                        .padding(.horizontal, 10)
                                        .padding(.vertical, 5)
                                        .background(Color.accentColor.opacity(0.15))
                                        .clipShape(Capsule())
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
                                    Button("+#\(tag)") {
                                        if !currentTags.contains(tag) {
                                            currentTags.append(tag)
                                        }
                                    }
                                    .font(.caption)
                                    .buttonStyle(.bordered)
                                }
                            }
                        }
                    }
                }

                if [.EPUB, .MOBI, .AZW3].contains(book.format) {
                    Section("閱讀模式") {
                        Toggle("以漫畫圖片模式閱讀", isOn: $isComicMode)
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
                }
            }
            .sheet(isPresented: $showFolderPicker) {
                FolderDestinationPickerSheet(
                    title: "移動書籍至資料夾",
                    allFolderPaths: allFolderPaths,
                    initialSelectedPath: currentFolder,
                    excludedSubtreePrefix: nil,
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
        .presentationDetents([.medium, .large])
    }
}
