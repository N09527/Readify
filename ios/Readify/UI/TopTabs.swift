import SwiftUI

enum TopTab: Hashable, CaseIterable {
    case shelf
    case reading
    case study

    var label: String {
        switch self {
        case .shelf: return "書架"
        case .reading: return "閱讀"
        case .study: return "書房"
        }
    }

    var systemImage: String {
        switch self {
        case .shelf: return "books.vertical"
        case .reading: return "book"
        case .study: return "slider.horizontal.3"
        }
    }
}

/// The selected tab, and the tab to come back to when a book opened from the reading tab is closed.
struct TopTabState: Equatable {
    private(set) var selected: TopTab = .shelf
    private var beforeReading: TopTab = .shelf

    mutating func select(_ tab: TopTab) {
        if tab == .reading && selected != .reading {
            beforeReading = selected
        }
        selected = tab
    }

    /// Call when a full-screen page covers the tabs.
    mutating func didCoverTabs() {
        if selected == .reading {
            selected = beforeReading
        }
    }
}

/// The most recently read book that has been started and is not finished. Same rule as Android's `findLatestUnfinishedBook`.
func findLatestUnfinishedBook(_ books: [BookItem]) -> BookItem? {
    books
        .filter { $0.hasStartedReading && !$0.isMarkedOrFinishedRead }
        .max { a, b in
            if a.lastReadTime != b.lastReadTime { return a.lastReadTime < b.lastReadTime }
            if a.addedTime != b.addedTime { return a.addedTime < b.addedTime }
            return a.id < b.id
        }
}

/// Selecting the reading tab opens the book right away, so this page mostly shows its empty state.
/// The book version is seen while the book is opening, or when a sync brings one in while this tab is showing.
struct ReadingTabScreen: View {
    let book: BookItem?
    let eInkMode: Bool
    let onContinueReading: (BookItem) -> Void
    let onGoToShelf: () -> Void

    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let p = ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
        ZStack {
            p.background.ignoresSafeArea()
            ScrollView {
                Group {
                    if let book {
                        ReadifyEmptyStateView(
                            systemImage: "book",
                            title: book.title,
                            subtitle: "最近一次閱讀的書籍",
                            eInkMode: eInkMode,
                            palette: p
                        ) {
                            Button("繼續閱讀") { onContinueReading(book) }
                                .foregroundStyle(p.onControlTint)
                                .buttonStyle(.borderedProminent)
                                .tint(p.controlTint)
                        }
                    } else {
                        ReadifyEmptyStateView(
                            systemImage: "book",
                            title: "目前沒有正在閱讀的書籍",
                            subtitle: "先到書架挑一本書開始閱讀，之後點按「閱讀」分頁即可直接回到最近一次閱讀的書籍。",
                            eInkMode: eInkMode,
                            palette: p
                        ) {
                            Button("前往書架", action: onGoToShelf)
                                .foregroundStyle(p.onControlTint)
                                .buttonStyle(.borderedProminent)
                                .tint(p.controlTint)
                        }
                    }
                }
                .frame(maxWidth: .infinity)
                .padding(.horizontal, 28)
                .padding(.vertical, 64)
            }
        }
    }
}
