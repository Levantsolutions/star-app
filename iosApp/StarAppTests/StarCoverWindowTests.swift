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

    /// Runs the main run loop until [done] holds, or five seconds pass.
    private func wait(_ what: String, until done: () -> Bool) {
        let end = Date(timeIntervalSinceNow: 5)
        while !done() && Date() < end {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        XCTAssertTrue(done(), what)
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
        wait("the confirmation's alert is shown") { host.presentedViewController is UIAlertController }
        let alert = try XCTUnwrap(host.presentedViewController)
        let holder = try XCTUnwrap(alert.view.window, "the alert is in no window")
        NotificationCenter.default.post(name: UIScene.willDeactivateNotification, object: scene)
        let cover = try XCTUnwrap(covers(scene).first)
        XCTAssertFalse(cover.isHidden)
        XCTAssertGreaterThan(cover.windowLevel.rawValue, holder.windowLevel.rawValue)
        XCTAssertFalse(cover.isKeyWindow, "the cover never becomes key")
        NotificationCenter.default.post(name: UIScene.didActivateNotification, object: scene)
        root.dismiss(animated: false)
        wait("the confirmation is gone") { root.presentedViewController == nil }
    }

    /// Last by name: a scene that closes drops its cover window; the next deactivation makes a new one.
    func testZDidDisconnectDropsTheCoverWindow() throws {
        let scene = try scene()
        NotificationCenter.default.post(name: UIScene.willDeactivateNotification, object: scene)
        XCTAssertEqual(1, covers(scene).count)
        NotificationCenter.default.post(name: UIScene.didDisconnectNotification, object: scene)
        wait("the cover window is dropped") { covers(scene).isEmpty }
        NotificationCenter.default.post(name: UIScene.willDeactivateNotification, object: scene)
        XCTAssertEqual(1, covers(scene).count, "a new cover after the next deactivation")
    }
}
