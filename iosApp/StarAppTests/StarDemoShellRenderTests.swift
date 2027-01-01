@testable import StarApp
import StarCore
import SwiftUI
import XCTest

/// I9b2b (D-348): the demo's shell with Today, drawn with ImageRenderer for a guardian, a teacher and a student in
/// light and dark; the test plan's English and Arabic runs give each image in both (attachments named
/// demo_shell_<persona>_<light|dark>_<en|ar>). The bar holds Today alone, no line opens a module the app has not built,
/// and the amber button is absent while its module is not built. The shell takes its school's language whatever the
/// app's: the Arabic school in an English app is right to left, an English school in an Arabic app left to right.
@MainActor
final class StarDemoShellRenderTests: XCTestCase {
    private var arabic: Bool { (ProcessInfo.processInfo.environment["STAR_EXPECTED_LANGUAGE"] ?? "en") == "ar" }

    private func makeApp() throws -> IosApp {
        let text = try XCTUnwrap(DemoBundleKt.bundledDemoText(), "demo-v1.json is not in the app's bundle")
        return IosApp(demoText: text, appVersion: StarAppState.marketingVersion, demoStore: MemoryDemoProgressStore())
    }

    /// The demo started as [persona] and its shell, once Today has loaded (the main queue runs the shell's work).
    private func openShell(_ core: IosApp, _ persona: String) throws -> IosShell {
        core.model.startDemo(personaId: persona)
        XCTAssertTrue(core.screenKind().isDemoShell, persona)
        let shell = try XCTUnwrap(core.openDemoShell(), persona)
        let until = Date().addingTimeInterval(10)
        while shell.today(months: StarToday.monthsShort(nil), datePattern: "{d} {m} {y}").todayPhase == TodayPhase.loading,
              Date() < until {
            RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        }
        XCTAssertEqual(TodayPhase.ready, shell.today(months: StarToday.monthsShort(nil), datePattern: "{d} {m} {y}").todayPhase,
                       "Today loaded for \(persona)")
        return shell
    }

    func testDrawTheShell() throws {
        let language = arabic ? "ar" : "en"
        for persona in ["river-guardian", "river-tch-3", "river-student", "arabic-guardian"] {
            let core = try makeApp()
            defer { core.close() }
            let shell = try openShell(core, persona)
            defer { shell.close() }
            let shown = core.demoSchoolNow().flatMap { StarLanguage.school($0.languageTag) }
            for isDark in [false, true] {
                let page = StarShellPage(app: core, shell: shell, shown: shown, tick: 0)
                    .modifier(StarShownLanguage(shown: shown))
                    .frame(width: 390, height: 1400)
                    .environment(\.layoutDirection, arabic ? .rightToLeft : .leftToRight)
                    .environment(\.locale, Locale(identifier: language))
                    .environment(\.colorScheme, isDark ? .dark : .light)
                let renderer = ImageRenderer(content: page)
                renderer.scale = 2
                let image = try XCTUnwrap(renderer.uiImage, "the shell did not draw for \(persona)")
                XCTAssertGreaterThan(image.size.height, 1000)
                let attachment = XCTAttachment(image: image)
                attachment.name = "demo_shell_\(persona)_\(isDark ? "dark" : "light")_\(language)"
                attachment.lifetime = .keepAlways
                add(attachment)
            }
        }
    }

    func testOnlyBuiltModulesShowOrOpen() throws {
        for persona in ["river-guardian", "river-tch-3", "river-principal", "river-office", "river-student"] {
            let core = try makeApp()
            defer { core.close() }
            let shell = try openShell(core, persona)
            defer { shell.close() }
            XCTAssertEqual([Module.today], shell.barModules(), persona)
            let day = shell.today(months: StarToday.monthsShort(nil), datePattern: "{d} {m} {y}")
            for line in day.needs + day.comingUp + day.lessons {
                XCTAssertFalse(line.opens, "\(persona): \(line.itemId) opens a module the app has not built")
            }
            XCTAssertNil(day.amberWords, "\(persona): the amber button shows with no module to open")
            XCTAssertNil(day.actionLine, persona)
        }
    }

