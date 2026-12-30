import SwiftUI

/// Tells the user, on whatever screen is showing, that something they just did could not be saved on this device.
@MainActor
final class SaveNotice: ObservableObject {
    static let shared = SaveNotice()
    nonisolated static let text = "沒有存到，請確認儲存空間"

    @Published private(set) var isShowing = false
    private var hiding: Task<Void, Never>?

    /// Shows the notice if `saved` is a failure. Returns whether it is a success.
    @discardableResult
    func check<Value>(_ saved: Result<Value, Error>) -> Bool {
        if case .success = saved { return true }
        show()
        return false
    }

    func show() {
        isShowing = true
        hiding?.cancel()
        hiding = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 4_000_000_000)
            if !Task.isCancelled { self?.isShowing = false }
        }
    }

    func hide() {
        hiding?.cancel()
        isShowing = false
    }
}

private struct SaveNoticeOverlay: ViewModifier {
    let eInkMode: Bool
    @ObservedObject private var notice = SaveNotice.shared

    func body(content: Content) -> some View {
        content.overlay(alignment: .bottom) {
            if notice.isShowing {
                ToastBannerView(message: SaveNotice.text, eInkMode: eInkMode)
                    .padding(.bottom, 96)
                    .allowsHitTesting(false)
            }
        }
    }
}

extension View {
    /// A sheet covers the notice of the screen below it, so a sheet that saves while it is open needs its own.
    func showsSaveNotice(eInkMode: Bool) -> some View {
        modifier(SaveNoticeOverlay(eInkMode: eInkMode))
    }
}
