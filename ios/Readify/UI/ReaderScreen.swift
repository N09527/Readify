import SwiftUI
import UIKit

private struct PaginatedChapterData: Equatable {
    var title: String
    var pages: [PageContent]
}

struct ReaderScreen: View {
    let book: BookItem
    let repository: AppRepository
    let settings: ReaderSettings
    let fontScanVersion: Int
    let onSettingsChange: (ReaderSettings) -> Void
    let onImportFontFiles: () -> Void
    let onPickFontsFolder: () -> Void
    let onSwitchBackToPdfOriginal: (() -> Void)?
    let onMenuVisibilityChange: (Bool) -> Void
    let onExitReader: () -> Void

    @Environment(\.colorScheme) private var systemColorScheme
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @StateObject private var turnController = ReaderTurnController()

    @State private var isLoading = true
    @State private var rawChapters: [Chapter] = []
    @State private var currentChapterIndex: Int = 0
    @State private var targetCharOffset: Int = 0

    @State private var viewportWidthPt: CGFloat = 0
    @State private var viewportHeightPt: CGFloat = 0
    @State private var lastViewportLandscape: Bool? = nil

    @State private var chapterCache: [Int: PaginatedChapterData] = [:]
    @State private var currentPageIndex: Int = 0

    @State private var showMenu = false
    @State private var showSettingsSheet = false
    @State private var showTocAndBookmarks = false
    @State private var showSearchSheet = false
    @State private var showTapZoneSheet = false

    @State private var bookmarks: [BookmarkItem] = []
    @State private var toastMessage: String?

    @State private var availableFonts: [LocalFontItem] = []
    @State private var isScanningFonts = false
    @State private var hasExited = false

    private var resolvedTheme: ReaderTheme {
        settings.resolveReaderTheme(systemDark: systemColorScheme == .dark)
    }

    private var hudPalette: ReadifyPalette {
        ReadifyTheme.readerPalette(for: resolvedTheme)
    }

    private var isRtlReading: Bool {
        settings.writingMode == .VERTICAL && settings.verticalNaturalSwipe
    }

    private var layoutMetrics: SpreadLayoutMetrics? {
        guard viewportWidthPt > 10 && viewportHeightPt > 10 else { return nil }
        return ReaderLayoutMetrics.compute(widthPt: viewportWidthPt, heightPt: viewportHeightPt, settings: settings)
    }

    private var isDualPage: Bool { layoutMetrics?.isDualPage ?? false }
    private var contentWidthPt: CGFloat { layoutMetrics?.contentWidthPt ?? 0 }
    private var contentHeightPt: CGFloat { layoutMetrics?.contentHeightPt ?? 0 }

    private var currentChapterData: PaginatedChapterData? {
        chapterCache[currentChapterIndex]
    }

    private var pages: [PageContent] {
        currentChapterData?.pages ?? []
    }

    private var chapterPrefixChars: [Int64] {
        var prefix = [Int64](repeating: 0, count: rawChapters.count + 1)
        for i in rawChapters.indices {
            prefix[i + 1] = prefix[i] + Int64(max(1, rawChapters[i].content.count))
        }
        return prefix
    }

    private func computeProgressPercent(chapterIdx: Int, pageIdx: Int, pageCount: Int) -> Int {
        guard !rawChapters.isEmpty, pageCount > 0 else { return 0 }
        let prefix = chapterPrefixChars
        let totalBookChars = max(1, prefix.last ?? 1)
        let step = isDualPage ? 2 : 1
        if chapterIdx >= rawChapters.count - 1 && (pageIdx + step) >= pageCount {
            return 100
        }
        let prevChars = (chapterIdx >= 0 && chapterIdx < prefix.count) ? prefix[chapterIdx] : 0
        let curChChars = (chapterIdx >= 0 && chapterIdx < rawChapters.count) ? max(1, rawChapters[chapterIdx].content.count) : 1
        let chPageRatio = Float(min(pageCount, pageIdx + step)) / Float(max(1, pageCount))
        let frac = min(1.0, max(0.0, (Float(prevChars) + Float(curChChars) * chPageRatio) / Float(totalBookChars)))
        return min(99, max(0, Int((frac * 100.0).rounded())))
    }

    private var overallProgressPercent: Int {
        computeProgressPercent(chapterIdx: currentChapterIndex, pageIdx: currentPageIndex, pageCount: pages.count)
    }

    private var currentSpreadBookmarks: [BookmarkItem] {
        guard currentPageIndex >= 0 && currentPageIndex < pages.count else { return [] }
        let first = pages[currentPageIndex]
        let second = (isDualPage && currentPageIndex + 1 < pages.count) ? pages[currentPageIndex + 1] : nil
        let startOff = first.startOffset
        let endOff = max(first.endOffset, second?.endOffset ?? first.endOffset)
        return bookmarks.filter { bm in
            bm.chapterIndex == currentChapterIndex &&
                bm.charOffset >= startOff &&
                bm.charOffset <= endOff
        }
    }

    private var isCurrentSpreadBookmarked: Bool {
        !currentSpreadBookmarks.isEmpty
    }

    private var paginationConfigKey: String {
        "\(rawChapters.count)|\(Int(contentWidthPt))x\(Int(contentHeightPt))|\(isDualPage)|\(settings.writingMode.rawValue)|\(settings.fontSizeSp)|\(settings.fontBold)|\(settings.letterSpacingEm)|\(settings.lineSpacingMultiplier)|\(settings.paragraphSpacingEm)|\(settings.paragraphIndentChars)|\(settings.customFontPath ?? "")|\(settings.chineseConvertMode.rawValue)"
    }

    private func setMenuVisible(_ visible: Bool) {
        if settings.eInkMode {
            var tx = Transaction()
            tx.disablesAnimations = true
            withTransaction(tx) {
                showMenu = visible
            }
        } else {
            withAnimation(.easeOut(duration: 0.16)) {
                showMenu = visible
            }
        }
    }

    private func resolveMatchedPageIndex(
        chapterPages: [PageContent],
        desiredOffset: Int,
        dual: Bool
    ) -> Int {
        guard !chapterPages.isEmpty else { return 0 }
        let step = dual ? 2 : 1
        let rawMatched: Int
        if desiredOffset == Int.max {
            rawMatched = chapterPages.count - 1
        } else if desiredOffset <= 0 {
            rawMatched = 0
        } else if let exact = chapterPages.firstIndex(where: { desiredOffset >= $0.startOffset && desiredOffset <= $0.endOffset }) {
            rawMatched = exact
        } else {
            rawMatched = max(0, chapterPages.lastIndex(where: { $0.startOffset <= desiredOffset }) ?? 0)
        }
        return step == 2 ? ((rawMatched / 2) * 2) : rawMatched
    }

    private var currentSpread: SpreadSnapshot? {
        guard !rawChapters.isEmpty, let data = currentChapterData else { return nil }
        let p1 = (currentPageIndex >= 0 && currentPageIndex < data.pages.count) ? data.pages[currentPageIndex] : nil
        let p2 = (isDualPage && currentPageIndex + 1 >= 0 && currentPageIndex + 1 < data.pages.count) ? data.pages[currentPageIndex + 1] : nil
        let totalPgs = max(1, data.pages.count)
        return SpreadSnapshot(
            chapterIndex: currentChapterIndex,
            chapterTitle: data.title,
            firstPage: p1,
            secondPage: p2,
            totalPagesInChapter: totalPgs,
            overallProgressPercent: computeProgressPercent(chapterIdx: currentChapterIndex, pageIdx: currentPageIndex, pageCount: totalPgs)
        )
    }

