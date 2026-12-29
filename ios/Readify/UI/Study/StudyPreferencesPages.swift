import SwiftUI

/// Both pages edit the same `ReaderSettings` as the reader and the shelf.
struct StudyReadingPreferencesPage: View {
    let settings: ReaderSettings
    let palette: ReadifyPalette
    let onChange: (ReaderSettings) -> Void

    var body: some View {
        let p = palette
        StudySubpage(title: "閱讀偏好", palette: p) {
            Text("與閱讀器共用同一份設定，變更即時生效。")
                .font(.caption)
                .foregroundStyle(p.textSecondary)

            VStack(alignment: .leading, spacing: 14) {
                StudyChoiceRow(
                    title: "文字方向", options: WritingMode.allCases, label: \.label,
                    selection: binding(\.writingMode), palette: p
                )
                if settings.writingMode == .VERTICAL {
                    toggle("直排依實體書方向滑動（向右滑＝下一頁）", \.verticalNaturalSwipe)
                }
                StudyChoiceRow(
                    title: settings.eInkMode ? "翻頁動畫（電子紙模式已自動關閉）" : "翻頁動畫",
                    options: PageTurnAnimation.allCases, label: \.label,
                    selection: binding(\.pageTurnAnimation), palette: p
                )
                toggle("雙頁中間仿真書脊陰影", \.showSpineShadow)
                toggle("音量鍵翻頁（支援藍牙翻頁器）", \.volumeKeyPageTurn)
                StudyChoiceRow(
                    title: "繁簡轉換", options: ChineseConvertMode.allCases, label: \.label,
                    selection: binding(\.chineseConvertMode), palette: p
                )
            }
            .studyCard(p)

            VStack(alignment: .leading, spacing: 14) {
                slider("字體大小", "pt", \.fontSizeSp, 12...48, decimals: 0, step: 1)
                toggle("字體加粗（粗體渲染，適用所有字體）", \.fontBold)
                slider("字距", "em", \.letterSpacingEm, 0...0.50, decimals: 2, step: 0.02)
                slider("行距倍率", "x", \.lineSpacingMultiplier, 1.10...3.00, decimals: 2, step: 0.05)
                slider("段落間距", "倍行高", \.paragraphSpacingEm, 0...3.00, decimals: 2, step: 0.10)
                StudyChoiceRow(
                    title: "段首縮排（每段開頭空幾字）", options: Array(0...4),
                    label: { $0 == 0 ? "不縮排" : "\($0) 字" },
                    selection: binding(\.paragraphIndentChars), palette: p
                )
                slider("每頁左右邊界", "pt", \.marginHorizontalDp, 0...80, decimals: 0, step: 2)
                slider("每頁上下邊界", "pt", \.marginVerticalDp, 0...96, decimals: 0, step: 2)
            }
            .studyCard(p)
        }
    }

    private func binding<Value>(_ field: WritableKeyPath<ReaderSettings, Value>) -> Binding<Value> {
        Binding(
            get: { settings[keyPath: field] },
            set: { value in
                var copy = settings
                copy[keyPath: field] = value
                onChange(copy)
            }
        )
    }

    private func toggle(_ title: String, _ field: WritableKeyPath<ReaderSettings, Bool>) -> some View {
        Toggle(title, isOn: binding(field))
            .font(.subheadline)
            .foregroundStyle(palette.textPrimary)
            .tint(palette.controlTint)
    }

    /// Same ranges and steps as in the reader.
    private func slider(
        _ label: String, _ unit: String, _ field: WritableKeyPath<ReaderSettings, Float>,
        _ range: ClosedRange<Float>, decimals: Int, step: Float
    ) -> some View {
        NumericSliderControl(
            label: label, unit: unit, value: settings[keyPath: field], range: range, decimals: decimals, step: step,
            eInkMode: settings.eInkMode, palette: palette
        ) { value in
            binding(field).wrappedValue = value
        }
    }
}

struct StudyAppearancePage: View {
    let settings: ReaderSettings
    let palette: ReadifyPalette
    let fontScanVersion: Int
    let onChange: (ReaderSettings) -> Void
    let onImportFontFiles: () -> Void
    let onPickFontsFolder: () -> Void

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var fonts: [LocalFontItem] = []
    @State private var isScanning = false
    @State private var rescans = 0

