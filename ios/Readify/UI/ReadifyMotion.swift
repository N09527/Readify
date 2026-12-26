import SwiftUI
import UIKit

/// The one place that decides whether the app's own animations run. E-Ink mode and the system's "Reduce Motion" both
/// switch them off. "Increase Contrast" has no part in it: `ReadifyPalette` follows that setting.
struct ReadifyMotion: Equatable {
    let isOn: Bool

    init(eInkMode: Bool, reduceMotion: Bool) {
        isOn = !eInkMode && !reduceMotion
    }

    /// Runs `change` with `animation`, or as a jump cut that also stops SwiftUI's built-in transitions.
    func perform<Result>(_ animation: Animation, _ change: () throws -> Result) rethrows -> Result {
        try withTransaction(transaction(animation), change)
    }

    /// For a change that SwiftUI animates by itself, such as opening a page of a `NavigationStack`.
    func perform<Result>(_ change: () throws -> Result) rethrows -> Result {
        try withTransaction(transaction(nil), change)
    }

    /// The page turn to draw. "Reduce Motion" cuts straight to the next page, as on Android, and leaves the stored choice
    /// alone.
    @MainActor
    static func pageTurn(
        _ settings: ReaderSettings, reduceMotion: Bool = UIAccessibility.isReduceMotionEnabled
    ) -> PageTurnAnimation {
        reduceMotion ? .NONE : settings.effectiveAnimation
    }

    private func transaction(_ animation: Animation?) -> Transaction {
        var transaction = Transaction(animation: isOn ? animation : nil)
        transaction.disablesAnimations = !isOn
        return transaction
    }
}
