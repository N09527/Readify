import ImageIO
import SwiftUI
import UIKit
import UniformTypeIdentifiers

// MARK: - Pine Ink & Archival Paper Semantic Theme Tokens

/// The colors with an `increasedContrast` value follow the system's "Increase Contrast" by themselves, wherever they are
/// drawn. That setting changes nothing but colors; `isEInk`, which also stops animations, stays as the user set it.
struct ReadifyPalette: Equatable {
    let isEInk: Bool
    let isDark: Bool
    let primary: Color
    let onPrimary: Color
    let controlTint: Color
    let onControlTint: Color
    let primaryContainer: Color
    let onPrimaryContainer: Color
    let background: Color
    let surface: Color
    let surfaceContainer: Color
    let textPrimary: Color
    let textSecondary: Color
    let border: Color
    let borderWidth: CGFloat
    let accentAmber: Color
    let success: Color
    let danger: Color

    private static func token(_ normal: UInt32, increasedContrast: UInt32) -> Color {
        let normal = UIColor(hex: normal)
        let increased = UIColor(hex: increasedContrast)
        return Color(uiColor: UIColor { $0.accessibilityContrast == .high ? increased : normal })
    }

    static let light = ReadifyPalette(
        isEInk: false,
        isDark: false,
        primary: token(0x0D5C54, increasedContrast: 0x07403A),
        onPrimary: Color(uiColor: UIColor(hex: 0xFFFFFF)),
        controlTint: token(0x0D5C54, increasedContrast: 0x07403A),
        onControlTint: Color(uiColor: UIColor(hex: 0xFFFFFF)),
        primaryContainer: Color(uiColor: UIColor(hex: 0xD4EBE8)),
        onPrimaryContainer: Color(uiColor: UIColor(hex: 0x073B36)),
        background: Color(uiColor: UIColor(hex: 0xFAF8F5)),
        surface: Color(uiColor: UIColor(hex: 0xFFFFFF)),
        surfaceContainer: Color(uiColor: UIColor(hex: 0xF1EEE8)),
        textPrimary: token(0x1B1F1E, increasedContrast: 0x000000),
        textSecondary: token(0x575E5C, increasedContrast: 0x2B302F),
        border: token(0xD6D2C9, increasedContrast: 0x575E5C),
        borderWidth: 0.85,
        accentAmber: token(0x9A5B25, increasedContrast: 0x6B3A12),
        success: token(0x146C43, increasedContrast: 0x0A4A2C),
        danger: token(0xB42318, increasedContrast: 0x8A1810)
    )

    static let dark = ReadifyPalette(
        isEInk: false,
        isDark: true,
        primary: token(0x5EC4B8, increasedContrast: 0x8FE3D8),
        onPrimary: Color(uiColor: UIColor(hex: 0x042E29)),
        controlTint: token(0x14847A, increasedContrast: 0x8FE3D8),
        onControlTint: token(0xFFFFFF, increasedContrast: 0x042E29),
        primaryContainer: Color(uiColor: UIColor(hex: 0x124B45)),
        onPrimaryContainer: Color(uiColor: UIColor(hex: 0xC6F2EC)),
        background: Color(uiColor: UIColor(hex: 0x111415)),
        surface: Color(uiColor: UIColor(hex: 0x181C1E)),
        surfaceContainer: Color(uiColor: UIColor(hex: 0x212729)),
        textPrimary: token(0xE3E6E5, increasedContrast: 0xFFFFFF),
        textSecondary: token(0x9AA3A1, increasedContrast: 0xD5DCDA),
        border: token(0x2E3638, increasedContrast: 0x9AA3A1),
        borderWidth: 0.85,
        accentAmber: token(0xE5B583, increasedContrast: 0xF3CFA8),
        success: token(0x5DD39E, increasedContrast: 0x8CE8BF),
        danger: token(0xF97066, increasedContrast: 0xFFA59E)
    )

    static let sepia = ReadifyPalette(
        isEInk: false,
        isDark: false,
        primary: token(0x7D4E24, increasedContrast: 0x5A3413),
        onPrimary: Color(uiColor: UIColor(hex: 0xFFFFFF)),
        controlTint: token(0x7D4E24, increasedContrast: 0x5A3413),
        onControlTint: Color(uiColor: UIColor(hex: 0xFFFFFF)),
        primaryContainer: Color(uiColor: UIColor(hex: 0xEADBC4)),
        onPrimaryContainer: Color(uiColor: UIColor(hex: 0x3B2F23)),
        background: Color(uiColor: UIColor(hex: 0xF5EFE0)),
        surface: Color(uiColor: UIColor(hex: 0xEFE6D2)),
        surfaceContainer: Color(uiColor: UIColor(hex: 0xE6DAC2)),
        textPrimary: token(0x3B2F23, increasedContrast: 0x1E160D),
        textSecondary: token(0x6A5948, increasedContrast: 0x453728),
        border: token(0xD3C3A8, increasedContrast: 0x6B5A45),
        borderWidth: 0.85,
        accentAmber: token(0x8C4F19, increasedContrast: 0x5E320B),
        success: token(0x2D6A4F, increasedContrast: 0x17442F),
        danger: token(0xA61B1B, increasedContrast: 0x7A0F0F)
    )

