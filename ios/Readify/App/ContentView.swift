import SwiftUI

struct ActiveOnlineReaderTarget: Equatable {
    let work: OnlineWorkRecord
    let chapter: SourceChapter
}

struct ContentView: View {
    private let repository = AppRepository.shared
    @ObservedObject private var syncCoordinator = CloudSyncCoordinator.shared

    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var books: [BookItem] = []
    @State private var savedFolders: Set<String> = []
    @State private var currentBookshelfFolder: String = ""
    @State private var shelfSource: ShelfSource = .all
    @StateObject private var shelfCloudLibrary = ShelfCloudLibrary(repository: AppRepository.shared)
    @State private var settings = ReaderSettings()
    @State private var activeBook: BookItem?
    @State private var tabs = TopTabState()
    /// The stored configuration, as shown by the sync status strip.
    @State private var syncConfig = CloudSyncConfig()
    /// Changes when the study tab has to reload the configuration, because it holds its own copy.
    @State private var studyConfigVersion = 0
    /// Set to have the study tab show its sync settings.
    @State private var showsSyncSettings = false
    @State private var showExtensionsHub = false
    @State private var activeBrowseSource: ExtensionSource?
    @State private var activeOnlineWork: OnlineWorkRecord?
    @State private var activeOnlineReader: ActiveOnlineReaderTarget?
    @State private var pendingAddRepoUrl: String?
    @State private var isReaderMenuVisible = false

    @State private var isOpeningBook = false
    @State private var isImporting = false
    @State private var importStatus: String?
    @State private var fontScanVersion: Int = 0
    @State private var activePicker: ActiveDocumentPicker?
    @State private var lastRootLandscape: Bool? = nil

    private func reloadShelfState() {
        books = repository.loadBooks()
        savedFolders = repository.loadSavedFolders()
    }

    private func applyUserSettingsChange(_ updated: ReaderSettings) {
        guard updated != settings else { return }
        settings = updated
        guard SaveNotice.shared.check(repository.saveSettings(updated)) else { return }
        syncCoordinator.scheduleSettingsAutoSync()
    }

    /// Shows `message`, or the notice that the change could not be saved.
    private func report<Value>(_ saved: Result<Value, Error>, _ message: String?) {
        importStatus = SaveNotice.shared.check(saved) ? message : nil
    }