    var body: some View {
        let p = palette
        StudySubpage(title: "外觀與字體", palette: p) {
            VStack(alignment: .leading, spacing: 14) {
                StudyChoiceRow(
                    title: "介面主題", options: AppThemeMode.allCases, label: \.label,
                    selection: Binding<AppThemeMode?>(
                        get: { settings.eInkMode ? nil : settings.appThemeMode },
                        set: { mode in
                            if let mode { onChange(settings.applyingAppTheme(mode, eInk: false)) }
                        }
                    ),
                    palette: p
                )
                StudyToggleRow(
                    title: "電子紙模式（E-Ink 高對比）",
                    subtitle: "黑白高對比、無陰影，並停用翻頁動畫",
                    isOn: Binding(
                        get: { settings.eInkMode },
                        set: { onChange(settings.applyingAppTheme(settings.appThemeMode, eInk: $0)) }
                    ),
                    palette: p
                )
            }
            .studyCard(p)

            VStack(alignment: .leading, spacing: 8) {
                StudyChoiceRow(
                    title: "書封大小", options: ShelfCoverSize.allCases, label: \.label,
                    selection: Binding<ShelfCoverSize?>(
                        get: { settings.shelfCoverSize },
                        set: { size in
                            guard let size else { return }
                            var copy = settings
                            copy.shelfCoverSize = size
                            onChange(copy)
                        }
                    ),
                    palette: p
                )
                Text("套用至書架網格與線上瀏覽的書封。")
                    .font(.caption)
                    .foregroundStyle(p.textSecondary)
            }
            .studyCard(p)

            fontCard
        }
        .task(id: [String(fontScanVersion), String(rescans), settings.customFontFolderBookmark ?? ""]) {
            await scanFonts()
        }
    }

    private var fontCard: some View {
        let p = palette
        return VStack(alignment: .leading, spacing: 10) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("閱讀字體（自動讀取 Readify/Fonts）")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(p.textPrimary)
                    Text("目前：\(settings.customFontName ?? "系統預設明體")")
                        .font(.caption)
                        .foregroundStyle(p.textSecondary)
                }
                Spacer()
                HeaderIconButton(
                    systemImage: "arrow.clockwise", accessibilityTitle: "重新掃描字體",
                    eInkMode: p.isEInk, palette: p, size: 44
                ) {
                    rescans += 1
                }
            }

            let buttons = Group {
                Button(action: onImportFontFiles) {
                    Label("匯入字體檔", systemImage: "plus.circle")
                        .foregroundStyle(p.onControlTint)
                        .frame(maxWidth: dynamicTypeSize.isAccessibilitySize ? .infinity : nil)
                }
                .buttonStyle(.borderedProminent)
                .tint(p.controlTint)
                Button(action: onPickFontsFolder) {
                    Label("指定資料夾", systemImage: "folder")
                        .frame(maxWidth: dynamicTypeSize.isAccessibilitySize ? .infinity : nil)
                }
                .buttonStyle(.bordered)
                .tint(p.primary)
            }
            Group {
                if dynamicTypeSize.isAccessibilitySize {
                    VStack(alignment: .leading, spacing: 8) { buttons }
                } else {
                    HStack(spacing: 8) { buttons }
                }
            }
            .font(.subheadline.weight(.medium))

            Text(isScanning ? "掃描中…" : "共 \(fonts.count) 套自訂字體")
                .font(.caption)
                .foregroundStyle(p.textSecondary)

            fontRow("系統預設明體", selected: settings.customFontPath == nil) { select(nil) }
            ForEach(fonts) { font in
                Divider().overlay(p.border)
                fontRow(font.displayName, selected: settings.customFontPath == font.pathOrUri) { select(font) }
            }
        }
        .studyCard(p)
    }

    private func fontRow(_ name: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack {
                Text(name)
                    .font(.subheadline.weight(selected ? .semibold : .regular))
                    .foregroundStyle(palette.textPrimary)
                Spacer()
                if selected {
                    Image(systemName: "checkmark")
                        .font(.subheadline.weight(.bold))
                        .foregroundStyle(palette.isEInk ? palette.textPrimary : palette.primary)
                }
            }
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private func select(_ font: LocalFontItem?) {
        var copy = settings
        copy.customFontPath = font?.pathOrUri
        copy.customFontName = font?.displayName
        onChange(copy)
    }

    private func scanFonts() async {
        isScanning = true
        let bookmark = settings.customFontFolderBookmark
        let found = await Task.detached(priority: .utility) {
            FontManager.scanAvailableFonts(customFolderBookmark: bookmark)
        }.value
        guard !Task.isCancelled else { return }
        fonts = found
        isScanning = false
    }
}

/// A title above chips, of which one is selected.
private struct StudyChoiceRow<Option: Hashable>: View {
    let title: String
    let options: [Option]
    let label: (Option) -> String
    /// Nil when none of the options applies.
    @Binding var selection: Option?
    let palette: ReadifyPalette

    init(
        title: String, options: [Option], label: @escaping (Option) -> String, selection: Binding<Option?>,
        palette: ReadifyPalette
    ) {
        self.title = title
        self.options = options
        self.label = label
        _selection = selection
        self.palette = palette
    }

    init(
        title: String, options: [Option], label: @escaping (Option) -> String, selection: Binding<Option>,
        palette: ReadifyPalette
    ) {
        self.init(
            title: title, options: options, label: label,
            selection: Binding<Option?>(
                get: { selection.wrappedValue },
                set: { if let value = $0 { selection.wrappedValue = value } }
            ),
            palette: palette
        )
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title)
                .font(.subheadline.weight(.medium))
                .foregroundStyle(palette.textPrimary)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(options, id: \.self) { option in
                        SelectableChip(
                            label: label(option), selected: selection == option, eInkMode: palette.isEInk, palette: palette
                        ) {
                            selection = option
                        }
                        .accessibilityAddTraits(selection == option ? .isSelected : [])
                    }
                }
            }
        }
    }
}
