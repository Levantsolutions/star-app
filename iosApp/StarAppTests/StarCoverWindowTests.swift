import SwiftUI
import UIKit
@testable import StarApp
import XCTest

/// Z3 (D-327): the cover window, on the simulator, in the test host's own scene. The tests post the scene's notifications
/// themselves, so they show how the app answers them; when the system sends them (before the app switcher's snapshot)
/// is iOS's part and is not driven here. Demo wording only.
@MainActor
final class StarCoverWindowTests: XCTestCase {
    private func scene() throws -> UIWindowScene {
        try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first, "no window scene")
    }

    private func covers(_ scene: UIWindowScene) -> [UIWindow] {
        scene.windows.filter { $0.windowLevel.rawValue == UIWindow.Level.alert.rawValue + 1 }
    }

    /// What the scene holds, for a failure's message: each window's kind, level and whether it is hidden.
    private func windowsSeen(_ scene: UIWindowScene) -> String {
        scene.windows.map { "\(type(of: $0)) \($0.windowLevel.rawValue) hidden=\($0.isHidden)" }.joined(separator: ", ")
    }

    /// Runs the main run loop until [done] holds, or five seconds pass.
    private func wait(_ what: @autoclosure () -> String, until done: () -> Bool) {
        let end = Date(timeIntervalSinceNow: 5)
        while !done() && Date() < end {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        XCTAssertTrue(done(), what())
    }

    override func tearDown() {
        if let scene = try? scene() {
            NotificationCenter.default.post(name: UIScene.didActivateNotification, object: scene)
        }
        super.tearDown()
    }

    func testWillDeactivateShowsTheCoverAboveTheAlertLevelAndDidActivateHidesIt() throws {
        let scene = try scene()
        NotificationCenter.default.post(name: UIScene.willDeactivateNotification, object: scene)
        let shown = covers(scene)
        XCTAssertEqual(1, shown.count, "one cover window in the scene")
        let cover = try XCTUnwrap(shown.first)
        XCTAssertFalse(cover.isHidden)
        XCTAssertFalse(cover.accessibilityElementsHidden)
        XCTAssertGreaterThan(cover.windowLevel.rawValue, UIWindow.Level.alert.rawValue)
        XCTAssertTrue(cover.rootViewController is UIHostingController<ShellCover>, "the cover hosts ShellCover alone")
        XCTAssertFalse(cover.isKeyWindow, "the cover never becomes key")
        NotificationCenter.default.post(name: UIScene.didActivateNotification, object: scene)
        XCTAssertTrue(cover.isHidden, "hidden once the scene is active, so VoiceOver does not stop on it")
        XCTAssertTrue(cover.accessibilityElementsHidden, "its elements are hidden from VoiceOver too")
        XCTAssertEqual(1, covers(scene).count, "the same window, kept for the next time")
    }

    func testTheCoverLiesAboveTheWindowHoldingAConfirmationsAlert() throws {
        let scene = try scene()
        let shell = try XCTUnwrap(scene.windows.first { $0.windowLevel == .normal && !$0.isHidden }, "no shell window")
        let root = try XCTUnwrap(shell.rootViewController)
        let host = UIHostingController(rootView: Color.clear.modifier(StarConfirm(
            title: "Sign out?", shown: .constant(true), cancelWords: "Cancel", actionWords: "Sign out", onAction: {})))
        root.present(host, animated: false)
        defer { root.dismiss(animated: false) }  // run 53047351953: a failed step left the alert presented
        // Run 53047351953: presentedViewController is set before the alert's view joins a window, so wait for both.
        wait("the confirmation's alert is shown in a window; the scene's windows: \(windowsSeen(scene))") {
            host.presentedViewController is UIAlertController && host.presentedViewController?.view.window != nil
        }
        let alert = try XCTUnwrap(host.presentedViewController)
        let holder = try XCTUnwrap(alert.view.window, "the alert is in no window")
        NotificationCenter.default.post(name: UIScene.willDeactivateNotification, object: scene)
        let cover = try XCTUnwrap(covers(scene).first)
        XCTAssertFalse(cover.isHidden)
        XCTAssertGreaterThan(cover.windowLevel.rawValue, holder.windowLevel.rawValue)
        XCTAssertFalse(cover.isKeyWindow, "the cover never becomes key")
        NotificationCenter.default.post(name: UIScene.didActivateNotification, object: scene)
    }

    /// A scene that closes drops its cover window: it is hidden, and the next deactivation shows a new one. Run
    /// 53047351953 showed UIKit still lists a dropped window in a live scene's windows (a real closed scene goes with
    /// them), so the test asserts it hidden, as the liaison's ruling allows, not gone.
    func testZDidDisconnectDropsTheCoverWindow() throws {
        let scene = try scene()
        NotificationCenter.default.post(name: UIScene.willDeactivateNotification, object: scene)
        let dropped = try XCTUnwrap(covers(scene).first { !$0.isHidden })
        NotificationCenter.default.post(name: UIScene.didDisconnectNotification, object: scene)
        XCTAssertTrue(dropped.isHidden, "the dropped cover is hidden")
        NotificationCenter.default.post(name: UIScene.willDeactivateNotification, object: scene)
        let shown = covers(scene).filter { !$0.isHidden }
        XCTAssertEqual(1, shown.count, "one cover shown after the next deactivation")
        XCTAssertFalse(shown.first === dropped, "a new cover, not the dropped one")
    }
}