    static let paper = ReadifyPalette(
        isEInk: false,
        isDark: false,
        primary: token(0x5E4632, increasedContrast: 0x3D2B1B),
        onPrimary: Color(uiColor: UIColor(hex: 0xFFFFFF)),
        controlTint: token(0x5E4632, increasedContrast: 0x3D2B1B),
        onControlTint: Color(uiColor: UIColor(hex: 0xFFFFFF)),
        primaryContainer: Color(uiColor: UIColor(hex: 0xE4D9C7)),
        onPrimaryContainer: Color(uiColor: UIColor(hex: 0x23180E)),
        background: Color(uiColor: UIColor(hex: 0xF1EDE3)),
        surface: Color(uiColor: UIColor(hex: 0xECE7DB)),
        surfaceContainer: Color(uiColor: UIColor(hex: 0xE5DFD2)),
        textPrimary: token(0x26211B, increasedContrast: 0x16120E),
        textSecondary: token(0x5E5549, increasedContrast: 0x3B342C),
        border: token(0xC8BFB0, increasedContrast: 0x5F5548),
        borderWidth: 0.85,
        accentAmber: token(0x6B533E, increasedContrast: 0x4A311B),
        success: token(0x2D6A4F, increasedContrast: 0x17442F),
        danger: token(0xA61B1B, increasedContrast: 0x7A0F0F)
    )

    static let eInk = ReadifyPalette(
        isEInk: true,
        isDark: false,
        primary: Color.black,
        onPrimary: Color.white,
        controlTint: Color.black,
        onControlTint: Color.white,
        primaryContainer: Color(uiColor: UIColor(hex: 0xEDEDED)),
        onPrimaryContainer: Color.black,
        background: Color.white,
        surface: Color.white,
        surfaceContainer: Color(uiColor: UIColor(hex: 0xF7F7F7)),
        textPrimary: Color.black,
        textSecondary: Color(uiColor: UIColor(hex: 0x222222)),
        border: Color.black,
        borderWidth: 1.25,
        accentAmber: Color.black,
        success: Color.black,
        danger: Color.black
    )

    static let visualStudio = ReadifyPalette(
        isEInk: false,
        isDark: true,
        primary: token(0x5EC4B8, increasedContrast: 0x8FE3D8),
        onPrimary: Color(uiColor: UIColor(hex: 0x042E29)),
        controlTint: token(0x14847A, increasedContrast: 0x8FE3D8),
        onControlTint: token(0xFFFFFF, increasedContrast: 0x042E29),
        primaryContainer: Color(uiColor: UIColor(hex: 0x124B45)),
        onPrimaryContainer: Color(uiColor: UIColor(hex: 0xC6F2EC)),
        background: Color(uiColor: UIColor(hex: 0x0E1112)),
        surface: Color(uiColor: UIColor(hex: 0x161A1C)),
        surfaceContainer: Color(uiColor: UIColor(hex: 0x22282B)),
        textPrimary: token(0xF1F5F4, increasedContrast: 0xFFFFFF),
        textSecondary: token(0x9BA6A4, increasedContrast: 0xD5DCDA),
        border: token(0x2E3638, increasedContrast: 0x9AA3A1),
        borderWidth: 0.85,
        accentAmber: token(0xE5B583, increasedContrast: 0xF3CFA8),
        success: token(0x5DD39E, increasedContrast: 0x8CE8BF),
        danger: token(0xF97066, increasedContrast: 0xFFA59E)
    )
}

enum ReadifyTheme {
    static func palette(eInkMode: Bool, colorScheme: ColorScheme) -> ReadifyPalette {
        if eInkMode { return .eInk }
        return colorScheme == .dark ? .dark : .light
    }

    static func readerPalette(for resolvedTheme: ReaderTheme) -> ReadifyPalette {
        switch resolvedTheme {
        case .EINK:
            return .eInk
        case .SEPIA, .PAPER_SEPIA:
            return .sepia
        case .PAPER:
            return .paper
        case .NIGHT:
            return .dark
        case .SYSTEM, .DAY:
            return .light
        }
    }

    static func visualStudioPalette(eInkMode: Bool) -> ReadifyPalette {
        eInkMode ? .eInk : .visualStudio
    }
}

