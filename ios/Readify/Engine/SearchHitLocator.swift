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

    private static let trimmedWhitespace = CharacterSet.whitespacesAndNewlines.union(CharacterSet(charactersIn: "\u{3000}"))

    /// Counts characters in `text` that `TextPaginator` keeps in non-title lines.
    static func nonWhitespaceCount(in text: String) -> Int {
        var count = 0
        for char in text where char.unicodeScalars.contains(where: { !trimmedWhitespace.contains($0) }) {
            count += 1
        }
        return count
    }

    /// Resolves the page showing the hit preceded by `targetCount` non-whitespace characters in the chapter body.
    /// Unlike offset lookup, this stays exact even when first-line indent expansion makes two consecutive pages
    /// share the same `startOffset` near the end of a chapter.
    static func pageIndex(forNonWhitespaceBefore targetCount: Int, in pages: [PageContent], dual: Bool) -> Int {
        guard !pages.isEmpty else { return 0 }
        if pages.count == 1 && pages[0].endOffset == 0 { return 0 }
        let target = max(0, targetCount)
        var seen = 0
        var matched = pages.count - 1
        outer: for page in pages {
            for line in page.lines where !line.isTitleLine {
                for char in line.text where char.unicodeScalars.contains(where: { !trimmedWhitespace.contains($0) }) {
                    if seen == target {
                        matched = page.pageIndex
                        break outer
                    }
                    seen += 1
                }
            }
        }
        return dual ? (matched / 2) * 2 : matched
    }
}
