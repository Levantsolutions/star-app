@testable import StarApp
import StarCore
import SwiftUI
import XCTest

/// I9b2b (D-348): the demo's shell with Today for a guardian, a teacher, a student and the Arabic school's guardian, in
/// light and dark, drawn as the app draws it (StarScreenPicture, D-350) on a fixed clock and hour; the test plan's
/// English and Arabic runs give each image in both (attachments named demo_shell_<persona>_<light|dark>_<en|ar>), the
/// same in both by design. Only built modules show or open, and the amber button is absent while its module is not
/// built. The shell takes its school's language whatever the app's.
@MainActor
final class StarDemoShellRenderTests: XCTestCase {
    private var arabic: Bool { (ProcessInfo.processInfo.environment["STAR_EXPECTED_LANGUAGE"] ?? "en") == "ar" }

    /// Tuesday 5 January 2027, 16:30 UTC (D-350; 09:30 at the River school by iOS 18.5's zone data): the demo's dates,
    /// its times and the greeting's hour come from this one instant and hour, so every run draws the same pictures on
    /// any simulator.
    static let fixedAt: Int64 = 1_799_166_600_000
    /// The greeting's hour, fixed too: the app's comes from the phone's zone, which a simulator need not share.
    static let fixedHour: Int32 = 9

    private func makeApp(_ store: MemoryDemoProgressStore = MemoryDemoProgressStore()) throws -> IosApp {
        let text = try XCTUnwrap(DemoBundleKt.bundledDemoText(), "demo-v1.json is not in the app's bundle")
        return IosApp(demoText: text, appVersion: StarAppState.marketingVersion, demoStore: store,
                      schoolClock: IosShellKt.fixedSchoolClock(atMillis: StarDemoShellRenderTests.fixedAt,
                                                                hour: StarDemoShellRenderTests.fixedHour))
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
        let personas = ["river-guardian", "river-tch-3", "river-student", "arabic-guardian"]
        var drawnTodays: [Bool: [Data]] = [:]
        for persona in personas {
            let core = try makeApp()
            defer { core.close() }
            let shell = try openShell(core, persona)
            defer { shell.close() }
            let day = shell.today(months: StarToday.monthsShort(nil), datePattern: "{d} {m} {y}")
            XCTAssertFalse((day.needs + day.comingUp + day.lessons).isEmpty && !day.allClear,
                           "\(persona): Today has neither lines nor the all-clear to draw")
            let shown = core.demoSchoolNow().flatMap { StarLanguage.school($0.languageTag) }
            for isDark in [false, true] {
                let page = StarShellPage(app: core, shell: shell, shown: shown, tick: 0)
                    .modifier(StarShownLanguage(shown: shown))
                    .frame(width: 390, height: 1400)
                    .environment(\.layoutDirection, arabic ? .rightToLeft : .leftToRight)
                    .environment(\.locale, Locale(identifier: language))
                    .environment(\.colorScheme, isDark ? .dark : .light)
                // D-350: drawn as the app draws it (D-331's helper); ImageRenderer leaves a ScrollView's content out
                let image = try StarScreenPicture.draw(page, width: 390, height: 1400, isDark: isDark)
                XCTAssertGreaterThan(image.size.height, 1000)
                // Today's lines drew, under the bars and the greeting (points 280 to 840 of 1400): a shell with no
                // lines, or one drawn as its background alone, is flat canvas there
                XCTAssertTrue(try StarScreenPicture.drewSomething(image, top: 0.2, bottom: 0.6),
                              "\(persona): Today under the greeting drew nothing, dark \(isDark)")
                // R2's L2 on #281: Today itself, the band alone, so bars and a greeting that differ cannot pass for it
                drawnTodays[isDark, default: []].append(try StarDemoShellRenderTests.band(image, top: 0.2, bottom: 0.6))
                let attachment = XCTAttachment(image: image)
                attachment.name = "demo_shell_\(persona)_\(isDark ? "dark" : "light")_\(language)"
                attachment.lifetime = .keepAlways
                add(attachment)
            }
        }
        // A blank or placeholder drawing would make every persona's Today the same image: each differs from the
        // others, in each look (D-350, as D-331 holds the picker's steps)
        for (isDark, todays) in drawnTodays {
            XCTAssertEqual(personas.count, todays.count)
            XCTAssertEqual(personas.count, Set(todays).count, "two personas drew the same Today, dark \(isDark)")
        }
    }