// MARK: - Async Downsampled Local Cover & Icon Cache

final class LocalCoverImageCache: @unchecked Sendable {
    static let shared = LocalCoverImageCache()

    private let cache: NSCache<NSString, UIImage> = {
        let c = NSCache<NSString, UIImage>()
        c.countLimit = 260
        c.totalCostLimit = 84 * 1024 * 1024
        return c
    }()

    private init() {}

    private func makeKey(path: String, maxPixelSize: Int) -> NSString {
        "\(path)#\(maxPixelSize)" as NSString
    }

    func cachedImage(forPath path: String, maxPixelSize: Int = 480) -> UIImage? {
        cache.object(forKey: makeKey(path: path, maxPixelSize: maxPixelSize))
    }

    func loadImage(from url: URL, maxPixelSize: Int = 480) async -> UIImage? {
        let path = url.path
        let key = makeKey(path: path, maxPixelSize: maxPixelSize)
        if let hit = cache.object(forKey: key) {
            return hit
        }

        let decoded = await Task.detached(priority: .utility) { () -> UIImage? in
            Self.decodeDownsampled(url: url, maxPixelSize: maxPixelSize)
        }.value

        if let decoded {
            let cost = Int(decoded.size.width * decoded.scale * decoded.size.height * decoded.scale * 4)
            cache.setObject(decoded, forKey: key, cost: max(1, cost))
        }
        return decoded
    }

    func loadImage(atPath path: String, maxPixelSize: Int = 128) async -> UIImage? {
        guard !path.isEmpty else { return nil }
        return await loadImage(from: URL(fileURLWithPath: path), maxPixelSize: maxPixelSize)
    }

    private static func decodeDownsampled(url: URL, maxPixelSize: Int) -> UIImage? {
        let srcOpts: [CFString: Any] = [kCGImageSourceShouldCache: false]
        if let src = CGImageSourceCreateWithURL(url as CFURL, srcOpts as CFDictionary) {
            let thumbOpts: [CFString: Any] = [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceShouldCacheImmediately: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceThumbnailMaxPixelSize: max(64, maxPixelSize)
            ]
            if let cgImg = CGImageSourceCreateThumbnailAtIndex(src, 0, thumbOpts as CFDictionary) {
                return UIImage(cgImage: cgImg)
            }
        }
        return UIImage(contentsOfFile: url.path)
    }
}

// MARK: - Archival Book Cover Artwork & Spine Highlight

struct BookSpineHighlightOverlay: View {
    var eInkMode: Bool = false

    var body: some View {
        if !eInkMode {
            GeometryReader { geo in
                HStack(spacing: 0) {
                    Color.white.opacity(0.28)
                        .frame(width: 1.0)
                    LinearGradient(
                        colors: [
                            Color.black.opacity(0.18),
                            Color.black.opacity(0.03),
                            Color.white.opacity(0.14),
                            Color.clear
                        ],
                        startPoint: .leading,
                        endPoint: .trailing
                    )
                    .frame(width: min(11, max(4, geo.size.width * 0.08)))
                    Spacer(minLength: 0)
                }
            }
            .allowsHitTesting(false)
        }
    }
}

struct BookCoverArtworkView: View {
    let title: String
    var author: String = ""
    var formatLabel: String? = nil
    let coverURL: URL?
    let eInkMode: Bool
    var maxPixelSize: Int = 480
    var showSpineCrease: Bool = true
    var compact: Bool = false

    @State private var loadedImage: UIImage?

    private var immediateImage: UIImage? {
        if let loadedImage { return loadedImage }
        guard let url = coverURL else { return nil }
        return LocalCoverImageCache.shared.cachedImage(forPath: url.path, maxPixelSize: maxPixelSize)
    }

    private var bookclothColors: (top: Color, bottom: Color, accent: Color) {
        var hash: UInt64 = 5381
        for byte in title.utf8 {
            hash = ((hash << 5) &+ hash) &+ UInt64(byte)
        }
        let palettes: [(UInt32, UInt32, UInt32)] = [
            (0x134E48, 0x0B332F, 0x9EDBD3), // Pine Ink
            (0x233D5B, 0x15263B, 0xB8CEE8), // Indigo Archive
            (0x5E3A2E, 0x3D241C, 0xE8C7B8), // Terracotta Cloth
            (0x3B4938, 0x242F22, 0xC7D9C2), // Sage Moss
            (0x4C3244, 0x2F1D2A, 0xDFC4D7), // Plum Silk
            (0x5A462B, 0x3B2D1A, 0xE5D3B5)  // Aged Ochre
        ]
        let pick = palettes[Int(hash % UInt64(palettes.count))]
        return (
            Color(uiColor: UIColor(hex: pick.0)),
            Color(uiColor: UIColor(hex: pick.1)),
            Color(uiColor: UIColor(hex: pick.2))
        )
    }