    var body: some View {
        ZStack {
            Group {
                if let readerTarget = activeOnlineReader {
                    OnlineReaderScreen(
                        initialWork: readerTarget.work,
                        initialChapter: readerTarget.chapter,
                        repository: repository,
                        settings: settings,
                        onSettingsChange: { updated in
                            applyUserSettingsChange(updated)
                        },
                        onMenuVisibilityChange: { vis in
                            isReaderMenuVisible = vis
                        },
                        onExitReader: handleExitOnlineReader
                    )
                    .id("\(readerTarget.work.workKey)#\(readerTarget.chapter.url)")
                    .persistentSystemOverlays(isReaderMenuVisible ? .automatic : .hidden)
                } else if let work = activeOnlineWork {
                    OnlineWorkScreen(
                        initialWork: work,
                        repository: repository,
                        eInkMode: settings.eInkMode,
                        onStartReadingChapter: { targetWork, chapter in
                            isReaderMenuVisible = false
                            activeOnlineReader = ActiveOnlineReaderTarget(work: targetWork, chapter: chapter)
                        },
                        onBookshelfChanged: {
                            reloadShelfState()
                        },
                        onBack: {
                            reloadShelfState()
                            activeOnlineWork = nil
                        }
                    )
                    .id(work.workKey)
                    .preferredColorScheme(settings.preferredSwiftUIColorScheme)
                } else if let browseSource = activeBrowseSource {
                    SourceBrowseScreen(
                        source: browseSource,
                        eInkMode: settings.eInkMode,
                        coverSize: settings.shelfCoverSize,
                        onCoverSizeChange: { newSize in
                            guard settings.shelfCoverSize != newSize else { return }
                            var updated = settings
                            updated.shelfCoverSize = newSize
                            applyUserSettingsChange(updated)
                        },
                        onOpenWork: { work in
                            activeOnlineWork = work
                        },
                        onBack: {
                            reloadShelfState()
                            activeBrowseSource = nil
                        }
                    )
                    .id(browseSource.id)
                    .preferredColorScheme(settings.preferredSwiftUIColorScheme)
                } else if showExtensionsHub {
                    ExtensionsHubScreen(
                        eInkMode: settings.eInkMode,
                        initialRepoUrlToAdd: pendingAddRepoUrl,
                        onConsumeInitialRepoUrl: {
                            pendingAddRepoUrl = nil
                        },
                        onOpenSource: { source in
                            activeBrowseSource = source
                        },
                        onBack: {
                            reloadShelfState()
                            showExtensionsHub = false
                        }
                    )
                    .preferredColorScheme(settings.preferredSwiftUIColorScheme)
                } else if let current = activeBook {
                    let useVisualReader: Bool = {
                        switch current.contentType {
                        case .COMIC: return true
                        case .PDF: return !settings.pdfReflowMode
                        case .TEXT: return false
                        }
                    }()

                    if useVisualReader {
                        VisualReaderScreen(
                            book: current,
                            repository: repository,
                            settings: settings,
                            onSettingsChange: { updated in
                                applyUserSettingsChange(updated)
                            },
                            onSwitchToPdfReflow: current.format == .PDF ? {
                                var updated = settings
                                updated.pdfReflowMode = true
                                applyUserSettingsChange(updated)
                            } : nil,
                            onMenuVisibilityChange: { vis in
                                isReaderMenuVisible = vis
                            },
                            onExitReader: handleExitReader
                        )
                        .id(current.id)
                        .persistentSystemOverlays(isReaderMenuVisible ? .automatic : .hidden)
                    } else {
                        ReaderScreen(
                            book: current,
                            repository: repository,
                            settings: settings,
                            fontScanVersion: fontScanVersion,
                            onSettingsChange: { updated in
                                applyUserSettingsChange(updated)
                            },
                            onImportFontFiles: {
                                activePicker = .fontFiles
                            },
                            onPickFontsFolder: {
                                activePicker = .fontFolder
                            },
                            onSwitchBackToPdfOriginal: current.format == .PDF ? {
                                var updated = settings
                                updated.pdfReflowMode = false
                                applyUserSettingsChange(updated)
                            } : nil,
                            onMenuVisibilityChange: { vis in
                                isReaderMenuVisible = vis
                            },
                            onExitReader: handleExitReader
                        )
                        .id(current.id)
                        .persistentSystemOverlays(isReaderMenuVisible ? .automatic : .hidden)
                    }
                } else {
                    mainTabs
                }
            }

            if isOpeningBook {
                Color.black.opacity(settings.eInkMode ? 0.14 : 0.36)
                    .ignoresSafeArea()
                HStack(spacing: 12) {
                    if !ReadifyMotion(eInkMode: settings.eInkMode, reduceMotion: reduceMotion).isOn {
                        Image(systemName: "icloud.and.arrow.down")
                            .font(.body.weight(.bold))
                            .foregroundStyle(settings.eInkMode ? Color.black : .primary)
                    } else {
                        ProgressView()
                            .tint(Color.accentColor)
                    }
                    Text("正在同步雲端最新閱讀進度…")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(settings.eInkMode ? Color.black : .primary)
                }
                .padding(.horizontal, 20)
                .padding(.vertical, 16)
                .background(
                    RoundedRectangle(cornerRadius: 14)
                        .fill(settings.eInkMode ? Color.white : Color(uiColor: .secondarySystemBackground))
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 14)
                        .stroke(settings.eInkMode ? Color.black : Color.secondary.opacity(0.25), lineWidth: settings.eInkMode ? 1.5 : 0.8)
                )
                .shadow(color: settings.eInkMode ? .clear : .black.opacity(0.18), radius: 12, y: 4)
            }
        }
        .showsSaveNotice(eInkMode: settings.eInkMode)
        .sheet(item: $activePicker) { pickerMode in
            DocumentPickerRepresentable(
                mode: pickerMode,
                onPickURLs: { urls in
                    activePicker = nil
                    handlePickedURLs(urls, mode: pickerMode)
                },
                onCancel: {
                    activePicker = nil
                }
            )
        }
        .onAppear {
            OnlineLibraryStore.shared.reconcileAllWithBookshelf(repository: repository)
            reloadShelfState()
            refreshSyncConfig()
            var loadedSettings = repository.loadSettings()
            if loadedSettings.dualPageMode != .AUTO {
                loadedSettings.dualPageMode = .AUTO
                repository.saveSettingsWithTimestamp(loadedSettings, timestampMs: repository.loadSettingsUpdatedAtMs())
            }
            settings = loadedSettings
            Task {
                let dropped = await repository.scanDroppedFilesInDocuments()
                let importedDropped = dropped.importedCount
                let repairedMobi = await repository.repairMissingMobiCovers()
                if importedDropped > 0 || dropped.shelfNotSaved || repairedMobi {
                    await MainActor.run {
                        reloadShelfState()
                        if importedDropped > 0 {
                            let autoSynced = syncCoordinator.enqueueAutoSyncIfConfigured(fullBookFiles: true)
                            let baseMsg = "已自動匯入 Readify 資料夾內的 \(importedDropped) 本新書籍"
                                + droppedFailureSuffix(dropped)
                            importStatus = autoSynced ? "\(baseMsg) · 已於背景啟動雙向同步" : baseMsg
                        } else if dropped.shelfNotSaved {
                            importStatus = droppedFailureMessage(dropped)
                        }
                    }
                }
            }
        }
        .onChange(of: isCoveringTabs) { covering in
            if covering {
                tabs.didCoverTabs()
            } else {
                refreshSyncConfig()
            }
        }
        .onChange(of: syncConfig) { updated in
            if shelfCloudLibrary.use(updated) {
                refreshShelfCloudLibraryIfVisible()
            }
        }
        .onChange(of: syncCoordinator.lastCompletedVersion) { _ in
            reloadShelfState()
            refreshSyncConfig()
            // A sync can put listed books on the shelf.
            refreshShelfCloudLibraryIfVisible()
            if syncCoordinator.lastSettingsUpdatedFromRemote {
                settings = repository.loadSettings()
            }
            if let currentOnline = activeOnlineWork,
               let refreshed = OnlineLibraryStore.shared.getWork(currentOnline.workKey) {
                activeOnlineWork = refreshed
            }
            if !syncCoordinator.lastTriggerWasSilentSettings &&
               !isImporting && tabs.selected != .study && activeBook == nil && activeOnlineReader == nil,
               let summary = syncCoordinator.lastCompletedSummary {
                importStatus = summary
                Task {
                    try? await Task.sleep(nanoseconds: 3_500_000_000)
                    await MainActor.run {
                        if importStatus == summary {
                            importStatus = nil
                        }
                    }
                }
            }
        }
        .onChange(of: scenePhase) { phase in
            if phase == .active {
                refreshSyncConfig()
                fontScanVersion += 1
                syncCoordinator.handleAppBecameActive()
                triggerScanDroppedFiles(showFeedbackWhenZero: false)
            }
        }
        .onOpenURL { url in
            handleOpenExternalURL(url)
        }
        .background(
            GeometryReader { proxy in
                Color.clear
                    .onAppear {
                        let sz = proxy.size
                        if sz.width > 0, sz.height > 0, sz.width != sz.height {
                            lastRootLandscape = sz.width > sz.height
                        }
                    }
                    .onChange(of: proxy.size) { sz in
                        guard sz.width > 0, sz.height > 0, sz.width != sz.height else { return }
                        let nowLandscape = sz.width > sz.height
                        if let prev = lastRootLandscape, prev != nowLandscape {
                            lastRootLandscape = nowLandscape
                            if settings.dualPageMode != .AUTO {
                                var reset = settings
                                reset.dualPageMode = .AUTO
                                settings = reset
                                repository.saveSettingsWithTimestamp(reset, timestampMs: repository.loadSettingsUpdatedAtMs())
                            }
                        } else if lastRootLandscape == nil {
                            lastRootLandscape = nowLandscape
                        }
                    }
            }
        )
    }

    // MARK: - Tabs

    /// True while a full-screen page (reader, online work, source or extensions) takes the place of the tabs.
    private var isCoveringTabs: Bool {
        activeOnlineReader != nil || activeOnlineWork != nil || activeBrowseSource != nil ||
            showExtensionsHub || activeBook != nil
    }

    private var mainTabs: some View {
        TabView(selection: Binding(get: { tabs.selected }, set: { selectTab($0) })) {
            tabPage(.shelf) {
                bookshelfPage
                    .onAppear { refreshShelfCloudLibrary() }
            }
            tabPage(.reading) {
                ReadingTabScreen(
                    book: findLatestUnfinishedBook(books),
                    eInkMode: settings.eInkMode,
                    onContinueReading: { openBookWithOptionalAutoSync($0) },
                    onGoToShelf: { selectTab(.shelf) }
                )
            }
            tabPage(.study) { studyPage }
        }
        .tint(settings.eInkMode ? Color.black : nil)
        .preferredColorScheme(settings.preferredSwiftUIColorScheme)
    }

    private func tabPage<Content: View>(_ tab: TopTab, @ViewBuilder content: () -> Content) -> some View {
        VStack(spacing: 0) {
            SyncStatusStrip(
                config: syncConfig,
                eInkMode: settings.eInkMode,
                onSyncNow: {
                    syncCoordinator.startManualSync(config: repository.loadCloudSyncConfig())
                },
                onSetAutoSync: { enabled in
                    var updated = repository.loadCloudSyncConfig()
                    updated.autoSyncOnBookOpenClose = enabled
                    guard SaveNotice.shared.check(repository.saveCloudSyncConfig(updated)) else { return }
                    syncConfig = updated
                    studyConfigVersion += 1
                },
                onOpenSyncSettings: tab == .study ? nil : {
                    showsSyncSettings = true
                    selectTab(.study)
                }
            )
            content()
        }
        .tabItem { Label(tab.label, systemImage: tab.systemImage) }
        .tag(tab)
    }

    private func selectTab(_ tab: TopTab) {
        if tabs.selected == .study && tab != .study {
            OAuthPkceHelper.cancelActiveSession()
            reloadShelfState()
            settings = repository.loadSettings()
        }
        refreshSyncConfig()
        if tab == .study && tabs.selected != .study {
            studyConfigVersion += 1
        }
        tabs.select(tab)
        if tab == .reading, let book = findLatestUnfinishedBook(books) {
            openBookWithOptionalAutoSync(book)
        }
    }

    private func refreshSyncConfig() {
        let latest = repository.loadCloudSyncConfig()
        if latest != syncConfig {
            syncConfig = latest
        }
    }

    // MARK: - Cloud library on the shelf

    private func refreshShelfCloudLibrary() {
        Task { await shelfCloudLibrary.refreshInBackground() }
    }

    /// Entering the shelf reads the list anyway.
    private func refreshShelfCloudLibraryIfVisible() {
        if tabs.selected == .shelf && !isCoveringTabs {
            refreshShelfCloudLibrary()
        }
    }

    private func retrieveCloudBook(_ book: CloudOnlyBook) {
        runShelfCloudAction("正在取回「\(book.title)」…") { library in
            await library.retrieve(book)
            reloadShelfState()
            if !library.state.isError {
                syncCoordinator.enqueueAutoSyncIfConfigured()
            }
        }
    }

    /// Call only after the user has confirmed.
    private func deleteCloudBook(_ book: CloudOnlyBook) {
        runShelfCloudAction("正在刪除雲端的「\(book.title)」…") { library in
            await library.confirmDelete(book)
        }
    }

    /// Runs outside the shelf, so that leaving it does not interrupt a download or a deletion.
    private func runShelfCloudAction(
        _ startMessage: String,
        action: @escaping @MainActor (CloudLibraryModel) async -> Void
    ) {
        let library = shelfCloudLibrary.model
        guard library.state.busy == nil else { return }
        // Only the cloud tab shows the state of the library itself.
        let useBanner = shelfSource != .cloud
        Task { @MainActor in
            if useBanner { importStatus = startMessage }
            await action(library)
            if useBanner { importStatus = library.state.message }
        }
    }

    private var studyPage: some View {
        StudyScreen(
            repository: repository,
            settings: settings,
            storedConfigVersion: studyConfigVersion,
            fontScanVersion: fontScanVersion,
            showsSyncSettings: $showsSyncSettings,
            onConfigChanged: { _ in refreshSyncConfig() },
            onSyncCompleted: {
                reloadShelfState()
                settings = repository.loadSettings()
            },
            onSettingsChange: applyUserSettingsChange,
            onImportFontFiles: { activePicker = .fontFiles },
            onPickFontsFolder: { activePicker = .fontFolder },
            onOpenExtensions: { showExtensionsHub = true }
        )
    }

    private var bookshelfPage: some View {
        BookshelfScreen(
            books: books,
            savedFolders: savedFolders,
            currentFolderPath: currentBookshelfFolder,
            onCurrentFolderChange: { currentBookshelfFolder = $0 },
            repository: repository,
            appThemeMode: settings.appThemeMode,
            eInkMode: settings.eInkMode,
            sortField: settings.shelfSortField,
            sortAscending: settings.shelfSortAscending,
            coverSize: settings.shelfCoverSize,
            isImporting: isImporting,
            importStatusMessage: importStatus,
            onDismissStatus: { importStatus = nil },
            onImportFilesClick: { activePicker = .bookFiles },
            onImportFolderClick: { activePicker = .bookFolder },
            onScanFilesAppClick: { triggerScanDroppedFiles(showFeedbackWhenZero: true) },
            onOpenBook: { book in
                openBookWithOptionalAutoSync(book)
            },
            onDeleteBook: { book in
                let saved = repository.deleteBook(book.id)
                reloadShelfState()
                if case .failure(let error as DeletionNotRecordedError) = saved {
                    importStatus = "沒有刪除「\(book.title)」：\(error.localizedDescription)"
                    return
                }
                let autoSynced = syncCoordinator.enqueueAutoSyncIfConfigured(fullBookFiles: true)
                report(saved, autoSynced
                    ? "已刪除「\(book.title)」· 已於背景啟動雲端同步刪除"
                    : "已刪除「\(book.title)」")
            },
            onBatchDeleteBooks: { ids in
                let saved = repository.deleteBooks(ids)
                reloadShelfState()
                if case .failure(let error as DeletionNotRecordedError) = saved {
                    importStatus = "沒有刪除這 \(ids.count) 本書：\(error.localizedDescription)"
                    return
                }
                let autoSynced = syncCoordinator.enqueueAutoSyncIfConfigured(fullBookFiles: true)
                report(saved, autoSynced
                    ? "已刪除 \(ids.count) 本書 · 已於背景啟動雲端同步刪除"
                    : "已刪除 \(ids.count) 本書")
            },
            onUpdateBookTags: { book, tags in
                SaveNotice.shared.check(repository.updateBookTags(bookId: book.id, newTags: tags))
                reloadShelfState()
            },
            onBatchAddTags: { ids, tags in
                let saved = repository.addTagsToBooks(ids, tagsToAdd: tags)
                reloadShelfState()
                let tagLabel = tags.map { "#\($0)" }.joined(separator: " ")
                report(saved, "已為 \(ids.count) 本書加入標籤：\(tagLabel)")
            },
            onBatchRemoveTags: { ids, tags in
                let saved = repository.removeTagsFromBooks(ids, tagsToRemove: tags)
                reloadShelfState()
                let tagLabel = tags.map { "#\($0)" }.joined(separator: " ")
                report(saved, "已從 \(ids.count) 本書移除標籤：\(tagLabel)")
            },
            onCreateFolder: { path in
                let created = repository.createFolder(path)
                reloadShelfState()
                if case .success("") = created { return }
                report(created, (try? created.get()).map { "已建立資料夾「📁 \($0)」" })
            },
            onMoveBooksToFolder: { ids, dest in
                let saved = repository.moveBooksToFolder(ids, targetFolderPath: dest)
                reloadShelfState()
                report(saved, dest.isEmpty
                    ? "已將 \(ids.count) 本書移回書架根目錄"
                    : "已將 \(ids.count) 本書移至「📁 \(dest)」")
            },
            onRenameFolder: { oldPath, newName in
                let renamed = repository.renameFolder(oldFolderPath: oldPath, newSegmentName: newName)
                reloadShelfState()
                report(renamed, (try? renamed.get()).map { "已將資料夾重新命名為「📁 \($0)」" })
            },
            onMoveFolder: { oldPath, newParent in
                let moved = repository.moveFolder(oldFolderPath: oldPath, newParentFolderPath: newParent)
                reloadShelfState()
                report(moved, (try? moved.get()).map {
                    $0 != oldPath ? "已移動資料夾至「📁 \($0)」" : "資料夾位置未變更"
                })
            },
            onDeleteFolder: { path, deleteBooksInside in
                let saved = repository.deleteFolder(path, deleteBooksInside: deleteBooksInside)
                reloadShelfState()
                if case .failure(let error as DeletionNotRecordedError) = saved {
                    importStatus = "沒有刪除資料夾「\(path)」及內部書籍：\(error.localizedDescription)"
                    return
                }
                let autoSynced = syncCoordinator.enqueueAutoSyncIfConfigured(fullBookFiles: true)
                let baseMsg = deleteBooksInside
                    ? "已刪除資料夾「\(path)」及內部書籍"
                    : "已解散資料夾「\(path)」，書籍已保留並移至上一層"
                report(saved, autoSynced ? "\(baseMsg) · 已於背景啟動雲端同步" : baseMsg)
            },
            onSetBookReadStatus: { book, isRead in
                SaveNotice.shared.check(repository.setBookReadStatus(bookId: book.id, isRead: isRead))
                reloadShelfState()
            },
            onBatchSetReadStatus: { ids, isRead in
                let saved = repository.setBooksReadStatus(ids, isRead: isRead)
                reloadShelfState()
                report(saved, isRead ? "已將 \(ids.count) 本書標記為已讀" : "已將 \(ids.count) 本書標記為未讀")
            },
            onUpdateBookContentType: { book, newType in
                SaveNotice.shared.check(repository.updateBookContentType(bookId: book.id, newType: newType))
                reloadShelfState()
            },
            onSortChange: { field, asc in
                var updated = settings
                updated.shelfSortField = field
                updated.shelfSortAscending = asc
                applyUserSettingsChange(updated)
            },
            onCoverSizeChange: { newSize in
                guard settings.shelfCoverSize != newSize else { return }
                var updated = settings
                updated.shelfCoverSize = newSize
                applyUserSettingsChange(updated)
            },
            onAppThemeChange: { newMode, newEInk in
                let updated = settings.applyingAppTheme(newMode, eInk: newEInk)
                applyUserSettingsChange(updated)
            },
            onOpenExtensions: {
                showExtensionsHub = true
            },
            shelfSource: shelfSource,
            onShelfSourceChange: { shelfSource = $0 },
            cloudLibrary: shelfCloudLibrary.model,
            onRefreshCloudLibrary: {
                let library = shelfCloudLibrary.model
                Task { await library.refresh() }
            },
            onRetrieveCloudBook: retrieveCloudBook,
            onDeleteCloudBook: deleteCloudBook,
            continueReadingPosition: { book in
                continueReadingPosition(
                    book,
                    pdfReflowMode: settings.pdfReflowMode,
                    onlineChapterName: book.format == .ONLINE
                        ? OnlineLibraryStore.shared.getWorkByBookId(book.id)?.nextChapterToRead()?.name
                        : nil
                )
            }
        )
    }

    // MARK: - Open / Exit Reader Auto-Sync

    private func openBookWithOptionalAutoSync(_ book: BookItem) {
        guard !isOpeningBook else { return }
        let repo = repository
        let syncCfg = repo.loadCloudSyncConfig()

        Task {
            var targetBook = book
            if syncCfg.shouldAutoSync {
                await MainActor.run {
                    isOpeningBook = true
                }
                await awaitPreOpenSync(config: syncCfg)
                let latestBooks = repo.loadBooks()
                let latestFolders = repo.loadSavedFolders()
                let latestSettings = repo.loadSettings()
                targetBook = latestBooks.first(where: { $0.id == book.id })
                    ?? latestBooks.first(where: { !book.contentHash.isEmpty && $0.contentHash == book.contentHash })
                    ?? latestBooks.first(where: { $0.localPath == book.localPath })
                    ?? book
                await MainActor.run {
                    books = latestBooks
                    savedFolders = latestFolders
                    settings = latestSettings
                    isOpeningBook = false
                }
            }

            if targetBook.format == .ONLINE {
                if targetBook.isInProgress {
                    repo.markBookOpened(bookId: targetBook.id)
                }
                let onlineWork = OnlineLibraryStore.shared.getWork(targetBook.localPath)
                    ?? OnlineLibraryStore.shared.getWorkByBookId(targetBook.id)
                    ?? {
                        guard let parsed = OnlineKeys.parseWorkKey(targetBook.localPath) else { return nil }
                        return OnlineWorkRecord(
                            sourceId: parsed.sourceId,
                            sourceName: targetBook.author,
                            workUrl: parsed.workUrl,
                            title: targetBook.title,
                            inShelf: true,
                            tags: targetBook.tags,
                            folderPath: targetBook.folderPath,
                            isMarkedRead: targetBook.isRead,
                            addedTime: targetBook.addedTime,
                            lastReadTime: targetBook.lastReadTime
                        )
                    }()
                await MainActor.run {
                    if targetBook.isInProgress {
                        reloadShelfState()
                    }
                    if let onlineWork {
                        activeOnlineWork = onlineWork
                    } else {
                        importStatus = "找不到此線上作品紀錄：\(targetBook.title)"
                        selectTab(.shelf)
                    }
                }
                return
            }

            let resolved = await repo.refreshContentTypeIfNeeded(book: targetBook)
            let opened = repo.markBookOpened(bookId: resolved.id) ?? resolved
            await MainActor.run {
                reloadShelfState()
                isReaderMenuVisible = false
                activeBook = opened
            }
        }
    }

    private func awaitPreOpenSync(config: CloudSyncConfig) async {
        let repo = repository
        let syncTask = Task.detached(priority: .userInitiated) {
            let manager = CloudSyncManager(repository: repo)
            _ = try? await manager.syncNow(
                config: config,
                syncBookFilesOverride: false,
                onConfigUpdated: { _ in },
                onProgress: { _ in }
            )
        }
        await withTaskGroup(of: Void.self) { group in
            group.addTask {
                await syncTask.value
            }
            group.addTask {
                try? await Task.sleep(nanoseconds: 8_000_000_000)
            }
            _ = await group.next()
            group.cancelAll()
        }
    }

    private func handleExitOnlineReader() {
        guard let readerTarget = activeOnlineReader else { return }
        if activeOnlineWork != nil {
            activeOnlineWork = OnlineLibraryStore.shared.getWork(readerTarget.work.workKey) ?? readerTarget.work
        }
        reloadShelfState()
        isReaderMenuVisible = false
        activeOnlineReader = nil
        triggerPostReaderAutoSync()
    }

    private func handleExitReader() {
        guard activeBook != nil else { return }
        reloadShelfState()
        isReaderMenuVisible = false
        activeBook = nil
        triggerPostReaderAutoSync()
    }

    private func triggerPostReaderAutoSync() {
        if syncCoordinator.enqueueAutoSyncIfConfigured(fullBookFiles: true) && !isImporting {
            importStatus = "正在背景自動同步閱讀進度至雲端…"
        }
    }

    // MARK: - Import Handlers

    private func handlePickedURLs(_ urls: [URL], mode: ActiveDocumentPicker) {
        guard !urls.isEmpty else { return }
        switch mode {
        case .bookFiles:
            guard !isImporting else { return }
            let targetFolder = currentBookshelfFolder
            Task {
                isImporting = true
                importStatus = "正在準備匯入 \(urls.count) 個檔案…"
                let res = await repository.importBooksFromURLs(urls, targetFolderPath: targetFolder) { cur, total, name in
                    await MainActor.run {
                        importStatus = "正在匯入 (\(cur) / \(total))：\(name)"
                        if cur % 3 == 0 { reloadShelfState() }
                    }
                }
                await MainActor.run {
                    reloadShelfState()
                    let baseMsg = formatBatchSummary(prefix: "檔案匯入", res: res)
                    let autoSynced = res.importedCount > 0 && syncCoordinator.enqueueAutoSyncIfConfigured(fullBookFiles: true)
                    importStatus = autoSynced ? "\(baseMsg) · 已於背景啟動雙向同步" : baseMsg
                    isImporting = false
                }
            }

        case .bookFolder:
            guard let folderURL = urls.first, !isImporting else { return }
            let parentFolder = currentBookshelfFolder
            Task {
                isImporting = true
                importStatus = "正在掃描資料夾內的電子書與漫畫…"
                let res = await repository.importBooksFromFolderURL(folderURL, targetParentFolder: parentFolder) { cur, total, name in
                    await MainActor.run {
                        importStatus = "正在匯入資料夾 (\(cur) / \(total))：\(name)"
                        if cur % 3 == 0 { reloadShelfState() }
                    }
                }
                await MainActor.run {
                    reloadShelfState()
                    let baseMsg = formatBatchSummary(prefix: "資料夾匯入", res: res)
                    let autoSynced = res.importedCount > 0 && syncCoordinator.enqueueAutoSyncIfConfigured(fullBookFiles: true)
                    importStatus = autoSynced ? "\(baseMsg) · 已於背景啟動雙向同步" : baseMsg
                    isImporting = false
                }
            }

        case .fontFiles:
            let (count, failed) = FontManager.importFontFiles(urls)
            if failed > 0 { SaveNotice.shared.show() }
            fontScanVersion += 1
            if count > 0 {
                importStatus = "已成功匯入 \(count) 個字體檔"
            }

        case .fontFolder:
            guard let folderURL = urls.first else { return }
            let scoped = folderURL.startAccessingSecurityScopedResource()
            defer { if scoped { folderURL.stopAccessingSecurityScopedResource() } }
            if let bookmarkData = try? folderURL.bookmarkData(options: [], includingResourceValuesForKeys: nil, relativeTo: nil) {
                var updated = settings
                updated.customFontFolderBookmark = bookmarkData.base64EncodedString()
                applyUserSettingsChange(updated)
                fontScanVersion += 1
            }
        }
    }

    private func handleOpenExternalURL(_ url: URL) {
        let scheme = url.scheme?.lowercased() ?? ""
        if scheme == "com.inkflow.reader" || url.host?.lowercased() == "oauth" {
            _ = OAuthPkceHelper.handleRedirectURL(url)
            return
        }

        if scheme == "tachiyomi" || scheme == "mihon" {
            if url.host?.lowercased() == "add-repo",
               let comps = URLComponents(url: url, resolvingAgainstBaseURL: false),
               let repoUrl = comps.queryItems?.first(where: { $0.name == "url" })?.value?.trimmingCharacters(in: .whitespacesAndNewlines),
               !repoUrl.isEmpty {
                pendingAddRepoUrl = repoUrl
                activeOnlineReader = nil
                activeOnlineWork = nil
                activeBrowseSource = nil
                activeBook = nil
                showExtensionsHub = true
            }
            return
        }

        let ext = url.pathExtension.lowercased()
        if ext == "apk" || ext == "jar" {
            activeOnlineReader = nil
            activeOnlineWork = nil
            activeBrowseSource = nil
            activeBook = nil
            showExtensionsHub = true
            Task {
                await ExtensionsModel.shared.installLocalFile(url)
            }
            return
        }

        if FontManager.fontExtensions.contains(ext) {
            let (count, failed) = FontManager.importFontFiles([url])
            if failed > 0 { SaveNotice.shared.show() }
            fontScanVersion += 1
            if count > 0 {
                importStatus = "已匯入字體：\(url.lastPathComponent)"
            }
            return
        }

        let targetFolder = currentBookshelfFolder
        Task {
            isImporting = true
            importStatus = "正在匯入：\(url.lastPathComponent)"
            let res = await repository.importBooksFromURLs([url], targetFolderPath: targetFolder) { _, _, _ in }
            await MainActor.run {
                reloadShelfState()
                let baseMsg = formatBatchSummary(prefix: "外部開啟", res: res)
                let autoSynced = res.importedCount > 0 && syncCoordinator.enqueueAutoSyncIfConfigured(fullBookFiles: true)
                importStatus = autoSynced ? "\(baseMsg) · 已於背景啟動雙向同步" : baseMsg
                isImporting = false
                if res.importedCount == 1, let newest = books.first {
                    activeBook = newest
                }
            }
        }
    }

    private func triggerScanDroppedFiles(showFeedbackWhenZero: Bool) {
        Task {
            let res = await repository.scanDroppedFilesInDocuments()
            let count = res.importedCount
            await MainActor.run {
                if count > 0 {
                    books = repository.loadBooks()
                    let autoSynced = syncCoordinator.enqueueAutoSyncIfConfigured(fullBookFiles: true)
                    let baseMsg = "已從「檔案 → Readify」匯入 \(count) 本書" + droppedFailureSuffix(res)
                    importStatus = autoSynced ? "\(baseMsg) · 已於背景啟動雙向同步" : baseMsg
                } else if res.shelfNotSaved {
                    importStatus = droppedFailureMessage(res)
                } else if showFeedbackWhenZero {
                    importStatus = "「檔案 → Readify」根目錄目前沒有待匯入的新書檔"
                }
            }
        }
    }

    private func droppedFailureMessage(_ res: BatchImportResult) -> String {
        "「檔案 → Readify」有 \(res.failedCount) 個檔案沒有存到書架，已放回原處，請確認儲存空間"
    }

    private func droppedFailureSuffix(_ res: BatchImportResult) -> String {
        res.shelfNotSaved ? "；另有 \(res.failedCount) 個沒有存到書架，已放回原處，請確認儲存空間" : ""
    }

    private func formatBatchSummary(prefix: String, res: BatchImportResult) -> String {
        if res.importedCount == 0 && res.skippedDuplicateCount == 0 && res.unsupportedCount == 0 && res.failedCount == 0 {
            return "\(prefix)內找不到支援的電子書或漫畫檔案"
        }
        if res.importedCount == 1 && res.skippedDuplicateCount == 0 && res.unsupportedCount == 0 && res.failedCount == 0,
           let title = res.lastImportedTitle {
            return "已成功匯入「\(title)」"
        }
        var parts: [String] = ["成功 \(res.importedCount) 本"]
        if res.skippedDuplicateCount > 0 { parts.append("略過重複 \(res.skippedDuplicateCount) 本") }
        if res.unsupportedCount > 0 { parts.append("不支援格式 \(res.unsupportedCount) 個") }
        if res.failedCount > 0 { parts.append("失敗 \(res.failedCount) 個") }
        let summary = "\(prefix)完成：\(parts.joined(separator: "、"))"
        return res.shelfNotSaved ? "\(summary)。沒有存到書架，請確認儲存空間" : summary
    }
}
