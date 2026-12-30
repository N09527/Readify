import SwiftUI
import UIKit

struct OnlineWorkScreen: View {
    let initialWork: OnlineWorkRecord
    let repository: AppRepository
    let eInkMode: Bool
    let onStartReadingChapter: (OnlineWorkRecord, SourceChapter) -> Void
    let onBookshelfChanged: () -> Void
    let onBack: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    @State private var work: OnlineWorkRecord
    @State private var loading = false
    @State private var errorMessage: String?
    @State private var challengeUrl: URL?
    @State private var browserTarget: SourceWebBrowserTarget?
    @State private var reverseChapterOrder = false
    @State private var isSynopsisExpanded = false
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

    private var palette: ReadifyPalette {
        ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
    }

    private var displayedChapters: [SourceChapter] {
        reverseChapterOrder ? work.chapters.reversed() : work.chapters
    }

    private var genreChips: [String] {
        guard let raw = work.genre, !raw.isEmpty else { return [] }
        return raw
            .components(separatedBy: CharacterSet(charactersIn: ",，、/；;"))
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
    }

    var body: some View {
        let p = palette
        ZStack {
            p.background.ignoresSafeArea()

            VStack(spacing: 0) {
                topBar

                if loading {
                    if ReadifyMotion(eInkMode: eInkMode, reduceMotion: reduceMotion).isOn {
                        ProgressView()
                            .progressViewStyle(.linear)
                            .tint(p.controlTint)
                            .padding(.horizontal, 16)
                            .padding(.bottom, 4)
                    } else {
                        Text("正在載入作品資訊…")
                            .font(.caption)
                            .foregroundStyle(p.textSecondary)
                            .padding(.horizontal, 16)
                            .padding(.bottom, 4)
                    }
                }

                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        editorialHeroCard(palette: p)

                        chaptersSection(palette: p)
                    }
                    .frame(maxWidth: 920, alignment: .leading)
                    .frame(maxWidth: .infinity)
                    .padding(.horizontal, 16)
                    .padding(.top, 6)
                    .padding(.bottom, 28)
                }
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
        let p = palette
        return HStack(spacing: 8) {
            HeaderIconButton(
                systemImage: "chevron.left",
                accessibilityTitle: "返回",
                eInkMode: eInkMode,
                palette: p,
                size: 40,
                action: onBack
            )

            Text(verbatim: work.title)
                .font(.headline.weight(.bold))
                .foregroundStyle(p.textPrimary)
                .lineLimit(1)

            Spacer(minLength: 4)

            HeaderIconButton(
                systemImage: "arrow.clockwise",
                accessibilityTitle: "重新整理作品與章節",
                eInkMode: eInkMode,
                palette: p,
                size: 40
            ) {
                Task { await refreshWorkFromSource() }
            }
            .disabled(loading)

            HeaderIconButton(
                systemImage: "safari",
                accessibilityTitle: "開啟原網站頁面",
                eInkMode: eInkMode,
                palette: p,
                size: 40
            ) {
                Task {
                    if let webStr = try? await ExtensionRuntime.shared.client.mangaWebURL(
                        work.sourceId,
                        manga: work.toSourceManga()
                    ), let webURL = URL(string: webStr), webStr.hasPrefix("http") {
                        browserTarget = SourceWebBrowserTarget(title: work.title, url: webURL)
                    }
                }
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 6)
    }

    private func editorialHeroCard(palette p: ReadifyPalette) -> some View {
        let coverW: CGFloat = horizontalSizeClass == .regular ? 132 : 108
        let nextCh = work.nextChapterToRead()
        let hasStarted = work.computedReadingProgress > 0

        return VStack(alignment: .leading, spacing: 14) {
            HStack(alignment: .top, spacing: 16) {
                SourceCoverView(
                    sourceId: work.sourceId,
                    url: work.thumbnailUrl,
                    eInkMode: eInkMode,
                    cornerRadius: 10,
                    showSpineCrease: true
                )
                .frame(width: coverW)
                .shadow(color: eInkMode ? .clear : .black.opacity(0.14), radius: 8, y: 3)

                VStack(alignment: .leading, spacing: 6) {
                    Text(verbatim: work.title)
                        .font(.system(size: horizontalSizeClass == .regular ? 21 : 18, weight: .bold, design: .serif))
                        .foregroundStyle(p.textPrimary)
                        .lineLimit(3)

                    if let author = work.author, !author.isEmpty {
                        Label(author, systemImage: "person")
                            .font(.subheadline)
                            .foregroundStyle(p.textSecondary)
                            .lineLimit(1)
                    }

                    if let artist = work.artist, !artist.isEmpty, artist != work.author {
                        Text("繪者：\(artist)")
                            .font(.caption)
                            .foregroundStyle(p.textSecondary)
                            .lineLimit(1)
                    }

                    HStack(spacing: 6) {
                        Text(OnlineWorkRecord.statusLabel(work.status))
                            .font(.caption2.weight(.bold))
                            .foregroundStyle(p.onPrimaryContainer)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 3)
                            .background(p.primaryContainer)
                            .clipShape(Capsule())
                            .overlay(
                                Capsule().strokeBorder(eInkMode ? Color.black : Color.clear, lineWidth: 1)
                            )

                        Text(verbatim: work.sourceName)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(p.isEInk ? p.textPrimary : p.primary)
                            .lineLimit(1)
                    }

                    if !work.chapters.isEmpty {
                        Text("共 \(work.chapters.count) 話 · 未讀 \(work.unreadChapterCount) 話")
                            .font(.caption)
                            .foregroundStyle(p.textSecondary)
                    }
                }
                Spacer(minLength: 0)
            }

            // Primary Reading CTA & Bookshelf Toggle
            VStack(spacing: 10) {
                Button {
                    if let nextCh {
                        let saved = OnlineLibraryStore.shared.upsertWork(work, repository: repository)
                        onStartReadingChapter(saved, nextCh)
                    }
                } label: {
                    HStack(spacing: 8) {
                        Image(systemName: "play.fill")
                            .font(.subheadline.weight(.bold))
                        if let nextCh {
                            Text("\(hasStarted ? "繼續閱讀" : "開始閱讀") · \(nextCh.name)")
                                .font(.subheadline.weight(.semibold))
                                .lineLimit(1)
                        } else {
                            Text("暫無可讀章節")
                                .font(.subheadline.weight(.semibold))
                        }
                    }
                    .foregroundStyle(nextCh == nil ? p.textSecondary : p.onControlTint)
                    .frame(maxWidth: .infinity, minHeight: 44)
                    .padding(.horizontal, 14)
                    .background(nextCh == nil ? p.surfaceContainer : p.controlTint)
                    .clipShape(RoundedRectangle(cornerRadius: 11))
                    .overlay(
                        RoundedRectangle(cornerRadius: 11)
                            .strokeBorder(nextCh == nil ? p.border : p.controlTint, lineWidth: p.borderWidth)
                    )
                }
                .buttonStyle(.plain)
                .disabled(nextCh == nil)

                Button {
                    if work.inShelf {
                        show(OnlineLibraryStore.shared.setInShelf(
                            work: work,
                            inShelf: false,
                            repository: repository
                        ))
                        onBookshelfChanged()
                    } else {
                        Task {
                            var coverBytes: Data?
                            if let thumb = work.thumbnailUrl, !thumb.isEmpty {
                                coverBytes = await SourceCoverView.fetchRawCoverData(
                                    sourceId: work.sourceId,
                                    url: thumb
                                )
                            }
                            show(OnlineLibraryStore.shared.setInShelf(
                                work: work,
                                inShelf: true,
                                tags: work.tags,
                                coverData: coverBytes,
                                repository: repository
                            ))
                            onBookshelfChanged()
                        }
                    }
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: work.inShelf ? "bookmark.fill" : "bookmark")
                            .foregroundStyle(work.inShelf ? (p.isEInk ? Color.black : p.accentAmber) : p.textPrimary)
                        Text(work.inShelf ? "已收藏於書架（點擊移除）" : "加入書架收藏")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(p.textPrimary)
                    }
                    .frame(maxWidth: .infinity, minHeight: 40)
                    .background(p.surfaceContainer)
                    .clipShape(RoundedRectangle(cornerRadius: 11))
                    .overlay(
                        RoundedRectangle(cornerRadius: 11)
                            .strokeBorder(p.border, lineWidth: p.borderWidth)
                    )
                }
                .buttonStyle(.plain)
            }

