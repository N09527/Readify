import SwiftUI

/// The book the reading tab would open, one tap away.
struct ContinueReadingCard: View {
    let book: BookItem
    let position: String
    let coverURL: URL?
    let palette: ReadifyPalette
    let onContinue: () -> Void

    var body: some View {
        let p = palette
        HStack(spacing: 12) {
            BookCoverArtworkView(
                title: book.title,
                author: book.author,
                formatLabel: book.format.label,
                coverURL: coverURL,
                eInkMode: p.isEInk,
                maxPixelSize: 220,
                showSpineCrease: true,
                compact: true
            )
            .frame(width: 44, height: 62)
            .clipShape(RoundedRectangle(cornerRadius: 5))
            .overlay(
                RoundedRectangle(cornerRadius: 5)
                    .strokeBorder(p.border, lineWidth: p.isEInk ? 1.25 : 0.6)
            )
            .accessibilityHidden(true)

            VStack(alignment: .leading, spacing: 4) {
                Text(book.title)
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(p.textPrimary)
                    .lineLimit(1)
                Text(position)
                    .font(.caption)
                    .foregroundStyle(p.textSecondary)
                    .lineLimit(1)
                progressBar
            }
            .accessibilityElement(children: .combine)

            Button(action: onContinue) {
                Text("繼續")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(p.onControlTint)
                    .padding(.horizontal, 16)
                    .frame(minHeight: 44)
                    .background(p.controlTint)
                    .clipShape(RoundedRectangle(cornerRadius: p.isEInk ? 6 : 22))
            }
            .buttonStyle(.plain)
            .accessibilityLabel("繼續閱讀「\(book.title)」")
        }
        .padding(10)
        .background(p.surface)
        .clipShape(RoundedRectangle(cornerRadius: p.isEInk ? 8 : 14))
        .overlay(
            RoundedRectangle(cornerRadius: p.isEInk ? 8 : 14)
                .strokeBorder(p.border, lineWidth: p.isEInk ? 1.5 : p.borderWidth)
        )
    }

    private var progressBar: some View {
        let p = palette
        return GeometryReader { geo in
            ZStack(alignment: .leading) {
                Capsule().fill(p.surfaceContainer)
                Capsule().fill(p.controlTint)
                    .frame(width: geo.size.width * CGFloat(min(0.99, max(0.02, book.readingProgress))))
            }
            .overlay {
                if p.isEInk {
                    Capsule().strokeBorder(Color.black, lineWidth: 0.7)
                }
            }
        }
        .frame(height: 4)
        .accessibilityHidden(true)
    }
}

/// 全部／本機／雲端. Changes without an animation, so there is nothing to switch off in E-Ink mode.
struct ShelfSourceTabs: View {
    let selected: ShelfSource
    let palette: ReadifyPalette
    let onSelect: (ShelfSource) -> Void

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 6)
        HStack(spacing: 0) {
            ForEach(ShelfSource.allCases) { source in
                tab(source)
            }
        }
        .clipShape(palette.isEInk ? shape : RoundedRectangle(cornerRadius: 0))
        .overlay {
            if palette.isEInk {
                shape.strokeBorder(Color.black, lineWidth: 1.5)
            }
        }
    }

    private func tab(_ source: ShelfSource) -> some View {
        let p = palette
        let isSelected = source == selected
        let color: Color = p.isEInk
            ? (isSelected ? Color.white : Color.black)
            : (isSelected ? p.primary : p.textSecondary)
        return Button {
            onSelect(source)
        } label: {
            Text(source.label)
                .font(.subheadline.weight(isSelected ? .bold : .medium))
                .foregroundStyle(color)
                .frame(maxWidth: .infinity, minHeight: 44)
                .background(p.isEInk && isSelected ? Color.black : Color.clear)
                .overlay(alignment: .bottom) {
                    if !p.isEInk {
                        Rectangle()
                            .fill(isSelected ? p.primary : p.border)
                            .frame(height: isSelected ? 2.5 : 0.75)
                    }
                }
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }
}

