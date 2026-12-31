import CoreGraphics
import Foundation
import SwiftUI
import UIKit

/// Process-cached seamless paper texture for `ReaderTheme.PAPER`.
/// Decodes `paper_texture.jpg` lazily once (only when PAPER is actually rendered)
/// and reuses the cached CGImage / UIImage with zero per-frame decoding.
enum PaperTexture {
    static let resourceName = "paper_texture"
    static let resourceExtension = "jpg"
    /// Logical tile size in points (512 px asset rendered at 2x so grain stays crisp on Retina displays).
    static let tileSizePt: CGFloat = 256

    private static let bundle: Bundle = .main

    static func loadData() -> Data? {
        let url = bundle.url(forResource: resourceName, withExtension: resourceExtension)
            ?? bundle.url(forResource: resourceName, withExtension: resourceExtension, subdirectory: "Resources")
        guard let url, let data = try? Data(contentsOf: url), !data.isEmpty else {
            return nil
        }
        return data
    }

    static let tileUIImage: UIImage? = {
        guard let data = loadData(),
              let raw = UIImage(data: data),
              let cgImage = raw.cgImage else {
            return nil
        }
        return UIImage(cgImage: cgImage, scale: 2.0, orientation: .up)
    }()

    /// Draws the solid theme background, adding the cached seamless paper tile underneath text
    /// exclusively when `theme` is `.PAPER`.
    static func drawBackground(in ctx: CGContext, rect: CGRect, theme: ReaderTheme) {
        ctx.setFillColor(theme.bgUIColor.cgColor)
        ctx.fill(rect)
        guard theme == .PAPER, let cgImage = tileUIImage?.cgImage else {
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
/// exclusively when `theme` is `.PAPER`.
struct PaperTextureBackground: View {
    let theme: ReaderTheme

    var body: some View {
        ZStack {
            theme.bgSwiftUIColor
            if theme == .PAPER, let image = PaperTexture.tileUIImage {
                Image(uiImage: image)
                    .resizable(resizingMode: .tile)
                    .allowsHitTesting(false)
            }
        }
    }
}
