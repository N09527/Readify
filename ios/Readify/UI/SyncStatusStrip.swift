import SwiftUI

enum SyncStripKind {
    case syncing
    case error
    case unconfigured
    case synced
}

/// What the strip shows for a given sync state. Same wording and priority as Android's `resolveSyncStripModel`,
/// without its storage alert: iOS has no storage health source to read one from.
struct SyncStripModel: Equatable {
    let kind: SyncStripKind
    let primaryText: String
    let panelTitle: String
    let summaryText: String

    static func resolve(
        isSyncing: Bool,
        isError: Bool,
        statusMessage: String?,
        config: CloudSyncConfig,
        now: Date = Date(),
        timeZone: TimeZone = .current
    ) -> SyncStripModel {
        let status = nonBlank(statusMessage)

        if isSyncing {
            let headline = firstLine(status) ?? "正在背景同步…"
            return SyncStripModel(
                kind: .syncing,
                primaryText: headline,
                panelTitle: "正在同步",
                summaryText: status ?? headline
            )
        }

        if isError {
            let detail = status ?? nonBlank(config.lastSyncSummary)
            return SyncStripModel(
                kind: .error,
                primaryText: firstLine(detail) ?? "同步發生異常",
                panelTitle: "同步異常",
                summaryText: detail ?? "同步發生異常，請稍後重試或檢查同步設定。"
            )
        }

        guard config.isActiveProviderConfigured else {
            return SyncStripModel(
                kind: .unconfigured,
                primaryText: "未設定雲端同步",
                panelTitle: "尚未設定供應商",
                summaryText: "尚未完成 WebDAV、Google Drive 或 OneDrive 連線設定。"
            )
        }

        let provider = config.activeProvider.label
        let lastSummary = nonBlank(config.lastSyncSummary)
        guard config.lastSyncTimeMs > 0 else {
            return SyncStripModel(
                kind: .synced,
                primaryText: "已連線 · 尚未同步",
                panelTitle: "雲端同步（\(provider)）",
                summaryText: lastSummary ?? "已連線至 \(provider)，尚未執行過同步。"
            )
        }
        let time = formatTime(config.lastSyncTimeMs, now: now, timeZone: timeZone)
        if config.lastSyncErrorCount > 0 {
            return SyncStripModel(
                kind: .error,
                primaryText: "上次同步有 \(config.lastSyncErrorCount) 項異常 · \(time)",
                panelTitle: "同步異常",
                summaryText: ["上次同步：\(time)", lastSummary].compactMap { $0 }.joined(separator: " · ")
            )
        }
        return SyncStripModel(
            kind: .synced,
            primaryText: "已同步 · \(time)",
            panelTitle: "雲端同步（\(provider)）",
            summaryText: ["上次同步：\(time)", lastSummary].compactMap { $0 }.joined(separator: " · ")
        )
    }

    private static func nonBlank(_ text: String?) -> String? {
        let trimmed = text?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return trimmed.isEmpty ? nil : trimmed
    }

    private static func firstLine(_ text: String?) -> String? {
        text?.split(whereSeparator: \.isNewline).lazy.compactMap { nonBlank(String($0)) }.first
    }

    private static func formatTime(_ ms: Int64, now: Date, timeZone: TimeZone) -> String {
        let date = Date(timeIntervalSince1970: Double(ms) / 1000)
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = timeZone
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.calendar = calendar
        formatter.timeZone = timeZone
        formatter.dateFormat = calendar.isDate(date, inSameDayAs: now) ? "HH:mm" : "MM/dd HH:mm"
        return formatter.string(from: date)
    }
}

/// One-line sync status at the top of each tab. Tapping it opens a panel in place.
/// It only displays what `CloudSyncCoordinator` publishes and the stored configuration it is given.
struct SyncStatusStrip: View {
    let config: CloudSyncConfig
    let eInkMode: Bool
    let onSyncNow: () -> Void
    let onSetAutoSync: (Bool) -> Void
    /// Nil on the page that already is the sync settings.
    let onOpenSyncSettings: (() -> Void)?

    @ObservedObject private var coordinator = CloudSyncCoordinator.shared
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var expanded = false

    private var motion: ReadifyMotion {
        ReadifyMotion(eInkMode: eInkMode, reduceMotion: reduceMotion)
    }

    static func showsSyncSpinner(eInkMode: Bool, reduceMotion: Bool) -> Bool {
        ReadifyMotion(eInkMode: eInkMode, reduceMotion: reduceMotion).isOn
    }

    var body: some View {
        let p = ReadifyTheme.palette(eInkMode: eInkMode, colorScheme: colorScheme)
        let model = SyncStripModel.resolve(
            isSyncing: coordinator.isSyncing,
            isError: coordinator.isError,
            statusMessage: coordinator.statusMessage,
            config: config
        )
        VStack(spacing: 0) {
            header(model, p)
            if expanded {
                panel(model, p)
            }
            Rectangle()
                .fill(p.border)
                .frame(height: p.borderWidth)
        }
        .background(p.surface.ignoresSafeArea(edges: .top))
    }

