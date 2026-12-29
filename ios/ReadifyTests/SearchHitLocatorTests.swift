import XCTest
@testable import Readify

final class SearchHitLocatorTests: XCTestCase {
    /// Every character of the chapter is searched for; all are unique, so the page showing each one is known.
    func testEveryHitOpensThePageThatShowsIt() {
        for title in ["", "序", "第十二章　風起長林，舊雨不來今又來，長長的章名會排成好幾行才放得下"] {
            for mode in WritingMode.allCases {
                for indent in [0, 2, 4] {
                    for rawIndent in ["", "　　"] {
                        checkEveryHit(title: title, mode: mode, indent: indent, rawIndent: rawIndent)
                    }
                }
            }
        }
    }

    func testTheOffsetCountsTheTitleLineAndSwapsRawIndentForTheLayoutIndent() {
        func offset(_ title: String, _ textBefore: String, _ indent: Int) -> Int {
            SearchHitLocator.paginatedOffset(chapterTitle: title, textBefore: textBefore, paragraphIndentChars: indent)
        }
        XCTAssertEqual(offset("", "", 0), 0)
        XCTAssertEqual(offset(" ", "甲", 0), 1)
        XCTAssertEqual(offset(" 序章 ", "甲", 2), 3 + 2 + 1)
        // The second paragraph starts at 4; its own leading space does not count, the layout indent does.
        XCTAssertEqual(offset("序章", "　　甲\n　乙", 2), 3 + 4 + 2 + 1)
        XCTAssertEqual(offset("序章", "　　甲\n　", 2), 3 + 4 + 2)
    }

    private func checkEveryHit(title: String, mode: WritingMode, indent: Int, rawIndent: String) {
        let content = chapter(rawIndent: rawIndent)
        let pages = TextPaginator.paginate(
            chapterTitle: title, chapterContent: content, writingMode: mode,
            contentWidthPt: 350, contentHeightPt: 600, font: .systemFont(ofSize: 20), needsSyntheticBold: false,
            lineSpacingMultiplier: 1.6, letterSpacingEm: 0, paragraphSpacingEm: 0.5, paragraphIndentChars: indent
        )
        XCTAssertGreaterThan(pages.count, 5)
        var shown: [Character: Int] = [:]
        for page in pages {
            for line in page.lines where !line.isTitleLine {
                for char in line.text { shown[char] = page.pageIndex }
            }
        }
        var wrong: [Int] = []
        for (index, char) in content.enumerated() where !char.isWhitespace {
            let offset = SearchHitLocator.paginatedOffset(
                chapterTitle: title, textBefore: String(content.prefix(index)), paragraphIndentChars: indent
            )
            let anchor = SearchHitLocator.anchor(for: offset, in: pages)
            let single = ReadingAnchor.pageIndex(in: pages, for: anchor, dual: false)
            let spread = ReadingAnchor.pageIndex(in: pages, for: anchor, dual: true)
            if single != shown[char] || spread != single / 2 * 2 { wrong.append(index) }
        }
        XCTAssertEqual(
            wrong.count, 0,
            "\(mode) title \(title.count), indent \(indent), raw indent \(rawIndent.count): wrong page at \(wrong.prefix(5))"
        )
    }

    private func chapter(rawIndent: String) -> String {
        var next: UInt32 = 0x5400
        return (0..<60).map { paragraph in
            rawIndent + String((0..<(12 + (paragraph * 7) % 41)).map { _ -> Character in
                defer { next += 1 }
                return Character(UnicodeScalar(next)!)
            })
        }.joined(separator: "\n")
    }