    var body: some View {
        ZStack {
            if let uiImg = immediateImage {
                Image(uiImage: uiImg)
                    .resizable()
                    .scaledToFill()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .clipped()
                    .overlay {
                        if showSpineCrease {
                            BookSpineHighlightOverlay(eInkMode: eInkMode)
                        }
                    }
            } else {
                fallbackCover
            }
        }
        .task(id: "\(coverURL?.path ?? "")#\(maxPixelSize)") {
            guard let url = coverURL else {
                loadedImage = nil
                return
            }
            if let hit = LocalCoverImageCache.shared.cachedImage(forPath: url.path, maxPixelSize: maxPixelSize) {
                loadedImage = hit
                return
            }
            loadedImage = await LocalCoverImageCache.shared.loadImage(from: url, maxPixelSize: maxPixelSize)
        }
    }

    @ViewBuilder
    private var fallbackCover: some View {
        if eInkMode {
            ZStack {
                Color.white
                if !compact {
                    RoundedRectangle(cornerRadius: 3)
                        .strokeBorder(Color.black.opacity(0.65), lineWidth: 0.8)
                        .padding(6)
                }
                VStack(spacing: compact ? 2 : 6) {
                    if !compact, let fmt = formatLabel, !fmt.isEmpty {
                        Text(fmt)
                            .font(.system(size: 8.5, weight: .bold, design: .monospaced))
                            .foregroundStyle(Color.black)
                            .padding(.horizontal, 5)
                            .padding(.vertical, 1.5)
                            .overlay(Capsule().stroke(Color.black, lineWidth: 0.8))
                    }
                    Spacer(minLength: 2)
                    Text(title)
                        .font(.system(size: compact ? 10 : 12.5, weight: .semibold, design: .serif))
                        .foregroundStyle(Color.black)
                        .multilineTextAlignment(.center)
                        .lineLimit(compact ? 2 : 4)
                        .padding(.horizontal, compact ? 4 : 10)
                    Spacer(minLength: 2)
                    if !compact && !author.isEmpty && author != "未知作者" {
                        Text(author)
                            .font(.system(size: 9.5, weight: .regular))
                            .foregroundStyle(Color(uiColor: UIColor(hex: 0x222222)))
                            .lineLimit(1)
                            .padding(.horizontal, 10)
                            .padding(.bottom, 4)
                    }
                }
                .padding(.vertical, compact ? 4 : 8)
            }
        } else {
            let tone = bookclothColors
            ZStack {
                LinearGradient(
                    colors: [tone.top, tone.bottom],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )

                if !compact {
                    RoundedRectangle(cornerRadius: 4)
                        .strokeBorder(tone.accent.opacity(0.32), lineWidth: 0.8)
                        .padding(7)
                }

                VStack(spacing: compact ? 2 : 6) {
                    if !compact {
                        Rectangle()
                            .fill(tone.accent.opacity(0.45))
                            .frame(width: 22, height: 1.5)
                            .padding(.top, 6)
                    }
                    Spacer(minLength: 2)
                    Text(title)
                        .font(.system(size: compact ? 10 : 12.5, weight: .semibold, design: .serif))
                        .foregroundStyle(Color(uiColor: UIColor(hex: 0xFAF8F5)))
                        .multilineTextAlignment(.center)
                        .lineLimit(compact ? 2 : 4)
                        .padding(.horizontal, compact ? 4 : 11)
                    Spacer(minLength: 2)
                    if !compact && !author.isEmpty && author != "未知作者" {
                        Text(author)
                            .font(.system(size: 9.5, weight: .medium))
                            .foregroundStyle(tone.accent.opacity(0.88))
                            .lineLimit(1)
                            .padding(.horizontal, 10)
                            .padding(.bottom, 6)
                    }
                }
                .padding(.vertical, compact ? 3 : 6)

                if showSpineCrease {
                    BookSpineHighlightOverlay(eInkMode: false)
                }
            }
        }
    }
}

// MARK: - Document Picker

enum ActiveDocumentPicker: String, Identifiable {
    case bookFiles
    case bookFolder
    case fontFiles
    case fontFolder

    var id: String { rawValue }
}

struct DocumentPickerRepresentable: UIViewControllerRepresentable {
    var mode: ActiveDocumentPicker
    var onPickURLs: ([URL]) -> Void
    var onCancel: () -> Void = {}

    func makeCoordinator() -> Coordinator {
        Coordinator(onPickURLs: onPickURLs, onCancel: onCancel)
    }

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let contentTypes: [UTType]
        let allowsMultiple: Bool
        let asCopy: Bool

