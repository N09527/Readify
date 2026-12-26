import SwiftUI

/// Sections of the text reader's full settings layer.
enum ReaderSettingsTab: CaseIterable {
    case themeAndTurn, layout, typography

    var label: String {
        switch self {
        case .themeAndTurn: return "主題與翻頁"
        case .layout: return "版面"
        case .typography: return "字體與字級"
        }
    }
}

/// Every setting of the text reader panel, in display order.
/// The panel renders from this list, so each setting has exactly one place.
enum TextPanelItem: CaseIterable {
    case fontSize, quickFonts, themeSwatches
    case pageTurnAnimation, spineShadow, eInkMode, volumeKeys, tapZones
    case writingMode, verticalNaturalSwipe, dualPage, chineseConversion, marginHorizontal, marginVertical
    case fontBold, letterSpacing, lineSpacing, paragraphSpacing, paragraphIndent, fontList

    /// Nil for the quick layer.
    var tab: ReaderSettingsTab? {
        switch self {
        case .fontSize, .quickFonts, .themeSwatches:
            return nil
        case .pageTurnAnimation, .spineShadow, .eInkMode, .volumeKeys, .tapZones:
            return .themeAndTurn
        case .writingMode, .verticalNaturalSwipe, .dualPage, .chineseConversion, .marginHorizontal, .marginVertical:
            return .layout
        case .fontBold, .letterSpacing, .lineSpacing, .paragraphSpacing, .paragraphIndent, .fontList:
            return .typography
        }
    }

    /// Items shown in `tab`, or in the quick layer when it is nil.
    static func visible(in tab: ReaderSettingsTab?, vertical: Bool) -> [TextPanelItem] {
        allCases.filter { $0.tab == tab && ($0 != .verticalNaturalSwipe || vertical) }
    }
}

/// Sections of the comic and PDF panel. `bookType` and `general` make up the full layer.
enum VisualPanelSection {
    case quick, bookType, general
}

/// Every setting of the comic and PDF panel, which the online reader also uses, in display order.
enum VisualPanelItem: CaseIterable {
    case appTheme
    case comicDirection, pdfAutoCrop, pdfNightInvert, pdfReflow, dualPage
    case presentationMode, pageTurnAnimation, spineShadow, volumeKeys, eInkMode

    var section: VisualPanelSection {
        switch self {
        case .appTheme: return .quick
        case .comicDirection, .pdfAutoCrop, .pdfNightInvert, .pdfReflow, .dualPage: return .bookType
        case .presentationMode, .pageTurnAnimation, .spineShadow, .volumeKeys, .eInkMode: return .general
        }
    }

    static func visible(in section: VisualPanelSection, isPdf: Bool, canReflow: Bool, canScroll: Bool) -> [VisualPanelItem] {
        allCases.filter { item in
            guard item.section == section else { return false }
            switch item {
            case .comicDirection: return !isPdf
            case .pdfAutoCrop, .pdfNightInvert: return isPdf
            case .pdfReflow: return isPdf && canReflow
            case .presentationMode: return canScroll
            default: return true
            }
        }
    }
}

/// Fonts offered in the quick layer: the first `limit` scanned fonts. A selected font further down the list takes the
/// first slot, so that the active choice is always visible.
func quickFontChoices(_ available: [LocalFontItem], selectedPath: String?, limit: Int = 4) -> [LocalFontItem] {
    let head = Array(available.prefix(limit))
    guard let selected = available.first(where: { $0.pathOrUri == selectedPath }), !head.contains(selected) else {
        return head
    }
    return [selected] + head.prefix(limit - 1)
}

/// Give these ids to the views that the panel scrolls to.
enum ReaderSettingsAnchor: Hashable {
    case quickLayer, fullLayer, fontList
}

/// Collapsed on every opening of the panel. Expanding scrolls the requested section into view.
struct ReaderSettingsLayersState: Equatable {
    struct ScrollRequest: Equatable {
        let anchor: ReaderSettingsAnchor
        /// Makes a repeated request for the same anchor a new one.
        let serial: Int
    }

    private(set) var isExpanded = false
    private(set) var scrollRequest: ScrollRequest?

    mutating func expand(to anchor: ReaderSettingsAnchor = .fullLayer) {
        isExpanded = true
        request(anchor)
    }

    mutating func collapse() {
        isExpanded = false
        request(.quickLayer)
    }

    private mutating func request(_ anchor: ReaderSettingsAnchor) {
        scrollRequest = ScrollRequest(anchor: anchor, serial: (scrollRequest?.serial ?? 0) + 1)
    }
}

/// Two-layer body shared by the text and the comic/PDF settings panels. `content` is the scroll view: it always shows
/// the quick layer, and the full layer under it while `state.isExpanded`. "更多設定" stays pinned below it.
/// E-Ink and reduced motion jump-cut.
struct ReaderSettingsLayers<Content: View>: View {
    @Binding var state: ReaderSettingsLayersState
    let palette: ReadifyPalette
    @ViewBuilder let content: () -> Content

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var motion: ReadifyMotion {
        ReadifyMotion(eInkMode: palette.isEInk, reduceMotion: reduceMotion)
    }

    var body: some View {
        let p = palette
        let accent = p.isEInk ? p.textPrimary : p.primary
        VStack(spacing: 0) {
            ScrollViewReader { proxy in
                content()
                    .onChange(of: state.scrollRequest) { request in
                        guard let request else { return }
                        // The newly shown layer has to be laid out first.
                        DispatchQueue.main.async {
                            motion.perform(.easeOut(duration: 0.18)) {
                                proxy.scrollTo(request.anchor, anchor: .top)
                            }
                        }
                    }
            }

            Rectangle()
                .fill(p.border)
                .frame(height: p.borderWidth)

            Button {
                motion.perform(.easeOut(duration: 0.18)) {
                    if state.isExpanded { state.collapse() } else { state.expand() }
                }
            } label: {
                HStack {
                    Text(state.isExpanded ? "收合更多設定" : "更多設定")
                        .font(.subheadline.weight(.bold))
                    Spacer()
                    Image(systemName: state.isExpanded ? "chevron.up" : "chevron.down")
                        .font(.caption.weight(.bold))
                        .accessibilityHidden(true)
                }
                .foregroundStyle(accent)
                .padding(.horizontal, 18)
                .frame(maxWidth: .infinity, minHeight: 48)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .background(p.surface)
        }
    }
}