    private var nextSpread: SpreadSnapshot? {
        guard !rawChapters.isEmpty else { return nil }
        let step = isDualPage ? 2 : 1
        let idx1 = currentPageIndex + step
        let nextChIdx = currentChapterIndex + 1
        if let cur = chapterCache[currentChapterIndex], idx1 >= 0 && idx1 < cur.pages.count {
            let p1 = cur.pages[idx1]
            let p2 = (isDualPage && idx1 + 1 < cur.pages.count) ? cur.pages[idx1 + 1] : nil
            let totalPgs = max(1, cur.pages.count)
            return SpreadSnapshot(
                chapterIndex: currentChapterIndex,
                chapterTitle: cur.title,
                firstPage: p1,
                secondPage: p2,
                totalPagesInChapter: totalPgs,
                overallProgressPercent: computeProgressPercent(chapterIdx: currentChapterIndex, pageIdx: idx1, pageCount: totalPgs)
            )
        } else if nextChIdx >= 0 && nextChIdx < rawChapters.count {
            if let nxt = chapterCache[nextChIdx] {
                let p1 = nxt.pages.first
                let p2 = (isDualPage && nxt.pages.count > 1) ? nxt.pages[1] : nil
                let totalPgs = max(1, nxt.pages.count)
                return SpreadSnapshot(
                    chapterIndex: nextChIdx,
                    chapterTitle: nxt.title,
                    firstPage: p1,
                    secondPage: p2,
                    totalPagesInChapter: totalPgs,
                    overallProgressPercent: computeProgressPercent(chapterIdx: nextChIdx, pageIdx: 0, pageCount: totalPgs)
                )
            } else {
                return SpreadSnapshot(
                    chapterIndex: nextChIdx,
                    chapterTitle: rawChapters[nextChIdx].title,
                    firstPage: nil,
                    secondPage: nil,
                    totalPagesInChapter: 1,
                    overallProgressPercent: computeProgressPercent(chapterIdx: nextChIdx, pageIdx: 0, pageCount: 1)
                )
            }
        }
        return nil
    }

    private var prevSpread: SpreadSnapshot? {
        guard !rawChapters.isEmpty else { return nil }
        let step = isDualPage ? 2 : 1
        let idx1 = currentPageIndex - step
        let prevChIdx = currentChapterIndex - 1
        if let cur = chapterCache[currentChapterIndex], idx1 >= 0 && idx1 < cur.pages.count {
            let p1 = cur.pages[idx1]
            let p2 = (isDualPage && idx1 + 1 < cur.pages.count) ? cur.pages[idx1 + 1] : nil
            let totalPgs = max(1, cur.pages.count)
            return SpreadSnapshot(
                chapterIndex: currentChapterIndex,
                chapterTitle: cur.title,
                firstPage: p1,
                secondPage: p2,
                totalPagesInChapter: totalPgs,
                overallProgressPercent: computeProgressPercent(chapterIdx: currentChapterIndex, pageIdx: idx1, pageCount: totalPgs)
            )
        } else if prevChIdx >= 0 && prevChIdx < rawChapters.count {
            if let prv = chapterCache[prevChIdx], !prv.pages.isEmpty {
                let lastStart = isDualPage ? (((prv.pages.count - 1) / 2) * 2) : (prv.pages.count - 1)
                let p1 = (lastStart >= 0 && lastStart < prv.pages.count) ? prv.pages[lastStart] : nil
                let p2 = (isDualPage && lastStart + 1 >= 0 && lastStart + 1 < prv.pages.count) ? prv.pages[lastStart + 1] : nil
                let totalPgs = max(1, prv.pages.count)
                return SpreadSnapshot(
                    chapterIndex: prevChIdx,
                    chapterTitle: prv.title,
                    firstPage: p1,
                    secondPage: p2,
                    totalPagesInChapter: totalPgs,
                    overallProgressPercent: computeProgressPercent(chapterIdx: prevChIdx, pageIdx: lastStart, pageCount: totalPgs)
                )
            } else {
                return SpreadSnapshot(
                    chapterIndex: prevChIdx,
                    chapterTitle: rawChapters[prevChIdx].title,
                    firstPage: nil,
                    secondPage: nil,
                    totalPagesInChapter: 1,
                    overallProgressPercent: computeProgressPercent(chapterIdx: prevChIdx, pageIdx: 0, pageCount: 1)
                )
            }
        }
        return nil
    }

