import CoreGraphics
import CryptoKit
import SwiftUI
import UIKit
import XCTest
@testable import Readify

/// Verifies iOS PAPER theme parity with desktop PR #85: ID, bundled texture, seamlessness, contrast, sync, and render.
final class PaperThemeTests: XCTestCase {
    private let expectedSha256 = "0a322aac515538d80d3d1147b6085382091ff6443cfe563f42a5311ce923f1c2"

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

    func testPaperThemeIdentifierAndColorsMatchDesktopPR85() {
        XCTAssertEqual(ReaderTheme.PAPER.rawValue, "PAPER")
        XCTAssertEqual(ReaderTheme(rawValue: "PAPER"), .PAPER)
        XCTAssertEqual(ReaderTheme.PAPER.label, "紙質底稿")
        XCTAssertEqual(ReadifyTheme.readerPalette(for: .PAPER), .paper)

        var bgR: CGFloat = 0, bgG: CGFloat = 0, bgB: CGFloat = 0, bgA: CGFloat = 0
        XCTAssertTrue(ReaderTheme.PAPER.bgUIColor.getRed(&bgR, green: &bgG, blue: &bgB, alpha: &bgA))
        XCTAssertEqual(Int((bgR * 255).rounded()), 0xF1)
        XCTAssertEqual(Int((bgG * 255).rounded()), 0xED)
        XCTAssertEqual(Int((bgB * 255).rounded()), 0xE3)

        var fgR: CGFloat = 0, fgG: CGFloat = 0, fgB: CGFloat = 0, fgA: CGFloat = 0
        XCTAssertTrue(ReaderTheme.PAPER.textUIColor.getRed(&fgR, green: &fgG, blue: &fgB, alpha: &fgA))
        XCTAssertEqual(Int((fgR * 255).rounded()), 0x26)
        XCTAssertEqual(Int((fgG * 255).rounded()), 0x21)
        XCTAssertEqual(Int((fgB * 255).rounded()), 0x1B)

        var subR: CGFloat = 0, subG: CGFloat = 0, subB: CGFloat = 0, subA: CGFloat = 0
        XCTAssertTrue(ReaderTheme.PAPER.subTextUIColor.getRed(&subR, green: &subG, blue: &subB, alpha: &subA))
        XCTAssertEqual(Int((subR * 255).rounded()), 0x63)
        XCTAssertEqual(Int((subG * 255).rounded()), 0x5A)
        XCTAssertEqual(Int((subB * 255).rounded()), 0x4E)

        var backR: CGFloat = 0, backG: CGFloat = 0, backB: CGFloat = 0, backA: CGFloat = 0
        XCTAssertTrue(ReaderTheme.PAPER.pageBackUIColor.getRed(&backR, green: &backG, blue: &backB, alpha: &backA))
        XCTAssertEqual(Int((backR * 255).rounded()), 0xE5)
        XCTAssertEqual(Int((backG * 255).rounded()), 0xDF)
        XCTAssertEqual(Int((backB * 255).rounded()), 0xD2)
    }

    func testBundledPaperTextureMatchesDesktopAssetAndWrapsSeamlessly() throws {
        let data = try XCTUnwrap(PaperTexture.loadData(), "Expected paper_texture.jpg in app bundle")
        XCTAssertLessThanOrEqual(data.count, 200 * 1024, "Texture must stay <= 200KB")

        let digestHex = SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
        XCTAssertEqual(digestHex, expectedSha256, "iOS texture must be byte-identical to desktop PR #85")

        let tile = try XCTUnwrap(PaperTexture.tileUIImage)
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
        XCTAssertLessThanOrEqual(abs(Double(sumR) / Double(total) - 0xF1), 3.0)
        XCTAssertLessThanOrEqual(abs(Double(sumG) / Double(total) - 0xED), 3.0)
        XCTAssertLessThanOrEqual(abs(Double(sumB) / Double(total) - 0xE3), 3.0)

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

    func testPaperThemeContrastAndResolutionRules() {
        XCTAssertGreaterThanOrEqual(contrastRatio(0xF1EDE3, 0x26211B), 7.0)
        XCTAssertGreaterThanOrEqual(contrastRatio(0xF1EDE3, 0x635A4E), 4.5)

        let paper = ReaderSettings(eInkMode: false, appThemeMode: .DARK, theme: .PAPER)
        XCTAssertEqual(paper.resolveReaderTheme(systemDark: true), .PAPER)
        XCTAssertEqual(paper.resolveReaderTheme(systemDark: false), .PAPER)
        XCTAssertEqual(paper.readerPreferredColorScheme, .light)

        var paperEInk = paper
        paperEInk.eInkMode = true
        XCTAssertEqual(paperEInk.resolveReaderTheme(systemDark: false), .EINK)

        let toggledOff = ReaderSettings(eInkMode: true, appThemeMode: .LIGHT, theme: .PAPER)
            .applyingAppTheme(.LIGHT, eInk: false)
        XCTAssertFalse(toggledOff.eInkMode)
        XCTAssertEqual(toggledOff.theme, .PAPER)

        let modeChanged = ReaderSettings(eInkMode: true, appThemeMode: .LIGHT, theme: .PAPER)
            .applyingAppTheme(.DARK, eInk: false)
        XCTAssertEqual(modeChanged.theme, .NIGHT)
    }

    func testPaperThemePersistsAndSyncsWithoutFallback() {
        let repo = AppRepository.shared
        let original = repo.loadSettings()
        defer { _ = repo.saveSettings(original) }

        let paperSettings = ReaderSettings(eInkMode: false, theme: .PAPER)
        _ = repo.saveSettings(paperSettings)
        let loaded = repo.loadSettings()
        XCTAssertEqual(loaded.theme, .PAPER)

        let portable = repo.serializePortableSettings(loaded)
        XCTAssertEqual(portable["theme"] as? String, "PAPER")

        let synced = repo.applySyncedSettingsJson(
            local: ReaderSettings(eInkMode: false, theme: .DAY),
            obj: ["theme": "PAPER"]
        )
        XCTAssertEqual(synced.theme, .PAPER)
    }

    func testSpreadRendererRendersPaperBackground() throws {
        let image = try XCTUnwrap(SpreadRenderer.renderSpreadImage(
            size: CGSize(width: 320, height: 480),
            scale: 1.0,
            settings: ReaderSettings(eInkMode: false, theme: .PAPER),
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
        // Center pixel should be warm archival paper (near #F1EDE3), not dark #111415.
        XCTAssertGreaterThan(pixels[centerIdx], 210)
        XCTAssertGreaterThan(pixels[centerIdx + 1], 205)
        XCTAssertGreaterThan(pixels[centerIdx + 2], 195)
    }
}
