import SwiftUI
import UIKit

struct OnlineWorkScreen: View {
    let initialWork: OnlineWorkRecord
    let repository: AppRepository
    let eInkMode: Bool
    let onStartReadingChapter: (OnlineWorkRecord, SourceChapter) -> Void
    let onBookshelfChanged: () -> Void
    let onBack: () -> Void

    @State private var work: OnlineWorkRecord
    @State private var loading = false
    @State private var errorMessage: String?
    @State private var challengeUrl: URL?
    @State private var browserTarget: SourceWebBrowserTarget?
    @State private var reverseChapterOrder = false
    @State private var downloadingChapterUrl: String?
    @State private var downloadStatusText: String?

    init(
        initialWork: OnlineWorkRecord,
        repository: AppRepository,
        eInkMode: Bool,
        onStartReadingChapter: @escaping (OnlineWorkRecord, SourceChapter) -> Void,
        onBookshelfChanged: @escaping () -> Void,
        onBack: @escaping () -> Void
    ) {
        self.initialWork = initialWork
        self.repository = repository
        self.eInkMode = eInkMode
        self.onStartReadingChapter = onStartReadingChapter
        self.onBookshelfChanged = onBookshelfChanged
        self.onBack = onBack
        _work = State(initialValue: OnlineLibraryStore.shared.getWork(initialWork.workKey) ?? initialWork)
    }

    private var bgColor: Color { eInkMode ? .white : Color(uiColor: .systemBackground) }
    private var fgColor: Color { eInkMode ? .black : .primary }

    private var displayedChapters: [SourceChapter] {
        reverseChapterOrder ? work.chapters.reversed() : work.chapters
    }

