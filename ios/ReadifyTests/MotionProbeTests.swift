import SwiftUI
import XCTest
@testable import Readify

/// TEMPORARY (claude-37): compares what polling sees with what UIKit reports. Removed before review.
@MainActor
final class MotionProbeTests: XCTestCase {
    final class Spy: NSObject, UINavigationControllerDelegate {
        weak var next: UINavigationControllerDelegate?
        var events: [String] = []
        var start = CACurrentMediaTime()
        var animated: Bool?
        var shown = false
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
            self.animated = animated
        }
        func navigationController(_ n: UINavigationController, didShow v: UIViewController, animated: Bool) {
            note("didShow(\(animated))")
            shown = true
            next?.navigationController?(n, didShow: v, animated: animated)
        }
    }

    final class Remote { var push: (() -> Void)?; var appeared: ((Bool) -> Void)?; var home: ((String) -> Void)?; var homeAppeared = false }
    struct Marker: UIViewControllerRepresentable {
        let remote: Remote
        let isHome: Bool
        final class Controller: UIViewController {
            var remote: Remote?
            var isHome = false
            override func viewWillAppear(_ animated: Bool) {
                super.viewWillAppear(animated)
                if isHome { remote?.home?("willAppear") } else { remote?.appeared?(animated) }
            }
            override func viewDidAppear(_ animated: Bool) {
                super.viewDidAppear(animated)
                if isHome { remote?.homeAppeared = true; remote?.home?("didAppear") }
            }
        }
        func makeUIViewController(context: Context) -> Controller {
            let c = Controller(); c.remote = remote; c.isHome = isHome; return c
        }
        func updateUIViewController(_ c: Controller, context: Context) {}
    }
    struct Host: View {
        let remote: Remote
        let motion: ReadifyMotion
        @State private var path: [Int] = []
        var body: some View {
            NavigationStack(path: $path) {
                Text("home").background(Marker(remote: remote, isHome: true)).navigationDestination(for: Int.self) { Text("page \($0)").background(Marker(remote: remote, isHome: false)) }
            }
            .onAppear { remote.home?("onAppear"); remote.push = { motion.perform { path.append(1) } } }
        }
    }

    func testFixedWait500() async throws { try await run(waitMs: 500) }
    func testFixedWait0() async throws { try await run(waitMs: 0) }
    func testFixedWait50() async throws { try await run(waitMs: 50) }
    func testWaitForHome() async throws { try await run(waitMs: nil) }

    /// waitMs nil: push once the home page has appeared, and wait for didShow (the candidate fix).
    private func run(waitMs: UInt64?) async throws {
        for reduceMotion in [false, true] {
            let remote = Remote()
            let spy = Spy()
            remote.home = { spy.note("home:\($0)") }
            remote.appeared = { spy.note("pageWillAppear(\($0))") }
            let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
            let window = UIWindow(windowScene: scene)
            spy.note("scene=\(scene.activationState.rawValue)")
            window.rootViewController = UIHostingController(
                rootView: Host(remote: remote, motion: ReadifyMotion(eInkMode: false, reduceMotion: reduceMotion))
            )
            window.makeKeyAndVisible()
            spy.note("visible")
            if let waitMs {
                try await Task.sleep(nanoseconds: waitMs * 1_000_000)
                while remote.push == nil { try await Task.sleep(nanoseconds: 1_000_000) }
            } else {
                for _ in 0..<6000 where !remote.homeAppeared { try await Task.sleep(nanoseconds: 5_000_000) }
            }
            let navigation = try XCTUnwrap(find(window.rootViewController))
            spy.next = navigation.delegate
            navigation.delegate = spy
            spy.note("PUSH homeAppeared=\(remote.homeAppeared) coordinator=\(navigation.transitionCoordinator != nil) scene=\(scene.activationState.rawValue)")
            try XCTUnwrap(remote.push)()
            var hits = 0, maxGap = 0.0, last = CACurrentMediaTime()
            for i in 0..<6000 {
                if waitMs != nil ? i >= 200 : spy.shown { break }
                try await Task.sleep(nanoseconds: 5_000_000)
                let now = CACurrentMediaTime()
                maxGap = max(maxGap, now - last)
                last = now
                if navigation.transitionCoordinator?.isAnimated == true { hits += 1 }
            }
            print("PROBE wait=\(waitMs.map(String.init) ?? "home") motion=\(reduceMotion ? "off" : "on") polledSlide=\(hits > 0) animated=\(spy.animated.map(String.init) ?? "nil")",
                  "hits=\(hits) maxGap=\(Int(maxGap * 1000))ms count=\(navigation.viewControllers.count) events=\(spy.events)")
            if waitMs == nil {
                XCTAssertEqual(navigation.viewControllers.count, 2)
                XCTAssertEqual(spy.animated, !reduceMotion)
            }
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
