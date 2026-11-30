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

    private var currentPage = 0
    private var generation = 0

    init(source: ExtensionSource) {
        self.source = source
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
            filters = try await ExtensionRuntime.shared.client.filters(source.id)
        } catch let err {
            errorMessage = ExtensionsModel.describe(err)
        }
    }

    func resetFilters() async {
        filters = nil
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

    private var bgColor: Color { eInkMode ? .white : Color(uiColor: .systemBackground) }
    private var fgColor: Color { eInkMode ? .black : .primary }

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

    var body: some View {
        ZStack {
            bgColor.ignoresSafeArea()

            VStack(spacing: 6) {
                topBar

                HStack(spacing: 8) {
                    SelectableChip(
                        label: "熱門",
                        selected: viewModel.mode == .popular,
                        eInkMode: eInkMode
                    ) {
                        viewModel.mode = .popular
                        Task { await viewModel.reloadFromFirstPage() }
                    }

                    if source.supportsLatest {
                        SelectableChip(
                            label: "最新更新",
                            selected: viewModel.mode == .latest,
                            eInkMode: eInkMode
                        ) {
                            viewModel.mode = .latest
                            Task { await viewModel.reloadFromFirstPage() }
                        }
                    }

                    SelectableChip(
                        label: "搜尋",
                        selected: viewModel.mode == .search,
                        eInkMode: eInkMode
                    ) {
                        viewModel.mode = .search
                    }
                    Spacer()
                }
                .padding(.horizontal, 14)

                if viewModel.mode == .search {
                    HStack(spacing: 8) {
                        TextField("輸入作品關鍵字…", text: $viewModel.query)
                            .textFieldStyle(.roundedBorder)
                            .submitLabel(.search)
                            .onSubmit {
                                Task { await viewModel.reloadFromFirstPage() }
                            }
                        Button("搜尋") {
                            Task { await viewModel.reloadFromFirstPage() }
                        }
                        .buttonStyle(.borderedProminent)
                    }
                    .padding(.horizontal, 14)
                }

                if viewModel.loading && viewModel.works.isEmpty {
                    Spacer()
                    ProgressView("正在載入作品清單…")
                    Spacer()
                } else if let err = viewModel.errorMessage, viewModel.works.isEmpty {
                    Spacer()
                    VStack(spacing: 12) {
                        Image(systemName: "exclamationmark.triangle")
                            .font(.largeTitle)
                            .foregroundStyle(.secondary)
                        Text(err)
                            .font(.callout)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 24)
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
                                }
                                .buttonStyle(.borderedProminent)
                            }
                        }
                    }
                    Spacer()
                } else {
                    ZStack(alignment: .top) {
                        ScrollView {
                            LazyVGrid(
                                columns: [GridItem(.adaptive(minimum: coverSize.minWidth), spacing: coverSize.gridSpacing)],
                                spacing: coverSize.gridSpacing + 2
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
                                        VStack(alignment: .leading, spacing: 4) {
                                            ZStack(alignment: .topLeading) {
                                                SourceCoverView(
                                                    sourceId: source.id,
                                                    url: manga.thumbnailUrl,
                                                    eInkMode: eInkMode
                                                )
                                                .clipShape(RoundedRectangle(cornerRadius: coverSize.cornerRadius))

                                                if inShelf {
                                                    Text("已在書架")
                                                        .font(.caption2.weight(.bold))
                                                        .foregroundStyle(.white)
                                                        .padding(.horizontal, 6)
                                                        .padding(.vertical, 2)
                                                        .background(Color.accentColor)
                                                        .clipShape(RoundedRectangle(cornerRadius: 6))
                                                        .padding(4)
                                                }
                                            }
                                            Text(verbatim: manga.title)
                                                .font(titleFont)
                                                .foregroundStyle(fgColor)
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
                            .padding(14)

                            if viewModel.loading {
                                HStack(spacing: 8) {
                                    ProgressView()
                                    Text("正在自動載入下一頁…")
                                        .font(.footnote)
                                        .foregroundStyle(.secondary)
                                }
                                .padding(.bottom, 22)
                            } else if let pageErr = viewModel.paginationErrorMessage {
                                VStack(spacing: 8) {
                                    Text(pageErr)
                                        .font(.caption)
                                        .foregroundStyle(.red)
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
                                            .buttonStyle(.borderedProminent)
                                        }
                                    }
                                }
                                .padding(.bottom, 22)
                            } else if viewModel.hasNextPage {
                                Button("載入下一頁") {
                                    Task { await viewModel.loadNextPage() }
                                }
                                .buttonStyle(.bordered)
                                .padding(.bottom, 22)
                                .onAppear {
                                    if !viewModel.loading && viewModel.paginationErrorMessage == nil {
                                        Task { await viewModel.loadNextPage() }
                                    }
                                }
                            }
                        }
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
                            ToastBannerView(message: toast)
                                .padding(.top, 10)
                                .transition(.opacity)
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
            SourceFiltersSheet(viewModel: viewModel) {
                showFilterSheet = false
                viewModel.mode = .search
                Task { await viewModel.reloadFromFirstPage() }
            }
        }
        .sheet(isPresented: $showPreferencesSheet) {
            SourcePreferencesSheet(source: source) { changed in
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

    private func refreshShelfKeys() {
        shelfKeys = Set(OnlineLibraryStore.shared.getAllWorks().filter(\.inShelf).map(\.workKey))
    }

    private var topBar: some View {
        HStack(spacing: 8) {
            Button(action: onBack) {
                Image(systemName: "chevron.left")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(fgColor)
                    .frame(width: 36, height: 36)
            }

            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: source.name)
                    .font(.headline.weight(.bold))
                    .foregroundStyle(fgColor)
                    .lineLimit(1)
                Text(verbatim: "\(source.lang.uppercased()) · 書封：\(coverSize.label)")
                    .font(.caption)
                    .foregroundStyle(fgColor.opacity(0.65))
                    .lineLimit(1)
            }

            Spacer()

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
                    .font(.system(size: 17))
                    .foregroundStyle(fgColor)
                    .frame(width: 34, height: 34)
            }

            Button {
                showFilterSheet = true
            } label: {
                Image(systemName: "line.3.horizontal.decrease.circle")
                    .font(.system(size: 17))
                    .foregroundStyle(fgColor)
                    .frame(width: 34, height: 34)
            }

            if let base = source.baseUrl, let webURL = URL(string: base), base.hasPrefix("http") {
                Button {
                    browserTarget = SourceWebBrowserTarget(title: source.name, url: webURL)
                } label: {
                    Image(systemName: "safari")
                        .font(.system(size: 17))
                        .foregroundStyle(fgColor)
                        .frame(width: 34, height: 34)
                }
            }

            if source.isConfigurable {
                Button {
                    showPreferencesSheet = true
                } label: {
                    Image(systemName: "gearshape")
                        .font(.system(size: 17))
                        .foregroundStyle(fgColor)
                        .frame(width: 34, height: 34)
                }
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
    }
}

private struct SourceFiltersSheet: View {
    @ObservedObject var viewModel: SourceBrowseViewModel
    let onApply: () -> Void
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Group {
                if let filters = viewModel.filters {
                    if filters.isEmpty {
                        Text("此來源沒有進階篩選條件")
                            .foregroundStyle(.secondary)
                    } else {
                        Form {
                            ForEach(Array(filters.enumerated()), id: \.offset) { index, _ in
                                SourceFilterRowView(
                                    filter: Binding(
                                        get: { viewModel.filters?[index] ?? filters[index] },
                                        set: { viewModel.filters?[index] = $0 }
                                    )
                                )
                            }
                        }
                    }
                } else {
                    ProgressView("正在載入篩選條件…")
                }
            }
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
    }
}

private struct SourceFilterRowView: View {
    @Binding var filter: SourceFilter

    var body: some View {
        switch filter {
        case let .header(name):
            if !name.isEmpty {
                Text(verbatim: name).font(.headline)
            }
        case .separator:
            Divider()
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
        case let .tristate(name, state):
            Button {
                filter = .tristate(name: name, state: (state + 1) % 3)
            } label: {
                HStack {
                    Text(verbatim: name).foregroundStyle(.primary)
                    Spacer()
                    Image(systemName: state == 1 ? "checkmark.square.fill" : state == 2 ? "xmark.square.fill" : "square")
                        .foregroundStyle(state == 2 ? Color.red : Color.accentColor)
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
                        )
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
            }
        case .unknown:
            EmptyView()
        }
    }
}