    var body: some View {
        ZStack {
            bgColor.ignoresSafeArea()

            VStack(spacing: 0) {
                topBar

                if loading {
                    ProgressView()
                        .progressViewStyle(.linear)
                        .padding(.horizontal, 14)
                }

                List {
                    Section {
                        VStack(alignment: .leading, spacing: 12) {
                            HStack(alignment: .top, spacing: 14) {
                                SourceCoverView(
                                    sourceId: work.sourceId,
                                    url: work.thumbnailUrl,
                                    eInkMode: eInkMode
                                )
                                .frame(width: 108)

                                VStack(alignment: .leading, spacing: 5) {
                                    Text(verbatim: work.title)
                                        .font(.headline.weight(.bold))
                                        .foregroundStyle(fgColor)
                                    if let author = work.author, !author.isEmpty {
                                        Text(verbatim: author)
                                            .font(.subheadline)
                                            .foregroundStyle(.secondary)
                                    }
                                    if let artist = work.artist, !artist.isEmpty, artist != work.author {
                                        Text("繪者：\(artist)")
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                    }
                                    Text("\(OnlineWorkRecord.statusLabel(work.status)) · \(work.sourceName)")
                                        .font(.caption.weight(.medium))
                                        .foregroundStyle(Color.accentColor)
                                    if !work.chapters.isEmpty {
                                        Text("共 \(work.chapters.count) 話 · 未讀 \(work.unreadChapterCount) 話")
                                            .font(.caption2)
                                            .foregroundStyle(.secondary)
                                    }
                                }
                            }

                            HStack(spacing: 10) {
                                if work.inShelf {
                                    Button {
                                        work = OnlineLibraryStore.shared.setInShelf(
                                            work: work,
                                            inShelf: false,
                                            repository: repository
                                        )
                                        onBookshelfChanged()
                                    } label: {
                                        Label("已在書架（移除）", systemImage: "bookmark.fill")
                                            .frame(maxWidth: .infinity)
                                    }
                                    .buttonStyle(.bordered)
                                } else {
                                    Button {
                                        Task {
                                            var coverBytes: Data?
                                            if let thumb = work.thumbnailUrl, !thumb.isEmpty {
                                                coverBytes = await SourceCoverView.fetchRawCoverData(
                                                    sourceId: work.sourceId,
                                                    url: thumb
                                                )
                                            }
                                            work = OnlineLibraryStore.shared.setInShelf(
                                                work: work,
                                                inShelf: true,
                                                tags: [work.sourceName],
                                                coverData: coverBytes,
                                                repository: repository
                                            )
                                            onBookshelfChanged()
                                        }
                                    } label: {
                                        Label("加入書架", systemImage: "bookmark")
                                            .frame(maxWidth: .infinity)
                                    }
                                    .buttonStyle(.bordered)
                                }

                                let nextCh = work.nextChapterToRead()
                                Button {
                                    if let nextCh {
                                        let saved = OnlineLibraryStore.shared.upsertWork(work, repository: repository)
                                        onStartReadingChapter(saved, nextCh)
                                    }
                                } label: {
                                    Label(work.computedReadingProgress > 0 ? "繼續閱讀" : "開始閱讀", systemImage: "play.fill")
                                        .frame(maxWidth: .infinity)
                                }
                                .buttonStyle(.borderedProminent)
                                .disabled(nextCh == nil)
                            }

                            if let err = errorMessage {
                                VStack(alignment: .leading, spacing: 6) {
                                    Text(err).font(.footnote).foregroundStyle(.red)
                                    if let verifyURL = challengeUrl {
                                        Button("開啟內建瀏覽器驗證或查看") {
                                            browserTarget = SourceWebBrowserTarget(title: work.title, url: verifyURL)
                                        }
                                        .font(.footnote.weight(.semibold))
                                    }
                                }
                            }

                            if let dlMsg = downloadStatusText {
                                Text(dlMsg)
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(Color.accentColor)
                            }

                            if let genre = work.genre, !genre.isEmpty {
                                Text(verbatim: genre)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }

                            if let desc = work.description, !desc.isEmpty {
                                Text(verbatim: desc)
                                    .font(.footnote)
                                    .foregroundStyle(fgColor.opacity(0.88))
                            }
                        }
                        .padding(.vertical, 4)
                    }

                    Section {
                        ForEach(displayedChapters) { ch in
                            chapterRow(ch)
                        }
                    } header: {
                        HStack {
                            Text("章節清單 (\(work.chapters.count))")
                            Spacer()
                            Button {
                                reverseChapterOrder.toggle()
                            } label: {
                                Label(reverseChapterOrder ? "舊→新" : "新→舊", systemImage: "arrow.up.arrow.down")
                                    .font(.caption)
                            }
                        }
                    }
                }
                .listStyle(.insetGrouped)
                .refreshable {
                    await refreshWorkFromSource()
                }
            }
        }
        .task {
            if let latest = OnlineLibraryStore.shared.getWork(work.workKey) {
                work = latest
            }
            await refreshWorkFromSource()
        }
        .onAppear {
            if let latest = OnlineLibraryStore.shared.getWork(work.workKey) {
                work = latest
            }
        }
        .sheet(item: $browserTarget) { target in
            SourceWebBrowserSheet(target: target) {
                Task { await refreshWorkFromSource() }
            }
        }
    }