        switch mode {
        case .bookFiles:
            contentTypes = [.item, .data]
            allowsMultiple = true
            asCopy = false
        case .bookFolder, .fontFolder:
            contentTypes = [.folder]
            allowsMultiple = false
            asCopy = false
        case .fontFiles:
            contentTypes = [.font, .item]
            allowsMultiple = true
            asCopy = false
        }

        let picker: UIDocumentPickerViewController
        if asCopy {
            picker = UIDocumentPickerViewController(forOpeningContentTypes: contentTypes, asCopy: true)
        } else {
            picker = UIDocumentPickerViewController(forOpeningContentTypes: contentTypes)
        }
        picker.allowsMultipleSelection = allowsMultiple
        picker.shouldShowFileExtensions = true
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}

    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        let onPickURLs: ([URL]) -> Void
        let onCancel: () -> Void

        init(onPickURLs: @escaping ([URL]) -> Void, onCancel: @escaping () -> Void) {
            self.onPickURLs = onPickURLs
            self.onCancel = onCancel
        }

        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            onPickURLs(urls)
        }

        func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
            onCancel()
        }
    }
}

// MARK: - Numeric Slider Control (with Stepper & iPhone Keyboard Dismiss)

struct NumericSliderControl: View {
    let label: String
    let unit: String
    let value: Float
    let range: ClosedRange<Float>
    let decimals: Int
    var step: Float? = nil
    var eInkMode: Bool = false
    var palette: ReadifyPalette? = nil
    let onValueChange: (Float) -> Void

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var textValue: String = ""
    @FocusState private var isFocused: Bool

    private var activePalette: ReadifyPalette {
        palette ?? ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
    }

    private func formatVal(_ v: Float) -> String {
        if decimals == 0 {
            return "\(Int(v.rounded()))"
        }
        return String(format: "%.\(decimals)f", v)
    }

    private func commitText() {
        let trimmed = textValue.trimmingCharacters(in: .whitespacesAndNewlines)
        if let parsed = Float(trimmed) {
            let clamped = min(range.upperBound, max(range.lowerBound, parsed))
            onValueChange(clamped)
            textValue = formatVal(clamped)
        } else {
            textValue = formatVal(value)
        }
    }

    private func stepBy(_ delta: Float) {
        isFocused = false
        let factor = powf(10.0, Float(decimals))
        let raw = ((value + delta) * factor).rounded() / factor
        let clamped = min(range.upperBound, max(range.lowerBound, raw))
        onValueChange(clamped)
        textValue = formatVal(clamped)
    }

    var body: some View {
        let p = activePalette
        VStack(alignment: .leading, spacing: 6) {
            let labelView = Text(label)
                .font(.subheadline.weight(.medium))
                .foregroundStyle(p.textPrimary)
                .fixedSize(horizontal: false, vertical: true)
            let controlsView = HStack(spacing: 6) {
                if let step {
                    Button {
                        stepBy(-step)
                    } label: {
                        Image(systemName: "minus")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(p.textPrimary)
                            .frame(minWidth: 30, minHeight: 30)
                            .background(p.surfaceContainer)
                            .clipShape(Circle())
                            .overlay(Circle().strokeBorder(p.border, lineWidth: p.borderWidth))
                    }
                    .buttonStyle(.plain)
                    .disabled(value <= range.lowerBound)
                }

                TextField("", text: $textValue)
                    .keyboardType(decimals > 0 ? .decimalPad : .numberPad)
                    .multilineTextAlignment(.center)
                    .font(.subheadline.monospacedDigit().weight(.semibold))
                    .foregroundStyle(p.textPrimary)
                    .focused($isFocused)
                    .padding(.horizontal, 6)
                    .padding(.vertical, 4)
                    .frame(minWidth: 68, maxWidth: dynamicTypeSize.isAccessibilitySize ? .infinity : 96, minHeight: 32)
                    .fixedSize(horizontal: false, vertical: true)
                    .background(p.surfaceContainer)
                    .overlay(
                        RoundedRectangle(cornerRadius: 8)
                            .strokeBorder(isFocused ? p.controlTint : p.border, lineWidth: isFocused ? 1.5 : p.borderWidth)
                    )
                    .clipShape(RoundedRectangle(cornerRadius: 8))
                    .onChange(of: textValue) { newVal in
                        let filtered = newVal.filter { $0.isNumber || (decimals > 0 && $0 == ".") }
                        if filtered.filter({ $0 == "." }).count <= 1 {
                            if filtered != newVal { textValue = filtered }
                            if let parsed = Float(filtered), range.contains(parsed) {
                                onValueChange(parsed)
                            }
                        }
                    }
                    .onChange(of: isFocused) { focused in
                        if !focused { commitText() }
                    }

                if let step {
                    Button {
                        stepBy(step)
                    } label: {
                        Image(systemName: "plus")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(p.textPrimary)
                            .frame(minWidth: 30, minHeight: 30)
                            .background(p.surfaceContainer)
                            .clipShape(Circle())
                            .overlay(Circle().strokeBorder(p.border, lineWidth: p.borderWidth))
                    }
                    .buttonStyle(.plain)
                    .disabled(value >= range.upperBound)
                }

                Text(unit)
                    .font(.caption)
                    .foregroundStyle(p.textSecondary)
                    .fixedSize()

                if isFocused {
                    Button {
                        commitText()
                        isFocused = false
                    } label: {
                        Text("完成")
                            .font(.caption.weight(.bold))
                            .foregroundStyle(p.onControlTint)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 6)
                            .background(p.controlTint)
                            .clipShape(Capsule())
                    }
                    .buttonStyle(.plain)
                }
            }

            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 6) {
                    labelView
                    controlsView
                }
            } else {
                HStack(spacing: 8) {
                    labelView
                    Spacer(minLength: 6)
                    controlsView
                }
            }

            Slider(
                value: Binding(
                    get: { Double(min(range.upperBound, max(range.lowerBound, value))) },
                    set: { newV in
                        isFocused = false
                        let f = Float(newV)
                        onValueChange(f)
                        textValue = formatVal(f)
                    }
                ),
                in: Double(range.lowerBound)...Double(range.upperBound)
            )
            .tint(p.controlTint)
        }
        .onAppear {
            textValue = formatVal(value)
        }
        .onChange(of: value) { newVal in
            if !isFocused {
                textValue = formatVal(newVal)
            }
        }
    }
}