    func testTheShellTakesItsSchoolsLanguage() throws {
        let core = try makeApp()
        defer { core.close() }
        core.model.startDemo(personaId: "arabic-guardian")
        XCTAssertEqual(.arabic, core.demoSchoolNow().flatMap { StarLanguage.school($0.languageTag) })
        core.model.startDemo(personaId: "river-guardian")
        XCTAssertEqual(.english, core.demoSchoolNow().flatMap { StarLanguage.school($0.languageTag) })
        core.model.startDemo(personaId: "lycee-guardian")
        XCTAssertEqual(.french, core.demoSchoolNow().flatMap { StarLanguage.school($0.languageTag) })
    }

    func testTheWordsResolveByTheirKind() {
        // A plain text is shown as given, a count through StarCounts with Western digits, a key with its slots filled.
        let place = Locale(identifier: "en")
        XCTAssertEqual("Maths", StarWords.resolve(Words(stringName: "", args: ["Maths"], count: nil), shown: .english, place: place))
        XCTAssertEqual("Due 3 Jan", StarWords.resolve(Words(stringName: "today_due", args: ["3 Jan"], count: nil),
                                                      shown: .english, place: place))
        XCTAssertEqual("More waiting: 2", StarWords.resolve(Words(stringName: "home_need_more", args: [], count: KotlinInt(int: 2)),
                                                            shown: .english, place: place))
        XCTAssertEqual("عناصر أخرى بانتظارك: 2", StarWords.resolve(Words(stringName: "home_need_more", args: [], count: KotlinInt(int: 2)),
                                                                  shown: .arabic, place: Locale(identifier: "ar")))
        // A key outside the closed lists shows nothing, never its name.
        XCTAssertEqual("", StarWords.resolve(Words(stringName: "no_such_key", args: [], count: nil), shown: .english, place: place))
        XCTAssertEqual("", StarWords.resolve(Words(stringName: "no_such_key", args: [], count: KotlinInt(int: 1)), shown: .english, place: place))
    }

    /// R2's N1 on #276 (D-349): a second tap while a reload runs starts none, and the guard holds until it ends.
    func testASecondTapDuringTheReloadStartsNone() async throws {
        let tally = StarTryTally()
        let once = StarOneTry()
        once.attempt {
            tally.started += 1
            await withCheckedContinuation { tally.finish = $0 }
        }
        XCTAssertTrue(once.running)
        try await waitUntil { tally.finish != nil }
        once.attempt { tally.started += 1 }  // the second tap, while the first reload waits
        try await Task.sleep(nanoseconds: 50_000_000)
        XCTAssertEqual(1, tally.started, "a second tap during the reload started another")
        XCTAssertTrue(once.running, "the guard let go before the reload ended")
        tally.finish?.resume()
        try await waitUntil { !once.running }
        once.attempt { tally.started += 1 }  // after it ends, a tap tries again
        try await waitUntil { !once.running && tally.started == 2 }
        XCTAssertEqual(2, tally.started)
    }

    /// The real retry: Today's reload through the shell, awaited to its end, with the guard held all the while.
    func testTheRetryHoldsTheGuardUntilTodayReloads() async throws {
        let core = try makeApp()
        defer { core.close() }
        let shell = try openShell(core, "river-guardian")
        defer { shell.close() }
        let tally = StarTryTally()
        let once = StarOneTry()
        for _ in 0..<2 {
            once.attempt {
                tally.started += 1
                _ = try? await shell.refreshToday()
                tally.ended += 1
            }
        }
        XCTAssertTrue(once.running)
        try await waitUntil { !once.running }
        XCTAssertEqual(1, tally.started)
        XCTAssertEqual(1, tally.ended, "the guard let go before the reload ended")
        XCTAssertEqual(TodayPhase.ready,
                       shell.today(months: StarToday.monthsShort(nil), datePattern: "{d} {m} {y}").todayPhase)
    }

    private func waitUntil(_ done: () -> Bool) async throws {
        let until = Date().addingTimeInterval(10)
        while !done() {
            guard Date() < until else {
                XCTFail("timed out")
                return
            }
            try await Task.sleep(nanoseconds: 10_000_000)
        }
    }
}

/// What the one-try tests count: the tries started and ended, and the way to let the first one end.
private final class StarTryTally {
    var started = 0
    var ended = 0
    var finish: CheckedContinuation<Void, Never>?
}