/// What the cloud library is doing, or what went wrong. Shown under the cloud tab only.
struct CloudShelfStatusRow: View {
    let state: CloudLibraryModel.State
    let palette: ReadifyPalette
    let onRetry: () -> Void

    var body: some View {
        if let text = state.busy ?? state.message {
            let p = palette
            let isError = state.busy == nil && state.isError
            HStack(spacing: 8) {
                Text(text)
                    .font(.footnote.weight(isError && p.isEInk ? .bold : .regular))
                    .foregroundStyle(isError ? p.danger : p.textPrimary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                if isError {
                    Button("重試", action: onRetry)
                        .font(.footnote.weight(.semibold))
                        .buttonStyle(.bordered)
                        .tint(p.isEInk ? Color.black : p.danger)
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(p.isEInk ? Color.white : p.surfaceContainer)
            .clipShape(RoundedRectangle(cornerRadius: p.isEInk ? 6 : 10))
            .overlay(
                RoundedRectangle(cornerRadius: p.isEInk ? 6 : 10)
                    .strokeBorder(isError ? p.danger : p.border, lineWidth: p.isEInk ? (isError ? 2 : 1.25) : p.borderWidth)
            )
        }
    }
}

/// A tap on a cloud book does nothing: there is no local copy to open. A long press offers to delete it.
struct CloudBookGridCard: View {
    let book: CloudOnlyBook
    let coverSize: ShelfCoverSize
    let palette: ReadifyPalette
    let enabled: Bool
    let onRetrieve: () -> Void
    let onDelete: () -> Void

    private var isLarge: Bool { coverSize == .LARGE || coverSize == .EXTRA_LARGE }

    private var titleFont: Font {
        switch coverSize {
        case .COMPACT: return .caption.weight(.semibold)
        case .STANDARD, .MEDIUM: return .footnote.weight(.semibold)
        case .LARGE, .EXTRA_LARGE: return .subheadline.weight(.semibold)
        }
    }

    private var subtitle: String {
        if !book.fileInCloud { return cloudFileMissingText }
        return book.author.isEmpty ? "未知作者" : book.author
    }

    var body: some View {
        let p = palette
        VStack(alignment: .leading, spacing: 6) {
            Color.clear
                .aspectRatio(0.70, contentMode: .fit)
                .overlay { cover }
                .clipShape(RoundedRectangle(cornerRadius: coverSize.cornerRadius))
                .overlay(
                    RoundedRectangle(cornerRadius: coverSize.cornerRadius)
                        .strokeBorder(p.border, lineWidth: p.isEInk ? 1.25 : 0.8)
                )

            Text(book.title)
                .font(titleFont)
                .foregroundStyle(p.textPrimary)
                .lineLimit(2)
                .multilineTextAlignment(.leading)

            Text(subtitle)
                .font(isLarge ? .caption : .caption2)
                .foregroundStyle(p.textSecondary)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
        }
        .contentShape(Rectangle())
        .contextMenu {
            if enabled {
                CloudBookDeleteButton(action: onDelete)
            }
        }
    }

    private var cover: some View {
        let p = palette
        return ZStack {
            BookCoverArtworkView(
                title: book.title,
                author: book.author,
                formatLabel: book.format.label,
                coverURL: nil,
                eInkMode: p.isEInk,
                maxPixelSize: 480,
                showSpineCrease: true,
                compact: false
            )
            VStack(spacing: 0) {
                HStack(alignment: .top) {
                    Text(book.format.label)
                        .font(.system(size: coverSize == .EXTRA_LARGE ? 11 : 9.5, weight: .semibold))
                        .foregroundStyle(p.isEInk ? Color.black : Color.white)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(p.isEInk ? Color.white : Color.black.opacity(0.68))
                        .clipShape(RoundedRectangle(cornerRadius: 4))
                        .overlay(
                            RoundedRectangle(cornerRadius: 4)
                                .strokeBorder(p.isEInk ? Color.black : Color.white.opacity(0.18), lineWidth: p.isEInk ? 1 : 0.5)
                        )
                    Spacer(minLength: 0)
                    CloudBadge(book: book, palette: p)
                }
                .padding(5)
                Spacer(minLength: 0)
                retrieveStrip
            }
        }
    }

    /// Lies over the bottom of the cover, so that a cloud card is as tall as a local one.
    private var retrieveStrip: some View {
        let p = palette
        let canRetrieve = enabled && book.fileInCloud
        let background: Color = canRetrieve ? p.controlTint : (p.isEInk ? Color.white : p.surfaceContainer)
        return Button(action: onRetrieve) {
            Label("取回", systemImage: "icloud.and.arrow.down")
                .font(.footnote.weight(.bold))
                .foregroundStyle(canRetrieve ? p.onControlTint : p.textPrimary)
                .frame(maxWidth: .infinity, minHeight: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!canRetrieve)
        // Outside the button, because a disabled button is drawn translucent.
        .background(background)
        .overlay(alignment: .top) {
            if p.isEInk {
                Rectangle().fill(Color.black).frame(height: 1.25)
            }
        }
        .accessibilityLabel("取回「\(book.title)」")
    }
}

struct CloudBookListRow: View {
    let book: CloudOnlyBook
    let palette: ReadifyPalette
    let enabled: Bool
    let onRetrieve: () -> Void
    let onDelete: () -> Void

    var body: some View {
        let p = palette
        let canRetrieve = enabled && book.fileInCloud
        HStack(spacing: 12) {
            BookCoverArtworkView(
                title: book.title,
                author: book.author,
                formatLabel: book.format.label,
                coverURL: nil,
                eInkMode: p.isEInk,
                maxPixelSize: 220,
                showSpineCrease: true,
                compact: true
            )
            .frame(width: 50, height: 70)
            .clipShape(RoundedRectangle(cornerRadius: 5))
            .overlay(
                RoundedRectangle(cornerRadius: 5)
                    .strokeBorder(p.border, lineWidth: p.isEInk ? 1.0 : 0.6)
            )

            VStack(alignment: .leading, spacing: 5) {
                Text(book.title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(p.textPrimary)
                    .lineLimit(1)
                Text(cloudBookDetails(book))
                    .font(.caption)
                    .foregroundStyle(p.textSecondary)
                    .lineLimit(2)
            }

            Spacer(minLength: 4)

            CloudBadge(book: book, palette: p)

            Button(action: onRetrieve) {
                Text("取回")
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(canRetrieve ? p.primary : p.textPrimary)
                    .frame(minWidth: 44, minHeight: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(!canRetrieve)
            .accessibilityLabel("取回「\(book.title)」")
        }
        .padding(11)
        .background(p.surface)
        .clipShape(RoundedRectangle(cornerRadius: 12))
        .overlay(
            RoundedRectangle(cornerRadius: 12)
                .strokeBorder(p.border, lineWidth: p.borderWidth)
        )
        .contentShape(Rectangle())
        .contextMenu {
            if enabled {
                CloudBookDeleteButton(action: onDelete)
            }
        }
    }
}

private struct CloudBookDeleteButton: View {
    let action: () -> Void

    var body: some View {
        Button(role: .destructive, action: action) {
            Label("從雲端書庫刪除…", systemImage: "trash")
        }
    }
}

private struct CloudBadge: View {
    let book: CloudOnlyBook
    let palette: ReadifyPalette

    var body: some View {
        let p = palette
        Image(systemName: book.fileInCloud ? "icloud.fill" : "icloud.slash.fill")
            .font(.system(size: 12, weight: .semibold))
            .foregroundStyle(p.isEInk ? Color.black : p.onPrimaryContainer)
            .padding(.horizontal, 6)
            .padding(.vertical, 4)
            .background(p.isEInk ? Color.white : p.primaryContainer)
            .clipShape(RoundedRectangle(cornerRadius: 8))
            .overlay(
                RoundedRectangle(cornerRadius: 8)
                    .strokeBorder(p.isEInk ? Color.black : Color.clear, lineWidth: 1.25)
            )
            .accessibilityLabel(book.fileInCloud ? "只存在雲端" : cloudFileMissingText)
    }
}
