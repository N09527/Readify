import SwiftUI
import UIKit

@MainActor
final class SourceBrowseViewModel: ObservableObject {
    enum Mode: Equatable {
        case popular
        case latest
        case search
    }

    let source: ExtensionSource
    @Published var mode: Mode = .popular
    @Published var query: String = ""
    @Published private(set) var works: [SourceManga] = []
    @Published private(set) var loading = false
    @Published private(set) var hasNextPage = false
    @Published var errorMessage: String?
    @Published var paginationErrorMessage: String?
    @Published var challengeUrl: URL?
    @Published var filters: [SourceFilter]?

    private var defaultFiltersSnapshot: [SourceFilter]?
    private var currentPage = 0
    private var generation = 0

    init(source: ExtensionSource) {
        self.source = source
    }

    var hasModifiedFilters: Bool {
        guard let filters, let defaults = defaultFiltersSnapshot else { return false }
        return filters != defaults
    }

    func reloadFromFirstPage() async {
        generation += 1
        works = []
        currentPage = 0
        hasNextPage = true
        errorMessage = nil
        paginationErrorMessage = nil
        challengeUrl = nil
        await loadNextPage()
    }

    func loadNextPage() async {
        guard !loading, hasNextPage else { return }
        loading = true
        paginationErrorMessage = nil
        let token = generation
        let next = currentPage + 1
        do {
            try await ExtensionRuntime.shared.start()
            let client = ExtensionRuntime.shared.client
            let page: MangasPage
            switch mode {
            case .popular:
                page = try await client.popular(source.id, page: next)
            case .latest:
                page = try await client.latest(source.id, page: next)
            case .search:
                page = try await client.search(
                    source.id,
                    page: next,
                    query: query.trimmingCharacters(in: .whitespacesAndNewlines),
                    filters: filters
                )
            }
            guard token == generation else { return }
            let known = Set(works.map(\.url))
            let newlyAdded = page.mangas.filter { !known.contains($0.url) }
            works += newlyAdded
            currentPage = next
            hasNextPage = page.hasNextPage && !page.mangas.isEmpty && (!newlyAdded.isEmpty || next == 1)
            errorMessage = nil
            paginationErrorMessage = nil
            challengeUrl = nil
        } catch let err {
            guard token == generation else { return }
            if let hostErr = err as? HostError {
                if let errUrl = hostErr.url, let parsed = URL(string: errUrl),
                   (hostErr.code == "CLOUDFLARE" || hostErr.httpStatus == 403 || hostErr.httpStatus == 503) {
                    challengeUrl = parsed
                } else if let rawBase = source.baseUrl, let parsed = URL(string: rawBase),
                          hostErr.code == "CLOUDFLARE" {
                    challengeUrl = parsed
                }
            }
            let described = ExtensionsModel.describe(err)
            if works.isEmpty {
                errorMessage = described
                hasNextPage = false
            } else {
                paginationErrorMessage = described
            }
        }
        if token == generation {
            loading = false
        }
    }

    func ensureFiltersLoaded() async {
        guard filters == nil else { return }
        do {
            try await ExtensionRuntime.shared.start()
            let loaded = try await ExtensionRuntime.shared.client.filters(source.id)
            filters = loaded
            defaultFiltersSnapshot = loaded
        } catch let err {
            errorMessage = ExtensionsModel.describe(err)
        }
    }

    func resetFilters() async {
        filters = nil
        defaultFiltersSnapshot = nil
        await ensureFiltersLoaded()
    }
}

struct SourceBrowseScreen: View {
    let source: ExtensionSource
    let eInkMode: Bool
    let coverSize: ShelfCoverSize
    let onCoverSizeChange: (ShelfCoverSize) -> Void
    let onOpenWork: (OnlineWorkRecord) -> Void
    let onBack: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @StateObject private var viewModel: SourceBrowseViewModel
    @State private var showFilterSheet = false
    @State private var showPreferencesSheet = false
    @State private var browserTarget: SourceWebBrowserTarget?
    @State private var shelfKeys: Set<String> = []

