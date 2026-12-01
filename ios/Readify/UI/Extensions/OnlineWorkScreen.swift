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
                                                tags: work.tags,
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

// MARK: - Unified Online Comic Reader Screen (Respects iPhone Top Status Bar Safe Area + Full Spread/Curl Engine)

struct OnlineReaderScreen: View {
    let initialWork: OnlineWorkRecord
    let initialChapter: SourceChapter
    let repository: AppRepository
    let settings: ReaderSettings
    let onSettingsChange: (ReaderSettings) -> Void
    let onMenuVisibilityChange: (Bool) -> Void
    let onExitReader: () -> Void

    @Environment(\.colorScheme) private var systemColorScheme
    @StateObject private var turnController = ReaderTurnController()

    @State private var currentWork: OnlineWorkRecord
    @State private var currentChapter: SourceChapter
    @State private var pages: [SourcePage] = []
    @State private var currentPageIndex: Int = 0
    @State private var isLoading = true
    @State private var errorMessage: String?

    @State private var viewportW: CGFloat = 0
    @State private var viewportH: CGFloat = 0
    @State private var isDualPage = false
    @State private var imageCache: [Int: UIImage] = [:]

    @State private var showMenu = false
    @State private var showSettingsSheet = false
    @State private var showTapZoneSheet = false
    @State private var toastMessage: String?
    @State private var isVerticalScrollMode = false
    @State private var stripScale: CGFloat = 1.0
    @State private var stripBaseScale: CGFloat = 1.0
    @State private var hasExited = false

    init(
        initialWork: OnlineWorkRecord,
        initialChapter: SourceChapter,
        repository: AppRepository,
        settings: ReaderSettings,
        onSettingsChange: @escaping (ReaderSettings) -> Void,
        onMenuVisibilityChange: @escaping (Bool) -> Void,
        onExitReader: @escaping () -> Void
    ) {
        self.initialWork = initialWork
        self.initialChapter = initialChapter
        self.repository = repository
        self.settings = settings
        self.onSettingsChange = onSettingsChange
        self.onMenuVisibilityChange = onMenuVisibilityChange
        self.onExitReader = onExitReader
        _currentWork = State(initialValue: initialWork)
        _currentChapter = State(initialValue: initialChapter)
    }

