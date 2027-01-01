import CoreGraphics
import CryptoKit
import SwiftUI
import UIKit
import XCTest
@testable import Readify

/// Verifies iOS PAPER and PAPER_SEPIA themes: IDs, labels, bundled textures, seamlessness, contrast, sync, and render.
final class PaperThemeTests: XCTestCase {
    private let expectedOffwhiteSha256 = "c895a3394693602e006e571302c79218605d827a302383f10a68712e84c587ab"
    private let expectedSepiaSha256 = "b863ea69216fc0e96fa75f802d8669046199ff0a67df3997789af95d3ff82f32"

    private func relativeLuminance(_ hex: UInt32) -> Double {
        func channel(_ shift: UInt32) -> Double {
            let v = Double((hex >> shift) & 0xFF) / 255.0
            return v <= 0.04045 ? v / 12.92 : pow((v + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }

    private func contrastRatio(_ c1: UInt32, _ c2: UInt32) -> Double {
        let l1 = relativeLuminance(c1)
        let l2 = relativeLuminance(c2)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    private func rgbaPixels(of cgImage: CGImage) throws -> [UInt8] {
        let w = cgImage.width
        let h = cgImage.height
        var pixels = [UInt8](repeating: 0, count: w * h * 4)
        let colorSpace = try XCTUnwrap(CGColorSpace(name: CGColorSpace.sRGB))
        let ctx = try XCTUnwrap(CGContext(
            data: &pixels,
            width: w,
            height: h,
            bitsPerComponent: 8,
            bytesPerRow: w * 4,
            space: colorSpace,
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        ))
        ctx.draw(cgImage, in: CGRect(x: 0, y: 0, width: w, height: h))
        return pixels
    }

    private func assertColor(_ color: UIColor, matches hex: UInt32) {
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        XCTAssertTrue(color.getRed(&r, green: &g, blue: &b, alpha: &a))
        XCTAssertEqual(Int((r * 255).rounded()), Int((hex >> 16) & 0xFF))
        XCTAssertEqual(Int((g * 255).rounded()), Int((hex >> 8) & 0xFF))
        XCTAssertEqual(Int((b * 255).rounded()), Int(hex & 0xFF))
    }

    func testPaperVariantsIdentifiersLabelsOrderAndColors() {
        XCTAssertEqual(ReaderTheme.PAPER.rawValue, "PAPER")
        XCTAssertEqual(ReaderTheme(rawValue: "PAPER"), .PAPER)
        XCTAssertEqual(ReaderTheme.PAPER.label, "紙質米白")
        XCTAssertTrue(ReaderTheme.PAPER.isPaper)
        XCTAssertEqual(ReadifyTheme.readerPalette(for: .PAPER), .paper)
        assertColor(ReaderTheme.PAPER.bgUIColor, matches: 0xF1EDE3)
        assertColor(ReaderTheme.PAPER.textUIColor, matches: 0x26211B)
        assertColor(ReaderTheme.PAPER.subTextUIColor, matches: 0x5E5549)
        assertColor(ReaderTheme.PAPER.pageBackUIColor, matches: 0xE5DFD2)

        XCTAssertEqual(ReaderTheme.PAPER_SEPIA.rawValue, "PAPER_SEPIA")
        XCTAssertEqual(ReaderTheme(rawValue: "PAPER_SEPIA"), .PAPER_SEPIA)
        XCTAssertEqual(ReaderTheme.PAPER_SEPIA.label, "紙質米黃")
        XCTAssertTrue(ReaderTheme.PAPER_SEPIA.isPaper)
        XCTAssertEqual(ReadifyTheme.readerPalette(for: .PAPER_SEPIA), .sepia)
        assertColor(ReaderTheme.PAPER_SEPIA.bgUIColor, matches: 0xF5EFE0)
        assertColor(ReaderTheme.PAPER_SEPIA.textUIColor, matches: 0x3B2F23)
        assertColor(ReaderTheme.PAPER_SEPIA.subTextUIColor, matches: 0x6A5948)
        assertColor(ReaderTheme.PAPER_SEPIA.pageBackUIColor, matches: 0xEAE0CA)

        let all = ReaderTheme.allCases
        if let paperIdx = all.firstIndex(of: .PAPER), let sepiaIdx = all.firstIndex(of: .PAPER_SEPIA) {
            XCTAssertEqual(sepiaIdx, paperIdx + 1)
        } else {
            XCTFail("Expected both PAPER and PAPER_SEPIA in ReaderTheme.allCases")
        }
    }

    func testBothBundledPaperTexturesMatchSpecsAndWrapSeamlessly() throws {
        let cases: [(ReaderTheme, String, UInt32)] = [
            (.PAPER, expectedOffwhiteSha256, 0xF1EDE3),
            (.PAPER_SEPIA, expectedSepiaSha256, 0xF5EFE0),
        ]
        for (theme, expectedSha, bgHex) in cases {
            let data = try XCTUnwrap(PaperTexture.loadData(for: theme), "Expected texture for \(theme)")
            XCTAssertLessThanOrEqual(data.count, 100 * 1024, "Texture for \(theme) must stay <= 100KB")

            let digestHex = SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
            XCTAssertEqual(digestHex, expectedSha, "Unexpected SHA-256 for \(theme)")

            let tile = try XCTUnwrap(PaperTexture.tileUIImage(for: theme))
            let cgImage = try XCTUnwrap(tile.cgImage)
            XCTAssertEqual(cgImage.width, 512)
            XCTAssertEqual(cgImage.height, 512)

            let pixels = try rgbaPixels(of: cgImage)
            let w = cgImage.width
            let h = cgImage.height
            let total = w * h
            var sumR = 0, sumG = 0, sumB = 0
            for i in stride(from: 0, to: pixels.count, by: 4) {
                sumR += Int(pixels[i])
                sumG += Int(pixels[i + 1])
                sumB += Int(pixels[i + 2])
            }
            XCTAssertLessThanOrEqual(abs(Double(sumR) / Double(total) - Double((bgHex >> 16) & 0xFF)), 3.0)
            XCTAssertLessThanOrEqual(abs(Double(sumG) / Double(total) - Double((bgHex >> 8) & 0xFF)), 3.0)
            XCTAssertLessThanOrEqual(abs(Double(sumB) / Double(total) - Double(bgHex & 0xFF)), 3.0)

            func rgbDiff(_ x1: Int, _ y1: Int, _ x2: Int, _ y2: Int) -> Int {
                let a = (y1 * w + x1) * 4
                let b = (y2 * w + x2) * 4
                return abs(Int(pixels[a]) - Int(pixels[b]))
                    + abs(Int(pixels[a + 1]) - Int(pixels[b + 1]))
                    + abs(Int(pixels[a + 2]) - Int(pixels[b + 2]))
            }

            let lrSeam = Double((0..<h).reduce(0) { $0 + rgbDiff(0, $1, w - 1, $1) }) / Double(h * 3)
            let lrInterior = Double((0..<h).reduce(0) { $0 + rgbDiff(w / 2, $1, w / 2 - 1, $1) }) / Double(h * 3)
            let tbSeam = Double((0..<w).reduce(0) { $0 + rgbDiff($1, 0, $1, h - 1) }) / Double(w * 3)
            let tbInterior = Double((0..<w).reduce(0) { $0 + rgbDiff($1, h / 2, $1, h / 2 - 1) }) / Double(w * 3)

            XCTAssertLessThanOrEqual(lrSeam, lrInterior * 1.15)
            XCTAssertLessThanOrEqual(tbSeam, tbInterior * 1.15)
        }
    }

    func testBothPaperVariantsContrastAndResolutionRules() {
        XCTAssertGreaterThanOrEqual(contrastRatio(0xF1EDE3, 0x26211B), 7.0)
        XCTAssertGreaterThanOrEqual(contrastRatio(0xF1EDE3, 0x5E5549), 4.5)
        XCTAssertGreaterThanOrEqual(contrastRatio(0xE5DFD2, 0x5E5549), 4.5)
        XCTAssertGreaterThanOrEqual(contrastRatio(0xF5EFE0, 0x3B2F23), 7.0)
        XCTAssertGreaterThanOrEqual(contrastRatio(0xF5EFE0, 0x6A5948), 4.5)
        XCTAssertGreaterThanOrEqual(contrastRatio(0xEAE0CA, 0x6A5948), 4.5)

        for theme in [ReaderTheme.PAPER, .PAPER_SEPIA] {
            let settings = ReaderSettings(eInkMode: false, appThemeMode: .DARK, theme: theme)
            XCTAssertEqual(settings.resolveReaderTheme(systemDark: true), theme)
            XCTAssertEqual(settings.resolveReaderTheme(systemDark: false), theme)
            XCTAssertEqual(settings.readerPreferredColorScheme, .light)

            var paperEInk = settings
            paperEInk.eInkMode = true
            XCTAssertEqual(paperEInk.resolveReaderTheme(systemDark: false), .EINK)

            let toggledOff = ReaderSettings(eInkMode: true, appThemeMode: .LIGHT, theme: theme)
                .applyingAppTheme(.LIGHT, eInk: false)
            XCTAssertFalse(toggledOff.eInkMode)
            XCTAssertEqual(toggledOff.theme, theme)

            let modeChanged = ReaderSettings(eInkMode: true, appThemeMode: .LIGHT, theme: theme)
                .applyingAppTheme(.DARK, eInk: false)
            XCTAssertEqual(modeChanged.theme, .NIGHT)
        }
    }

    func testBothPaperVariantsPersistSyncAndUnknownIDFallsBack() {
        let repo = AppRepository.shared
        let original = repo.loadSettings()
        defer { _ = repo.saveSettings(original) }

        for theme in [ReaderTheme.PAPER, .PAPER_SEPIA] {
            let settings = ReaderSettings(eInkMode: false, theme: theme)
            _ = repo.saveSettings(settings)
            let loaded = repo.loadSettings()
            XCTAssertEqual(loaded.theme, theme)

            let portable = repo.serializePortableSettings(loaded)
            XCTAssertEqual(portable["theme"] as? String, theme.rawValue)

            let synced = repo.applySyncedSettingsJson(
                local: ReaderSettings(eInkMode: false, theme: .DAY),
                obj: ["theme": theme.rawValue]
            )
            XCTAssertEqual(synced.theme, theme)
        }

        let unknownSynced = repo.applySyncedSettingsJson(
            local: ReaderSettings(eInkMode: false, theme: .DAY),
            obj: ["theme": "PAPER_UNKNOWN_FUTURE"]
        )
        XCTAssertEqual(unknownSynced.theme, .DAY)
    }

    func testSpreadRendererRendersBothPaperBackgroundsUnderSystemDark() throws {
        for theme in [ReaderTheme.PAPER, .PAPER_SEPIA] {
            let image = try XCTUnwrap(SpreadRenderer.renderSpreadImage(
                size: CGSize(width: 320, height: 480),
                scale: 1.0,
                settings: ReaderSettings(eInkMode: false, theme: theme),
                bookTitle: "紙質測試",
                chapterTitle: "第一章",
                firstPage: nil,
                secondPage: nil,
                totalPagesInChapter: 1,
                chapterIndex: 0,
                totalChapters: 1,
                font: UIFont.systemFont(ofSize: 18),
                needsSyntheticBold: false,
                systemDark: true,
                overallProgressPercent: 0
            ))
            let cgImage = try XCTUnwrap(image.cgImage)
            let pixels = try rgbaPixels(of: cgImage)
            let centerIdx = ((cgImage.height / 2) * cgImage.width + (cgImage.width / 2)) * 4
            // Center pixel must stay warm paper, never dark #111415.
            XCTAssertGreaterThan(pixels[centerIdx], 200)
            XCTAssertGreaterThan(pixels[centerIdx + 1], 195)
            XCTAssertGreaterThan(pixels[centerIdx + 2], 180)
        }
    }
}