    /// D-353 (the liaison's ruling Q4): one shell screen at Extra large, two Dynamic Type steps above the standard size,
    /// in light and dark (demo_shell_xl_<light|dark>_<en|ar>, drawn in the run's language), so the pictures show how
    /// the screen takes the largest display size; the same fixed clock as the other shell pictures.
    func testDrawTheShellAtExtraLarge() throws {
        let language = arabic ? "ar" : "en"
        let core = try makeApp()
        defer { core.close() }
        let shell = try openShell(core, "river-guardian")
        defer { shell.close() }
        var drawn: [Data] = []
        for isDark in [false, true] {
            let large = StarShellPage(app: core, shell: shell, shown: nil, tick: 0)
                .frame(width: 390, height: 1400)
                .dynamicTypeSize(StarAppearanceOrder.stepped(DynamicTypeSize.large, by: StarDisplaySize.sizeExtraLarge.steps))
                .environment(\.layoutDirection, arabic ? .rightToLeft : .leftToRight)
                .environment(\.locale, Locale(identifier: language))
                .environment(\.colorScheme, isDark ? .dark : .light)
            let image = try StarScreenPicture.draw(large, width: 390, height: 1400, isDark: isDark)
            XCTAssertTrue(try StarScreenPicture.drewSomething(image, top: 0.25, bottom: 0.75),
                          "the shell at Extra large drew nothing under the greeting, dark \(isDark)")
            drawn.append(try XCTUnwrap(image.pngData()))
            let attachment = XCTAttachment(image: image)
            attachment.name = "demo_shell_xl_\(isDark ? "dark" : "light")_\(language)"
            attachment.lifetime = .keepAlways
            add(attachment)
        }
        XCTAssertNotEqual(drawn[0], drawn[1], "light and dark drew the same shell at Extra large")
    }