    private var totalPages: Int { pages.count }
    private var isRtlFlow: Bool { settings.comicRtl }
    private var useDarkCanvas: Bool {
        settings.isEffectiveDarkTheme(systemDark: systemColorScheme == .dark)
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

    private var canvasBg: Color {
        if settings.eInkMode { return .white }
        return Color(uiColor: UIColor(hex: useDarkCanvas ? 0x14171A : 0xF4F5F7))
    }

    private var canvasFg: Color {
        if settings.eInkMode { return .black }
        return useDarkCanvas ? .white : Color(uiColor: UIColor(hex: 0x1F2328))
    }

    private var prefetchKey: String {
        "\(currentChapter.url)|\(pages.count)|\(currentPageIndex)|\(isDualPage)|\(isVerticalScrollMode)"
    }

    private func buildSpread(startIdx: Int?) -> VisualSpreadImages? {
        guard let idx = startIdx,
              let (firstIdx, secondIdx) = ComicSpreadMath.spreadIndices(
                  startIdx: idx,
                  totalPages: totalPages,
                  isDualPage: isDualPage
              ) else {
            return nil
        }
        return VisualSpreadImages(
            firstPageIndex: firstIdx,
            secondPageIndex: secondIdx,
            firstImage: imageCache[firstIdx],
            secondImage: secondIdx.flatMap { imageCache[$0] },
            totalPages: totalPages
        )
    }

    var body: some View {
        ZStack {
            // Only the background color extends edge-to-edge; reader canvas & HUD stay inside Safe Area (v1.1.7)
            canvasBg.ignoresSafeArea()

            VolumePageTurnBridge(
                enabled: settings.volumeKeyPageTurn,
                onVolumeNext: {
                    if isVerticalScrollMode {
                        if !pages.isEmpty && currentPageIndex + 1 < pages.count {
                            currentPageIndex += 1
                            persistProgress(currentPageIndex)
                        }
                    } else {
                        turnController.triggerNext?()
                    }
                },
                onVolumePrev: {
                    if isVerticalScrollMode {
                        if !pages.isEmpty && currentPageIndex > 0 {
                            currentPageIndex -= 1
                            persistProgress(currentPageIndex)
                        }
                    } else {
                        turnController.triggerPrev?()
                    }
                }
            )
            .frame(width: 1, height: 1)
            .allowsHitTesting(false)

            if isLoading {
                VStack(spacing: 12) {
                    ProgressView()
                        .tint(canvasFg)
                    Text("正在載入「\(currentChapter.name)」…")
                        .font(.subheadline)
                        .foregroundStyle(canvasFg)
                        .lineLimit(1)
                }
            } else if let err = errorMessage {
                VStack(spacing: 14) {
                    Text(err)
                        .foregroundStyle(canvasFg)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 24)
                    HStack(spacing: 12) {
                        Button("返回", action: exitSafely)
                            .buttonStyle(.bordered)
                        Button("重試") {
                            Task { await loadChapterPages() }
                        }
                        .buttonStyle(.borderedProminent)
                    }
                }
            } else if !pages.isEmpty {
                if isVerticalScrollMode {
                    GeometryReader { geo in
                        ScrollViewReader { proxy in
                            ScrollView(stripScale > 1.02 ? [.vertical, .horizontal] : .vertical) {
                                LazyVStack(spacing: 0) {
                                    ForEach(pages) { page in
                                        OnlineStripPageView(
                                            sourceId: currentWork.sourceId,
                                            page: page,
                                            cachedImage: imageCache[page.index],
                                            fgColor: canvasFg,
                                            onImageLoaded: { img in
                                                imageCache[page.index] = img
                                            },
                                            onDoubleTapStrip: {
                                                withAnimation(.easeInOut(duration: 0.2)) {
                                                    let next: CGFloat = stripScale > 1.05 ? 1.0 : 2.0
                                                    stripScale = next
                                                    stripBaseScale = next
                                                }
                                            },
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
                                .frame(width: max(1, geo.size.width * stripScale))
                            }
                            .simultaneousGesture(
                                MagnificationGesture()
                                    .onChanged { val in
                                        stripScale = min(4.0, max(1.0, stripBaseScale * val))
                                    }
                                    .onEnded { _ in
                                        if stripScale < 1.04 {
                                            withAnimation(.easeOut(duration: 0.15)) {
                                                stripScale = 1.0
                                            }
                                            stripBaseScale = 1.0
                                        } else {
                                            stripBaseScale = stripScale
                                        }
                                    }
                            )
                            .onAppear {
                                proxy.scrollTo(currentPageIndex, anchor: .top)
                            }
                        }
                    }
                } else {
                    VisualPageCanvasRepresentable(
                        settings: settings,
                        rtlFlow: isRtlFlow,
                        invertPdfColors: false,
                        currentSpread: buildSpread(startIdx: currentPageIndex),
                        nextSpread: buildSpread(startIdx: ComicSpreadMath.nextStartIndex(
                            currentIdx: currentPageIndex,
                            totalPages: totalPages,
                            isDualPage: isDualPage
                        )),
                        prevSpread: buildSpread(startIdx: ComicSpreadMath.prevStartIndex(
                            currentIdx: currentPageIndex,
                            totalPages: totalPages,
                            isDualPage: isDualPage
                        )),
                        turnController: turnController,
                        onRequestNextSpread: {
                            if let nextIdx = ComicSpreadMath.nextStartIndex(
                                currentIdx: currentPageIndex,
                                totalPages: totalPages,
                                isDualPage: isDualPage
                            ) {
                                currentPageIndex = nextIdx
                                return true
                            } else {
                                if let next = nextStoryChapter {
                                    showToast("本話已結束（點擊選單可前往下一話：\(next.name)）")
                                } else {
                                    showToast("已經是最後一頁了")
                                }
                                return false
                            }
                        },
                        onRequestPrevSpread: {
                            if let prevIdx = ComicSpreadMath.prevStartIndex(
                                currentIdx: currentPageIndex,
                                totalPages: totalPages,
                                isDualPage: isDualPage
                            ) {
                                currentPageIndex = prevIdx
                                return true
                            } else {
                                showToast("已經是第一頁了")
                                return false
                            }
                        },
                        onToggleMenu: toggleMenu,
                        onBoundaryReached: { isEnd in
                            if isEnd {
                                if let next = nextStoryChapter {
                                    showToast("本話已結束（可在選單前往下一話：\(next.name)）")
                                } else {
                                    showToast("已經是最後一頁了")
                                }
                            } else if isRtlFlow {
                                showToast("已經是第一頁（右翻左模式：向右滑＝下一頁）")
                            } else {
                                showToast("已經是第一頁了")
                            }
                        },
                        onViewportReady: { w, h, dual in
                            viewportW = w
                            viewportH = h
                            isDualPage = dual
                        }
                    )
                }
            }

            if let toast = toastMessage {
                VStack {
                    Spacer()
                    ToastBannerView(message: toast)
                        .padding(.bottom, showMenu ? 140 : 48)
                }
            }

            if showMenu {
                menuOverlay
            }
        }
        .preferredColorScheme(settings.preferredSwiftUIColorScheme)
        .onAppear {
            onMenuVisibilityChange(showMenu)
        }
        .onDisappear {
            imageCache.removeAll()
        }
        .onChange(of: currentPageIndex) { newIdx in
            persistProgress(newIdx)
        }
        .onChange(of: isDualPage) { _ in
            // Keep currentPageIndex intact on rotation:
            // Page 3 (idx 2) -> Pages 3 & 4; Page 6 (idx 5) -> Pages 6 & 7.
            persistProgress(currentPageIndex)
        }
        .task(id: currentChapter.url) {
            await loadChapterPages()
        }
        .task(id: prefetchKey) {
            if !isVerticalScrollMode {
                await prefetchSpreadPages()
            }
        }
        .sheet(isPresented: $showSettingsSheet) {
            VisualSettingsSheet(
                isPdf: false,
                settings: settings,
                onSettingsChange: onSettingsChange,
                onSwitchToPdfReflow: nil,
                isVerticalScrollMode: isVerticalScrollMode,
                onToggleVerticalScrollMode: { isVerticalScrollMode = $0 }
            )
        }
        .sheet(isPresented: $showTapZoneSheet) {
            TapZoneEditorSheet(
                tapZones: settings.tapZones,
                leftPresetTitle: "左翻右預設",
                rightPresetTitle: "日漫右翻左",
                onUpdateTapZones: { updated in
                    var copy = settings
                    copy.tapZones = updated
                    onSettingsChange(copy)
                }
            )
        }
    }

    private var menuOverlay: some View {
        let barBg: Color = settings.eInkMode ? .white : Color(uiColor: .systemBackground).opacity(0.96)
        let barFg: Color = settings.eInkMode ? .black : .primary
        let spreadText: String = {
            if !isVerticalScrollMode, isDualPage, currentPageIndex + 1 < totalPages {
                return "\(currentPageIndex + 1)-\(currentPageIndex + 2)"
            }
            return "\(min(currentPageIndex + 1, max(1, totalPages)))"
        }()

        return VStack(spacing: 0) {
            VStack(spacing: 6) {
                HStack(spacing: 8) {
                    Button(action: exitSafely) {
                        Image(systemName: "chevron.left")
                            .font(.title3.weight(.semibold))
                            .foregroundStyle(barFg)
                            .frame(width: 38, height: 38)
                    }

                    VStack(alignment: .leading, spacing: 2) {
                        Text(verbatim: currentWork.title)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(barFg)
                            .lineLimit(1)
                        Text("\(currentChapter.name) · 第 \(spreadText) / \(totalPages) 頁")
                            .font(.caption2)
                            .foregroundStyle(barFg.opacity(0.7))
                            .lineLimit(1)
                    }

                    Spacer()
                }
                .padding(.horizontal, 8)

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        if !isVerticalScrollMode {
                            SelectableChip(
                                label: settings.comicRtl ? "右翻左(日漫)" : "左翻右",
                                selected: settings.comicRtl,
                                eInkMode: settings.eInkMode
                            ) {
                                var copy = settings
                                copy.comicRtl.toggle()
                                onSettingsChange(copy)
                            }

                            SelectableChip(
                                label: settings.dualPageMode.label,
                                selected: settings.dualPageMode == .DUAL || isDualPage,
                                eInkMode: settings.eInkMode
                            ) {
                                var copy = settings
                                switch settings.dualPageMode {
                                case .AUTO: copy.dualPageMode = .DUAL
                                case .DUAL: copy.dualPageMode = .SINGLE
                                case .SINGLE: copy.dualPageMode = .AUTO
                                }
                                onSettingsChange(copy)
                            }

                            if isDualPage && totalPages > 1 {
                                SelectableChip(
                                    label: "跨頁-1頁",
                                    selected: false,
                                    eInkMode: settings.eInkMode
                                ) {
                                    currentPageIndex = ComicSpreadMath.shiftSinglePage(
                                        currentIdx: currentPageIndex,
                                        totalPages: totalPages,
                                        delta: -1
                                    )
                                }
                                SelectableChip(
                                    label: "跨頁+1頁",
                                    selected: false,
                                    eInkMode: settings.eInkMode
                                ) {
                                    currentPageIndex = ComicSpreadMath.shiftSinglePage(
                                        currentIdx: currentPageIndex,
                                        totalPages: totalPages,
                                        delta: 1
                                    )
                                }
                            }

                            SelectableChip(
                                label: settings.pageTurnAnimation.label,
                                selected: !settings.eInkMode && settings.pageTurnAnimation != .NONE,
                                eInkMode: settings.eInkMode
                            ) {
                                var copy = settings
                                switch settings.pageTurnAnimation {
                                case .SIMULATION: copy.pageTurnAnimation = .SLIDE
                                case .SLIDE: copy.pageTurnAnimation = .NONE
                                case .NONE: copy.pageTurnAnimation = .SIMULATION
                                }
                                onSettingsChange(copy)
                            }
                        }

                        SelectableChip(
                            label: isVerticalScrollMode ? "條漫捲動:開" : "條漫捲動",
                            selected: isVerticalScrollMode,
                            eInkMode: settings.eInkMode
                        ) {
                            isVerticalScrollMode.toggle()
                        }

                        SelectableChip(
                            label: "電子紙",
                            selected: settings.eInkMode,
                            eInkMode: settings.eInkMode
                        ) {
                            var copy = settings
                            copy.eInkMode.toggle()
                            onSettingsChange(copy)
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.bottom, 8)
                }
            }
            .padding(.top, 4)
            .background(barBg)
            .overlay(alignment: .bottom) { Divider() }

            Spacer()

            VStack(spacing: 10) {
                HStack(spacing: 10) {
                    Button("上一話") {
                        if let prev = prevStoryChapter {
                            currentChapter = prev
                        }
                    }
                    .font(.footnote.weight(.medium))
                    .disabled(prevStoryChapter == nil)

                    if totalPages > 1 {
                        Slider(
                            value: Binding(
                                get: { Double(min(max(0, currentPageIndex), max(1, totalPages - 1))) },
                                set: { val in
                                    let idx = min(max(0, Int(val.rounded())), max(0, totalPages - 1))
                                    currentPageIndex = idx
                                }
                            ),
                            in: 0...Double(max(1, totalPages - 1))
                        )
                    } else {
                        Spacer()
                    }

                    Button("下一話") {
                        if let next = nextStoryChapter {
                            currentChapter = next
                        }
                    }
                    .font(.footnote.weight(.medium))
                    .disabled(nextStoryChapter == nil)
                }
                .padding(.horizontal, 14)

                HStack {
                    Spacer()
                    BottomMenuActionButton(systemImage: "slider.horizontal.3", label: "閱讀設定", tint: barFg) {
                        showSettingsSheet = true
                    }
                    Spacer()
                    BottomMenuActionButton(systemImage: "square.grid.3x3", label: "點擊區域", tint: barFg) {
                        showTapZoneSheet = true
                    }
                    Spacer()
                    BottomMenuActionButton(systemImage: "xmark", label: "隱藏選單", tint: barFg) {
                        toggleMenu()
                    }
                    Spacer()
                }
            }
            .padding(.top, 10)
            .padding(.bottom, 8)
            .background(barBg)
            .overlay(alignment: .top) { Divider() }
        }
    }

    private func toggleMenu() {
        showMenu.toggle()
        onMenuVisibilityChange(showMenu)
    }

    private func exitSafely() {
        guard !hasExited else { return }
        hasExited = true
        if !isLoading && !pages.isEmpty {
            persistProgress(currentPageIndex)
        }
        onExitReader()
    }

    private func showToast(_ msg: String) {
        toastMessage = msg
        Task {
            try? await Task.sleep(nanoseconds: 2_000_000_000)
            if toastMessage == msg {
                toastMessage = nil
            }
        }
    }

    private func loadChapterPages() async {
        isLoading = true
        errorMessage = nil
        pages = []
        imageCache.removeAll()
        stripScale = 1.0
        stripBaseScale = 1.0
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

    private func prefetchSpreadPages() async {
        guard !pages.isEmpty else { return }
        let total = pages.count
        var candidates: [Int] = [currentPageIndex]
        if isDualPage { candidates.append(currentPageIndex + 1) }
        if let nxt = ComicSpreadMath.nextStartIndex(currentIdx: currentPageIndex, totalPages: total, isDualPage: isDualPage) {
            candidates.append(nxt)
            if isDualPage { candidates.append(nxt + 1) }
        }
        if let prv = ComicSpreadMath.prevStartIndex(currentIdx: currentPageIndex, totalPages: total, isDualPage: isDualPage) {
            candidates.append(prv)
            if isDualPage { candidates.append(prv + 1) }
        }

        var neededIndices: [Int] = []
        var seen = Set<Int>()
        for idx in candidates where idx >= 0 && idx < total {
            if seen.insert(idx).inserted {
                neededIndices.append(idx)
            }
        }

        let sourceId = currentWork.sourceId
        let pageSnapshot = pages
        for idx in neededIndices {
            if Task.isCancelled { return }
            if imageCache[idx] != nil { continue }
            guard idx < pageSnapshot.count else { continue }
            let page = pageSnapshot[idx]
            do {
                let file = try await ExtensionRuntime.shared.client.fetchImage(sourceId, page: page)
                let loaded = await Task.detached(priority: .userInitiated) { () -> UIImage? in
                    defer { try? FileManager.default.removeItem(atPath: file.path) }
                    return UIImage(contentsOfFile: file.path)
                }.value
                if Task.isCancelled { return }
                if let loaded {
                    imageCache[idx] = loaded
                }
            } catch {
                // Individual page retry happens automatically when navigated again
            }
        }

        // Keep nearby pages in memory without unbounded growth
        let keepSet = Set(neededIndices + [max(0, currentPageIndex - 3), min(total - 1, currentPageIndex + 4)])
        if imageCache.count > 12 {
            for key in Array(imageCache.keys) where !keepSet.contains(key) {
                imageCache.removeValue(forKey: key)
            }
        }
    }

    private func persistProgress(_ pageIdx: Int) {
        guard !pages.isEmpty else { return }
        let step = (!isVerticalScrollMode && isDualPage) ? 2 : 1
        // Mark as reaching the end when the second page of a dual spread is the final page
        let effectiveLastIdx = min(pages.count - 1, max(0, pageIdx + step - 1))
        if let updated = OnlineLibraryStore.shared.saveChapterProgress(
            workKey: currentWork.workKey,
            chapterUrl: currentChapter.url,
            pageIndex: effectiveLastIdx,
            pageCount: pages.count,
            repository: repository
        ) {
            currentWork = updated
        }
    }
}

private struct OnlineStripPageView: View {
    let sourceId: String
    let page: SourcePage
    let cachedImage: UIImage?
    let fgColor: Color
    let onImageLoaded: (UIImage) -> Void
    let onDoubleTapStrip: () -> Void
    let onToggleMenu: () -> Void

    @State private var localImage: UIImage?
    @State private var errorText: String?
    @State private var reloadTick = 0

    var body: some View {
        let displayImg = localImage ?? cachedImage
        Group {
            if let displayImg {
                Image(uiImage: displayImg)
                    .resizable()
                    .aspectRatio(contentMode: .fit)
                    .onTapGesture(count: 2, perform: onDoubleTapStrip)
                    .onTapGesture(count: 1, perform: onToggleMenu)
            } else if let errorText {
                VStack(spacing: 10) {
                    Text("第 \(page.index + 1) 頁：\(errorText)")
                        .font(.caption)
                        .foregroundStyle(fgColor)
                        .multilineTextAlignment(.center)
                    Button("重試") { reloadTick += 1 }
                        .buttonStyle(.bordered)
                }
                .padding(24)
                .frame(maxWidth: .infinity, minHeight: 220)
                .contentShape(Rectangle())
                .onTapGesture(perform: onToggleMenu)
            } else {
                VStack(spacing: 8) {
                    ProgressView().tint(fgColor)
                    Text("第 \(page.index + 1) 頁")
                        .font(.caption2)
                        .foregroundStyle(fgColor.opacity(0.7))
                }
                .padding(32)
                .frame(maxWidth: .infinity, minHeight: 240)
                .contentShape(Rectangle())
                .onTapGesture(perform: onToggleMenu)
            }
        }
        .frame(maxWidth: .infinity)
        .task(id: reloadTick) {
            if cachedImage != nil || localImage != nil { return }
            errorText = nil
            do {
                let file = try await ExtensionRuntime.shared.client.fetchImage(sourceId, page: page)
                let loaded = await Task.detached(priority: .userInitiated) { () -> UIImage? in
                    defer { try? FileManager.default.removeItem(atPath: file.path) }
                    return UIImage(contentsOfFile: file.path)
                }.value
                if let loaded {
                    localImage = loaded
                    onImageLoaded(loaded)
                } else {
                    errorText = "無法解碼圖片"
                }
            } catch {
                errorText = ExtensionsModel.describe(error)
            }
        }
    }
}
