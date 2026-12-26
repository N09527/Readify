import XCTest
@testable import Readify

final class ReadingAnchorTests: XCTestCase {
    private struct Layout {
        var fontSize: CGFloat = 20
        var bold = false
        var lineSpacing: CGFloat = 1.65
        var letterSpacing: CGFloat = 0.04
        var paragraphSpacing: CGFloat = 0.45
        var width: CGFloat = 350
    }

    private let chapter = (1...14)
        .map { "第\($0)段" + String(repeating: "閱讀位置不應該因為調整設定而改變，", count: 12 + $0) }
        .joined(separator: "\n")

    private func paginate(_ mode: WritingMode, _ layout: Layout = Layout()) -> [PageContent] {
        TextPaginator.paginate(
            chapterTitle: "第一章", chapterContent: chapter, writingMode: mode,
            contentWidthPt: layout.width, contentHeightPt: 600,
            font: layout.bold ? .boldSystemFont(ofSize: layout.fontSize) : .systemFont(ofSize: layout.fontSize),
            needsSyntheticBold: false,
            lineSpacingMultiplier: layout.lineSpacing, letterSpacingEm: layout.letterSpacing,
            paragraphSpacingEm: layout.paragraphSpacing, paragraphIndentChars: 2
        )
    }

    func testEachPageStartIsOnItsOwnPage() {
        for mode in WritingMode.allCases {
            let pages = paginate(mode)
            XCTAssertGreaterThan(pages.count, 6)
            XCTAssertTrue(zip(pages, pages.dropFirst()).contains { $0.endOffset == $1.startOffset }, "no paragraph spans pages")
            for page in pages {
                XCTAssertEqual(ReadingAnchor.pageIndex(in: pages, for: page.startOffset, dual: false), page.pageIndex)
                XCTAssertEqual(ReadingAnchor.pageIndex(in: pages, for: page.startOffset, dual: true), page.pageIndex / 2 * 2)
            }
            XCTAssertEqual(ReadingAnchor.pageIndex(in: pages, for: .max, dual: false), pages.count - 1)
        }
        XCTAssertEqual(ReadingAnchor.pageIndex(in: [], for: 50, dual: true), 0)
    }

    func testChangingLayoutSettingsKeepsTheReadingPosition() {
        var changes = (13...38).map { Layout(fontSize: CGFloat($0)) }
        changes += (13...38).reversed().map { Layout(fontSize: CGFloat($0), bold: $0 % 2 == 0) }
        changes += [
            Layout(lineSpacing: 2.6), Layout(letterSpacing: 0.35), Layout(paragraphSpacing: 1.5), Layout(width: 300), Layout()
        ]
        for mode in WritingMode.allCases {
            let before = paginate(mode)
            for dual in [false, true] {
                for start in stride(from: 2, to: before.count, by: 2) {
                    var anchor = before[start].startOffset
                    for layout in changes {
                        let pages = paginate(mode, layout)
                        let index = ReadingAnchor.pageIndex(in: pages, for: anchor, dual: dual)
                        anchor = ReadingAnchor.retain(anchor, in: pages, at: index, dual: dual)
                        XCTAssertEqual(anchor, before[start].startOffset, "\(mode) dual=\(dual) \(layout)")
                    }
                    XCTAssertEqual(ReadingAnchor.pageIndex(in: before, for: anchor, dual: dual), start)
                }
            }
        }
    }

    /// The first-line indent makes a page that ends with a paragraph end past the start of the next page.
    func testTurningThePageMovesTheAnchorToThatPage() {
        var overlaps = 0
        for mode in WritingMode.allCases {
            for lineSpacing in stride(from: CGFloat(1.2), through: 2.6, by: 0.1) {
                let pages = paginate(mode, Layout(lineSpacing: lineSpacing))
                overlaps += zip(pages, pages.dropFirst()).filter { $0.endOffset > $1.startOffset }.count
                for index in pages.indices.dropLast() {
                    let here = pages[index].startOffset, next = pages[index + 1].startOffset
                    XCTAssertEqual(ReadingAnchor.retain(here, in: pages, at: index + 1, dual: false), next)
                    XCTAssertEqual(ReadingAnchor.retain(next, in: pages, at: index, dual: false), here)
                }
            }
        }
        XCTAssertGreaterThan(overlaps, 0)
    }

    func testAPositionPastTheEndBecomesTheLastPage() {
        let pages = paginate(.VERTICAL)
        XCTAssertEqual(ReadingAnchor.retain(.max, in: pages, at: pages.count - 1, dual: false), pages.last?.startOffset)
        XCTAssertEqual(ReadingAnchor.retain(70, in: pages, at: pages.count, dual: false), 70)
    }
}