    /// Reproduces the chapter-end short-tail boundary (1...12 chars remaining, where indent expansion
    /// up to 6 chars can push offsets past `fullText.count`). Expected to fail before the fix.
    func testSingleParagraphTailAndLastCharacterOpenTheExactPage() {
        for title in ["", "序"] {
            for mode in WritingMode.allCases {
                for indent in [0, 2, 4] {
                    for rawIndent in ["", "　　"] {
                        for length in 1...12 {
                            var next: UInt32 = 0x6000
                            let content = rawIndent + String((0..<length).map { _ -> Character in
                                defer { next += 1 }
                                return Character(UnicodeScalar(next)!)
                            })
                            let pages = TextPaginator.paginate(
                                chapterTitle: title, chapterContent: content, writingMode: mode,
                                contentWidthPt: 110, contentHeightPt: 90, font: .systemFont(ofSize: 20),
                                needsSyntheticBold: false, lineSpacingMultiplier: 1.2,
                                letterSpacingEm: 0, paragraphSpacingEm: 0.2, paragraphIndentChars: indent
                            )
                            var shown: [Character: Int] = [:]
                            for page in pages {
                                for line in page.lines where !line.isTitleLine {
                                    for char in line.text where char != "　" { shown[char] = page.pageIndex }
                                }
                            }
                            for (index, char) in content.enumerated() where !char.isWhitespace {
                                let textBefore = String(content.prefix(index))
                                let offset = SearchHitLocator.paginatedOffset(
                                    chapterTitle: title, textBefore: textBefore, paragraphIndentChars: indent
                                )
                                let anchor = SearchHitLocator.anchor(for: offset, in: pages)
                                let single = ReadingAnchor.pageIndex(in: pages, for: anchor, dual: false)
                                let spread = ReadingAnchor.pageIndex(in: pages, for: anchor, dual: true)
                                XCTAssertEqual(single, shown[char], "offset locator failed for title='\(title)' indent=\(indent) idx=\(index)")
                                XCTAssertEqual(spread, single / 2 * 2)

                                let before = SearchHitLocator.nonWhitespaceCount(in: textBefore)
                                XCTAssertEqual(
                                    SearchHitLocator.pageIndex(forNonWhitespaceBefore: before, in: pages, dual: false),
                                    shown[char]
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    func testMultiParagraphShortTailAndLastCharacterUseExactPageLocator() {
        for mode in WritingMode.allCases {
            for indent in [0, 2, 4] {
                for rawIndent in ["", "　　"] {
                    for tailLength in 1...12 {
                        var next: UInt32 = 0x7000
                        func makeChars(_ n: Int) -> String {
                            String((0..<n).map { _ -> Character in
                                defer { next += 1 }
                                return Character(UnicodeScalar(next)!)
                            })
                        }
                        let content = rawIndent + makeChars(5) + "\n" + rawIndent + makeChars(tailLength)
                        let pages = TextPaginator.paginate(
                            chapterTitle: "序", chapterContent: content, writingMode: mode,
                            contentWidthPt: 130, contentHeightPt: 40, font: .systemFont(ofSize: 20),
                            needsSyntheticBold: false, lineSpacingMultiplier: 1.2,
                            letterSpacingEm: 0, paragraphSpacingEm: 0.2, paragraphIndentChars: indent
                        )
                        var shown: [Character: Int] = [:]
                        for page in pages {
                            for line in page.lines where !line.isTitleLine {
                                for char in line.text where char != "　" { shown[char] = page.pageIndex }
                            }
                        }
                        for (index, char) in content.enumerated() where !char.isWhitespace {
                            let before = SearchHitLocator.nonWhitespaceCount(in: String(content.prefix(index)))
                            let single = SearchHitLocator.pageIndex(forNonWhitespaceBefore: before, in: pages, dual: false)
                            let spread = SearchHitLocator.pageIndex(forNonWhitespaceBefore: before, in: pages, dual: true)
                            XCTAssertEqual(
                                single, shown[char],
                                "\(mode) indent \(indent) raw \(rawIndent.count) tail \(tailLength) idx \(index)"
                            )
                            XCTAssertEqual(spread, single / 2 * 2)
                        }
                    }
                }
            }
        }
    }
}