// MARK: - Selectable Chip & Reusable Header / Empty / Action Components

struct SelectableChip: View {
    let label: String
    var systemImage: String? = nil
    let selected: Bool
    var eInkMode: Bool = false
    var palette: ReadifyPalette? = nil
    let action: () -> Void

    @Environment(\.colorScheme) private var colorScheme

    private var activePalette: ReadifyPalette {
        palette ?? ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
    }

    var body: some View {
        let p = activePalette
        Button(action: action) {
            HStack(spacing: 4) {
                if let systemImage {
                    Image(systemName: systemImage)
                        .font(.system(size: 11.5, weight: selected ? .semibold : .medium))
                }
                Text(label)
                    .font(.caption.weight(selected ? .semibold : .medium))
                    .lineLimit(1)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 7)
            .frame(minHeight: 33)
            .foregroundStyle(selected ? p.onControlTint : p.textPrimary)
            .background(selected ? p.controlTint : p.surfaceContainer)
            .clipShape(Capsule())
            .overlay(
                Capsule()
                    .strokeBorder(selected ? p.controlTint : p.border, lineWidth: p.isEInk ? 1.25 : 0.85)
            )
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }
}

struct HeaderIconButton: View {
    let systemImage: String
    let accessibilityTitle: String
    var isActive: Bool = false
    var showBadgeDot: Bool = false
    var eInkMode: Bool = false
    var palette: ReadifyPalette? = nil
    var size: CGFloat = 40
    let action: () -> Void

    @Environment(\.colorScheme) private var colorScheme

    private var activePalette: ReadifyPalette {
        palette ?? ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
    }

