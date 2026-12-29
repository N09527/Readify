import SwiftUI
import XCTest
@testable import Readify

/// TEMPORARY (claude-37): compares what polling sees with what UIKit reports. Removed before review.
@MainActor
final class MotionProbeTests: XCTestCase {
    enum Stall: String, CaseIterable { case none, afterPush, inWillShow, afterWillShow }

    final class Spy: NSObject, UINavigationControllerDelegate {
        weak var next: UINavigationControllerDelegate?
        var events: [String] = []
        var start = CACurrentMediaTime()
        var onWillShow: (() -> Void)?
        func note(_ s: String) { events.append("\(Int((CACurrentMediaTime() - start) * 1000))ms:\(s)") }

        override func responds(to selector: Selector!) -> Bool {
            super.responds(to: selector) || next?.responds(to: selector) == true
        }
        override func forwardingTarget(for selector: Selector!) -> Any? {
            next?.responds(to: selector) == true ? next : super.forwardingTarget(for: selector)
        }
        func navigationController(_ n: UINavigationController, willShow v: UIViewController, animated: Bool) {
            note("willShow(\(animated)) coordinator=\(n.transitionCoordinator?.isAnimated.description ?? "nil")")
            next?.navigationController?(n, willShow: v, animated: animated)
            onWillShow?()
        }
        func navigationController(_ n: UINavigationController, didShow v: UIViewController, animated: Bool) {
            note("didShow(\(animated))")
            next?.navigationController?(n, didShow: v, animated: animated)
        }
    }

    final class Remote { var push: (() -> Void)?; var appeared: ((Bool) -> Void)? }
    struct Marker: UIViewControllerRepresentable {
        let remote: Remote
        final class Controller: UIViewController {
            var remote: Remote?
            override func viewWillAppear(_ animated: Bool) { super.viewWillAppear(animated); remote?.appeared?(animated) }
        }
        func makeUIViewController(context: Context) -> Controller { let c = Controller(); c.remote = remote; return c }
        func updateUIViewController(_ c: Controller, context: Context) {}
    }
    struct Host: View {
        let remote: Remote
        let motion: ReadifyMotion
        @State private var path: [Int] = []
        var body: some View {
            NavigationStack(path: $path) {
                Text("home").navigationDestination(for: Int.self) { Text("page \($0)").background(Marker(remote: remote)) }
            }
            .onAppear { remote.push = { motion.perform { path.append(1) } } }
        }
    }

    func testStallNone() async throws { try await run(.none) }
    func testStallAfterPush() async throws { try await run(.afterPush) }
    func testStallInWillShow() async throws { try await run(.inWillShow) }
    func testStallAfterWillShow() async throws { try await run(.afterWillShow) }

    private func run(_ stall: Stall) async throws {
        for reduceMotion in [false, true] {
            let remote = Remote()
            let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
            let window = UIWindow(windowScene: scene)
            window.rootViewController = UIHostingController(
                rootView: Host(remote: remote, motion: ReadifyMotion(eInkMode: false, reduceMotion: reduceMotion))
            )
            window.makeKeyAndVisible()
            try await Task.sleep(nanoseconds: 500_000_000)
            let navigation = try XCTUnwrap(find(window.rootViewController))
            let spy = Spy()
            spy.next = navigation.delegate
            let hadDelegate = navigation.delegate.map { String(describing: type(of: $0)) } ?? "nil"
            navigation.delegate = spy
            remote.appeared = { spy.note("pageWillAppear(\($0))") }
            let block = { Thread.sleep(forTimeInterval: 1.5); spy.note("stallEnd") }
            if stall == .inWillShow { spy.onWillShow = block }
            if stall == .afterWillShow { spy.onWillShow = { DispatchQueue.main.async(execute: block) } }
            spy.start = CACurrentMediaTime()
            try XCTUnwrap(remote.push)()
            if stall == .afterPush { block() }
            var seen = 0, first = -1, maxGap = 0.0, last = CACurrentMediaTime()
            for _ in 0..<200 {
                try await Task.sleep(nanoseconds: 5_000_000)
                let now = CACurrentMediaTime()
                maxGap = max(maxGap, now - last)
                last = now
                if navigation.transitionCoordinator?.isAnimated == true {
                    seen += 1
                    if first < 0 { first = Int((now - spy.start) * 1000) }
                }
            }
            print("PROBE stall=\(stall.rawValue) motion=\(reduceMotion ? "off" : "on") polledSlide=\(seen > 0) hits=\(seen)",
                  "first=\(first)ms maxGap=\(Int(maxGap * 1000))ms count=\(navigation.viewControllers.count)",
                  "spyKept=\(navigation.delegate === spy) delegate=\(hadDelegate) events=\(spy.events)")
            window.isHidden = true
            window.rootViewController = nil
        }
    }

    private func find(_ root: UIViewController?) -> UINavigationController? {
        guard let root else { return nil }
        if let found = root as? UINavigationController { return found }
        return root.children.lazy.compactMap { self.find($0) }.first
    }
}
