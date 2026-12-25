import SwiftUI

/// Lists the cloud books that are not on this shelf, to retrieve them or, after a confirmation, delete them.
struct CloudLibraryCard: View {
    private static let pageSize = 30

    let palette: ReadifyPalette
    let enabled: Bool
    /// Changes when a sync has finished, which can put listed books on the shelf.
    let syncVersion: Int

    @StateObject private var model: CloudLibraryModel
    @State private var visible = CloudLibraryCard.pageSize

    init(palette: ReadifyPalette, enabled: Bool, syncVersion: Int, model: @autoclosure @escaping () -> CloudLibraryModel) {
        self.palette = palette
        self.enabled = enabled
        self.syncVersion = syncVersion
        _model = StateObject(wrappedValue: model())
    }

    private var canAct: Bool { enabled && model.state.busy == nil }

    var body: some View {
        let p = palette
        let state = model.state
        VStack(alignment: .leading, spacing: 10) {
            Text("雲端書庫")
                .font(.subheadline.weight(.bold))
                .foregroundStyle(p.textPrimary)
            Text("這台裝置同步時不會自動刪除只存在雲端的書。你可以在這裡查看，並取回或刪除。")
                .font(.caption)
                .foregroundStyle(p.textSecondary)

            Button {
                Task { await model.refresh() }
            } label: {
                Text(state.books == nil ? "檢視只存在雲端的書" : "重新整理")
                    .font(.subheadline.weight(.medium))
                    .frame(minHeight: 38)
            }
            .buttonStyle(.bordered)
            .disabled(!canAct)

            if let text = state.busy ?? state.message {
                let isError = state.busy == nil && state.isError
                Text(text)
                    .font(.footnote)
                    .foregroundStyle(isError && !p.isEInk ? p.danger : p.textPrimary)
            }

            if let books = state.books {
                Text(books.isEmpty ? "目前沒有只存在雲端的書。" : "只存在雲端的書（\(books.count) 本）")
                    .font(.footnote.weight(books.isEmpty ? .regular : .semibold))
                    .foregroundStyle(p.textPrimary)
                ForEach(books.prefix(visible)) { book in
                    Divider().overlay(p.border)
                    row(book)
                }
                if books.count > visible {
                    Button("顯示更多（還有 \(books.count - visible) 本）") { visible += Self.pageSize }
                        .font(.footnote.weight(.semibold))
                        .frame(minHeight: 44)
                }
            }
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(p.surface)
        .clipShape(RoundedRectangle(cornerRadius: 14))
        .overlay(
            RoundedRectangle(cornerRadius: 14)
                .strokeBorder(p.border, lineWidth: p.borderWidth)
        )
        .onChange(of: syncVersion) { _ in
            if model.state.books != nil { Task { await model.refresh(quiet: true) } }
        }
        .cloudDeleteConfirmation(model) { book in Task { await model.confirmDelete(book) } }
    }

    private func row(_ book: CloudOnlyBook) -> some View {
        let p = palette
        return HStack(spacing: 4) {
            VStack(alignment: .leading, spacing: 2) {
                Text(book.title)
                    .font(.footnote.weight(.medium))
                    .foregroundStyle(p.textPrimary)
                Text(cloudBookDetails(book))
                    .font(.caption2)
                    .foregroundStyle(p.textSecondary)
            }
            Spacer(minLength: 4)
            Button("取回") { Task { await model.retrieve(book) } }
                .frame(minWidth: 44, minHeight: 44)
                .disabled(!canAct || !book.fileInCloud)
                .accessibilityLabel("取回「\(book.title)」")
            Button("刪除") { model.askDelete(book) }
                .frame(minWidth: 44, minHeight: 44)
                .disabled(!canAct)
                .accessibilityLabel("刪除「\(book.title)」")
        }
        .font(.footnote.weight(.semibold))
        .tint(p.controlTint)
    }
}

let cloudFileMissingText = "雲端沒有書檔，無法取回"

func cloudBookDetails(_ book: CloudOnlyBook) -> String {
    var parts: [String] = []
    if !book.author.isEmpty { parts.append(book.author) }
    parts.append(book.format.label)
    if book.sizeBytes > 0 { parts.append(ByteCountFormatter.string(fromByteCount: book.sizeBytes, countStyle: .file)) }
    if !book.fileInCloud { parts.append(cloudFileMissingText) }
    return parts.joined(separator: " · ")
}

/// Second step of deleting a cloud book, shown while `pendingDelete` is set.
private struct CloudDeleteConfirmation: ViewModifier {
    @ObservedObject var model: CloudLibraryModel
    let onConfirm: (CloudOnlyBook) -> Void

    func body(content: Content) -> some View {
        content.alert(
            "從雲端書庫刪除「\(model.state.pendingDelete?.title ?? "")」？",
            isPresented: Binding(
                get: { model.state.pendingDelete != nil },
                set: { if !$0 { model.cancelDelete() } }
            ),
            presenting: model.state.pendingDelete
        ) { book in
            Button("確認刪除", role: .destructive) { onConfirm(book) }
            Button("取消", role: .cancel) {}
        } message: { _ in
            Text("這本書會從所有裝置的雲端書庫消失，無法復原。本機已下載的副本不受影響。\n\n如果其他裝置的書架上還有這本書，那台裝置之後同步時會再次上傳。")
        }
    }
}

extension View {
    func cloudDeleteConfirmation(_ model: CloudLibraryModel, onConfirm: @escaping (CloudOnlyBook) -> Void) -> some View {
        modifier(CloudDeleteConfirmation(model: model, onConfirm: onConfirm))
    }
}
