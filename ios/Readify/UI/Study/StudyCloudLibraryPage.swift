import SwiftUI

extension CloudLibraryModel {
    /// The cloud library list of the study tab. Only `confirmDelete` deletes anything.
    /// Reads the stored configuration for every action, because the model outlives changes made on that tab.
    static func forStudy(
        repository repo: AppRepository,
        manager: CloudSyncManager,
        onConfigUpdated: @escaping @Sendable (CloudSyncConfig) -> Void,
        onRetrieved: @escaping @MainActor () -> Void
    ) -> CloudLibraryModel {
        CloudLibraryModel(
            list: {
                try await manager.listCloudOnlyBooks(config: repo.loadCloudSyncConfig(), onConfigUpdated: onConfigUpdated)
            },
            retrieve: { book in
                let added = try await manager.retrieveCloudOnlyBook(
                    config: repo.loadCloudSyncConfig(), book: book, onConfigUpdated: onConfigUpdated
                )
                await MainActor.run { onRetrieved() }
                return added
            },
            delete: { book in
                try await manager.deleteCloudOnlyBook(
                    config: repo.loadCloudSyncConfig(), book: book, onConfigUpdated: onConfigUpdated
                )
            }
        )
    }
}

struct StudyCloudLibraryPage: View {
    let config: CloudSyncConfig
    let library: CloudLibraryModel?
    let syncVersion: Int
    let files: [RemoteFileEntry]?
    let isBusy: Bool
    let palette: ReadifyPalette
    let banner: StudyStatusBanner?
    let onOpenProvider: () -> Void
    let onListFiles: () -> Void
    let onCloseFiles: () -> Void

    var body: some View {
        let p = palette
        StudySubpage(title: "雲端書庫", palette: p) {
            if let banner { banner }

            if !config.isActiveProviderConfigured {
                Text("尚未完成 \(config.activeProvider.label) 連線設定")
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(p.textPrimary)
                Button(action: onOpenProvider) {
                    StudyRowLabel(
                        title: "前往 \(config.activeProvider.label) 設定",
                        subtitle: "完成後就能查看、取回或刪除只存在雲端的書",
                        systemImage: "gearshape",
                        palette: p
                    )
                }
                .buttonStyle(.plain)
                .studyCard(p, padding: 0)
            } else if let library {
                CloudLibraryCard(palette: p, enabled: !isBusy, syncVersion: syncVersion, model: library)
                    .id(ObjectIdentifier(library))
            }

            VStack(alignment: .leading, spacing: 10) {
                Text("雲端資料夾檔案")
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(p.textPrimary)
                Text("列出同步資料夾裡的所有檔案，包含同步狀態檔。")
                    .font(.caption)
                    .foregroundStyle(p.textSecondary)
                Button(action: onListFiles) {
                    Label("檢視雲端檔案清單", systemImage: "folder.badge.gearshape")
                        .font(.subheadline.weight(.medium))
                        .frame(minHeight: 38)
                }
                .buttonStyle(.bordered)
                .disabled(isBusy)
            }
            .studyCard(p)

            if let files {
                filesCard(files)
            }
        }
    }

    private func filesCard(_ files: [RemoteFileEntry]) -> some View {
        let p = palette
        return VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("雲端同步資料夾（共 \(files.count) 項）")
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(p.textPrimary)
                Spacer()
                Button("關閉", action: onCloseFiles)
                .font(.caption.weight(.semibold))
                .buttonStyle(.plain)
                .foregroundStyle(p.textSecondary)
            }

            if files.isEmpty {
                Text("目前遠端資料夾是空的")
                    .font(.footnote)
                    .foregroundStyle(p.textSecondary)
            } else {
                ForEach(files.prefix(40)) { entry in
                    HStack(spacing: 8) {
                        Image(systemName: entry.isDirectory ? "folder.fill" : "doc")
                            .font(.caption)
                            .foregroundStyle(entry.isDirectory ? p.accentAmber : p.textSecondary)
                        Text(entry.name)
                            .font(.footnote)
                            .foregroundStyle(p.textPrimary)
                            .lineLimit(1)
                        Spacer()
                        Text(entry.isDirectory ? "資料夾" : entry.sizeBytes.map(formatBytes) ?? "大小不明")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(p.textSecondary)
                    }
                    .padding(.vertical, 2)
                }
                if files.count > 40 {
                    Text("…還有 \(files.count - 40) 個檔案")
                        .font(.caption2)
                        .foregroundStyle(p.textSecondary)
                }
            }
        }
        .studyCard(p)
    }

    private func formatBytes(_ bytes: Int64) -> String {
        if bytes <= 0 { return "0 B" }
        if bytes < 1024 { return "\(bytes) B" }
        let kb = Double(bytes) / 1024.0
        if kb < 1024.0 { return String(format: "%.1f KB", kb) }
        return String(format: "%.2f MB", kb / 1024.0)
    }
}
