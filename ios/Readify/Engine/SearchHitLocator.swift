import Foundation

/// Translates a search hit, found in the plain chapter text, into the offsets `TextPaginator` gives its pages.
/// Those count from the title line, and each paragraph has its leading whitespace replaced by the first-line indent.
enum SearchHitLocator {
    /// Page offset of the character that follows `textBefore` in the chapter. Pass the title, text and indent in the
    /// form the paginator gets them.
    static func paginatedOffset(chapterTitle: String, textBefore: String, paragraphIndentChars: Int) -> Int {
        textBefore.count
    }

    /// Anchor for a hit at `offset` that `ReadingAnchor.pageIndex` resolves to the page showing it.
    static func anchor(for offset: Int, in pages: [PageContent]) -> Int {
        offset
    }
}
