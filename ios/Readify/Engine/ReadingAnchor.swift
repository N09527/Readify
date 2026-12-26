/// Keeps the reading position fixed while layout settings re-paginate the chapter, as Android's `ReadingAnchor` does.
/// `PageContent.endOffset` is exclusive: a paragraph split across pages ends one page and starts the next at the
/// same offset. It can even lie past the start of the next page, because the first-line indent counts as text.
/// Page starts are therefore the only thing that decides which page an offset is on.
enum ReadingAnchor {
    static var legacy = false // TEMP
    /// Index of the page (first page of the spread when `dual`) containing `offset`.
    static func pageIndex(in pages: [PageContent], for offset: Int, dual: Bool) -> Int {
        guard !pages.isEmpty else { return 0 }
        if legacy { let m = offset <= 0 ? 0 : (pages.firstIndex { offset >= $0.startOffset && offset <= $0.endOffset } ?? 0); return dual ? m / 2 * 2 : m }
        let matched = offset <= 0 ? 0 : (pages.lastIndex { $0.startOffset <= offset } ?? 0)
        return dual ? (matched / 2) * 2 : matched
    }

    /// Anchor to remember while the page at `index` (with the one after it when `dual`) is on screen.
    /// An `anchor` still on screen is kept, so that a run of re-paginations, such as dragging the font size slider,
    /// does not walk back to an earlier page start each time.
    static func retain(_ anchor: Int, in pages: [PageContent], at index: Int, dual: Bool) -> Int {
        guard pages.indices.contains(index) else { return anchor }
        if legacy { return pages[index].startOffset }
        let last = dual && index + 1 < pages.count ? pages[index + 1] : pages[index]
        let isOnScreen = anchor >= 0 && anchor < last.endOffset && pageIndex(in: pages, for: anchor, dual: dual) == index
        return isOnScreen ? anchor : pages[index].startOffset
    }
}