    var body: some View {
        let p = hudPalette
        ZStack {
            ReaderCanvasRepresentable(
                settings: settings,
                bookTitle: ChineseConverter.convert(book.title, mode: settings.chineseConvertMode),
                totalChapters: max(1, rawChapters.count),
                currentSpread: currentSpread,
                nextSpread: nextSpread,
                prevSpread: prevSpread,
                turnController: turnController,
                onRequestNextSpread: handleNextSpread,
                onRequestPrevSpread: handlePrevSpread,
                onToggleMenu: {
                    setMenuVisible(!showMenu)
                },
                onDismissMenu: {
                    showSettingsSheet = false
                    setMenuVisible(false)
                },
                onBoundaryReached: { isEnd in
                    if isEnd {
                        showToast("已經是最後一頁了")
                    } else if settings.writingMode == .VERTICAL && settings.verticalNaturalSwipe {
                        showToast("已經是第一頁（直排模式向右滑為下一頁，可在設定切換方向）")
                    } else {
                        showToast("已經是第一頁了")
                    }
                },
                onViewportReady: { w, h in
                    viewportWidthPt = w
                    viewportHeightPt = h
                    if w > 0, h > 0, w != h {
                        let nowLandscape = w > h
                        if let prev = lastViewportLandscape, prev != nowLandscape {
                            lastViewportLandscape = nowLandscape
                            if settings.dualPageMode != .AUTO {
                                var reset = settings
                                reset.dualPageMode = .AUTO
                                onSettingsChange(reset)
                            }
                        } else if lastViewportLandscape == nil {
                            lastViewportLandscape = nowLandscape
                        }
                    }
                }
            )

            VolumePageTurnBridge(
                enabled: settings.volumeKeyPageTurn,
                onVolumeNext: { turnController.triggerNext?() },
                onVolumePrev: { turnController.triggerPrev?() }
            )
            .frame(width: 1, height: 1)
            .allowsHitTesting(false)

            if isLoading {
                ZStack {
                    resolvedTheme.bgSwiftUIColor.ignoresSafeArea()
                    VStack(spacing: 12) {
                        if settings.eInkMode {
                            Image(systemName: "book")
                                .font(.title2.weight(.semibold))
                                .foregroundStyle(Color.black)
                        } else {
                            ProgressView()
                                .tint(p.controlTint)
                        }
                        Text(book.format == .PDF ? "正在擷取 PDF 文字重排…" : "正在解析電子書…")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(resolvedTheme.textSwiftUIColor)
                    }
                }
            }

            if let toast = toastMessage {
                VStack {
                    Spacer()
                    ToastBannerView(message: toast, eInkMode: settings.eInkMode)
                        .padding(.bottom, showMenu ? 132 : 48)
                }
                .transition(.opacity)
            }

            if showMenu && !showSettingsSheet {
                menuOverlay
                    .transition(.opacity)
            }

            if showSettingsSheet {
                GeometryReader { geo in
                    ZStack(alignment: .bottom) {
                        Color.black.opacity(0.001)
                            .contentShape(Rectangle())
                            .gesture(
                                SpatialTapGesture(coordinateSpace: .local)
                                    .onEnded { value in
                                        showSettingsSheet = false
                                        setMenuVisible(false)
                                        turnController.performOutsidePanelTap?(value.location, geo.size)
                                    }
                            )

                        ReaderTypographySheet(
                            settings: settings,
                            resolvedTheme: resolvedTheme,
                            availableFonts: availableFonts,
                            isScanningFonts: isScanningFonts,
                            onSettingsChange: onSettingsChange,
                            onRescanFonts: rescanFonts,
                            onImportFontFiles: {
                                showSettingsSheet = false
                                setMenuVisible(false)
                                DispatchQueue.main.asyncAfter(deadline: .now() + 0.2) {
                                    onImportFontFiles()
                                }
                            },
                            onPickFontsFolder: {
                                showSettingsSheet = false
                                setMenuVisible(false)
                                DispatchQueue.main.asyncAfter(deadline: .now() + 0.2) {
                                    onPickFontsFolder()
                                }
                            },
                            onClose: {
                                showSettingsSheet = false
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
        .background(resolvedTheme.bgSwiftUIColor.ignoresSafeArea())
        .preferredColorScheme(settings.readerPreferredColorScheme)
        .onAppear {
            bookmarks = repository.loadBookmarksForBook(book.id)
            onMenuVisibilityChange(showMenu)
            loadBookChapters()
            rescanFonts()
        }
        .onChange(of: showMenu) { vis in
            onMenuVisibilityChange(vis)
        }
        .onChange(of: fontScanVersion) { _ in
            rescanFonts()
        }
        .task(id: paginationConfigKey) {
            await rebuildPaginationCache()
        }
        .task(id: currentChapterIndex) {
            await ensureAdjacentChaptersPaginated()
        }
        .onChange(of: currentPageIndex) { _ in
            persistReadingProgress()
        }
        .onChange(of: currentChapterIndex) { _ in
            persistReadingProgress()
        }
        .sheet(isPresented: $showTocAndBookmarks) {
            TocAndBookmarksSheet(
                chapters: rawChapters,
                currentChapterIndex: currentChapterIndex,
                chineseConvertMode: settings.chineseConvertMode,
                bookmarks: bookmarks,
                resolvedTheme: resolvedTheme,
                onSelectChapter: { idx in
                    guard !rawChapters.isEmpty else { return }
                    currentChapterIndex = min(max(0, idx), rawChapters.count - 1)
                    targetCharOffset = 0
                    currentPageIndex = 0
                    showTocAndBookmarks = false
                    setMenuVisible(false)
                },
                onSelectBookmark: { bm in
                    guard !rawChapters.isEmpty else { return }
                    let safeCh = min(max(0, bm.chapterIndex), rawChapters.count - 1)
                    let safeOff = max(0, bm.charOffset)
                    currentChapterIndex = safeCh
                    targetCharOffset = safeOff
                    if let cur = chapterCache[safeCh] {
                        currentPageIndex = resolveMatchedPageIndex(chapterPages: cur.pages, desiredOffset: safeOff, dual: isDualPage)
                    }
                    showTocAndBookmarks = false
                    setMenuVisible(false)
                },
                onDeleteBookmark: { bmId in
                    repository.deleteBookmark(bmId)
                    bookmarks = repository.loadBookmarksForBook(book.id)
                }
            )
        }
        .sheet(isPresented: $showSearchSheet) {
            FullBookSearchSheet(
                chapters: rawChapters,
                resolvedTheme: resolvedTheme,
                onSelectHit: { hit in
                    guard !rawChapters.isEmpty else { return }
                    let safeCh = min(max(0, hit.chapterIndex), rawChapters.count - 1)
                    let safeOff = max(0, hit.charOffset)
                    currentChapterIndex = safeCh
                    targetCharOffset = safeOff
                    if let cur = chapterCache[safeCh] {
                        currentPageIndex = resolveMatchedPageIndex(chapterPages: cur.pages, desiredOffset: safeOff, dual: isDualPage)
                    }
                    showSearchSheet = false
                    setMenuVisible(false)
                }
            )
        }
        .sheet(isPresented: $showTapZoneSheet) {
            TapZoneEditorSheet(
                tapZones: settings.tapZones,
                leftPresetTitle: "套用橫書預設",
                rightPresetTitle: "套用直書預設",
                eInkMode: settings.eInkMode,
                onUpdateTapZones: { updated in
                    var copy = settings
                    copy.tapZones = updated
                    onSettingsChange(copy)
                }
            )
        }
    }

    // MARK: - Theme-Harmonized HUD Overlay

    private var menuOverlay: some View {
        let p = hudPalette
        let barBg: Color = settings.eInkMode ? Color.white : p.surface.opacity(0.97)
        let spreadText: String = {
            guard !pages.isEmpty else { return "1" }
            if isDualPage && currentPageIndex + 1 < pages.count {
                return "\(currentPageIndex + 1)-\(currentPageIndex + 2)"
            }
            return "\(min(currentPageIndex + 1, pages.count))"
        }()

        return VStack(spacing: 0) {
            // Top HUD Bar
            VStack(spacing: 8) {
                HStack(spacing: 8) {
                    Button(action: exitReaderSafely) {
                        Image(systemName: "chevron.left")
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundStyle(p.textPrimary)
                            .frame(width: 40, height: 40)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("返回書架")

                    VStack(alignment: .leading, spacing: 2) {
                        Text(ChineseConverter.convert(book.title, mode: settings.chineseConvertMode))
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(p.textPrimary)
                            .lineLimit(1)

                        let chTitle = currentChapterData?.title ?? ""
                        Text(
                            chTitle.isEmpty
                                ? "第 \(spreadText) / \(max(1, pages.count)) 頁 · \(overallProgressPercent)%"
                                : "\(chTitle) · 第 \(spreadText) / \(max(1, pages.count)) 頁"
                        )
                        .font(.caption2)
                        .foregroundStyle(p.textSecondary)
                        .lineLimit(1)
                    }

                    Spacer(minLength: 4)

                    if let onSwitchBackToPdfOriginal {
                        Button {
                            setMenuVisible(false)
                            onSwitchBackToPdfOriginal()
                        } label: {
                            Label("原版面", systemImage: "doc.richtext")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(p.onControlTint)
                                .padding(.horizontal, 10)
                                .frame(height: 34)
                                .background(p.controlTint)
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)
                    }

                    Button {
                        showSearchSheet = true
                    } label: {
                        Image(systemName: "magnifyingglass")
                            .font(.system(size: 17, weight: .medium))
                            .foregroundStyle(p.textPrimary)
                            .frame(width: 40, height: 40)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("全書搜尋")

                    Button {
                        toggleCurrentPageBookmark()
                    } label: {
                        Image(systemName: isCurrentSpreadBookmarked ? "bookmark.fill" : "bookmark")
                            .font(.system(size: 17, weight: isCurrentSpreadBookmarked ? .bold : .medium))
                            .foregroundStyle(
                                isCurrentSpreadBookmarked
                                    ? (settings.eInkMode ? Color.black : p.accentAmber)
                                    : p.textPrimary
                            )
                            .frame(width: 40, height: 40)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(isCurrentSpreadBookmarked ? "移除書籤" : "加入書籤")
                }
                .padding(.horizontal, 10)

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        SelectableChip(
                            label: settings.writingMode == .VERTICAL ? "直排閱讀" : "橫排閱讀",
                            systemImage: settings.writingMode == .VERTICAL ? "text.alignright" : "text.alignleft",
                            selected: settings.writingMode == .VERTICAL,
                            eInkMode: settings.eInkMode,
                            palette: p
                        ) {
                            var copy = settings
                            copy.writingMode = (settings.writingMode == .VERTICAL) ? .HORIZONTAL : .VERTICAL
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

                        SelectableChip(
                            label: settings.chineseConvertMode.label,
                            selected: settings.chineseConvertMode != .ORIGINAL,
                            eInkMode: settings.eInkMode,
                            palette: p
                        ) {
                            var copy = settings
                            switch settings.chineseConvertMode {
                            case .ORIGINAL: copy.chineseConvertMode = .TO_TRADITIONAL_TW
                            case .TO_TRADITIONAL_TW: copy.chineseConvertMode = .TO_SIMPLIFIED
                            case .TO_SIMPLIFIED: copy.chineseConvertMode = .ORIGINAL
                            }
                            onSettingsChange(copy)
                        }

                        SelectableChip(
                            label: "護眼米黃",
                            selected: !settings.eInkMode && resolvedTheme == .SEPIA,
                            eInkMode: settings.eInkMode,
                            palette: p
                        ) {
                            if !settings.eInkMode && resolvedTheme == .SEPIA {
                                onSettingsChange(settings.applyingReaderTheme(.SYSTEM))
                            } else {
                                onSettingsChange(settings.applyingReaderTheme(.SEPIA))
                            }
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

            // Bottom HUD (Centered Dock on iPad, Edge-to-Edge on iPhone)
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
                    .shadow(color: settings.eInkMode ? .clear : .black.opacity(0.16), radius: 14, y: 4)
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
        VStack(spacing: 8) {
            ZStack {
                HStack {
                    Text("第 \(spreadText) / \(max(1, pages.count)) 頁")
                        .font(.caption.monospacedDigit().weight(.semibold))
                        .foregroundStyle(p.textPrimary)
                    Spacer()
                }
                Text("\(overallProgressPercent)%")
                    .font(.caption.monospacedDigit().weight(.semibold))
                    .foregroundStyle(p.isEInk ? p.textPrimary : p.primary)
                if rawChapters.count > 1 {
                    HStack {
                        Spacer()
                        Text("第 \(currentChapterIndex + 1)/\(rawChapters.count) 章")
                            .font(.caption.monospacedDigit())
                            .foregroundStyle(p.textSecondary)
                    }
                }
            }
            .padding(.horizontal, 16)

            if pages.count > 1 || rawChapters.count > 1 {
                HStack(spacing: 10) {
                    if isRtlReading {
                        chapterStepButton(
                            label: "← 下一章",
                            disabled: currentChapterIndex >= rawChapters.count - 1,
                            palette: p,
                            action: stepToNextChapter
                        )
                    } else {
                        chapterStepButton(
                            label: "← 上一章",
                            disabled: currentChapterIndex <= 0,
                            palette: p,
                            action: stepToPrevChapter
                        )
                    }

                    if pages.count > 1 {
                        Slider(
                            value: Binding(
                                get: { Double(min(max(0, currentPageIndex), max(1, pages.count - 1))) },
                                set: { val in
                                    let raw = Int(val.rounded())
                                    let snapped = isDualPage ? ((raw / 2) * 2) : raw
                                    currentPageIndex = min(max(0, snapped), max(0, pages.count - 1))
                                }
                            ),
                            in: 0...Double(max(1, pages.count - 1))
                        )
                        .tint(p.controlTint)
                        .environment(\.layoutDirection, isRtlReading ? .rightToLeft : .leftToRight)
                    } else {
                        Spacer()
                    }

                    if isRtlReading {
                        chapterStepButton(
                            label: "上一章 →",
                            disabled: currentChapterIndex <= 0,
                            palette: p,
                            action: stepToPrevChapter
                        )
                    } else {
                        chapterStepButton(
                            label: "下一章 →",
                            disabled: currentChapterIndex >= rawChapters.count - 1,
                            palette: p,
                            action: stepToNextChapter
                        )
                    }
                }
                .padding(.horizontal, 14)
            }

            HStack {
                Spacer()
                BottomMenuActionButton(systemImage: "list.bullet", label: "目錄/書籤", tint: p.textPrimary) {
                    showTocAndBookmarks = true
                }
                Spacer()
                BottomMenuActionButton(systemImage: "textformat.size", label: "排版與字體", tint: p.textPrimary) {
                    showSettingsSheet = true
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

    private func chapterStepButton(
        label: String,
        disabled: Bool,
        palette p: ReadifyPalette,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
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

    private func stepToPrevChapter() {
        currentChapterIndex = max(0, currentChapterIndex - 1)
        targetCharOffset = 0
        currentPageIndex = 0
    }

    private func stepToNextChapter() {
        currentChapterIndex = min(max(0, rawChapters.count - 1), currentChapterIndex + 1)
        targetCharOffset = 0
        currentPageIndex = 0
    }

    // MARK: - Logic & Pagination

    private func loadBookChapters() {
        isLoading = true
        let fileURL = repository.resolveBookFileURL(book)
        let format = book.format
        let fallbackTitle = book.title
        let savedCh = max(0, book.lastChapterIndex)
        let savedOff = max(0, book.lastCharOffset)

        Task.detached(priority: .userInitiated) {
            let parsed = BookParser.parseFullBook(fileURL: fileURL, format: format, fallbackTitle: fallbackTitle)
            await MainActor.run {
                self.rawChapters = parsed.chapters
                self.currentChapterIndex = min(savedCh, max(0, parsed.chapters.count - 1))
                self.targetCharOffset = savedOff
                self.isLoading = false
            }
        }
    }

    private func rescanFonts() {
        isScanningFonts = true
        let bookmark = settings.customFontFolderBookmark
        Task.detached(priority: .utility) {
            let fonts = FontManager.scanAvailableFonts(customFolderBookmark: bookmark)
            await MainActor.run {
                self.availableFonts = fonts
                self.isScanningFonts = false
            }
        }
    }

    private func paginateSingleChapter(_ index: Int) async -> PaginatedChapterData? {
        guard index >= 0 && index < rawChapters.count,
              contentWidthPt > 10 && contentHeightPt > 10 else { return nil }
        let raw = rawChapters[index]
        let curSettings = settings
        let w = contentWidthPt
        let h = contentHeightPt

        return await Task.detached(priority: .userInitiated) {
            let (font, needsSyntheticBold) = FontManager.resolveReaderFont(
                size: CGFloat(curSettings.fontSizeSp),
                bold: curSettings.fontBold,
                customFontPath: curSettings.customFontPath
            )
            let convTitle = ChineseConverter.convert(raw.title, mode: curSettings.chineseConvertMode)
            let convContent = ChineseConverter.convert(raw.content, mode: curSettings.chineseConvertMode)
            let pages = TextPaginator.paginate(
                chapterTitle: convTitle,
                chapterContent: convContent,
                writingMode: curSettings.writingMode,
                contentWidthPt: w,
                contentHeightPt: h,
                font: font,
                needsSyntheticBold: needsSyntheticBold,
                lineSpacingMultiplier: CGFloat(curSettings.lineSpacingMultiplier),
                letterSpacingEm: CGFloat(curSettings.letterSpacingEm),
                paragraphSpacingEm: CGFloat(curSettings.paragraphSpacingEm),
                paragraphIndentChars: curSettings.paragraphIndentChars
            )
            return PaginatedChapterData(title: convTitle, pages: pages)
        }.value
    }

    private func rebuildPaginationCache() async {
        guard !rawChapters.isEmpty && contentWidthPt > 10 && contentHeightPt > 10 else { return }
        let chIdx = currentChapterIndex
        let desiredOffset = targetCharOffset
        let dual = isDualPage

        guard let curData = await paginateSingleChapter(chIdx) else { return }
        if Task.isCancelled { return }

        let alignedPage = resolveMatchedPageIndex(
            chapterPages: curData.pages,
            desiredOffset: desiredOffset,
            dual: dual
        )

        var newCache: [Int: PaginatedChapterData] = [chIdx: curData]
        chapterCache = newCache
        currentPageIndex = alignedPage

        if chIdx + 1 >= 0 && chIdx + 1 < rawChapters.count, let nxt = await paginateSingleChapter(chIdx + 1) {
            if !Task.isCancelled { newCache[chIdx + 1] = nxt }
        }
        if chIdx - 1 >= 0 && chIdx - 1 < rawChapters.count, let prv = await paginateSingleChapter(chIdx - 1) {
            if !Task.isCancelled { newCache[chIdx - 1] = prv }
        }
        if !Task.isCancelled {
            chapterCache = newCache
            persistReadingProgress()
        }
    }

    private func ensureAdjacentChaptersPaginated() async {
        guard !rawChapters.isEmpty && contentWidthPt > 10 && contentHeightPt > 10 else { return }
        let chIdx = currentChapterIndex
        var working = chapterCache

        if working[chIdx] == nil, let d = await paginateSingleChapter(chIdx) {
            working[chIdx] = d
        }
        if let curPages = working[chIdx]?.pages, !curPages.isEmpty {
            currentPageIndex = resolveMatchedPageIndex(
                chapterPages: curPages,
                desiredOffset: targetCharOffset,
                dual: isDualPage
            )
        }

        if chIdx + 1 >= 0 && chIdx + 1 < rawChapters.count && working[chIdx + 1] == nil,
           let nxt = await paginateSingleChapter(chIdx + 1) {
            working[chIdx + 1] = nxt
        }
        if chIdx - 1 >= 0 && chIdx - 1 < rawChapters.count && working[chIdx - 1] == nil,
           let prv = await paginateSingleChapter(chIdx - 1) {
            working[chIdx - 1] = prv
        }

        chapterCache = working.filter { abs($0.key - chIdx) <= 2 }
        persistReadingProgress()
    }

    private func handleNextSpread() -> Bool {
        let step = isDualPage ? 2 : 1
        if pages.isEmpty { return false }
        if currentPageIndex + step < pages.count {
            currentPageIndex += step
            return true
        } else if currentChapterIndex + 1 < rawChapters.count {
            currentChapterIndex += 1
            targetCharOffset = 0
            currentPageIndex = 0
            return true
        } else {
            showToast("已經是最後一頁了")
            return false
        }
    }

    private func handlePrevSpread() -> Bool {
        let step = isDualPage ? 2 : 1
        if pages.isEmpty { return false }
        if currentPageIndex - step >= 0 {
            currentPageIndex -= step
            return true
        } else if currentChapterIndex - 1 >= 0 && currentChapterIndex - 1 < rawChapters.count {
            let prevIdx = currentChapterIndex - 1
            let prevPages = chapterCache[prevIdx]?.pages
            currentChapterIndex = prevIdx
            if let prevPages, !prevPages.isEmpty {
                let lastStart = isDualPage ? (((prevPages.count - 1) / 2) * 2) : (prevPages.count - 1)
                currentPageIndex = lastStart
                targetCharOffset = prevPages[lastStart].startOffset
            } else {
                targetCharOffset = Int.max
            }
            return true
        } else {
            showToast("已經是第一頁了")
            return false
        }
    }

    private func exitReaderSafely() {
        guard !hasExited else { return }
        hasExited = true
        if !isLoading {
            persistReadingProgress(synchronous: true)
        }
        onExitReader()
    }

    private func persistReadingProgress(synchronous: Bool = false) {
        guard !rawChapters.isEmpty,
              currentChapterIndex >= 0 && currentChapterIndex < rawChapters.count,
              currentPageIndex >= 0 && currentPageIndex < pages.count else { return }
        let page = pages[currentPageIndex]
        targetCharOffset = page.startOffset

        let prefix = chapterPrefixChars
        let totalBookChars = max(1, prefix.last ?? 1)
        let step = isDualPage ? 2 : 1
        let isAtFinalSpread = !rawChapters.isEmpty &&
            currentChapterIndex >= rawChapters.count - 1 &&
            (currentPageIndex + step) >= pages.count

        let progressFraction: Float
        if isAtFinalSpread {
            progressFraction = 1.0
        } else {
            let prevChars = (currentChapterIndex >= 0 && currentChapterIndex < prefix.count) ? prefix[currentChapterIndex] : 0
            let curChChars = max(1, rawChapters[currentChapterIndex].content.count)
            let chPageRatio = Float(min(pages.count, currentPageIndex + step)) / Float(max(1, pages.count))
            progressFraction = min(1.0, max(0.0, (Float(prevChars) + Float(curChChars) * chPageRatio) / Float(totalBookChars)))
        }

        let bookId = book.id
        let ch = currentChapterIndex
        let off = page.startOffset
        let repo = repository
        if synchronous {
            repo.updateBookProgress(bookId: bookId, chapterIndex: ch, charOffset: off, progressFraction: progressFraction)
        } else {
            Task.detached(priority: .utility) {
                repo.updateBookProgress(bookId: bookId, chapterIndex: ch, charOffset: off, progressFraction: progressFraction)
            }
        }
    }

    private func toggleCurrentPageBookmark() {
        let existing = currentSpreadBookmarks
        if !existing.isEmpty {
            for bm in existing {
                repository.deleteBookmark(bm.id)
            }
            bookmarks = repository.loadBookmarksForBook(book.id)
            showToast("已移除此頁書籤")
            return
        }

        guard let title = currentChapterData?.title,
              currentPageIndex >= 0 && currentPageIndex < pages.count else { return }
        let pg = pages[currentPageIndex]
        let preview = String(pg.lines.map { $0.text }.joined().prefix(48))
        let bm = BookmarkItem(
            id: UUID().uuidString.lowercased(),
            bookId: book.id,
            chapterIndex: currentChapterIndex,
            chapterTitle: title,
            charOffset: pg.startOffset,
            preview: preview
        )
        repository.addBookmark(bm)
        bookmarks = repository.loadBookmarksForBook(book.id)
        showToast("已加入書籤")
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
}

// MARK: - Live-Preview Tabbed Typography Sheet

private struct ReaderTypographySheet: View {
    let settings: ReaderSettings
    let resolvedTheme: ReaderTheme
    let availableFonts: [LocalFontItem]
    let isScanningFonts: Bool
    let onSettingsChange: (ReaderSettings) -> Void
    let onRescanFonts: () -> Void
    let onImportFontFiles: () -> Void
    let onPickFontsFolder: () -> Void
    var onClose: (() -> Void)? = nil

    @State private var selectedSection = 0
    @Environment(\.dismiss) private var dismiss

    private var palette: ReadifyPalette {
        ReadifyTheme.readerPalette(for: resolvedTheme)
    }

    var body: some View {
        let p = palette
        NavigationStack {
            VStack(spacing: 0) {
                Picker("排版分類", selection: $selectedSection) {
                    Text("主題與翻頁").tag(0)
                    Text("字體與字級").tag(1)
                    Text("間距與邊界").tag(2)
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
                .background(p.surface)

                Rectangle()
                    .fill(p.border)
                    .frame(height: p.borderWidth)

                ScrollView {
                    VStack(alignment: .leading, spacing: 18) {
                        switch selectedSection {
                        case 0:
                            themeAndPageTurnSection(palette: p)
                        case 1:
                            fontAndSizeSection(palette: p)
                        default:
                            spacingAndMarginsSection(palette: p)
                        }
                    }
                    .padding(18)
                }
                .scrollDismissesKeyboard(.interactively)
            }
            .background(p.background.ignoresSafeArea())
            .navigationTitle("閱讀排版與外觀")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") {
                        if let onClose { onClose() } else { dismiss() }
                    }
                    .fontWeight(.semibold)
                }
                ToolbarItemGroup(placement: .keyboard) {
                    Spacer()
                    Button("完成") {
                        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
                    }
                    .fontWeight(.semibold)
                }
            }
        }
        .preferredColorScheme(settings.readerPreferredColorScheme)
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }

    @ViewBuilder
    private func themeAndPageTurnSection(palette p: ReadifyPalette) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("閱讀紙張與主題色卡")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(p.textPrimary)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 10) {
                    ForEach(ReaderTheme.allCases) { theme in
                        let isSelected = (settings.eInkMode && theme == .EINK) || (!settings.eInkMode && settings.theme == theme)
                        themeSwatchButton(theme: theme, isSelected: isSelected, palette: p)
                    }
                }
                .padding(.vertical, 2)
            }
        }

        settingsGroupCard(palette: p) {
            VStack(alignment: .leading, spacing: 8) {
                Text("文字方向與語系轉換")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(p.textPrimary)

                HStack(spacing: 8) {
                    ForEach(WritingMode.allCases, id: \.rawValue) { mode in
                        SelectableChip(
                            label: mode.label,
                            systemImage: mode == .VERTICAL ? "text.alignright" : "text.alignleft",
                            selected: settings.writingMode == mode,
                            eInkMode: settings.eInkMode,
                            palette: p
                        ) {
                            var copy = settings
                            copy.writingMode = mode
                            onSettingsChange(copy)
                        }
                    }
                }

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(ChineseConvertMode.allCases, id: \.rawValue) { conv in
                            SelectableChip(
                                label: conv.label,
                                selected: settings.chineseConvertMode == conv,
                                eInkMode: settings.eInkMode,
                                palette: p
                            ) {
                                var copy = settings
                                copy.chineseConvertMode = conv
                                onSettingsChange(copy)
                            }
                        }
                    }
                }
            }
        }

        settingsGroupCard(palette: p) {
            VStack(alignment: .leading, spacing: 10) {
                Text(settings.eInkMode ? "翻頁與雙頁（電子紙模式已自動關閉動畫）" : "翻頁動畫與雙頁呈現")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(p.textPrimary)

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(PageTurnAnimation.allCases, id: \.rawValue) { anim in
                            SelectableChip(
                                label: anim.label,
                                selected: settings.pageTurnAnimation == anim,
                                eInkMode: settings.eInkMode,
                                palette: p
                            ) {
                                var copy = settings
                                copy.pageTurnAnimation = anim
                                onSettingsChange(copy)
                            }
                        }
                    }
                }

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(DualPageMode.allCases, id: \.rawValue) { mode in
                            SelectableChip(
                                label: mode.label,
                                selected: settings.dualPageMode == mode,
                                eInkMode: settings.eInkMode,
                                palette: p
                            ) {
                                var copy = settings
                                copy.dualPageMode = mode
                                onSettingsChange(copy)
                            }
                        }
                    }
                }

                if settings.writingMode == .VERTICAL {
                    Toggle("直排依實體書方向滑動（向右滑＝下一頁）", isOn: Binding(
                        get: { settings.verticalNaturalSwipe },
                        set: { v in var copy = settings; copy.verticalNaturalSwipe = v; onSettingsChange(copy) }
                    ))
                    .font(.subheadline)
                    .foregroundStyle(p.textPrimary)
                    .tint(p.controlTint)
                }

                Toggle("雙頁中間仿真書脊陰影", isOn: Binding(
                    get: { settings.showSpineShadow },
                    set: { v in var copy = settings; copy.showSpineShadow = v; onSettingsChange(copy) }
                ))
                .font(.subheadline)
                .foregroundStyle(p.textPrimary)
                .tint(p.controlTint)

                Toggle("電子紙（E-Ink）高對比無殘影模式", isOn: Binding(
                    get: { settings.eInkMode },
                    set: { v in onSettingsChange(settings.togglingEInk(v)) }
                ))
                .font(.subheadline)
                .foregroundStyle(p.textPrimary)
                .tint(p.controlTint)

                Toggle("音量鍵翻頁（支援藍牙翻頁器）", isOn: Binding(
                    get: { settings.volumeKeyPageTurn },
                    set: { v in var copy = settings; copy.volumeKeyPageTurn = v; onSettingsChange(copy) }
                ))
                .font(.subheadline)
                .foregroundStyle(p.textPrimary)
                .tint(p.controlTint)
            }
        }
    }

    @ViewBuilder
    private func fontAndSizeSection(palette p: ReadifyPalette) -> some View {
        settingsGroupCard(palette: p) {
            VStack(alignment: .leading, spacing: 12) {
                NumericSliderControl(
                    label: "字體大小",
                    unit: "pt",
                    value: settings.fontSizeSp,
                    range: 12...48,
                    decimals: 0,
                    step: 1,
                    eInkMode: settings.eInkMode,
                    palette: p
                ) { v in
                    var copy = settings
                    copy.fontSizeSp = v
                    onSettingsChange(copy)
                }

                Toggle("字體加粗（粗體渲染，適用所有字體）", isOn: Binding(
                    get: { settings.fontBold },
                    set: { v in
                        var copy = settings
                        copy.fontBold = v
                        onSettingsChange(copy)
                    }
                ))
                .font(.subheadline)
                .foregroundStyle(p.textPrimary)
                .tint(p.controlTint)
            }
        }

        settingsGroupCard(palette: p) {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("字體選擇（自動讀取 Readify/Fonts）")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(p.textPrimary)
                        Text("目前：\(settings.customFontName ?? "系統預設明體（Serif）")")
                            .font(.caption)
                            .foregroundStyle(p.isEInk ? p.textSecondary : p.primary)
                    }
                    Spacer()
                    HeaderIconButton(
                        systemImage: "arrow.clockwise",
                        accessibilityTitle: "重新掃描字體",
                        eInkMode: settings.eInkMode,
                        palette: p,
                        size: 36,
                        action: onRescanFonts
                    )
                }

                HStack(spacing: 8) {
                    Button(action: onImportFontFiles) {
                        Label("匯入字體檔", systemImage: "plus.circle")
                            .font(.caption.weight(.semibold))
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(p.controlTint)

                    Button(action: onPickFontsFolder) {
                        Label("指定資料夾", systemImage: "folder")
                            .font(.caption.weight(.medium))
                    }
                    .buttonStyle(.bordered)

                    Text(isScanningFonts ? "掃描中…" : "共 \(availableFonts.count) 套自訂字體")
                        .font(.caption2)
                        .foregroundStyle(p.textSecondary)
                }

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        SelectableChip(
                            label: "系統預設明體",
                            selected: settings.customFontPath == nil,
                            eInkMode: settings.eInkMode,
                            palette: p
                        ) {
                            var copy = settings
                            copy.customFontPath = nil
                            copy.customFontName = nil
                            onSettingsChange(copy)
                        }

                        ForEach(availableFonts) { font in
                            SelectableChip(
                                label: font.displayName,
                                selected: settings.customFontPath == font.pathOrUri,
                                eInkMode: settings.eInkMode,
                                palette: p
                            ) {
                                var copy = settings
                                copy.customFontPath = font.pathOrUri
                                copy.customFontName = font.displayName
                                onSettingsChange(copy)
                            }
                        }
                    }
                    .padding(.vertical, 2)
                }
            }
        }
    }

    @ViewBuilder
    private func spacingAndMarginsSection(palette p: ReadifyPalette) -> some View {
        settingsGroupCard(palette: p) {
            VStack(alignment: .leading, spacing: 14) {
                NumericSliderControl(
                    label: "字距",
                    unit: "em",
                    value: settings.letterSpacingEm,
                    range: 0...0.50,
                    decimals: 2,
                    step: 0.02,
                    eInkMode: settings.eInkMode,
                    palette: p
                ) { v in
                    var copy = settings; copy.letterSpacingEm = v; onSettingsChange(copy)
                }

                NumericSliderControl(
                    label: "行距倍率",
                    unit: "x",
                    value: settings.lineSpacingMultiplier,
                    range: 1.10...3.00,
                    decimals: 2,
                    step: 0.05,
                    eInkMode: settings.eInkMode,
                    palette: p
                ) { v in
                    var copy = settings; copy.lineSpacingMultiplier = v; onSettingsChange(copy)
                }

                NumericSliderControl(
                    label: "段落間距",
                    unit: "倍行高",
                    value: settings.paragraphSpacingEm,
                    range: 0...3.00,
                    decimals: 2,
                    step: 0.10,
                    eInkMode: settings.eInkMode,
                    palette: p
                ) { v in
                    var copy = settings; copy.paragraphSpacingEm = v; onSettingsChange(copy)
                }

                VStack(alignment: .leading, spacing: 6) {
                    Text("段首縮排（每段開頭空幾字）")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(p.textPrimary)
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach([0, 1, 2, 3, 4], id: \.self) { chars in
                                SelectableChip(
                                    label: chars == 0 ? "不縮排" : "\(chars) 字",
                                    selected: settings.paragraphIndentChars == chars,
                                    eInkMode: settings.eInkMode,
                                    palette: p
                                ) {
                                    var copy = settings
                                    copy.paragraphIndentChars = chars
                                    onSettingsChange(copy)
                                }
                            }
                        }
                    }
                }
            }
        }

        settingsGroupCard(palette: p) {
            VStack(alignment: .leading, spacing: 14) {
                NumericSliderControl(
                    label: "每頁左右邊界",
                    unit: "pt",
                    value: settings.marginHorizontalDp,
                    range: 0...80,
                    decimals: 0,
                    step: 2,
                    eInkMode: settings.eInkMode,
                    palette: p
                ) { v in
                    var copy = settings; copy.marginHorizontalDp = v; onSettingsChange(copy)
                }

                NumericSliderControl(
                    label: "每頁上下邊界",
                    unit: "pt",
                    value: settings.marginVerticalDp,
                    range: 0...96,
                    decimals: 0,
                    step: 2,
                    eInkMode: settings.eInkMode,
                    palette: p
                ) { v in
                    var copy = settings; copy.marginVerticalDp = v; onSettingsChange(copy)
                }
            }
        }
    }

    private func themeSwatchButton(theme: ReaderTheme, isSelected: Bool, palette p: ReadifyPalette) -> some View {
        let swatchFill: Color = {
            switch theme {
            case .SYSTEM: return Color(uiColor: UIColor(hex: 0xECE8DF))
            case .DAY: return Color(uiColor: UIColor(hex: 0xFAF8F5))
            case .SEPIA: return Color(uiColor: UIColor(hex: 0xF5EFE0))
            case .NIGHT: return Color(uiColor: UIColor(hex: 0x111415))
            case .EINK: return Color.white
            }
        }()
        let swatchText: Color = {
            switch theme {
            case .SYSTEM, .DAY: return Color(uiColor: UIColor(hex: 0x1B1F1E))
            case .SEPIA: return Color(uiColor: UIColor(hex: 0x3B2F23))
            case .NIGHT: return Color(uiColor: UIColor(hex: 0xE3E6E5))
            case .EINK: return Color.black
            }
        }()
        let shortTitle: String = {
            switch theme {
            case .SYSTEM: return "系統"
            case .DAY: return "宣紙淺色"
            case .SEPIA: return "護眼米黃"
            case .NIGHT: return "玄墨深色"
            case .EINK: return "電子紙"
            }
        }()

        return Button {
            onSettingsChange(settings.applyingReaderTheme(theme))
        } label: {
            VStack(spacing: 6) {
                ZStack(alignment: .topTrailing) {
                    RoundedRectangle(cornerRadius: 10)
                        .fill(swatchFill)
                        .frame(width: 68, height: 48)
                        .overlay {
                            Text("文")
                                .font(.system(size: 18, weight: .semibold, design: .serif))
                                .foregroundStyle(swatchText)
                        }
                        .overlay(
                            RoundedRectangle(cornerRadius: 10)
                                .strokeBorder(
                                    isSelected ? p.controlTint : (theme == .EINK ? Color.black : p.border),
                                    lineWidth: isSelected ? 2.2 : (theme == .EINK ? 1.25 : 0.9)
                                )
                        )

                    if isSelected {
                        Image(systemName: "checkmark.circle.fill")
                            .font(.system(size: 14))
                            .foregroundStyle(p.controlTint)
                            .background(Circle().fill(Color.white).padding(1))
                            .offset(x: -4, y: 4)
                    }
                }

                Text(shortTitle)
                    .font(.caption2.weight(isSelected ? .bold : .medium))
                    .foregroundStyle(isSelected ? p.textPrimary : p.textSecondary)
            }
        }
        .buttonStyle(.plain)
    }

    private func settingsGroupCard<Content: View>(
        palette p: ReadifyPalette,
        @ViewBuilder content: () -> Content
    ) -> some View {
        content()
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(p.surface)
            .clipShape(RoundedRectangle(cornerRadius: 14))
            .overlay(
                RoundedRectangle(cornerRadius: 14)
                    .strokeBorder(p.border, lineWidth: p.borderWidth)
            )
    }
}

// MARK: - Auto-Scrolling TOC & Bookmarks Sheet

private struct TocAndBookmarksSheet: View {
    let chapters: [Chapter]
    let currentChapterIndex: Int
    let chineseConvertMode: ChineseConvertMode
    let bookmarks: [BookmarkItem]
    let resolvedTheme: ReaderTheme
    let onSelectChapter: (Int) -> Void
    let onSelectBookmark: (BookmarkItem) -> Void
    let onDeleteBookmark: (String) -> Void

