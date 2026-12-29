import SwiftUI
import UIKit

struct VisualReaderScreen: View {
    let book: BookItem
    let repository: AppRepository
    let settings: ReaderSettings
    let onSettingsChange: (ReaderSettings) -> Void
    let onSwitchToPdfReflow: (() -> Void)?
    let onMenuVisibilityChange: (Bool) -> Void
    let onExitReader: () -> Void

    @Environment(\.colorScheme) private var systemColorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @StateObject private var turnController = ReaderTurnController()

    @State private var source: VisualBookSource?
    @State private var isLoading = true
    @State private var totalPages: Int = 0
    @State private var currentPageIndex: Int = 0

    @State private var viewportW: CGFloat = 0
    @State private var viewportH: CGFloat = 0
    @State private var isDualPage = false
    @State private var lastViewportLandscape: Bool? = nil

    @State private var imageCache: [Int: UIImage] = [:]
    @State private var cacheEpoch: Int = 0

    @State private var showMenu = false
    @State private var showSettingsSheet = false
    @State private var showTapZoneSheet = false
    @State private var isSpreadOffsetPlusOne = false
    @State private var toastMessage: String?
    @State private var hasExited = false

    private var isPdf: Bool { book.format == .PDF }
    private var isRtlFlow: Bool { isPdf ? false : settings.comicRtl }
    private var useDarkCanvas: Bool {
        settings.isEffectiveDarkTheme(systemDark: systemColorScheme == .dark)
    }

    private var hudPalette: ReadifyPalette {
        ReadifyTheme.visualStudioPalette(eInkMode: settings.eInkMode)
    }

    private var progressPercent: Int {
        guard totalPages > 0 else { return 0 }
        let spreadEnd = ComicSpreadMath.spreadIndices(
            startIdx: currentPageIndex,
            totalPages: totalPages,
            isDualPage: isDualPage,
            offsetPlusOne: isSpreadOffsetPlusOne
        ).map { ($0.1 ?? $0.0) + 1 } ?? (currentPageIndex + 1)
        let reached = min(totalPages, max(1, spreadEnd))
        if reached >= totalPages { return 100 }
        return min(99, max(1, Int((Float(reached) / Float(totalPages) * 100.0).rounded())))
    }

    private var prefetchKey: String {
        "\(source != nil)|\(currentPageIndex)|\(isDualPage)|\(isSpreadOffsetPlusOne)|\(Int(viewportW))x\(Int(viewportH))|\(cacheEpoch)"
    }

    private var motion: ReadifyMotion {
        ReadifyMotion(eInkMode: settings.eInkMode, reduceMotion: reduceMotion)
    }

