import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct ExportBackupFileItem: Identifiable {
    let id = UUID()
    let fileURL: URL
    let summaryText: String
}

struct StudyBackupCard: View {
    @Binding var includeBooks: Bool
    let isBusy: Bool
    let palette: ReadifyPalette
    let onExport: () -> Void
    let onImport: () -> Void

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        let p = palette
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                Image(systemName: "archivebox.fill")
                    .foregroundStyle(p.isEInk ? p.textPrimary : p.primary)
                Text("本機檔案備份與還原 (.zip)")
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(p.textPrimary)
            }

            Text("一鍵匯出完整備份檔（可儲存至「檔案」或 iCloud Drive，並與 Android / 桌面版互通），包含書架書籍、資料夾結構、閱讀進度、書籤及擴充套件。")
                .font(.caption)
                .foregroundStyle(p.textSecondary)

            StudyToggleRow(
                title: "包含本地電子書／漫畫書檔本體",
                subtitle: "關閉時僅打包進度、書架結構、儲存庫、擴充套件與來源設定",
                isOn: $includeBooks,
                palette: p
            )

            let actions = Group {
                Button(action: onExport) {
                    Label("匯出備份檔", systemImage: "square.and.arrow.up")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(p.onControlTint)
                        .frame(maxWidth: .infinity, minHeight: 38)
                }
                .buttonStyle(.borderedProminent)
                .tint(p.controlTint)
                .disabled(isBusy)

                Button(action: onImport) {
                    Label("從備份還原", systemImage: "arrow.counterclockwise")
                        .font(.subheadline.weight(.medium))
                        .frame(maxWidth: .infinity, minHeight: 38)
                }
                .buttonStyle(.bordered)
                .disabled(isBusy)
            }
            if dynamicTypeSize.isAccessibilitySize {
                VStack(spacing: 10) { actions }
            } else {
                HStack(spacing: 10) { actions }
            }
        }
        .studyCard(p)
    }
}

struct BackupExportDocumentPicker: UIViewControllerRepresentable {
    let fileURL: URL
    let onComplete: (Bool) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(onComplete: onComplete)
    }

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let picker = UIDocumentPickerViewController(forExporting: [fileURL], asCopy: true)
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}

    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        let onComplete: (Bool) -> Void
        init(onComplete: @escaping (Bool) -> Void) { self.onComplete = onComplete }

        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            onComplete(!urls.isEmpty)
        }

        func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
            onComplete(false)
        }
    }
}

struct BackupImportDocumentPicker: UIViewControllerRepresentable {
    let onComplete: (URL?) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(onComplete: onComplete)
    }

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.zip, .json, .data], asCopy: true)
        picker.allowsMultipleSelection = false
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}

    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        let onComplete: (URL?) -> Void
        init(onComplete: @escaping (URL?) -> Void) { self.onComplete = onComplete }

        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            onComplete(urls.first)
        }

        func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
            onComplete(nil)
        }
    }
}