    var body: some View {
        let p = activePalette
        Button(action: action) {
            ZStack(alignment: .topTrailing) {
                Image(systemName: systemImage)
                    .font(.system(size: 16.5, weight: isActive ? .semibold : .medium))
                    .foregroundStyle(isActive ? p.onControlTint : p.textPrimary)
                    .frame(width: size, height: size)
                    .background(isActive ? p.controlTint : p.surfaceContainer)
                    .clipShape(Circle())
                    .overlay(
                        Circle()
                            .strokeBorder(isActive ? p.controlTint : p.border, lineWidth: p.isEInk ? 1.25 : 0.8)
                    )

                if showBadgeDot {
                    Circle()
                        .fill(p.isEInk ? Color.black : p.accentAmber)
                        .frame(width: 8, height: 8)
                        .overlay(Circle().stroke(p.background, lineWidth: 1.5))
                        .offset(x: -1, y: 1)
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(accessibilityTitle)
    }
}

struct ReadifyEmptyStateView<Actions: View>: View {
    let systemImage: String
    let title: String
    var subtitle: String? = nil
    var footnote: String? = nil
    var eInkMode: Bool = false
    var palette: ReadifyPalette? = nil
    @ViewBuilder var actions: () -> Actions

    @Environment(\.colorScheme) private var colorScheme

    init(
        systemImage: String,
        title: String,
        subtitle: String? = nil,
        footnote: String? = nil,
        eInkMode: Bool = false,
        palette: ReadifyPalette? = nil,
        @ViewBuilder actions: @escaping () -> Actions
    ) {
        self.systemImage = systemImage
        self.title = title
        self.subtitle = subtitle
        self.footnote = footnote
        self.eInkMode = eInkMode
        self.palette = palette
        self.actions = actions
    }

    private var activePalette: ReadifyPalette {
        palette ?? ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
    }

    var body: some View {
        let p = activePalette
        VStack(spacing: 12) {
            ZStack {
                Circle()
                    .fill(p.surfaceContainer)
                    .frame(width: 72, height: 72)
                    .overlay(Circle().strokeBorder(p.border, lineWidth: p.borderWidth))
                Image(systemName: systemImage)
                    .font(.system(size: 28, weight: .medium))
                    .foregroundStyle(p.isEInk ? p.textPrimary : p.primary)
            }

            Text(title)
                .font(.headline.weight(.bold))
                .foregroundStyle(p.textPrimary)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)

            if let subtitle, !subtitle.isEmpty {
                Text(subtitle)
                    .font(.subheadline)
                    .foregroundStyle(p.textSecondary)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: 420)
            }

            if let footnote, !footnote.isEmpty {
                Text(footnote)
                    .font(.caption)
                    .foregroundStyle(p.textSecondary)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: 400)
            }

            actions()
                .padding(.top, 4)
        }
        .padding(28)
        .frame(maxWidth: .infinity)
    }
}

extension ReadifyEmptyStateView where Actions == EmptyView {
    init(
        systemImage: String,
        title: String,
        subtitle: String? = nil,
        footnote: String? = nil,
        eInkMode: Bool = false,
        palette: ReadifyPalette? = nil
    ) {
        self.init(
            systemImage: systemImage,
            title: title,
            subtitle: subtitle,
            footnote: footnote,
            eInkMode: eInkMode,
            palette: palette,
            actions: { EmptyView() }
        )
    }
}

struct BottomMenuActionButton: View {
    let systemImage: String
    let label: String
    let tint: Color
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            VStack(spacing: 4) {
                Image(systemName: systemImage)
                    .font(.system(size: 18.5, weight: .medium))
                Text(label)
                    .font(.caption2.weight(.medium))
                    .lineLimit(1)
            }
            .foregroundStyle(tint)
            .frame(minWidth: 56, minHeight: 44)
            .padding(.horizontal, 8)
            .padding(.vertical, 4)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

// MARK: - Theme & E-Ink Safe Tap Zone Editor Sheet

struct TapZoneEditorSheet: View {
    let tapZones: [TapAction]
    var leftPresetTitle: String = "套用橫書預設"
    var rightPresetTitle: String = "套用直書預設"
    var eInkMode: Bool = false
    let onUpdateTapZones: ([TapAction]) -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    private var palette: ReadifyPalette {
        ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
    }

    var body: some View {
        let p = palette
        NavigationStack {
            VStack(spacing: 16) {
                Text("點一下任一區域即可切換動作：上一頁 · 下一頁 · 呼叫選單")
                    .font(.footnote)
                    .foregroundStyle(p.textSecondary)
                    .multilineTextAlignment(.center)

                VStack(spacing: 8) {
                    ForEach(0..<3, id: \.self) { row in
                        HStack(spacing: 8) {
                            ForEach(0..<3, id: \.self) { col in
                                let idx = row * 3 + col
                                let action = idx < tapZones.count ? tapZones[idx] : .TOGGLE_MENU
                                let style = cellStyle(for: action)
                                Button {
                                    var updated = tapZones.count == 9 ? tapZones : ReaderSettings.defaultVerticalTapZones()
                                    let next: TapAction
                                    switch action {
                                    case .PREV_PAGE: next = .NEXT_PAGE
                                    case .NEXT_PAGE: next = .TOGGLE_MENU
                                    case .TOGGLE_MENU: next = .PREV_PAGE
                                    }
                                    updated[idx] = next
                                    onUpdateTapZones(updated)
                                } label: {
                                    VStack(spacing: 5) {
                                        Image(systemName: symbolName(for: action))
                                            .font(.system(size: 16, weight: .bold))
                                        Text(action.label)
                                            .font(.footnote.weight(.bold))
                                    }
                                    .foregroundStyle(style.fg)
                                    .frame(maxWidth: .infinity)
                                    .frame(height: 70)
                                    .background(style.bg)
                                    .clipShape(RoundedRectangle(cornerRadius: 12))
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 12)
                                            .strokeBorder(
                                                style.border,
                                                style: StrokeStyle(
                                                    lineWidth: p.isEInk ? 1.5 : 1.1,
                                                    dash: (p.isEInk && action == .TOGGLE_MENU) ? [5, 3] : []
                                                )
                                            )
                                    )
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }

                HStack(spacing: 10) {
                    Button {
                        onUpdateTapZones(ReaderSettings.defaultHorizontalTapZones())
                    } label: {
                        Label(leftPresetTitle, systemImage: "arrow.left.and.right")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(p.textPrimary)
                            .frame(maxWidth: .infinity, minHeight: 42)
                            .background(p.surfaceContainer)
                            .clipShape(RoundedRectangle(cornerRadius: 10))
                            .overlay(
                                RoundedRectangle(cornerRadius: 10)
                                    .strokeBorder(p.border, lineWidth: p.borderWidth)
                            )
                    }
                    .buttonStyle(.plain)

                    Button {
                        onUpdateTapZones(ReaderSettings.defaultVerticalTapZones())
                    } label: {
                        Label(rightPresetTitle, systemImage: "text.alignright")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(p.textPrimary)
                            .frame(maxWidth: .infinity, minHeight: 42)
                            .background(p.surfaceContainer)
                            .clipShape(RoundedRectangle(cornerRadius: 10))
                            .overlay(
                                RoundedRectangle(cornerRadius: 10)
                                    .strokeBorder(p.border, lineWidth: p.borderWidth)
                            )
                    }
                    .buttonStyle(.plain)
                }

                Spacer(minLength: 0)
            }
            .padding(20)
            .background(p.background.ignoresSafeArea())
            .navigationTitle("自訂九宮格點擊區域")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                        .fontWeight(.semibold)
                }
            }
        }
        .showsSaveNotice(eInkMode: eInkMode)
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }

