@testable import StarApp
import StarCore
import XCTest

/// I8a (D-345): the shared core's app model runs in the app on iOS. With nothing saved a start opens on Welcome, the
/// bundled demo dataset is found and read, and the demo path moves through its screens, each told through the watch.
@MainActor
final class StarAppStateTests: XCTestCase {
    /// Runs the main run loop until [done] or five seconds: the start reads off the main thread, then tells the screen.
    private func waitFor(_ done: () -> Bool) {
        let deadline = Date().addingTimeInterval(5)
        while !done() && Date() < deadline {
            RunLoop.main.run(until: Date().addingTimeInterval(0.02))
        }
    }

    /// The liaison's packaging check: the built app's bundle holds the dataset and it parses (the dataset's own
    /// validation), so a packaging slip fails this run rather than quietly hiding the demo.
    func testTheBundledDemoIsFoundAndParses() throws {
        let text = try XCTUnwrap(DemoBundleKt.bundledDemoText(), "demo-v1.json is not in the app's bundle")
        XCTAssertTrue(text.contains("\"personas\""))
        let app = IosApp(demoText: text, appVersion: StarAppState.marketingVersion, demoStore: MemoryDemoProgressStore())
        defer { app.close() }
        XCTAssertTrue(app.model.demoEnabled, "the bundled demo-v1.json does not parse")
        let broken = IosApp(demoText: "{", appVersion: StarAppState.marketingVersion, demoStore: MemoryDemoProgressStore())
        defer { broken.close() }
        XCTAssertFalse(broken.model.demoEnabled)
    }

    func testAStartOpensOnWelcomeAndTheDemoRuns() {
        let state = StarAppState()
        defer { state.stop() }
        waitFor { state.screen != .starting }
        XCTAssertEqual(.welcome, state.screen)
        XCTAssertTrue(state.app.model.demoEnabled)
        state.app.model.openDemo(schoolId: nil)
        waitFor { state.screen == .demoPicker }
        XCTAssertEqual(.demoPicker, state.screen)
        state.app.model.startDemo(personaId: "arabic-guardian")
        waitFor { state.screen == .demo }
        XCTAssertEqual(.demo, state.screen)
        state.app.model.endDemo()
        waitFor { state.screen == .welcome }
        XCTAssertEqual(.welcome, state.screen)
    }

    /// R2's M1 on #267: a window's state that goes takes its model with it, without stop(): nothing holds the state
    /// (the watch holds it weakly), and its app is closed when it goes.
    func testReleasingTheStateClosesItsModel() {
        var state: StarAppState? = StarAppState()
        weak var held = state
        let app = state!.app
        waitFor { state?.screen != .starting }
        XCTAssertFalse(app.isClosed)
        state = nil
        XCTAssertNil(held, "something still holds the window's state")
        XCTAssertTrue(app.isClosed, "the window's model is still running")
        app.close()  // a second close does nothing
        XCTAssertTrue(app.isClosed)
    }

    func testTheVersionIsTheProjects() {
        XCTAssertEqual(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String,
                       StarAppState.marketingVersion)
    }
}
