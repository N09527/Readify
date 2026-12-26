import SwiftUI

extension View {
    func studyCard(_ p: ReadifyPalette, padding: CGFloat = 16) -> some View {
        self
            .padding(padding)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(p.surface)
            .clipShape(RoundedRectangle(cornerRadius: 14))
            .overlay(
                RoundedRectangle(cornerRadius: 14)
                    .strokeBorder(p.border, lineWidth: p.borderWidth)
            )
    }
}

/// A page that opens from the study tab.
struct StudySubpage<Content: View>: View {
    let title: String
    let palette: ReadifyPalette
    @ViewBuilder let content: () -> Content

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                content()
            }
            .frame(maxWidth: 700, alignment: .leading)
            .frame(maxWidth: .infinity)
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
        }
        .scrollDismissesKeyboard(.interactively)
        .background(palette.background.ignoresSafeArea())
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(palette.background, for: .navigationBar)
    }
}

/// A row that leads somewhere else. Put it in a `Button`.
struct StudyRowLabel: View {
    let title: String
    let subtitle: String
    let systemImage: String
    var badge: String? = nil
    let palette: ReadifyPalette

    var body: some View {
        let p = palette
        HStack(spacing: 12) {
            Image(systemName: systemImage)
                .font(.body)
                .foregroundStyle(p.isEInk ? p.textPrimary : p.primary)
                .frame(width: 26)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(p.textPrimary)
                Text(subtitle)
                    .font(.caption)
                    .foregroundStyle(p.textSecondary)
                    .multilineTextAlignment(.leading)
            }
            Spacer(minLength: 4)
            if let badge {
                Text(badge)
                    .font(.caption2.weight(.bold))
                    .foregroundStyle(p.onPrimaryContainer)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(p.primaryContainer)
                    .clipShape(Capsule())
                    .overlay(Capsule().strokeBorder(p.border, lineWidth: p.borderWidth))
                    .fixedSize()
            }
            Image(systemName: "chevron.right")
                .font(.caption.weight(.bold))
                .foregroundStyle(p.textSecondary)
                .accessibilityHidden(true)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
        .contentShape(Rectangle())
    }
}

struct StudyToggleRow: View {
    let title: String
    let subtitle: String
    @Binding var isOn: Bool
    let palette: ReadifyPalette

    var body: some View {
        Toggle(isOn: $isOn) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(palette.textPrimary)
                Text(subtitle)
                    .font(.caption2)
                    .foregroundStyle(palette.textSecondary)
            }
        }
        .tint(palette.controlTint)
    }
}

/// The result or progress of the last action, whichever page started it.
struct StudyStatusBanner: View {
    let message: String
    let isError: Bool
    let isBusy: Bool
    let palette: ReadifyPalette

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorSchemeContrast) private var contrast

    /// Stands in for the moving progress bar when animations are off.
    private var showsStaticProgress: Bool {
        isBusy && !ReadifyMotion(eInkMode: palette.isEInk, reduceMotion: reduceMotion).isOn
    }

    private var systemImage: String {
        if showsStaticProgress { return "arrow.triangle.2.circlepath" }
        return isError ? "exclamationmark.triangle.fill" : "checkmark.circle.fill"
    }

    var body: some View {
        let p = palette
        VStack(alignment: .leading, spacing: 6) {
            HStack(alignment: .top, spacing: 8) {
                Image(systemName: systemImage)
                    .font(.footnote)
                    .foregroundStyle(p.isEInk ? Color.black : (isError ? p.danger : p.primary))
                Text(message)
                    .font(.footnote)
                    .foregroundStyle(p.isEInk ? Color.black : (isError ? p.danger : p.textPrimary))
                Spacer(minLength: 0)
            }
            if isBusy && !showsStaticProgress {
                ProgressView()
                    .progressViewStyle(.linear)
                    .tint(p.controlTint)
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            p.isEInk
                ? p.surfaceContainer
                : (isError ? p.danger.opacity(0.12) : p.primaryContainer.opacity(0.6))
        )
        .clipShape(RoundedRectangle(cornerRadius: 12))
        .overlay(
            RoundedRectangle(cornerRadius: 12)
                .strokeBorder(p.isEInk ? Color.black : (isError ? p.danger.opacity(contrast == .increased ? 1 : 0.45) : p.border), lineWidth: p.borderWidth)
        )
    }
}