    private func setExpanded(_ value: Bool) {
        motion.perform(.easeOut(duration: 0.18)) {
            expanded = value
        }
    }

    private func header(_ model: SyncStripModel, _ p: ReadifyPalette) -> some View {
        let openSettings = model.kind == .unconfigured ? onOpenSyncSettings : nil
        return Button {
            if let openSettings {
                expanded = false
                openSettings()
            } else {
                setExpanded(!expanded)
            }
        } label: {
            HStack(spacing: 8) {
                indicator(model.kind, p)
                Text(model.primaryText)
                    .font(.caption.weight(model.kind == .error ? .bold : .medium))
                    .foregroundStyle(model.kind == .error ? p.danger : p.textPrimary)
                    .lineLimit(dynamicTypeSize.isAccessibilitySize ? nil : 1)
                Spacer(minLength: 4)
                if openSettings != nil {
                    Text("去設定")
                        .font(.caption)
                        .foregroundStyle(p.textSecondary)
                }
                Image(systemName: openSettings != nil ? "chevron.right" : (expanded ? "chevron.up" : "chevron.down"))
                    .font(.caption2.weight(.bold))
                    .foregroundStyle(p.textSecondary)
            }
            .padding(.horizontal, 16)
            .frame(maxWidth: .infinity, minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("雲端同步狀態：\(model.primaryText)")
        .accessibilityHint(openSettings != nil ? "前往同步設定" : (expanded ? "收合同步面板" : "展開同步面板"))
    }

    private func panel(_ model: SyncStripModel, _ p: ReadifyPalette) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(model.panelTitle)
                .font(.subheadline.weight(.bold))
                .foregroundStyle(p.textPrimary)

            Text(model.summaryText)
                .font(.caption)
                .foregroundStyle(p.textSecondary)
                .lineLimit(dynamicTypeSize.isAccessibilitySize ? nil : 8)

            Divider().overlay(p.border)

            Toggle(isOn: Binding(get: { config.autoSyncOnBookOpenClose }, set: onSetAutoSync)) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("自動同步")
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(p.textPrimary)
                    Text("新增書籍、開書與離開閱讀時背景同步")
                        .font(.caption2)
                        .foregroundStyle(p.textSecondary)
                }
            }
            .tint(p.controlTint)

            let buttons = Group {
                Button(action: onSyncNow) {
                    Label("立即同步", systemImage: "arrow.triangle.2.circlepath")
                        .foregroundStyle(p.onControlTint)
                        .frame(maxWidth: .infinity, minHeight: 32)
                }
                .buttonStyle(.borderedProminent)
                .tint(p.controlTint)
                .disabled(coordinator.isSyncing || !config.isActiveProviderConfigured)

                if let onOpenSyncSettings {
                    Button {
                        expanded = false
                        onOpenSyncSettings()
                    } label: {
                        Label("前往同步設定", systemImage: "gearshape")
                            .frame(maxWidth: .infinity, minHeight: 32)
                    }
                    .buttonStyle(.bordered)
                }
            }
            Group {
                if dynamicTypeSize.isAccessibilitySize {
                    VStack(spacing: 8) { buttons }
                } else {
                    HStack(spacing: 8) { buttons }
                }
            }
            .font(.subheadline.weight(.medium))
            .lineLimit(dynamicTypeSize.isAccessibilitySize ? nil : 1)
            .minimumScaleFactor(dynamicTypeSize.isAccessibilitySize ? 1.0 : 0.8)
        }
        .frame(maxWidth: 700, alignment: .leading)
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 16)
        .padding(.bottom, 12)
    }

    @ViewBuilder
    private func indicator(_ kind: SyncStripKind, _ p: ReadifyPalette) -> some View {
        switch kind {
        case .syncing:
            if p.isEInk {
                badge("同步中")
            } else if !Self.showsSyncSpinner(eInkMode: p.isEInk, reduceMotion: reduceMotion) {
                Image(systemName: "arrow.triangle.2.circlepath")
                    .font(.caption2.weight(.bold))
                    .foregroundStyle(p.primary)
            } else {
                ProgressView()
                    .controlSize(.mini)
            }
        case .error:
            if p.isEInk {
                badge("錯誤")
            } else {
                dot(p.danger)
            }
        case .unconfigured:
            Circle()
                .strokeBorder(p.textSecondary, lineWidth: 1.25)
                .frame(width: 8, height: 8)
        case .synced:
            dot(p.success)
        }
    }

    private func dot(_ color: Color) -> some View {
        Circle()
            .fill(color)
            .frame(width: 8, height: 8)
    }

    private func badge(_ label: String) -> some View {
        Text(label)
            .font(.caption2.weight(.bold))
            .foregroundStyle(Color.white)
            .padding(.horizontal, 4)
            .padding(.vertical, 1)
            .background(Color.black)
            .clipShape(RoundedRectangle(cornerRadius: 3))
    }
}