    @State private var selectedTab = 0
    @Environment(\.dismiss) private var dismiss

    private var palette: ReadifyPalette {
        ReadifyTheme.readerPalette(for: resolvedTheme)
    }

    var body: some View {
        let p = palette
        NavigationStack {
            VStack(spacing: 0) {
                Picker("", selection: $selectedTab) {
                    Text("目錄 (\(chapters.count))").tag(0)
                    Text("書籤 (\(bookmarks.count))").tag(1)
                }
                .pickerStyle(.segmented)
                .padding(12)
                .background(p.surface)

                Rectangle()
                    .fill(p.border)
                    .frame(height: p.borderWidth)

                if selectedTab == 0 {
                    ScrollViewReader { proxy in
                        List(chapters) { ch in
                            let isCurrent = ch.index == currentChapterIndex
                            Button {
                                onSelectChapter(ch.index)
                            } label: {
                                HStack(spacing: 10) {
                                    Text(String(format: "%02d", ch.index + 1))
                                        .font(.caption.monospacedDigit().weight(.semibold))
                                        .foregroundStyle(isCurrent ? p.onControlTint : p.textSecondary)
                                        .padding(.horizontal, 7)
                                        .padding(.vertical, 3)
                                        .background(isCurrent ? p.controlTint : p.surfaceContainer)
                                        .clipShape(Capsule())

                                    Text(ChineseConverter.convert(ch.title, mode: chineseConvertMode))
                                        .font(.subheadline.weight(isCurrent ? .bold : .regular))
                                        .foregroundStyle(isCurrent ? (p.isEInk ? p.textPrimary : p.primary) : p.textPrimary)
                                        .lineLimit(2)

                                    Spacer()

                                    if isCurrent {
                                        Text("目前章節")
                                            .font(.caption2.weight(.bold))
                                            .foregroundStyle(p.onPrimaryContainer)
                                            .padding(.horizontal, 8)
                                            .padding(.vertical, 3)
                                            .background(p.primaryContainer)
                                            .clipShape(Capsule())
                                            .overlay(
                                                Capsule().strokeBorder(p.isEInk ? Color.black : Color.clear, lineWidth: 1)
                                            )
                                    }
                                }
                                .padding(.vertical, 3)
                            }
                            .listRowBackground(isCurrent ? p.surfaceContainer.opacity(0.65) : p.background)
                            .id(ch.index)
                        }
                        .listStyle(.plain)
                        .scrollContentBackground(.hidden)
                        .background(p.background)
                        .onAppear {
                            DispatchQueue.main.async {
                                proxy.scrollTo(currentChapterIndex, anchor: .center)
                            }
                        }
                        .onChange(of: selectedTab) { tab in
                            if tab == 0 {
                                DispatchQueue.main.async {
                                    proxy.scrollTo(currentChapterIndex, anchor: .center)
                                }
                            }
                        }
                    }
                } else {
                    if bookmarks.isEmpty {
                        Spacer()
                        ReadifyEmptyStateView(
                            systemImage: "bookmark",
                            title: "尚未加入任何書籤",
                            subtitle: "在閱讀畫面點選右上角書籤圖示，即可隨時標記喜愛段落",
                            eInkMode: p.isEInk,
                            palette: p
                        )
                        Spacer()
                    } else {
                        List {
                            ForEach(bookmarks) { bm in
                                HStack(spacing: 10) {
                                    Button {
                                        onSelectBookmark(bm)
                                    } label: {
                                        VStack(alignment: .leading, spacing: 4) {
                                            HStack(spacing: 5) {
                                                Image(systemName: "bookmark.fill")
                                                    .font(.caption2)
                                                    .foregroundStyle(p.accentAmber)
                                                Text(bm.chapterTitle)
                                                    .font(.subheadline.weight(.semibold))
                                                    .foregroundStyle(p.textPrimary)
                                                    .lineLimit(1)
                                            }
                                            Text(bm.preview)
                                                .font(.caption)
                                                .foregroundStyle(p.textSecondary)
                                                .lineLimit(2)
                                        }
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                    }
                                    .buttonStyle(.plain)

                                    Button(role: .destructive) {
                                        onDeleteBookmark(bm.id)
                                    } label: {
                                        Image(systemName: "trash")
                                            .foregroundStyle(p.danger)
                                            .frame(width: 38, height: 38)
                                            .contentShape(Rectangle())
                                    }
                                    .buttonStyle(.plain)
                                }
                                .listRowBackground(p.background)
                            }
                        }
                        .listStyle(.plain)
                        .scrollContentBackground(.hidden)
                        .background(p.background)
                    }
                }
            }
            .background(p.background.ignoresSafeArea())
            .navigationTitle("目錄與書籤")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("關閉") { dismiss() }
                }
            }
        }
        .preferredColorScheme(resolvedTheme == .NIGHT ? .dark : .light)
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}

