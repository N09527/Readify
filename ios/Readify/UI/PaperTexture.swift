import CoreGraphics
import Foundation
import SwiftUI
import UIKit

/// Process-cached seamless paper textures for `ReaderTheme.PAPER` and `ReaderTheme.PAPER_SEPIA`.
/// Decodes each 512px JPEG lazily once (only when that variant is actually rendered)
/// and reuses the cached CGImage / UIImage with zero per-frame decoding.
enum PaperTexture {
    static let resourceName = "paper_texture"
    static let sepiaResourceName = "paper_texture_sepia"
    static let resourceExtension = "jpg"
    /// Logical tile size in points (512 px asset rendered at 2x so grain stays crisp on Retina displays).
    static let tileSizePt: CGFloat = 256

    private static let bundle: Bundle = .main

    static func resourceName(for theme: ReaderTheme) -> String? {
        switch theme {
        case .PAPER: return resourceName
        case .PAPER_SEPIA: return sepiaResourceName
        default: return nil
        }
    }

    static func loadData(for theme: ReaderTheme = .PAPER) -> Data? {
        guard let name = resourceName(for: theme) else { return nil }
        let url = bundle.url(forResource: name, withExtension: resourceExtension)
            ?? bundle.url(forResource: name, withExtension: resourceExtension, subdirectory: "Resources")
        guard let url, let data = try? Data(contentsOf: url), !data.isEmpty else {
            return nil
        }
        return data
    }

    private static func buildTileUIImage(for theme: ReaderTheme) -> UIImage? {
        guard let data = loadData(for: theme),
              let raw = UIImage(data: data),
              let cgImage = raw.cgImage else {
            return nil
        }
        return UIImage(cgImage: cgImage, scale: 2.0, orientation: .up)
    }

    static let tileUIImage: UIImage? = buildTileUIImage(for: .PAPER)
    static let sepiaTileUIImage: UIImage? = buildTileUIImage(for: .PAPER_SEPIA)

    static func tileUIImage(for theme: ReaderTheme) -> UIImage? {
        switch theme {
        case .PAPER: return tileUIImage
        case .PAPER_SEPIA: return sepiaTileUIImage
        default: return nil
        }
    }

    /// Draws the solid theme background, adding the cached seamless paper tile underneath text
    /// exclusively when `theme` is a paper variant (`.PAPER` or `.PAPER_SEPIA`).
    static func drawBackground(in ctx: CGContext, rect: CGRect, theme: ReaderTheme) {
        ctx.setFillColor(theme.bgUIColor.cgColor)
        ctx.fill(rect)
        if theme == .PAPER { return } // TEMP MUTATION: disabled PAPER draw
        let effectiveTheme: ReaderTheme = (theme == .PAPER_SEPIA) ? .PAPER : theme // TEMP MUTATION: swapped sepia to offwhite
        guard theme.isPaper, let cgImage = tileUIImage(for: effectiveTheme)?.cgImage else {
            return
        }
        ctx.saveGState()
        ctx.clip(to: rect)
        ctx.draw(
            cgImage,
            in: CGRect(origin: rect.origin, size: CGSize(width: tileSizePt, height: tileSizePt)),
            byTiling: true
        )
        ctx.restoreGState()
    }
}

/// SwiftUI background view rendering solid theme color plus the cached seamless paper tile
/// exclusively when `theme` is a paper variant (`.PAPER` or `.PAPER_SEPIA`).
struct PaperTextureBackground: View {
    let theme: ReaderTheme

    var body: some View {
        ZStack {
            theme.bgSwiftUIColor
            if theme.isPaper, let image = PaperTexture.tileUIImage(for: theme) {
                Image(uiImage: image)
                    .resizable(resizingMode: .tile)
                    .allowsHitTesting(false)
            }
        }
    }
}