    @State private var zoomToastText: String?
    @State private var zoomToastTask: Task<Void, Never>?

    init(
        source: ExtensionSource,
        eInkMode: Bool,
        coverSize: ShelfCoverSize,
        onCoverSizeChange: @escaping (ShelfCoverSize) -> Void,
        onOpenWork: @escaping (OnlineWorkRecord) -> Void,
        onBack: @escaping () -> Void
    ) {
        self.source = source
        self.eInkMode = eInkMode
        self.coverSize = coverSize
        self.onCoverSizeChange = onCoverSizeChange
        self.onOpenWork = onOpenWork
        self.onBack = onBack
        _viewModel = StateObject(wrappedValue: SourceBrowseViewModel(source: source))
    }

    private var palette: ReadifyPalette {
        ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
    }

    private var titleFont: Font {
        switch coverSize {
        case .COMPACT: return .caption.weight(.semibold)
        case .STANDARD, .MEDIUM: return .footnote.weight(.semibold)
        case .LARGE, .EXTRA_LARGE: return .subheadline.weight(.semibold)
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

    var body: some View {
        let p = palette
        ZStack {
            p.background.ignoresSafeArea()

            VStack(spacing: 8) {
                topBar

                unifiedBrowseControlBar

                if viewModel.loading && viewModel.works.isEmpty {
                    Spacer()
                    VStack(spacing: 12) {
                        if eInkMode {
                            Image(systemName: "books.vertical")
                                .font(.title2.weight(.semibold))
                                .foregroundStyle(Color.black)
                        } else {
                            ProgressView()
                                .tint(p.controlTint)
                        }
                        Text("正在載入作品清單…")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(p.textSecondary)
                    }
                    Spacer()
                } else if let err = viewModel.errorMessage, viewModel.works.isEmpty {
                    Spacer()
                    ReadifyEmptyStateView(
                        systemImage: "exclamationmark.triangle",
                        title: "無法載入來源內容",
                        subtitle: err,
                        eInkMode: eInkMode,
                        palette: p
                    ) {
                        HStack(spacing: 12) {
                            Button("重試") {
                                Task { await viewModel.reloadFromFirstPage() }
                            }
                            .buttonStyle(.bordered)

                            let fallbackURL = viewModel.challengeUrl ?? source.baseUrl.flatMap(URL.init(string:))
                            if let fallbackURL, fallbackURL.scheme?.hasPrefix("http") == true {
                                Button {
                                    browserTarget = SourceWebBrowserTarget(title: source.name, url: fallbackURL)
                                } label: {
                                    Label("開啟網站瀏覽器", systemImage: "safari")
                                        .foregroundStyle(p.onControlTint)
                                }
                                .buttonStyle(.borderedProminent)
                                .tint(p.controlTint)
                            }
                        }
                    }
                    Spacer()
                } else if !viewModel.loading && viewModel.works.isEmpty {
                    Spacer()
                    ReadifyEmptyStateView(
                        systemImage: "magnifyingglass",
                        title: "找不到符合條件的作品",
                        subtitle: viewModel.mode == .search ? "請調整搜尋關鍵字或篩選條件後再試一次" : "此分類目前沒有作品",
                        eInkMode: eInkMode,
                        palette: p
                    ) {
                        if viewModel.hasModifiedFilters {
                            Button("重設篩選條件") {
                                Task {
                                    await viewModel.resetFilters()
                                    await viewModel.reloadFromFirstPage()
                                }
                            }
                            .buttonStyle(.bordered)
                        }
                    }
                    Spacer()
                } else {
                    ZStack(alignment: .top) {
                        ScrollView {
                            LazyVGrid(
                                columns: [GridItem(.adaptive(minimum: coverSize.minWidth), spacing: coverSize.gridSpacing)],
                                spacing: coverSize.gridSpacing + 4
                            ) {
                                ForEach(Array(viewModel.works.enumerated()), id: \.element.url) { index, manga in
                                    let wKey = OnlineKeys.workKey(source.id, manga.url)
                                    let inShelf = shelfKeys.contains(wKey)
                                    Button {
                                        let existing = OnlineLibraryStore.shared.getWork(wKey)
                                        let record = (existing ?? OnlineWorkRecord(
                                            sourceId: source.id,
                                            sourceName: source.name,
                                            workUrl: manga.url,
                                            title: manga.title
                                        )).mergedWithSourceManga(manga)
                                        onOpenWork(record)
                                    } label: {
                                        VStack(alignment: .leading, spacing: 6) {
                                            ZStack(alignment: .topLeading) {
                                                SourceCoverView(
                                                    sourceId: source.id,
                                                    url: manga.thumbnailUrl,
                                                    eInkMode: eInkMode,
                                                    cornerRadius: coverSize.cornerRadius,
                                                    showSpineCrease: true
                                                )
                                                .shadow(color: eInkMode ? .clear : .black.opacity(0.09), radius: 5, y: 2)

                                                if inShelf {
                                                    Text("已在書架")
                                                        .font(.system(size: 10, weight: .bold))
                                                        .foregroundStyle(p.onControlTint)
                                                        .padding(.horizontal, 6)
                                                        .padding(.vertical, 2.5)
                                                        .background(p.controlTint.opacity(eInkMode || reduceTransparency ? 1.0 : 0.94))
                                                        .clipShape(RoundedRectangle(cornerRadius: 5))
                                                        .overlay(
                                                            RoundedRectangle(cornerRadius: 5)
                                                                .strokeBorder(eInkMode ? Color.white : Color.clear, lineWidth: 0.8)
                                                        )
                                                        .padding(5)
                                                }
                                            }
                                            Text(verbatim: manga.title)
                                                .font(titleFont)
                                                .foregroundStyle(p.textPrimary)
                                                .lineLimit(2)
                                                .multilineTextAlignment(.leading)
                                        }
                                    }
                                    .buttonStyle(.plain)
                                    .onAppear {
                                        let threshold = max(0, viewModel.works.count - 6)
                                        if index >= threshold,
                                           viewModel.hasNextPage,
                                           !viewModel.loading,
                                           viewModel.paginationErrorMessage == nil {
                                            Task { await viewModel.loadNextPage() }
                                        }
                                    }
                                }
                            }
                            .padding(.horizontal, 16)
                            .padding(.top, 4)
                            .padding(.bottom, 12)

                            paginationFooter(palette: p)
                        }
                        .scrollDismissesKeyboard(.interactively)
                        .background(
                            BookshelfPinchDetector(
                                isEnabled: !showFilterSheet && !showPreferencesSheet && browserTarget == nil,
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
        }
        .task {
            refreshShelfKeys()
            if viewModel.works.isEmpty && viewModel.errorMessage == nil {
                await viewModel.reloadFromFirstPage()
            }
        }
        .onAppear {
            refreshShelfKeys()
        }
        .sheet(isPresented: $showFilterSheet) {
            SourceFiltersSheet(viewModel: viewModel, eInkMode: eInkMode) {
                showFilterSheet = false
                viewModel.mode = .search
                Task { await viewModel.reloadFromFirstPage() }
            }
        }
        .sheet(isPresented: $showPreferencesSheet) {
            SourcePreferencesSheet(source: source, eInkMode: eInkMode) { changed in
                if changed {
                    Task { await viewModel.reloadFromFirstPage() }
                }
            }
        }
        .sheet(item: $browserTarget) { target in
            SourceWebBrowserSheet(target: target) {
                Task { await viewModel.reloadFromFirstPage() }
            }
        }
    }

    // MARK: - Top Bar & Unified Mode + Search + Filter Bar

    private var topBar: some View {
        let p = palette
        return HStack(spacing: 8) {
            HeaderIconButton(
                systemImage: "chevron.left",
                accessibilityTitle: "返回擴充中心",
                eInkMode: eInkMode,
                palette: p,
                size: 40,
                action: onBack
            )

            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: source.name)
                    .font(.headline.weight(.bold))
                    .foregroundStyle(p.textPrimary)
                    .lineLimit(1)
                Text(verbatim: "\(source.lang.uppercased()) · 書封：\(coverSize.label)")
                    .font(.caption)
                    .foregroundStyle(p.textSecondary)
                    .lineLimit(1)
            }

            Spacer(minLength: 4)

            Menu {
                Section("書封大小（亦支援雙指縮放）") {
                    ForEach(ShelfCoverSize.allCases) { sizeOpt in
                        let labelText = sizeOpt == .STANDARD ? "\(sizeOpt.label)（預設）" : sizeOpt.label
                        Button {
                            applyCoverSize(sizeOpt, withHaptic: true)
                        } label: {
                            if coverSize == sizeOpt {
                                Label(labelText, systemImage: "checkmark")
                            } else {
                                Text(labelText)
                            }
                        }
                    }
                }
            } label: {
                Image(systemName: "square.grid.2x2")
                    .font(.system(size: 16.5, weight: .medium))
                    .foregroundStyle(p.textPrimary)
                    .frame(width: 40, height: 40)
                    .background(p.surfaceContainer)
                    .clipShape(Circle())
                    .overlay(Circle().strokeBorder(p.border, lineWidth: p.isEInk ? 1.25 : 0.8))
            }
            .accessibilityLabel("調整書封尺寸")

            HeaderIconButton(
                systemImage: "line.3.horizontal.decrease",
                accessibilityTitle: "搜尋篩選條件",
                isActive: viewModel.hasModifiedFilters,
                showBadgeDot: viewModel.hasModifiedFilters,
                eInkMode: eInkMode,
                palette: p,
                size: 40
            ) {
                showFilterSheet = true
            }

            if let base = source.baseUrl, let webURL = URL(string: base), base.hasPrefix("http") {
                HeaderIconButton(
                    systemImage: "safari",
                    accessibilityTitle: "開啟網站瀏覽器",
                    eInkMode: eInkMode,
                    palette: p,
                    size: 40
                ) {
                    browserTarget = SourceWebBrowserTarget(title: source.name, url: webURL)
                }
            }

            if source.isConfigurable {
                HeaderIconButton(
                    systemImage: "gearshape",
                    accessibilityTitle: "來源偏好設定",
                    eInkMode: eInkMode,
                    palette: p,
                    size: 40
                ) {
                    showPreferencesSheet = true
                }
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
    }

    private var unifiedBrowseControlBar: some View {
        let p = palette
        return VStack(spacing: 8) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    SelectableChip(
                        label: "熱門排行",
                        systemImage: "flame",
                        selected: viewModel.mode == .popular,
                        eInkMode: eInkMode,
                        palette: p
                    ) {
                        viewModel.mode = .popular
                        Task { await viewModel.reloadFromFirstPage() }
                    }

                    if source.supportsLatest {
                        SelectableChip(
                            label: "最新更新",
                            systemImage: "clock",
                            selected: viewModel.mode == .latest,
                            eInkMode: eInkMode,
                            palette: p
                        ) {
                            viewModel.mode = .latest
                            Task { await viewModel.reloadFromFirstPage() }
                        }
                    }

                    SelectableChip(
                        label: "關鍵字搜尋",
                        systemImage: "magnifyingglass",
                        selected: viewModel.mode == .search,
                        eInkMode: eInkMode,
                        palette: p
                    ) {
                        viewModel.mode = .search
                    }

                    SelectableChip(
                        label: viewModel.hasModifiedFilters ? "篩選中" : "進階篩選",
                        systemImage: "slider.horizontal.3",
                        selected: viewModel.hasModifiedFilters,
                        eInkMode: eInkMode,
                        palette: p
                    ) {
                        showFilterSheet = true
                    }
                }
                .padding(.horizontal, 16)
            }

            if viewModel.mode == .search {
                HStack(spacing: 8) {
                    HStack(spacing: 8) {
                        Image(systemName: "magnifyingglass")
                            .foregroundStyle(p.textSecondary)
                        TextField("輸入作品名稱或作者關鍵字…", text: $viewModel.query)
                            .textFieldStyle(.plain)
                            .foregroundStyle(p.textPrimary)
                            .submitLabel(.search)
                            .onSubmit {
                                Task { await viewModel.reloadFromFirstPage() }
                            }
                        if !viewModel.query.isEmpty {
                            Button {
                                viewModel.query = ""
                            } label: {
                                Image(systemName: "xmark.circle.fill")
                                    .foregroundStyle(p.textSecondary)
                                    .frame(width: 28, height: 28)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .background(p.surface)
                    .clipShape(Capsule())
                    .overlay(Capsule().strokeBorder(p.border, lineWidth: p.borderWidth))

                    Button {
                        Task { await viewModel.reloadFromFirstPage() }
                    } label: {
                        Text("搜尋")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(p.onControlTint)
                            .padding(.horizontal, 16)
                            .frame(height: 38)
                            .background(p.controlTint)
                            .clipShape(Capsule())
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 16)
            }
        }
    }

    @ViewBuilder
    private func paginationFooter(palette p: ReadifyPalette) -> some View {
        if viewModel.loading {
            HStack(spacing: 8) {
                if !eInkMode {
                    ProgressView().tint(p.controlTint)
                }
                Text("正在載入更多作品…")
                    .font(.footnote.weight(.medium))
                    .foregroundStyle(p.textSecondary)
            }
            .padding(.vertical, 10)
            .padding(.horizontal, 16)
            .background(p.surfaceContainer)
            .clipShape(Capsule())
            .overlay(Capsule().strokeBorder(p.border, lineWidth: p.borderWidth))
            .padding(.bottom, 24)
        } else if let pageErr = viewModel.paginationErrorMessage {
            VStack(spacing: 8) {
                Text(pageErr)
                    .font(.caption)
                    .foregroundStyle(p.danger)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 20)
                HStack(spacing: 10) {
                    Button("重試載入下一頁") {
                        Task { await viewModel.loadNextPage() }
                    }
                    .buttonStyle(.bordered)

                    let fallbackURL = viewModel.challengeUrl ?? source.baseUrl.flatMap(URL.init(string:))
                    if let fallbackURL, fallbackURL.scheme?.hasPrefix("http") == true {
                        Button("開啟網站瀏覽器") {
                            browserTarget = SourceWebBrowserTarget(title: source.name, url: fallbackURL)
                        }
                        .foregroundStyle(p.onControlTint)
                        .buttonStyle(.borderedProminent)
                        .tint(p.controlTint)
                    }
                }
            }
            .padding(.bottom, 24)
        } else if viewModel.hasNextPage {
            Button {
                Task { await viewModel.loadNextPage() }
            } label: {
                Text("載入下一頁")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(p.textPrimary)
                    .padding(.horizontal, 18)
                    .frame(height: 36)
                    .background(p.surfaceContainer)
                    .clipShape(Capsule())
                    .overlay(Capsule().strokeBorder(p.border, lineWidth: p.borderWidth))
            }
            .buttonStyle(.plain)
            .padding(.bottom, 24)
            .onAppear {
                if !viewModel.loading && viewModel.paginationErrorMessage == nil {
                    Task { await viewModel.loadNextPage() }
                }
            }
        }
    }

    private func refreshShelfKeys() {
        shelfKeys = Set(OnlineLibraryStore.shared.getAllWorks().filter(\.inShelf).map(\.workKey))
    }
}

private struct SourceFiltersSheet: View {
    @ObservedObject var viewModel: SourceBrowseViewModel
    let eInkMode: Bool
    let onApply: () -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let p = ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
        NavigationStack {
            Group {
                if let filters = viewModel.filters {
                    if filters.isEmpty {
                        ReadifyEmptyStateView(
                            systemImage: "line.3.horizontal.decrease.circle",
                            title: "沒有進階篩選條件",
                            subtitle: "此擴充來源僅支援關鍵字搜尋",
                            eInkMode: eInkMode,
                            palette: p
                        )
                    } else {
                        Form {
                            ForEach(Array(filters.enumerated()), id: \.offset) { index, _ in
                                SourceFilterRowView(
                                    filter: Binding(
                                        get: { viewModel.filters?[index] ?? filters[index] },
                                        set: { viewModel.filters?[index] = $0 }
                                    ),
                                    palette: p
                                )
                            }
                        }
                        .scrollContentBackground(.hidden)
                    }
                } else {
                    VStack(spacing: 10) {
                        if !eInkMode { ProgressView() }
                        Text("正在載入篩選條件…")
                            .font(.subheadline)
                            .foregroundStyle(p.textSecondary)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            }
            .background(p.background.ignoresSafeArea())
            .navigationTitle("搜尋篩選條件")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) {
                    Button("重設") {
                        Task { await viewModel.resetFilters() }
                    }
                }
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button("套用搜尋", action: onApply)
                        .fontWeight(.semibold)
                }
            }
            .task { await viewModel.ensureFiltersLoaded() }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}

private struct SourceFilterRowView: View {
    @Binding var filter: SourceFilter
    let palette: ReadifyPalette

    var body: some View {
        switch filter {
        case let .header(name):
            if !name.isEmpty {
                Text(verbatim: name)
                    .font(.headline)
                    .foregroundStyle(palette.textPrimary)
            }
        case .separator:
            Divider().overlay(palette.border)
        case let .select(name, values, state):
            Picker(
                selection: Binding(
                    get: { state },
                    set: { filter = .select(name: name, values: values, state: $0) }
                )
            ) {
                ForEach(Array(values.enumerated()), id: \.offset) { idx, val in
                    Text(verbatim: val).tag(idx)
                }
            } label: {
                Text(verbatim: name)
            }
        case let .text(name, state):
            TextField(
                name,
                text: Binding(
                    get: { state },
                    set: { filter = .text(name: name, state: $0) }
                )
            )
        case let .checkbox(name, state):
            Toggle(
                isOn: Binding(
                    get: { state },
                    set: { filter = .checkbox(name: name, state: $0) }
                )
            ) {
                Text(verbatim: name)
            }
            .tint(palette.controlTint)
        case let .tristate(name, state):
            Button {
                filter = .tristate(name: name, state: (state + 1) % 3)
            } label: {
                HStack {
                    Text(verbatim: name).foregroundStyle(palette.textPrimary)
                    Spacer()
                    Image(systemName: state == 1 ? "checkmark.square.fill" : state == 2 ? "xmark.square.fill" : "square")
                        .foregroundStyle(state == 2 ? palette.danger : palette.primary)
                }
            }
        case let .group(name, members):
            DisclosureGroup {
                ForEach(Array(members.enumerated()), id: \.offset) { idx, _ in
                    SourceFilterRowView(
                        filter: Binding(
                            get: {
                                if case let .group(_, current) = filter, idx < current.count {
                                    return current[idx]
                                }
                                return members[idx]
                            },
                            set: { updated in
                                if case let .group(gName, current) = filter, idx < current.count {
                                    var next = current
                                    next[idx] = updated
                                    filter = .group(name: gName, state: next)
                                }
                            }
                        ),
                        palette: palette
                    )
                }
            } label: {
                Text(verbatim: name)
            }
        case let .sort(name, values, state):
            Picker(
                selection: Binding(
                    get: { state?.index ?? -1 },
                    set: { idx in
                        filter = .sort(
                            name: name,
                            values: values,
                            state: idx >= 0 ? .init(index: idx, ascending: state?.ascending ?? false) : nil
                        )
                    }
                )
            ) {
                Text("預設").tag(-1)
                ForEach(Array(values.enumerated()), id: \.offset) { idx, val in
                    Text(verbatim: val).tag(idx)
                }
            } label: {
                Text(verbatim: name)
            }
            if let state {
                Toggle(
                    "升序排列",
                    isOn: Binding(
                        get: { state.ascending },
                        set: { filter = .sort(name: name, values: values, state: .init(index: state.index, ascending: $0)) }
                    )
                )
                .tint(palette.controlTint)
            }
        case .unknown:
            EmptyView()
        }
    }
}