// MARK: - Highlighted Full-Book Search Sheet

private struct FullBookSearchSheet: View {
    let chapters: [Chapter]
    let resolvedTheme: ReaderTheme
    let onSelectHit: (SearchHit) -> Void

    @State private var query = ""
    @State private var hits: [SearchHit] = []
    @Environment(\.dismiss) private var dismiss

    private var palette: ReadifyPalette {
        ReadifyTheme.readerPalette(for: resolvedTheme)
    }

    private func highlightedSnippet(_ snippet: String, keyword: String, palette p: ReadifyPalette) -> AttributedString {
        let full = "…\(snippet)…"
        var attr = AttributedString(full)
        attr.swiftUI.foregroundColor = p.textPrimary

        let trimmed = keyword.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return attr }

        var searchRange = attr.startIndex..<attr.endIndex
        while let match = attr[searchRange].range(of: trimmed, options: [.caseInsensitive]) {
            if p.isEInk {
                attr[match].swiftUI.backgroundColor = Color.black
                attr[match].swiftUI.foregroundColor = Color.white
            } else {
                attr[match].swiftUI.backgroundColor = p.primaryContainer
                attr[match].swiftUI.foregroundColor = p.onPrimaryContainer
            }
            attr[match].inlinePresentationIntent = .stronglyEmphasized
            searchRange = match.upperBound..<attr.endIndex
        }
        return attr
    }

    var body: some View {
        let p = palette
        NavigationStack {
            VStack(spacing: 8) {
                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass")
                        .foregroundStyle(p.textSecondary)
                    TextField("輸入關鍵字搜尋全書…", text: $query)
                        .textFieldStyle(.plain)
                        .foregroundStyle(p.textPrimary)
                        .submitLabel(.search)
                    if !query.isEmpty {
                        Button {
                            query = ""
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundStyle(p.textSecondary)
                                .frame(width: 30, height: 30)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(p.surfaceContainer)
                .clipShape(Capsule())
                .overlay(Capsule().strokeBorder(p.border, lineWidth: p.borderWidth))
                .padding(.horizontal, 16)
                .padding(.top, 8)

                if query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    Spacer()
                    ReadifyEmptyStateView(
                        systemImage: "text.magnifyingglass",
                        title: "全書關鍵字檢索",
                        subtitle: "輸入詞彙即可快速定位章節與段落位置",
                        eInkMode: p.isEInk,
                        palette: p
                    )
                    Spacer()
                } else if hits.isEmpty {
                    Spacer()
                    ReadifyEmptyStateView(
                        systemImage: "magnifyingglass",
                        title: "找不到相符內容",
                        subtitle: "請嘗試其他關鍵字",
                        eInkMode: p.isEInk,
                        palette: p
                    )
                    Spacer()
                } else {
                    List(hits) { hit in
                        Button {
                            onSelectHit(hit)
                        } label: {
                            VStack(alignment: .leading, spacing: 5) {
                                Text(hit.chapterTitle)
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(p.isEInk ? p.textSecondary : p.primary)
                                Text(highlightedSnippet(hit.snippet, keyword: query, palette: p))
                                    .font(.footnote)
                                    .lineLimit(2)
                            }
                            .padding(.vertical, 3)
                        }
                        .listRowBackground(p.background)
                    }
                    .listStyle(.plain)
                    .scrollContentBackground(.hidden)
                    .scrollDismissesKeyboard(.interactively)
                    .background(p.background)
                }
            }
            .background(p.background.ignoresSafeArea())
            .navigationTitle("全書文字搜尋")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("關閉") { dismiss() }
                }
            }
            .task(id: query) {
                let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !q.isEmpty else {
                    hits = []
                    return
                }
                try? await Task.sleep(nanoseconds: 180_000_000)
                if Task.isCancelled { return }
                let chs = chapters
                let found = await Task.detached(priority: .userInitiated) {
                    var out: [SearchHit] = []
                    for ch in chs {
                        var searchStart = ch.content.startIndex
                        while out.count < 80,
                              let range = ch.content.range(
                                  of: q,
                                  options: [.caseInsensitive],
                                  range: searchStart..<ch.content.endIndex
                              ) {
                            let charOff = ch.content.distance(from: ch.content.startIndex, to: range.lowerBound)
                            let snipStart = ch.content.index(range.lowerBound, offsetBy: -18, limitedBy: ch.content.startIndex) ?? ch.content.startIndex
                            let snipEnd = ch.content.index(range.upperBound, offsetBy: 26, limitedBy: ch.content.endIndex) ?? ch.content.endIndex
                            let snippet = String(ch.content[snipStart..<snipEnd]).replacingOccurrences(of: "\n", with: " ")
                            out.append(SearchHit(chapterIndex: ch.index, chapterTitle: ch.title, charOffset: charOff, snippet: snippet))
                            searchStart = range.upperBound
                        }
                        if out.count >= 80 { break }
                    }
                    return out
                }.value
                if !Task.isCancelled {
                    hits = found
                }
            }
        }
        .preferredColorScheme(resolvedTheme == .NIGHT ? .dark : .light)
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}