    func testOnlyBuiltModulesShowOrOpen() throws {
        for persona in ["river-guardian", "river-tch-3", "river-principal", "river-office", "river-student"] {
            let core = try makeApp()
            defer { core.close() }
            let shell = try openShell(core, persona)
            defer { shell.close() }
            // D-373: the timetable is built and in the student's bar (RoleNavigation); D-374: the calendar is built and in
            // the bar of a guardian, staff, a principal, a vice-principal and the board; a teacher's bar is Today alone
            let bars: [String: [Module]] = [
                "river-student": [Module.today, Module.timetable], "river-tch-3": [Module.today],
                "river-guardian": [Module.today, Module.calendar], "river-principal": [Module.today, Module.calendar],
                "river-office": [Module.today, Module.calendar],
            ]
            let bar: [Module] = try XCTUnwrap(bars[persona], persona)
            XCTAssertEqual(bar, shell.barModules(), persona)
            let day = shell.today(months: StarToday.monthsShort(nil), datePattern: "{d} {m} {y}")
            for line in day.needs + day.comingUp + day.lessons {
                // D-349, D-373: Notifications and the timetable are built, so the unread-notifications line and the
                // lessons open them; nothing else opens yet.
                let built: Bool = line.target == Module.notifications || line.target == Module.timetable
                XCTAssertEqual(built, line.opens, "\(persona): \(line.itemId)")
                XCTAssertEqual(shell.opens(module: line.target), line.opens, "\(persona): \(line.itemId)")
            }
            XCTAssertNil(day.amberWords, "\(persona): the amber button shows with no module to open")
            XCTAssertNil(day.actionLine, persona)
            for module in shell.moreRows(typed: "", names: { _ in "" }) {
                XCTAssertTrue(shell.opens(module: module), "\(persona): More lists \(module), which is not built")
            }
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
        let shell = try await openShellAwaiting(core, "river-guardian")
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

    /// The liaison's condition a (D-349): a notification's body is plain text. Markdown, a link and a phone number
    /// in it draw as their own characters: far wider than the words markdown would leave, and the same width as the
    /// text drawn verbatim.
    func testANotificationBodyDrawsLiterally() throws {
        let body = "**Bold** [here](https://example.com/x) call +1 555 0100"
        func width(_ view: some View) throws -> CGFloat {
            let renderer = ImageRenderer(content: view.fixedSize().environment(\.locale, Locale(identifier: "en")))
            return try XCTUnwrap(renderer.uiImage, "did not draw").size.width
        }
        let look = StarLook.of(isDark: false, arabic: false, friendly: false, theme: StarThemes.defaultTheme)
        let literal = try width(StarText(words: body, which: .titleSmall, paint: .black, look: look, ownDirection: true))
        let asMarkdown = try width(StarText(words: "Bold here call +1 555 0100", which: .titleSmall, paint: .black,
                                            look: look, ownDirection: true))
        XCTAssertGreaterThan(literal, asMarkdown + 100, "the body was read as markdown")
        // And the row the list draws holds the body as given, bidi controls aside.
        let line = NotificationLine(itemId: "n1", bodyText: body, unread: true, opensModule: nil, focus: nil, tappable: true)
        let core = try makeApp()
        defer { core.close() }
        let shell = try openShell(core, "river-guardian")
        defer { shell.close() }
        let row = StarNotifications.row(line, shell, .english, look) { _ in }
        XCTAssertEqual(body, row.title)
    }

    /// Condition c: marking read changes the demo in memory only; the app's demo store is the memory one.
    func testMarkingReadStaysInMemory() throws {
        let store = MemoryDemoProgressStore()
        let core = try makeApp(store)
        defer { core.close() }
        let shell = try openShell(core, "river-guardian")
        defer { shell.close() }
        let until = Date().addingTimeInterval(10)
        while shell.notifications().listPhase == TodayPhase.loading, Date() < until {
            _ = shell.refreshNotifications { _ in }
            RunLoop.main.run(until: Date().addingTimeInterval(0.1))
        }
        let before = shell.unread()
        XCTAssertGreaterThan(before, 0, "the demo guardian has unread notifications")
        shell.markAllRead()
        let done = Date().addingTimeInterval(10)
        while shell.unread() > 0, Date() < done {
            RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        }
        XCTAssertEqual(0, shell.unread())
        XCTAssertNotNil(store.load(), "the read marks are in the demo's memory store")
    }

    /// Condition d: the bell's spoken label takes the catalogue's plural with Western digits; none at nought.
    func testTheBellSaysTheCountInTheLanguagesPlural() {
        let arabic = Locale(identifier: "ar")
        let name = StarWords.phrase(.cdNotifications, shown: .arabic)
        XCTAssertEqual(name, StarShellBell.spoken(0, .arabic, arabic))
        let expected = [1: "واحد غير مقروء", 2: "اثنان غير مقروءين", 3: "3 غير مقروءة", 11: "11 غير مقروء", 100: "100 غير مقروء"]
        for (count, words) in expected {
            XCTAssertEqual(name + ", " + words, StarShellBell.spoken(count, .arabic, arabic), "\(count)")
        }
        XCTAssertEqual("Notifications, 3 unread", StarShellBell.spoken(3, .english, Locale(identifier: "en")))
        for count in [0, 1, 2, 3, 11, 100] {
            let said = StarShellBell.spoken(count, .arabic, arabic)
            XCTAssertNil(said.rangeOfCharacter(from: CharacterSet(charactersIn: "٠١٢٣٤٥٦٧٨٩")), "Western digits at \(count)")
        }
    }

    /// D-350: the shell draws from the fixed clock: the same day and greeting on every run, whatever the wall clock.
    func testTheShellReadsTheFixedClock() throws {
        let core = try makeApp()
        defer { core.close() }
        let shell = try openShell(core, "river-guardian")
        defer { shell.close() }
        let first = shell.today(months: StarToday.monthsShort(nil), datePattern: "{d} {m} {y}")
        XCTAssertEqual(StarDemoShellRenderTests.fixedAt, shell.model.nowMillis)
        XCTAssertEqual("home_greeting_morning", first.greeting.stringName, "09:00 greets good morning in any zone")
        let again = try makeApp()
        defer { again.close() }
        let second = try openShell(again, "river-guardian")
        defer { second.close() }
        let next = second.today(months: StarToday.monthsShort(nil), datePattern: "{d} {m} {y}")
        XCTAssertEqual(first.greeting.stringName, next.greeting.stringName)
        XCTAssertEqual(first.needs.map { $0.itemId }, next.needs.map { $0.itemId })
        XCTAssertEqual(first.comingUp.map { $0.itemId }, next.comingUp.map { $0.itemId })
    }

    /// The PNG of [image]'s band from [top] to [bottom], as fractions of its height: the part the distinct check compares.
    static func band(_ image: UIImage, top: CGFloat, bottom: CGFloat) throws -> Data {
        let picture = try XCTUnwrap(image.cgImage, "the image has no bitmap")
        let first = Int(CGFloat(picture.height) * top)
        let last = Int(CGFloat(picture.height) * bottom)
        let cut = try XCTUnwrap(picture.cropping(to: CGRect(x: 0, y: first, width: picture.width, height: last - first)),
                                "the band did not crop")
        return try XCTUnwrap(UIImage(cgImage: cut).pngData(), "the band has no PNG")
    }

    /// [openShell] for an async test: it waits with Task.sleep, which gives the main queue back, so the core's
    /// main-thread work can run. Spinning RunLoop.main from a task on the main actor does not run it (#280's first run).
    private func openShellAwaiting(_ core: IosApp, _ persona: String) async throws -> IosShell {
        core.model.startDemo(personaId: persona)
        XCTAssertTrue(core.screenKind().isDemoShell, persona)
        let shell = try XCTUnwrap(core.openDemoShell(), persona)
        try await waitUntil {
            shell.today(months: StarToday.monthsShort(nil), datePattern: "{d} {m} {y}").todayPhase != TodayPhase.loading
        }
        XCTAssertEqual(TodayPhase.ready, shell.today(months: StarToday.monthsShort(nil), datePattern: "{d} {m} {y}").todayPhase,
                       "Today loaded for \(persona)")
        return shell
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