    private func setMenuVisible(_ visible: Bool) {
        motion.perform(.easeOut(duration: 0.16)) {
            showMenu = visible
        }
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

    private var canvasBgColor: Color {
        if settings.eInkMode { return .white }
        if isPdf && settings.pdfNightInvert { return Color(uiColor: UIColor(hex: 0x111415)) }
        return Color(uiColor: UIColor(hex: useDarkCanvas ? 0x111415 : 0xF3F0EA))
    }

    private var canvasFgColor: Color {
        if settings.eInkMode { return .black }
        return useDarkCanvas ? Color(uiColor: UIColor(hex: 0xE3E6E5)) : Color(uiColor: UIColor(hex: 0x1B1F1E))
    }

    var body: some View {
        ZStack {
            VisualPageCanvasRepresentable(
                settings: settings,
                rtlFlow: isRtlFlow,
                invertPdfColors: isPdf && settings.pdfNightInvert,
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
                        showToast("已經是最後一頁了")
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
                onToggleMenu: {
                    setMenuVisible(!showMenu)
                },
                onDismissMenu: {
                    setSettingsSheetVisible(false)
                    setMenuVisible(false)
                },
                onBoundaryReached: { isEnd in
                    if isEnd {
                        showToast("已經是最後一頁了")
                    } else if isRtlFlow {
                        showToast("已經是第一頁（漫畫右翻左模式：向右滑＝下一頁）")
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

            VolumePageTurnBridge(
                enabled: settings.volumeKeyPageTurn,
                onVolumeNext: { turnController.triggerNext?() },
                onVolumePrev: { turnController.triggerPrev?() }
            )
            .frame(width: 1, height: 1)
            .allowsHitTesting(false)

            if isLoading {
                ZStack {
                    canvasBgColor.ignoresSafeArea()
                    VStack(spacing: 12) {
                        if !motion.isOn {
                            Image(systemName: "photo.on.rectangle")
                                .font(.title2.weight(.semibold))
                                .foregroundStyle(settings.eInkMode ? Color.black : canvasFgColor)
                        } else {
                            ProgressView()
                                .tint(canvasFgColor)
                        }
                        Text(book.format == .CBR ? "正在解壓漫畫檔…" : "正在開啟頁面…")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(canvasFgColor)
                    }
                }
            } else if totalPages == 0 {
                ZStack {
                    canvasBgColor.ignoresSafeArea()
                    ReadifyEmptyStateView(
                        systemImage: "exclamationmark.triangle",
                        title: "找不到可顯示的圖片或頁面",
                        subtitle: "請確認此檔案是否損毀或改用其他模式開啟",
                        eInkMode: settings.eInkMode
                    ) {
                        Button("返回書架", action: exitReaderSafely)
                            .foregroundStyle(hudPalette.onControlTint)
                            .buttonStyle(.borderedProminent)
                            .tint(hudPalette.controlTint)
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
                                        turnController.performOutsidePanelTap?(value.location, geo.size)
                                    }
                            )

                        VisualSettingsSheet(
                            isPdf: isPdf,
                            settings: settings,
                            onSettingsChange: onSettingsChange,
                            onSwitchToPdfReflow: onSwitchToPdfReflow.map { cb in
                                {
                                    setSettingsSheetVisible(false)
                                    setMenuVisible(false)
                                    cb()
                                }
                            },
                            isVerticalScrollMode: nil,
                            onToggleVerticalScrollMode: nil,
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
        .background(canvasBgColor.ignoresSafeArea())
        .preferredColorScheme(settings.preferredSwiftUIColorScheme)
        .onAppear {
            onMenuVisibilityChange(showMenu)
            openVisualSource()
        }
        .onDisappear {
            source?.close()
            imageCache.removeAll()
        }
        .onChange(of: showMenu) { vis in
            onMenuVisibilityChange(vis)
        }
        .onChange(of: settings.pdfAutoCrop) { _ in
            if isPdf {
                imageCache.removeAll()
                cacheEpoch += 1
            }
        }
        .onChange(of: isDualPage) { _ in
            persistVisualProgress()
        }
        .onChange(of: currentPageIndex) { _ in
            persistVisualProgress()
        }
        .task(id: prefetchKey) {
            await prefetchNeededPages()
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

    private var menuOverlay: some View {
        let p = hudPalette
        let barBg: Color = settings.eInkMode ? Color.white : p.surface.opacity(0.95)
        let spreadText: String = {
            if let second = ComicSpreadMath.spreadIndices(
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
                        Text(book.title)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(p.textPrimary)
                            .lineLimit(1)
                        Text("\(book.format.label) · 第 \(spreadText) / \(totalPages) 頁 · \(progressPercent)%")
                            .font(.caption2)
                            .foregroundStyle(p.textSecondary)
                            .lineLimit(1)
                    }

                    Spacer(minLength: 4)

                    if let onSwitchToPdfReflow {
                        Button {
                            setMenuVisible(false)
                            onSwitchToPdfReflow()
                        } label: {
                            Label("文字重排", systemImage: "doc.plaintext")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(p.onControlTint)
                                .padding(.horizontal, 10)
                                .frame(height: 34)
                                .background(p.controlTint)
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 10)

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        if isPdf {
                            SelectableChip(
                                label: settings.pdfAutoCrop ? "自動裁邊：開" : "自動裁邊",
                                systemImage: "crop",
                                selected: settings.pdfAutoCrop,
                                eInkMode: settings.eInkMode,
                                palette: p
                            ) {
                                var copy = settings
                                copy.pdfAutoCrop.toggle()
                                onSettingsChange(copy)
                            }

                            SelectableChip(
                                label: "夜間反白",
                                systemImage: "circle.lefthalf.filled",
                                selected: settings.pdfNightInvert,
                                eInkMode: settings.eInkMode,
                                palette: p
                            ) {
                                var copy = settings
                                copy.pdfNightInvert.toggle()
                                onSettingsChange(copy)
                            }
                        } else {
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
        VStack(spacing: 8) {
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
                if isRtlFlow {
                    HStack {
                        Spacer()
                        Text("右翻左")
                            .font(.caption2)
                            .foregroundStyle(p.textSecondary)
                    }
                }
            }
            .padding(.horizontal, 16)

            if totalPages > 1 {
                HStack(spacing: 10) {
                    Text(isRtlFlow ? "\(totalPages)" : "\(currentPageIndex + 1)")
                        .font(.caption.monospacedDigit().weight(.medium))
                        .foregroundStyle(p.textSecondary)
                        .frame(minWidth: 28)

                    Slider(
                        value: Binding(
                            get: { Double(min(max(0, currentPageIndex), max(1, totalPages - 1))) },
                            set: { v in
                                let raw = min(max(0, Int(v.rounded())), max(0, totalPages - 1))
                                currentPageIndex = ComicSpreadMath.alignIndex(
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
                    .environment(\.layoutDirection, isRtlFlow ? .rightToLeft : .leftToRight)

                    Text(isRtlFlow ? "\(currentPageIndex + 1)" : "\(totalPages)")
                        .font(.caption.monospacedDigit().weight(.medium))
                        .foregroundStyle(p.textSecondary)
                        .frame(minWidth: 28)
                }
                .padding(.horizontal, 14)
            }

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

    // MARK: - Source Loading & Prefetching

    private func openVisualSource() {
        isLoading = true
        let resolvedURL = repository.resolveBookFileURL(book)
        Task {
            let opened = await VisualBookSourceFactory.open(book: book, resolvedFileURL: resolvedURL)
            await MainActor.run {
                self.source = opened
                self.totalPages = opened.pageCount
                let startIdx = min(max(0, book.lastPageIndex), max(0, opened.pageCount - 1))
                self.isSpreadOffsetPlusOne = (startIdx % 2 == 1)
                self.currentPageIndex = startIdx
                self.isLoading = false
                self.persistVisualProgress()
            }
        }
    }

    private func prefetchNeededPages() async {
        guard let src = source, totalPages > 0, viewportW > 10, viewportH > 10 else { return }
        let scale = UIScreen.main.scale
        let pixelW = Int(viewportW * scale)
        let pixelH = Int(viewportH * scale)

        let targetMaxDim = isDualPage
            ? min(2000, max(800, max(pixelW / 2, pixelH)))
            : min(2200, max(900, max(pixelW, pixelH)))

        var candidates: [Int] = [currentPageIndex]
        if isDualPage { candidates.append(currentPageIndex + 1) }
        if let nxt = ComicSpreadMath.nextStartIndex(currentIdx: currentPageIndex, totalPages: totalPages, isDualPage: isDualPage, offsetPlusOne: isSpreadOffsetPlusOne) {
            candidates.append(nxt)
            if isDualPage { candidates.append(nxt + 1) }
        }
        if let prv = ComicSpreadMath.prevStartIndex(currentIdx: currentPageIndex, totalPages: totalPages, isDualPage: isDualPage, offsetPlusOne: isSpreadOffsetPlusOne) {
            candidates.append(prv)
            if isDualPage { candidates.append(prv + 1) }
        }

        var neededIndices: [Int] = []
        var seen = Set<Int>()
        for idx in candidates where idx >= 0 && idx < totalPages {
            if seen.insert(idx).inserted {
                neededIndices.append(idx)
            }
        }

        let autoCrop = isPdf && settings.pdfAutoCrop
        for idx in neededIndices {
            if Task.isCancelled { return }
            if imageCache[idx] == nil {
                if let rendered = await src.renderPage(pageIndex: idx, targetMaxDim: targetMaxDim, autoCrop: autoCrop) {
                    if Task.isCancelled { return }
                    imageCache[idx] = rendered
                }
            }
        }

        let keepSet = Set(neededIndices)
        for key in Array(imageCache.keys) where !keepSet.contains(key) {
            imageCache.removeValue(forKey: key)
        }
    }

    private func exitReaderSafely() {
        guard !hasExited else { return }
        hasExited = true
        if !isLoading && totalPages > 0 {
            persistVisualProgress(synchronous: true)
        }
        onExitReader()
    }

    private func persistVisualProgress(synchronous: Bool = false) {
        guard totalPages > 0 else { return }
        let spreadEnd = ComicSpreadMath.spreadIndices(
            startIdx: currentPageIndex,
            totalPages: totalPages,
            isDualPage: isDualPage,
            offsetPlusOne: isSpreadOffsetPlusOne
        ).map { ($0.1 ?? $0.0) + 1 } ?? (currentPageIndex + 1)
        let reached = min(totalPages, max(1, spreadEnd))
        let fraction: Float = (reached >= totalPages)
            ? 1.0
            : min(1.0, max(0.0, Float(reached) / Float(totalPages)))
        let bookId = book.id
        let pg = currentPageIndex
        let repo = repository
        if synchronous {
            repo.updateVisualBookProgress(bookId: bookId, pageIndex: pg, progressFraction: fraction)
        } else {
            Task.detached(priority: .utility) {
                repo.updateVisualBookProgress(bookId: bookId, pageIndex: pg, progressFraction: fraction)
            }
        }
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

struct VisualSettingsSheet: View {
    let isPdf: Bool
    let settings: ReaderSettings
    let onSettingsChange: (ReaderSettings) -> Void
    let onSwitchToPdfReflow: (() -> Void)?
    let isVerticalScrollMode: Bool?
    let onToggleVerticalScrollMode: ((Bool) -> Void)?
    var onClose: (() -> Void)? = nil

    @State var layers = ReaderSettingsLayersState()
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    private var palette: ReadifyPalette {
        ReadifyTheme.palette(eInkMode: settings.eInkMode, colorScheme: colorScheme)
    }

    var body: some View {
        let p = palette
        NavigationStack {
            ReaderSettingsLayers(state: $layers, palette: p) {
                Form {
                    Section {
                        panelItems(in: .quick, palette: p)
                    }
                    .id(ReaderSettingsAnchor.quickLayer)

                    if layers.isExpanded {
                        Section(isPdf ? "PDF 專屬設定" : "漫畫專屬設定") {
                            panelItems(in: .bookType, palette: p)
                        }
                        .id(ReaderSettingsAnchor.fullLayer)

                        Section("更多設定") {
                            panelItems(in: .general, palette: p)
                        }
                    }
                }
                .scrollContentBackground(.hidden)
                .scrollDismissesKeyboard(.interactively)
            }
            .background(p.background.ignoresSafeArea())
            .navigationTitle(isPdf ? "PDF 閱讀設定" : "漫畫閱讀設定")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") {
                        if let onClose { onClose() } else { dismiss() }
                    }
                    .fontWeight(.semibold)
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }

    private func binding<Value>(_ field: WritableKeyPath<ReaderSettings, Value>) -> Binding<Value> {
        Binding(
            get: { settings[keyPath: field] },
            set: { value in
                var copy = settings
                copy[keyPath: field] = value
                onSettingsChange(copy)
            }
        )
    }

    private func panelItems(in section: VisualPanelSection, palette p: ReadifyPalette) -> some View {
        let items = VisualPanelItem.visible(
            in: section,
            isPdf: isPdf,
            canReflow: onSwitchToPdfReflow != nil,
            canScroll: isVerticalScrollMode != nil && onToggleVerticalScrollMode != nil
        )
        return ForEach(items, id: \.self) { item in
            panelItem(item, palette: p)
        }
    }

    @ViewBuilder
    private func panelItem(_ item: VisualPanelItem, palette p: ReadifyPalette) -> some View {
        switch item {
        case .comicDirection:
            Toggle("日漫右翻左順序（右頁→左頁，向右滑下一頁）", isOn: binding(\.comicRtl))
                .tint(p.controlTint)
        case .pdfAutoCrop:
            Toggle("PDF 自動裁切白邊", isOn: binding(\.pdfAutoCrop))
                .tint(p.controlTint)
        case .pdfNightInvert:
            Toggle("PDF 夜間深色反白", isOn: binding(\.pdfNightInvert))
                .tint(p.controlTint)
        case .pdfReflow:
            if let onSwitchToPdfReflow {
                Button(action: onSwitchToPdfReflow) {
                    Label("切換至 PDF 文字重排模式（可調字體／直橫排）", systemImage: "doc.plaintext")
                }
            }
        case .dualPage:
            Picker("雙頁模式（旋轉橫向自動接續下一頁）", selection: binding(\.dualPageMode)) {
                ForEach(DualPageMode.allCases, id: \.rawValue) { mode in
                    Text(mode.label).tag(mode)
                }
            }
        case .appTheme:
            Picker("預設主題", selection: Binding(
                get: { settings.appThemeMode },
                set: { onSettingsChange(settings.applyingAppTheme($0, eInk: false)) }
            )) {
                ForEach(AppThemeMode.allCases) { mode in
                    Text(mode.label).tag(mode)
                }
            }
        case .presentationMode:
            if let isVerticalScrollMode, let onToggleVerticalScrollMode {
                Picker("閱讀呈現模式", selection: Binding(
                    get: { isVerticalScrollMode },
                    set: { onToggleVerticalScrollMode($0) }
                )) {
                    Text("分頁翻頁（雙頁／動畫）").tag(false)
                    Text("條漫上下捲動").tag(true)
                }
                .pickerStyle(.segmented)
            }
        case .pageTurnAnimation:
            Picker("翻頁動畫", selection: binding(\.pageTurnAnimation)) {
                ForEach(PageTurnAnimation.allCases, id: \.rawValue) { anim in
                    Text(anim.label).tag(anim)
                }
            }
        case .spineShadow:
            Toggle("雙頁中間仿真接縫陰影（書脊陰影）", isOn: binding(\.showSpineShadow))
                .tint(p.controlTint)
        case .volumeKeys:
            Toggle("音量鍵翻頁", isOn: binding(\.volumeKeyPageTurn))
                .tint(p.controlTint)
        case .eInkMode:
            Toggle("電子紙（E-Ink）模式（純黑白、關閉動畫）", isOn: Binding(
                get: { settings.eInkMode },
                set: { onSettingsChange(settings.togglingEInk($0)) }
            ))
            .tint(p.controlTint)
        }
    }
}