    private var topBar: some View {
        HStack(spacing: 8) {
            Button(action: onBack) {
                Image(systemName: "chevron.left")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(fgColor)
                    .frame(width: 36, height: 36)
            }

            Text(verbatim: work.title)
                .font(.headline.weight(.bold))
                .foregroundStyle(fgColor)
                .lineLimit(1)

            Spacer()

            Button {
                Task { await refreshWorkFromSource() }
            } label: {
                Image(systemName: "arrow.clockwise")
                    .font(.system(size: 16))
                    .foregroundStyle(fgColor)
                    .frame(width: 34, height: 34)
            }
            .disabled(loading)

            Button {
                Task {
                    if let webStr = try? await ExtensionRuntime.shared.client.mangaWebURL(
                        work.sourceId,
                        manga: work.toSourceManga()
                    ), let webURL = URL(string: webStr), webStr.hasPrefix("http") {
                        browserTarget = SourceWebBrowserTarget(title: work.title, url: webURL)
                    }
                }
            } label: {
                Image(systemName: "safari")
                    .font(.system(size: 16))
                    .foregroundStyle(fgColor)
                    .frame(width: 34, height: 34)
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
    }

    @ViewBuilder
    private func chapterRow(_ ch: SourceChapter) -> some View {
        let prog = work.chapterProgress[ch.url]
        let isRead = prog?.read == true
        let isDownloading = downloadingChapterUrl == ch.url

        HStack(spacing: 10) {
            Button {
                let saved = OnlineLibraryStore.shared.upsertWork(work, repository: repository)
                onStartReadingChapter(saved, ch)
            } label: {
                VStack(alignment: .leading, spacing: 3) {
                    Text(verbatim: ch.name)
                        .font(.subheadline.weight(isRead ? .regular : .medium))
                        .foregroundStyle(isRead ? Color.secondary : fgColor)
                        .lineLimit(2)
                    HStack(spacing: 6) {
                        if ch.dateUpload > 0 {
                            Text(Date(timeIntervalSince1970: Double(ch.dateUpload) / 1000.0), style: .date)
                        }
                        if let scanlator = ch.scanlator, !scanlator.isEmpty {
                            Text(verbatim: scanlator)
                        }
                        if !isRead, let p = prog, p.lastPageRead > 0 {
                            Text("第 \(p.lastPageRead + 1) 頁")
                        }
                        if isRead {
                            Text("已讀")
                        }
                    }
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .buttonStyle(.plain)

            Button {
                OnlineLibraryStore.shared.upsertWork(work, repository: repository)
                if let updated = OnlineLibraryStore.shared.setChapterReadStatus(
                    workKey: work.workKey,
                    chapterUrl: ch.url,
                    read: !isRead,
                    repository: repository
                ) {
                    work = updated
                }
                onBookshelfChanged()
            } label: {
                Image(systemName: isRead ? "checkmark.circle.fill" : "circle")
                    .foregroundStyle(isRead ? Color.accentColor : Color.secondary)
            }
            .buttonStyle(.borderless)

            Button {
                Task {
                    downloadingChapterUrl = ch.url
                    downloadStatusText = "正在下載「\(ch.name)」…"
                    do {
                        _ = try await OnlineLibraryStore.shared.downloadChapterAsLocalCbz(
                            work: work,
                            chapter: ch,
                            repository: repository
                        ) { cur, total in
                            Task { @MainActor in
                                downloadStatusText = "正在下載「\(ch.name)」(\(cur) / \(total))…"
                            }
                        }
                        downloadStatusText = "已下載「\(ch.name)」至本機書架 (.cbz)"
                        onBookshelfChanged()
                    } catch {
                        downloadStatusText = "下載失敗：\(ExtensionsModel.describe(error))"
                    }
                    downloadingChapterUrl = nil
                }
            } label: {
                if isDownloading {
                    ProgressView().controlSize(.small)
                } else {
                    Image(systemName: "arrow.down.circle")
                        .foregroundStyle(.secondary)
                }
            }
            .buttonStyle(.borderless)
            .disabled(downloadingChapterUrl != nil)
        }
        .swipeActions(edge: .leading) {
            Button(isRead ? "標為未讀" : "標為已讀") {
                OnlineLibraryStore.shared.upsertWork(work, repository: repository)
                if let updated = OnlineLibraryStore.shared.setChapterReadStatus(
                    workKey: work.workKey,
                    chapterUrl: ch.url,
                    read: !isRead,
                    repository: repository
                ) {
                    work = updated
                }
                onBookshelfChanged()
            }
            .tint(.accentColor)
        }
    }

    private func refreshWorkFromSource() async {
        loading = true
        defer { loading = false }
        do {
            try await ExtensionRuntime.shared.start()
            let update = try await ExtensionRuntime.shared.client.mangaUpdate(
                work.sourceId,
                manga: work.toSourceManga(),
                chapters: work.chapters
            )
            let updated = work.mergedWithSourceManga(update.manga, newChapters: update.chapters)
            work = OnlineLibraryStore.shared.upsertWork(updated, repository: repository)
            errorMessage = nil
            challengeUrl = nil
            onBookshelfChanged()
        } catch {
            if let hostErr = error as? HostError, let rawUrl = hostErr.url, let parsed = URL(string: rawUrl) {
                challengeUrl = parsed
            }
            errorMessage = ExtensionsModel.describe(error)
        }
    }
}

// MARK: - Online Reader Screen (Respects iPhone Top Status Bar Safe Area per v1.1.7!)

struct OnlineReaderScreen: View {
    let initialWork: OnlineWorkRecord
    let initialChapter: SourceChapter
    let repository: AppRepository
    let settings: ReaderSettings
    let onMenuVisibilityChange: (Bool) -> Void
    let onExitReader: () -> Void

    @State private var currentWork: OnlineWorkRecord
    @State private var currentChapter: SourceChapter
    @State private var pages: [SourcePage] = []
    @State private var currentPageIndex: Int = 0
    @State private var isLoading = true
    @State private var errorMessage: String?
    @State private var showMenu = false
    @State private var isVerticalScrollMode = false

    init(
        initialWork: OnlineWorkRecord,
        initialChapter: SourceChapter,
        repository: AppRepository,
        settings: ReaderSettings,
        onMenuVisibilityChange: @escaping (Bool) -> Void,
        onExitReader: @escaping () -> Void
    ) {
        self.initialWork = initialWork
        self.initialChapter = initialChapter
        self.repository = repository
        self.settings = settings
        self.onMenuVisibilityChange = onMenuVisibilityChange
        self.onExitReader = onExitReader
        _currentWork = State(initialValue: initialWork)
        _currentChapter = State(initialValue: initialChapter)
    }

    private var chapterPos: Int? {
        currentWork.chapters.firstIndex(where: { $0.url == currentChapter.url })
    }

    private var prevStoryChapter: SourceChapter? {
        guard let pos = chapterPos, pos + 1 < currentWork.chapters.count else { return nil }
        return currentWork.chapters[pos + 1]
    }

    private var nextStoryChapter: SourceChapter? {
        guard let pos = chapterPos, pos > 0 else { return nil }
        return currentWork.chapters[pos - 1]
    }

    private var canvasBg: Color { settings.eInkMode ? .white : .black }
    private var hudBg: Color { settings.eInkMode ? .white : Color(red: 0.08, green: 0.09, blue: 0.11).opacity(0.92) }
    private var hudFg: Color { settings.eInkMode ? .black : .white }

    var body: some View {
        ZStack {
            // Only the background color extends edge-to-edge; reader canvas & HUD stay inside Safe Area (v1.1.7)
            canvasBg.ignoresSafeArea()

            VolumePageTurnBridge(
                enabled: settings.volumeKeyPageTurn,
                onVolumeNext: {
                    if !pages.isEmpty && currentPageIndex + 1 < pages.count {
                        currentPageIndex += 1
                        persistProgress(currentPageIndex)
                    }
                },
                onVolumePrev: {
                    if !pages.isEmpty && currentPageIndex > 0 {
                        currentPageIndex -= 1
                        persistProgress(currentPageIndex)
                    }
                }
            )
            .frame(width: 0, height: 0)

            if isLoading {
                ProgressView()
                    .tint(hudFg)
            } else if let err = errorMessage {
                VStack(spacing: 14) {
                    Text(err)
                        .foregroundStyle(hudFg)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 24)
                    HStack(spacing: 12) {
                        Button("返回", action: onExitReader)
                            .buttonStyle(.bordered)
                        Button("重試") {
                            Task { await loadChapterPages() }
                        }
                        .buttonStyle(.borderedProminent)
                    }
                }
            } else if !pages.isEmpty {
                if isVerticalScrollMode {
                    ScrollViewReader { proxy in
                        ScrollView {
                            LazyVStack(spacing: 0) {
                                ForEach(pages) { page in
                                    OnlineZoomablePageView(
                                        sourceId: currentWork.sourceId,
                                        page: page,
                                        eInkMode: settings.eInkMode,
                                        fitHeight: false,
                                        onToggleMenu: toggleMenu
                                    )
                                    .id(page.index)
                                    .onAppear {
                                        currentPageIndex = page.index
                                        persistProgress(page.index)
                                    }
                                }
                                if let next = nextStoryChapter {
                                    Button("下一話：\(next.name)") {
                                        currentChapter = next
                                        Task { await loadChapterPages() }
                                    }
                                    .buttonStyle(.borderedProminent)
                                    .padding(24)
                                }
                            }
                        }
                        .onAppear {
                            proxy.scrollTo(currentPageIndex, anchor: .top)
                        }
                    }
                } else {
                    TabView(selection: $currentPageIndex) {
                        ForEach(pages) { page in
                            OnlineZoomablePageView(
                                sourceId: currentWork.sourceId,
                                page: page,
                                eInkMode: settings.eInkMode,
                                fitHeight: true,
                                onToggleMenu: toggleMenu
                            )
                            .tag(page.index)
                        }
                    }
                    .tabViewStyle(.page(indexDisplayMode: .never))
                    .onChange(of: currentPageIndex) { newIdx in
                        persistProgress(newIdx)
                    }
                }
            }

            if showMenu {
                VStack(spacing: 0) {
                    HStack(spacing: 8) {
                        Button(action: onExitReader) {
                            Image(systemName: "chevron.left")
                                .font(.system(size: 17, weight: .semibold))
                                .foregroundStyle(hudFg)
                                .frame(width: 38, height: 38)
                        }

                        VStack(alignment: .leading, spacing: 2) {
                            Text(verbatim: currentWork.title)
                                .font(.subheadline.weight(.bold))
                                .foregroundStyle(hudFg)
                                .lineLimit(1)
                            Text(verbatim: currentChapter.name)
                                .font(.caption)
                                .foregroundStyle(hudFg.opacity(0.75))
                                .lineLimit(1)
                        }

                        Spacer()

                        Button {
                            isVerticalScrollMode.toggle()
                        } label: {
                            Label(isVerticalScrollMode ? "條漫捲動" : "左右翻頁", systemImage: "arrow.up.and.down.text.horizontal")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(hudFg)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 6)
                                .background(hudFg.opacity(0.14))
                                .clipShape(Capsule())
                        }
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 8)
                    .background(hudBg)

                    Spacer()

                    VStack(spacing: 10) {
                        if pages.count > 1 {
                            Text("第 \(min(currentPageIndex + 1, pages.count)) / \(pages.count) 頁")
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(hudFg)

                            Slider(
                                value: Binding(
                                    get: { Double(min(max(0, currentPageIndex), max(0, pages.count - 1))) },
                                    set: { val in
                                        let idx = min(max(0, Int(val.rounded())), max(0, pages.count - 1))
                                        currentPageIndex = idx
                                        persistProgress(idx)
                                    }
                                ),
                                in: 0...Double(max(1, pages.count - 1)),
                                step: 1
                            )
                        }

                        HStack {
                            Button("上一話") {
                                if let prev = prevStoryChapter {
                                    currentChapter = prev
                                    Task { await loadChapterPages() }
                                }
                            }
                            .buttonStyle(.bordered)
                            .tint(hudFg)
                            .disabled(prevStoryChapter == nil)

                            Spacer()

                            Button("下一話") {
                                if let next = nextStoryChapter {
                                    currentChapter = next
                                    Task { await loadChapterPages() }
                                }
                            }
                            .buttonStyle(.borderedProminent)
                            .disabled(nextStoryChapter == nil)
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
                    .background(hudBg)
                }
            }
        }
        .preferredColorScheme(settings.eInkMode ? .light : .dark)
        .task {
            await loadChapterPages()
        }
    }

    private func toggleMenu() {
        showMenu.toggle()
        onMenuVisibilityChange(showMenu)
    }

    private func loadChapterPages() async {
        isLoading = true
        errorMessage = nil
        pages = []
        do {
            try await ExtensionRuntime.shared.start()
            let fetched = try await ExtensionRuntime.shared.client.pages(currentWork.sourceId, chapter: currentChapter)
            if fetched.isEmpty {
                errorMessage = "此章節沒有頁面內容"
            } else {
                let saved = currentWork.chapterProgress[currentChapter.url]
                let startIdx: Int
                if let saved, !saved.read, saved.lastPageRead >= 0, saved.lastPageRead < fetched.count {
                    startIdx = saved.lastPageRead
                } else {
                    startIdx = 0
                }
                pages = fetched
                currentPageIndex = startIdx
                persistProgress(startIdx)
            }
        } catch {
            errorMessage = ExtensionsModel.describe(error)
        }
        isLoading = false
    }

    private func persistProgress(_ pageIdx: Int) {
        guard !pages.isEmpty else { return }
        let clamped = min(max(0, pageIdx), pages.count - 1)
        if let updated = OnlineLibraryStore.shared.saveChapterProgress(
            workKey: currentWork.workKey,
            chapterUrl: currentChapter.url,
            pageIndex: clamped,
            pageCount: pages.count,
            repository: repository
        ) {
            currentWork = updated
        }
    }
}

private struct OnlineZoomablePageView: View {
    let sourceId: String
    let page: SourcePage
    let eInkMode: Bool
    let fitHeight: Bool
    let onToggleMenu: () -> Void

    @State private var image: UIImage?
    @State private var errorText: String?
    @State private var reloadTick = 0
    @State private var scale: CGFloat = 1.0

    private var fg: Color { eInkMode ? .black : .white }

    var body: some View {
        Group {
            if let image {
                Image(uiImage: image)
                    .resizable()
                    .aspectRatio(contentMode: fitHeight ? .fit : .fill)
                    .scaleEffect(scale)
                    .onTapGesture(count: 2) {
                        withAnimation(.easeInOut(duration: 0.2)) {
                            scale = scale > 1.05 ? 1.0 : 2.2
                        }
                    }
                    .onTapGesture(count: 1) {
                        onToggleMenu()
                    }
                    .gesture(
                        MagnificationGesture()
                            .onChanged { val in
                                if fitHeight {
                                    scale = min(4.0, max(1.0, val))
                                }
                            }
                            .onEnded { _ in
                                if scale < 1.05 {
                                    withAnimation { scale = 1.0 }
                                }
                            }
                    )
            } else if let errorText {
                VStack(spacing: 10) {
                    Text("第 \(page.index + 1) 頁：\(errorText)")
                        .font(.caption)
                        .foregroundStyle(fg)
                        .multilineTextAlignment(.center)
                    Button("重試") { reloadTick += 1 }
                        .buttonStyle(.bordered)
                }
                .padding(24)
                .frame(maxWidth: .infinity, minHeight: 220)
                .contentShape(Rectangle())
                .onTapGesture { onToggleMenu() }
            } else {
                VStack(spacing: 8) {
                    ProgressView().tint(fg)
                    Text("第 \(page.index + 1) 頁")
                        .font(.caption2)
                        .foregroundStyle(fg.opacity(0.7))
                }
                .padding(32)
                .frame(maxWidth: .infinity, minHeight: 240)
                .contentShape(Rectangle())
                .onTapGesture { onToggleMenu() }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: fitHeight ? .infinity : nil)
        .task(id: reloadTick) {
            errorText = nil
            do {
                let file = try await ExtensionRuntime.shared.client.fetchImage(sourceId, page: page)
                let loaded = await Task.detached(priority: .userInitiated) { () -> UIImage? in
                    defer { try? FileManager.default.removeItem(atPath: file.path) }
                    return UIImage(contentsOfFile: file.path)
                }.value
                if let loaded {
                    image = loaded
                } else {
                    errorText = "無法解碼圖片"
                }
            } catch {
                errorText = ExtensionsModel.describe(error)
            }
        }
    }
}