    private func symbolName(for action: TapAction) -> String {
        switch action {
        case .PREV_PAGE: return "arrow.left"
        case .NEXT_PAGE: return "arrow.right"
        case .TOGGLE_MENU: return "line.3.horizontal"
        }
    }

    private func cellStyle(for action: TapAction) -> (bg: Color, fg: Color, border: Color) {
        if eInkMode {
            switch action {
            case .PREV_PAGE:
                return (.white, .black, .black)
            case .NEXT_PAGE:
                return (.black, .white, .black)
            case .TOGGLE_MENU:
                return (Color(uiColor: UIColor(hex: 0xEFEFEF)), .black, .black)
            }
        }
        let isDark = colorScheme == .dark
        switch action {
        case .PREV_PAGE:
            return isDark
                ? (Color(uiColor: UIColor(hex: 0x1A2938)), Color(uiColor: UIColor(hex: 0xC4DCF5)), Color(uiColor: UIColor(hex: 0x3A5878)))
                : (Color(uiColor: UIColor(hex: 0xE7EFF7)), Color(uiColor: UIColor(hex: 0x1A3654)), Color(uiColor: UIColor(hex: 0x99B4D1)))
        case .NEXT_PAGE:
            return isDark
                ? (Color(uiColor: UIColor(hex: 0x123E39)), Color(uiColor: UIColor(hex: 0xB8F0E8)), Color(uiColor: UIColor(hex: 0x2D7D74)))
                : (Color(uiColor: UIColor(hex: 0xD4EBE8)), Color(uiColor: UIColor(hex: 0x073B36)), Color(uiColor: UIColor(hex: 0x6EB3AA)))
        case .TOGGLE_MENU:
            return isDark
                ? (Color(uiColor: UIColor(hex: 0x352818)), Color(uiColor: UIColor(hex: 0xF5D5AD)), Color(uiColor: UIColor(hex: 0x735430)))
                : (Color(uiColor: UIColor(hex: 0xF5E8D5)), Color(uiColor: UIColor(hex: 0x613811)), Color(uiColor: UIColor(hex: 0xD4AE7D)))
        }
    }
}

// MARK: - Toast Banner

struct ToastBannerView: View {
    let message: String
    var eInkMode: Bool = false

    var body: some View {
        Text(message)
            .font(.footnote.weight(.semibold))
            .foregroundStyle(eInkMode ? Color.black : Color(uiColor: UIColor(hex: 0xF4F6F5)))
            .multilineTextAlignment(.center)
            .padding(.horizontal, 16)
            .padding(.vertical, 9)
            .background(
                eInkMode
                    ? Color.white
                    : Color(uiColor: UIColor(hex: 0x181C1E)).opacity(0.94)
            )
            .clipShape(Capsule())
            .overlay(
                Capsule()
                    .strokeBorder(
                        eInkMode ? Color.black : Color.white.opacity(0.16),
                        lineWidth: eInkMode ? 1.5 : 0.6
                    )
            )
            .shadow(color: eInkMode ? .clear : .black.opacity(0.22), radius: 8, y: 3)
    }
}
