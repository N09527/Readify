import Foundation

/// Translates a search hit, found in the plain chapter text, into the offsets `TextPaginator` gives its pages.
/// Those count from the title line, and each paragraph has its leading whitespace replaced by the first-line indent.
enum SearchHitLocator {
    /// Page offset of the character that follows `textBefore` in the chapter. Pass the title, text and indent in the
    /// form the paginator gets them.
    static func paginatedOffset(chapterTitle: String, textBefore: String, paragraphIndentChars: Int) -> Int {
        let title = chapterTitle.trimmingCharacters(in: .whitespacesAndNewlines)
        let titleChars = title.isEmpty ? 0 : title.count + 1
        // The paginator splits and trims paragraphs with the same separator and character set.
        let paragraphs = textBefore.components(separatedBy: "\n")
        let paragraphStart = paragraphs.dropLast().reduce(0) { $0 + $1.count + 1 }
        let leading = CharacterSet.whitespacesAndNewlines.union(CharacterSet(charactersIn: "\u{3000}"))
        let inParagraph = String((paragraphs.last ?? "").unicodeScalars.drop { leading.contains($0) }).count
        return titleChars + paragraphStart + min(6, max(0, paragraphIndentChars)) + inParagraph
    }

    /// Anchor for a hit at `offset` that `ReadingAnchor.pageIndex` resolves to the page showing it.
    /// The indent makes the end of a paragraph overlap the start of the next one, so at a page break between the
    /// two the offset alone can point at the following page; the start of the right page is used then.
    static func anchor(for offset: Int, in pages: [PageContent]) -> Int {
        guard let index = pages.firstIndex(where: { offset < $0.endOffset }) else { return offset }
        return ReadingAnchor.pageIndex(in: pages, for: offset, dual: false) == index ? offset : pages[index].startOffset
    }
}