            if let err = errorMessage {
                VStack(alignment: .leading, spacing: 6) {
                    Text(err)
                        .font(.footnote)
                        .foregroundStyle(p.danger)
                    if let verifyURL = challengeUrl {
                        Button("開啟內建瀏覽器驗證或查看") {
                            browserTarget = SourceWebBrowserTarget(title: work.title, url: verifyURL)
                        }
                        .font(.footnote.weight(.semibold))
                    }
                }
                .padding(10)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(p.isEInk ? p.surfaceContainer : p.danger.opacity(0.10))
                .clipShape(RoundedRectangle(cornerRadius: 9))
            }

            if let dlMsg = downloadStatusText {
                HStack(spacing: 6) {
                    Image(systemName: "arrow.down.circle.fill")
                        .font(.caption)
                    Text(dlMsg)
                        .font(.caption.weight(.medium))
                }
                .foregroundStyle(p.isEInk ? p.textPrimary : p.primary)
            }

            if !genreChips.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(genreChips, id: \.self) { g in
                            Text(verbatim: g)
                                .font(.caption.weight(.medium))
                                .foregroundStyle(p.textSecondary)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 4)
                                .background(p.surfaceContainer)
                                .clipShape(Capsule())
                                .overlay(
                                    Capsule().strokeBorder(p.border, lineWidth: p.isEInk ? 1.0 : 0.6)
                                )
                        }
                    }
                }
            }

            if let desc = work.description?.trimmingCharacters(in: .whitespacesAndNewlines), !desc.isEmpty {
                VStack(alignment: .leading, spacing: 6) {
                    Text(verbatim: desc)
                        .font(.footnote)
                        .foregroundStyle(p.textPrimary.opacity(0.92))
                        .lineSpacing(3)
                        .lineLimit(isSynopsisExpanded ? nil : 3)

                    if desc.count > 85 || desc.contains("\n") {
                        Button {
                            ReadifyMotion(eInkMode: eInkMode, reduceMotion: reduceMotion).perform(.easeOut(duration: 0.16)) {
                                isSynopsisExpanded.toggle()
                            }
                        } label: {
                            HStack(spacing: 4) {
                                Text(isSynopsisExpanded ? "收合簡介" : "展開簡介")
                                Image(systemName: isSynopsisExpanded ? "chevron.up" : "chevron.down")
                            }
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(p.isEInk ? p.textPrimary : p.primary)
                            .padding(.vertical, 2)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
        .padding(16)
        .background(p.surface)
        .clipShape(RoundedRectangle(cornerRadius: 16))
        .overlay(
            RoundedRectangle(cornerRadius: 16)
                .strokeBorder(p.border, lineWidth: p.borderWidth)
        )
    }

    private func chaptersSection(palette p: ReadifyPalette) -> some View {
        let columns: [GridItem] = horizontalSizeClass == .regular
            ? [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)]
            : [GridItem(.flexible(), spacing: 8)]

        return VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text("章節清單 (\(work.chapters.count))")
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(p.textPrimary)
                Spacer()
                SelectableChip(
                    label: reverseChapterOrder ? "舊 → 新" : "新 → 舊",
                    systemImage: "arrow.up.arrow.down",
                    selected: false,
                    eInkMode: eInkMode,
                    palette: p
                ) {
                    reverseChapterOrder.toggle()
                }
            }

            if displayedChapters.isEmpty && !loading {
                ReadifyEmptyStateView(
                    systemImage: "list.bullet.rectangle",
                    title: "尚無章節資料",
                    subtitle: "可下拉或點擊右上角重新整理取得最新章節",
                    eInkMode: eInkMode,
                    palette: p
                )
            } else {
                LazyVGrid(columns: columns, spacing: 8) {
                    ForEach(displayedChapters) { ch in
                        chapterCard(ch, palette: p)
                    }
                }
            }
        }
    }

    private func chapterCard(_ ch: SourceChapter, palette p: ReadifyPalette) -> some View {
        let prog = work.chapterProgress[ch.url]
        let isRead = prog?.read == true
        let isDownloading = downloadingChapterUrl == ch.url

        return HStack(spacing: 8) {
            Button {
                let saved = OnlineLibraryStore.shared.upsertWork(work, repository: repository)
                onStartReadingChapter(saved, ch)
            } label: {
                VStack(alignment: .leading, spacing: 4) {
                    Text(verbatim: ch.name)
                        .font(.subheadline.weight(isRead ? .regular : .semibold))
                        .foregroundStyle(isRead ? p.textSecondary : p.textPrimary)
                        .lineLimit(2)
                        .multilineTextAlignment(.leading)

                    HStack(spacing: 6) {
                        if ch.dateUpload > 0 {
                            Text(Date(timeIntervalSince1970: Double(ch.dateUpload) / 1000.0), style: .date)
                        }
                        if let scanlator = ch.scanlator, !scanlator.isEmpty {
                            Text(verbatim: scanlator)
                                .lineLimit(1)
                        }
                        if !isRead, let prog, prog.lastPageRead > 0 {
                            Text("讀至第 \(prog.lastPageRead + 1) 頁")
                                .foregroundStyle(p.isEInk ? p.textPrimary : p.primary)
                                .fontWeight(.medium)
                        }
                        if isRead {
                            Text("已讀")
                        }
                    }
                    .font(.caption2)
                    .foregroundStyle(p.textSecondary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            HStack(spacing: 2) {
                Button {
                    toggleChapterRead(ch, currentlyRead: isRead)
                } label: {
                    Image(systemName: isRead ? "checkmark.circle.fill" : "circle")
                        .font(.system(size: 18, weight: .medium))
                        .foregroundStyle(isRead ? p.primary : p.textSecondary)
                        .frame(width: 40, height: 40)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(isRead ? "標記為未讀" : "標記為已讀")

                Button {
                    downloadChapterOffline(ch)
                } label: {
                    Group {
                        if isDownloading {
                            if eInkMode {
                                Image(systemName: "arrow.down")
                                    .font(.caption.weight(.bold))
                                    .foregroundStyle(Color.black)
                            } else {
                                ProgressView().controlSize(.small)
                            }
                        } else {
                            Image(systemName: "arrow.down.circle")
                                .font(.system(size: 18, weight: .medium))
                                .foregroundStyle(p.textSecondary)
                        }
                    }
                    .frame(width: 40, height: 40)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .disabled(downloadingChapterUrl != nil)
                .accessibilityLabel("離線下載本章節 (.cbz)")
            }
        }
        .padding(.leading, 12)
        .padding(.trailing, 6)
        .padding(.vertical, 8)
        .background(p.surface)
        .clipShape(RoundedRectangle(cornerRadius: 11))
        .overlay(
            RoundedRectangle(cornerRadius: 11)
                .strokeBorder(p.border, lineWidth: p.borderWidth)
        )
        .contextMenu {
            Button {
                let saved = OnlineLibraryStore.shared.upsertWork(work, repository: repository)
                onStartReadingChapter(saved, ch)
            } label: {
                Label("開始閱讀本章", systemImage: "book")
            }

            Button {
                toggleChapterRead(ch, currentlyRead: isRead)
            } label: {
                Label(isRead ? "標記為未讀" : "標記為已讀", systemImage: isRead ? "circle" : "checkmark.circle")
            }

            Button {
                downloadChapterOffline(ch)
            } label: {
                Label("離線下載至書架 (.cbz)", systemImage: "arrow.down.circle")
            }
            .disabled(downloadingChapterUrl != nil)
        }
    }

    private func toggleChapterRead(_ ch: SourceChapter, currentlyRead: Bool) {
        OnlineLibraryStore.shared.upsertWork(work, repository: repository)
        if let updated = OnlineLibraryStore.shared.setChapterReadStatus(
            workKey: work.workKey,
            chapterUrl: ch.url,
            read: !currentlyRead,
            repository: repository
        ) {
            show(updated)
        }
        onBookshelfChanged()
    }

    private func show(_ updated: (work: OnlineWorkRecord, saved: Result<Void, Error>)) {
        work = updated.work
        SaveNotice.shared.check(updated.saved)
    }

    private func downloadChapterOffline(_ ch: SourceChapter) {
        guard downloadingChapterUrl == nil else { return }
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

// MARK: - Unified Online Comic Reader Screen

struct OnlineReaderScreen: View {
    let initialWork: OnlineWorkRecord
    let initialChapter: SourceChapter
    let repository: AppRepository
    let settings: ReaderSettings
    let onSettingsChange: (ReaderSettings) -> Void
    let onMenuVisibilityChange: (Bool) -> Void
    let onExitReader: () -> Void

    @Environment(\.colorScheme) private var systemColorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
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
    @State private var lastViewportLandscape: Bool? = nil
    @State private var imageCache: [Int: UIImage] = [:]

    @State private var showMenu = false
    @State private var showSettingsSheet = false
    @State private var showTapZoneSheet = false
    @State private var isSpreadOffsetPlusOne = false
    @State private var toastMessage: String?
    @State private var hasReportedUnsavedProgress = false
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

    private var hudPalette: ReadifyPalette {
        ReadifyTheme.visualStudioPalette(eInkMode: settings.eInkMode)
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

    private var isAtFinalSpreadOfChapter: Bool {
        guard !isLoading, errorMessage == nil, totalPages > 0, !isVerticalScrollMode else { return false }
        return ComicSpreadMath.nextStartIndex(
            currentIdx: currentPageIndex,
            totalPages: totalPages,
            isDualPage: isDualPage,
            offsetPlusOne: isSpreadOffsetPlusOne
        ) == nil
    }

    private var progressPercent: Int {
        guard totalPages > 0 else { return 0 }
        let reached: Int
        if !isVerticalScrollMode && isDualPage {
            let spreadEnd = ComicSpreadMath.spreadIndices(
                startIdx: currentPageIndex,
                totalPages: totalPages,
                isDualPage: true,
                offsetPlusOne: isSpreadOffsetPlusOne
            ).map { ($0.1 ?? $0.0) + 1 } ?? (currentPageIndex + 1)
            reached = min(totalPages, max(1, spreadEnd))
        } else {
            reached = min(totalPages, max(1, currentPageIndex + 1))
        }
        if reached >= totalPages { return 100 }
        return min(99, max(1, Int((Float(reached) / Float(totalPages) * 100.0).rounded())))
    }

    private var canvasBg: Color {
        if settings.eInkMode { return .white }
        return Color(uiColor: UIColor(hex: useDarkCanvas ? 0x111415 : 0xF3F0EA))
    }

    private var canvasFg: Color {
        if settings.eInkMode { return .black }
        return useDarkCanvas ? Color(uiColor: UIColor(hex: 0xE3E6E5)) : Color(uiColor: UIColor(hex: 0x1B1F1E))
    }

    private var prefetchKey: String {
        "\(currentChapter.url)|\(pages.count)|\(currentPageIndex)|\(isDualPage)|\(isSpreadOffsetPlusOne)|\(isVerticalScrollMode)"
    }

    private var motion: ReadifyMotion {
        ReadifyMotion(eInkMode: settings.eInkMode, reduceMotion: reduceMotion)
    }

    private func setMenuVisible(_ visible: Bool) {
        motion.perform(.easeOut(duration: 0.16)) {
            showMenu = visible
        }
        onMenuVisibilityChange(visible)
    }

    private func setSettingsSheetVisible(_ visible: Bool) {
        motion.perform(.easeOut(duration: 0.16)) {
            showSettingsSheet = visible
        }
    }

    private func buildSpread(startIdx: Int?) -> VisualSpreadImages? {
        guard let idx = startIdx,
              let (firstIdx, secondIdx) = ComicSpreadMath.spreadIndices(
                  startIdx: idx,
                  totalPages: totalPages,
                  isDualPage: isDualPage,
                  offsetPlusOne: isSpreadOffsetPlusOne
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
                    if !motion.isOn {
                        Image(systemName: "book")
                            .font(.title2.weight(.semibold))
                            .foregroundStyle(settings.eInkMode ? Color.black : canvasFg)
                    } else {
                        ProgressView()
                            .tint(canvasFg)
                    }
                    Text("正在載入「\(currentChapter.name)」…")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(canvasFg)
                        .lineLimit(1)
                }
            } else if let err = errorMessage {
                ReadifyEmptyStateView(
                    systemImage: "exclamationmark.triangle",
                    title: "無法載入章節頁面",
                    subtitle: err,
                    eInkMode: settings.eInkMode
                ) {
                    HStack(spacing: 12) {
                        Button("返回", action: exitSafely)
                            .buttonStyle(.bordered)
                        Button("重試") {
                            Task { await loadChapterPages() }
                        }
                        .foregroundStyle(hudPalette.onControlTint)
                        .buttonStyle(.borderedProminent)
                        .tint(hudPalette.controlTint)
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
                                            eInkMode: settings.eInkMode,
                                            onImageLoaded: { img in
                                                imageCache[page.index] = img
                                            },
                                            onDoubleTapStrip: {
                                                let next: CGFloat = stripScale > 1.05 ? 1.0 : 2.0
                                                motion.perform(.easeInOut(duration: 0.2)) {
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
                                        nextChapterCapsuleButton(next: next)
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
                                            motion.perform(.easeOut(duration: 0.15)) {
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
                            isDualPage: isDualPage,
                            offsetPlusOne: isSpreadOffsetPlusOne
                        )),
                        prevSpread: buildSpread(startIdx: ComicSpreadMath.prevStartIndex(
                            currentIdx: currentPageIndex,
                            totalPages: totalPages,
                            isDualPage: isDualPage,
                            offsetPlusOne: isSpreadOffsetPlusOne
                        )),
                        turnController: turnController,
                        onRequestNextSpread: {
                            if let nextIdx = ComicSpreadMath.nextStartIndex(
                                currentIdx: currentPageIndex,
                                totalPages: totalPages,
                                isDualPage: isDualPage,
                                offsetPlusOne: isSpreadOffsetPlusOne
                            ) {
                                currentPageIndex = nextIdx
                                return true
                            } else {
                                if let next = nextStoryChapter {
                                    showToast("本話已結束，可點下方按鈕進入「\(next.name)」")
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
                                isDualPage: isDualPage,
                                offsetPlusOne: isSpreadOffsetPlusOne
                            ) {
                                currentPageIndex = prevIdx
                                return true
                            } else {
                                showToast("已經是第一頁了")
                                return false
                            }
                        },
                        onToggleMenu: toggleMenu,
                        onDismissMenu: {
                            setSettingsSheetVisible(false)
                            setMenuVisible(false)
                        },
                        onBoundaryReached: { isEnd in
                            if isEnd {
                                if let next = nextStoryChapter {
                                    showToast("本話已結束，可點下方按鈕進入「\(next.name)」")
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
                            if w > 0, h > 0, w != h {
                                let nowLandscape = w > h
                                if let prev = lastViewportLandscape, prev != nowLandscape {
                                    lastViewportLandscape = nowLandscape
                                    if settings.dualPageMode != .AUTO {
                                        var reset = settings
                                        reset.dualPageMode = .AUTO
                                        onSettingsChange(reset)
                                        isDualPage = ReaderLayoutMetrics.computeDualPage(widthPt: w, heightPt: h, mode: .AUTO)
                                        return
                                    }
                                } else if lastViewportLandscape == nil {
                                    lastViewportLandscape = nowLandscape
                                }
                            }
                            isDualPage = dual
                        }
                    )
                }
            }

            // Floating "Next Chapter" pill when reaching the last spread of a chapter
            if isAtFinalSpreadOfChapter, let next = nextStoryChapter {
                VStack {
                    Spacer()
                    nextChapterCapsuleButton(next: next)
                        .padding(.bottom, showMenu ? 146 : 22)
                }
                .transition(.opacity)
            }

            if let toast = toastMessage {
                VStack {
                    Spacer()
                    ToastBannerView(message: toast, eInkMode: settings.eInkMode)
                        .padding(.bottom, showMenu ? 196 : (isAtFinalSpreadOfChapter && nextStoryChapter != nil ? 76 : 48))
                }
                .transition(.opacity)
            }

            if isVerticalScrollMode && !showMenu && !showSettingsSheet && !isLoading && totalPages > 0 {
                VStack {
                    Spacer()
                    Text("\(progressPercent)%")
                        .font(.caption2.monospacedDigit().weight(.medium))
                        .foregroundStyle(settings.eInkMode ? Color.black : Color.white)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(
                            Capsule()
                                .fill(settings.eInkMode ? Color.white : Color.black.opacity(0.56))
                        )
                        .overlay(
                            Capsule()
                                .strokeBorder(settings.eInkMode ? Color.black : Color.clear, lineWidth: 1)
                        )
                        .padding(.bottom, 6)
                }
                .allowsHitTesting(false)
            }

            if showMenu && !showSettingsSheet {
                menuOverlay
                    .transition(.opacity)
            }

            if showSettingsSheet {
                let p = hudPalette
                GeometryReader { geo in
                    ZStack(alignment: .bottom) {
                        Color.black.opacity(0.001)
                            .contentShape(Rectangle())
                            .gesture(
                                SpatialTapGesture(coordinateSpace: .local)
                                    .onEnded { value in
                                        setSettingsSheetVisible(false)
                                        setMenuVisible(false)
                                        if !isVerticalScrollMode {
                                            turnController.performOutsidePanelTap?(value.location, geo.size)
                                        }
                                    }
                            )

                        VisualSettingsSheet(
                            isPdf: false,
                            settings: settings,
                            onSettingsChange: onSettingsChange,
                            onSwitchToPdfReflow: nil,
                            isVerticalScrollMode: isVerticalScrollMode,
                            onToggleVerticalScrollMode: { isVerticalScrollMode = $0 },
                            onClose: {
                                setSettingsSheetVisible(false)
                                setMenuVisible(false)
                            }
                        )
                        .frame(maxWidth: 640)
                        .frame(maxHeight: min(geo.size.height * 0.62, 480))
                        .clipShape(RoundedRectangle(cornerRadius: settings.eInkMode ? 8 : 20, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: settings.eInkMode ? 8 : 20, style: .continuous)
                                .strokeBorder(p.border, lineWidth: p.borderWidth)
                        )
                        .shadow(color: settings.eInkMode ? .clear : .black.opacity(0.24), radius: 16, y: -4)
                    }
                    .frame(width: geo.size.width, height: geo.size.height)
                }
                .ignoresSafeArea(edges: .bottom)
                .transition(.opacity)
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
        .sheet(isPresented: $showTapZoneSheet) {
            TapZoneEditorSheet(
                tapZones: settings.tapZones,
                leftPresetTitle: "左翻右預設",
                rightPresetTitle: "日漫右翻左",
                eInkMode: settings.eInkMode,
                onUpdateTapZones: { updated in
                    var copy = settings
                    copy.tapZones = updated
                    onSettingsChange(copy)
                }
            )
        }
    }

    private func nextChapterCapsuleButton(next: SourceChapter) -> some View {
        let p = hudPalette
        return Button {
            currentChapter = next
        } label: {
            HStack(spacing: 6) {
                Text("下一話：\(next.name)")
                    .font(.subheadline.weight(.semibold))
                    .lineLimit(1)
                Image(systemName: "arrow.right")
                    .font(.caption.weight(.bold))
            }
            .foregroundStyle(p.onControlTint)
            .padding(.horizontal, 18)
            .padding(.vertical, 11)
            .background(p.controlTint)
            .clipShape(Capsule())
            .overlay(
                Capsule()
                    .strokeBorder(settings.eInkMode ? Color.black : Color.white.opacity(0.22), lineWidth: settings.eInkMode ? 1.5 : 0.8)
            )
            .shadow(color: settings.eInkMode ? .clear : .black.opacity(0.28), radius: 10, y: 3)
        }
        .buttonStyle(.plain)
    }

    // MARK: - Safe-Area Aware Studio / E-Ink HUD Overlay

    private var menuOverlay: some View {
        let p = hudPalette
        let barBg: Color = settings.eInkMode ? Color.white : p.surface.opacity(0.95)
        let spreadText: String = {
            if !isVerticalScrollMode,
               let second = ComicSpreadMath.spreadIndices(
                   startIdx: currentPageIndex,
                   totalPages: totalPages,
                   isDualPage: isDualPage,
                   offsetPlusOne: isSpreadOffsetPlusOne
               )?.1 {
                return "\(currentPageIndex + 1)-\(second + 1)"
            }
            return "\(min(currentPageIndex + 1, max(1, totalPages)))"
        }()

        return VStack(spacing: 0) {
            VStack(spacing: 8) {
                HStack(spacing: 8) {
                    Button(action: exitSafely) {
                        Image(systemName: "chevron.left")
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundStyle(p.textPrimary)
                            .frame(width: 40, height: 40)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("離開閱讀")

                    VStack(alignment: .leading, spacing: 2) {
                        Text(verbatim: currentWork.title)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(p.textPrimary)
                            .lineLimit(1)
                        Text("\(currentChapter.name) · 第 \(spreadText) / \(totalPages) 頁 · \(progressPercent)%")
                            .font(.caption2)
                            .foregroundStyle(p.textSecondary)
                            .lineLimit(1)
                    }

                    Spacer()
                }
                .padding(.horizontal, 10)

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        if !isVerticalScrollMode {
                            SelectableChip(
                                label: settings.comicRtl ? "右翻左（日漫）" : "左翻右",
                                systemImage: settings.comicRtl ? "arrow.left" : "arrow.right",
                                selected: settings.comicRtl,
                                eInkMode: settings.eInkMode,
                                palette: p
                            ) {
                                var copy = settings
                                copy.comicRtl.toggle()
                                onSettingsChange(copy)
                            }

                            SelectableChip(
                                label: settings.dualPageMode.label,
                                systemImage: "book",
                                selected: settings.dualPageMode == .DUAL || isDualPage,
                                eInkMode: settings.eInkMode,
                                palette: p
                            ) {
                                var copy = settings
                                switch settings.dualPageMode {
                                case .AUTO: copy.dualPageMode = isDualPage ? .SINGLE : .DUAL
                                case .DUAL: copy.dualPageMode = .SINGLE
                                case .SINGLE: copy.dualPageMode = .AUTO
                                }
                                onSettingsChange(copy)
                            }

                            if isDualPage && totalPages > 1 {
                                SelectableChip(
                                    label: isSpreadOffsetPlusOne ? "原排列" : "加一",
                                    selected: isSpreadOffsetPlusOne,
                                    eInkMode: settings.eInkMode,
                                    palette: p
                                ) {
                                    let nextOffset = !isSpreadOffsetPlusOne
                                    isSpreadOffsetPlusOne = nextOffset
                                    currentPageIndex = ComicSpreadMath.toggleOffsetPageIndex(
                                        currentIdx: currentPageIndex,
                                        totalPages: totalPages,
                                        newOffsetPlusOne: nextOffset
                                    )
                                }
                            }

                            SelectableChip(
                                label: settings.pageTurnAnimation.label,
                                selected: !settings.eInkMode && settings.pageTurnAnimation != .NONE,
                                eInkMode: settings.eInkMode,
                                palette: p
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
                            label: isVerticalScrollMode ? "條漫捲動：開" : "條漫捲動",
                            systemImage: "arrow.up.and.down",
                            selected: isVerticalScrollMode,
                            eInkMode: settings.eInkMode,
                            palette: p
                        ) {
                            isVerticalScrollMode.toggle()
                        }

                        SelectableChip(
                            label: "電子紙",
                            systemImage: "circle.lefthalf.filled",
                            selected: settings.eInkMode,
                            eInkMode: settings.eInkMode,
                            palette: p
                        ) {
                            onSettingsChange(settings.togglingEInk(!settings.eInkMode))
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.bottom, 8)
                }
            }
            .padding(.top, 4)
            .background(barBg.ignoresSafeArea(edges: .top))
            .overlay(alignment: .bottom) {
                Rectangle()
                    .fill(p.border)
                    .frame(height: p.borderWidth)
            }

            Spacer()

            if horizontalSizeClass == .regular {
                bottomHudContent(palette: p, spreadText: spreadText)
                    .padding(.horizontal, 18)
                    .padding(.top, 12)
                    .padding(.bottom, 8)
                    .frame(maxWidth: 620)
                    .background(barBg)
                    .clipShape(RoundedRectangle(cornerRadius: 18))
                    .overlay(
                        RoundedRectangle(cornerRadius: 18)
                            .strokeBorder(p.border, lineWidth: p.borderWidth)
                    )
                    .shadow(color: settings.eInkMode ? .clear : .black.opacity(0.24), radius: 14, y: 4)
                    .padding(.horizontal, 24)
                    .padding(.bottom, 12)
            } else {
                bottomHudContent(palette: p, spreadText: spreadText)
                    .padding(.top, 10)
                    .padding(.bottom, 6)
                    .background(barBg.ignoresSafeArea(edges: .bottom))
                    .overlay(alignment: .top) {
                        Rectangle()
                            .fill(p.border)
                            .frame(height: p.borderWidth)
                    }
            }
        }
    }

    private func bottomHudContent(palette p: ReadifyPalette, spreadText: String) -> some View {
        let rtlSlider = !isVerticalScrollMode && isRtlFlow
        return VStack(spacing: 8) {
            ZStack {
                HStack {
                    Text("第 \(spreadText) / \(max(1, totalPages)) 頁")
                        .font(.caption.monospacedDigit().weight(.semibold))
                        .foregroundStyle(p.textPrimary)
                    Spacer()
                }
                Text("\(progressPercent)%")
                    .font(.caption.monospacedDigit().weight(.semibold))
                    .foregroundStyle(p.isEInk ? p.textPrimary : p.primary)
                if rtlSlider {
                    HStack {
                        Spacer()
                        Text("右翻左")
                            .font(.caption2)
                            .foregroundStyle(p.textSecondary)
                    }
                }
            }
            .padding(.horizontal, 16)

            HStack(spacing: 10) {
                if rtlSlider {
                    storyChapterStepButton(
                        label: "← 下一話",
                        target: nextStoryChapter,
                        palette: p
                    )
                } else {
                    storyChapterStepButton(
                        label: "← 上一話",
                        target: prevStoryChapter,
                        palette: p
                    )
                }

                if totalPages > 1 {
                    Slider(
                        value: Binding(
                            get: { Double(min(max(0, currentPageIndex), max(1, totalPages - 1))) },
                            set: { val in
                                let raw = min(max(0, Int(val.rounded())), max(0, totalPages - 1))
                                currentPageIndex = isVerticalScrollMode
                                    ? raw
                                    : ComicSpreadMath.alignIndex(
                                        rawIdx: raw,
                                        totalPages: totalPages,
                                        isDualPage: isDualPage,
                                        offsetPlusOne: isSpreadOffsetPlusOne
                                    )
                            }
                        ),
                        in: 0...Double(max(1, totalPages - 1))
                    )
                    .tint(p.controlTint)
                    .environment(\.layoutDirection, rtlSlider ? .rightToLeft : .leftToRight)
                } else {
                    Spacer()
                }

                if rtlSlider {
                    storyChapterStepButton(
                        label: "上一話 →",
                        target: prevStoryChapter,
                        palette: p
                    )
                } else {
                    storyChapterStepButton(
                        label: "下一話 →",
                        target: nextStoryChapter,
                        palette: p
                    )
                }
            }
            .padding(.horizontal, 14)

            HStack {
                Spacer()
                BottomMenuActionButton(systemImage: "slider.horizontal.3", label: "閱讀設定", tint: p.textPrimary) {
                    setSettingsSheetVisible(true)
                }
                Spacer()
                BottomMenuActionButton(systemImage: "square.grid.3x3", label: "點擊區域", tint: p.textPrimary) {
                    showTapZoneSheet = true
                }
                Spacer()
                BottomMenuActionButton(systemImage: "xmark", label: "隱藏選單", tint: p.textPrimary) {
                    setMenuVisible(false)
                }
                Spacer()
            }
        }
    }

    private func storyChapterStepButton(
        label: String,
        target: SourceChapter?,
        palette p: ReadifyPalette
    ) -> some View {
        let disabled = target == nil
        return Button {
            if let target {
                currentChapter = target
            }
        } label: {
            Text(label)
                .font(.caption.weight(.semibold))
                .foregroundStyle(disabled ? p.textSecondary.opacity(0.4) : p.textPrimary)
                .padding(.horizontal, 10)
                .frame(height: 34)
                .background(p.surfaceContainer.opacity(disabled ? 0.45 : 1.0))
                .clipShape(Capsule())
                .overlay(
                    Capsule().strokeBorder(p.border.opacity(disabled ? 0.35 : 1.0), lineWidth: p.borderWidth)
                )
        }
        .buttonStyle(.plain)
        .disabled(disabled)
    }

    private func toggleMenu() {
        setMenuVisible(!showMenu)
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
                isSpreadOffsetPlusOne = (startIdx % 2 == 1)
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
        if let nxt = ComicSpreadMath.nextStartIndex(currentIdx: currentPageIndex, totalPages: total, isDualPage: isDualPage, offsetPlusOne: isSpreadOffsetPlusOne) {
            candidates.append(nxt)
            if isDualPage { candidates.append(nxt + 1) }
        }
        if let prv = ComicSpreadMath.prevStartIndex(currentIdx: currentPageIndex, totalPages: total, isDualPage: isDualPage, offsetPlusOne: isSpreadOffsetPlusOne) {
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

        let keepSet = Set(neededIndices + [max(0, currentPageIndex - 3), min(total - 1, currentPageIndex + 4)])
        if imageCache.count > 12 {
            for key in Array(imageCache.keys) where !keepSet.contains(key) {
                imageCache.removeValue(forKey: key)
            }
        }
    }

    private func persistProgress(_ pageIdx: Int) {
        guard !pages.isEmpty else { return }
        let clamped = min(pages.count - 1, max(0, pageIdx))
        let spreadEnd: Int = (!isVerticalScrollMode && isDualPage)
            ? (ComicSpreadMath.spreadIndices(
                startIdx: clamped,
                totalPages: pages.count,
                isDualPage: true,
                offsetPlusOne: isSpreadOffsetPlusOne
            )?.1 ?? clamped)
            : clamped
        let effectiveLastIdx = (spreadEnd >= pages.count - 1) ? (pages.count - 1) : clamped
        if let updated = OnlineLibraryStore.shared.saveChapterProgress(
            workKey: currentWork.workKey,
            chapterUrl: currentChapter.url,
            pageIndex: effectiveLastIdx,
            pageCount: pages.count,
            repository: repository
        ) {
            currentWork = updated.work
            // Every page saves the progress; once is enough until it works again.
            if case .success = updated.saved {
                hasReportedUnsavedProgress = false
            } else if !hasReportedUnsavedProgress {
                hasReportedUnsavedProgress = true
                SaveNotice.shared.show()
            }
        }
    }
}

private struct OnlineStripPageView: View {
    let sourceId: String
    let page: SourcePage
    let cachedImage: UIImage?
    let fgColor: Color
    let eInkMode: Bool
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
                    if !eInkMode {
                        ProgressView().tint(fgColor)
                    }
                    Text("正在載入第 \(page.index + 1) 頁…")
                        .font(.caption2)
                        .foregroundStyle(fgColor.opacity(0.75))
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
