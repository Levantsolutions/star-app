@testable import StarApp
import StarCore
import SwiftUI
import XCTest

/// I10c (D-374): the calendar for the River school's guardian and the Arabic school's guardian, in light and dark, drawn
/// as the app draws it (StarScreenPicture, D-350) on the demo shell's fixed clock, and the screen still to come for a
/// teacher; the test plan's English and Arabic runs give each image in both (calendar_<persona>_<light|dark>_<en|ar>,
/// calendar_pending_river-tch-3_<light|dark>_<en|ar>), the same in both by design, since the screen takes its school's
/// language whatever the app's. The month opens on the school's current one, January 2027.
@MainActor
final class StarCalendarRenderTests: XCTestCase {
    private var arabic: Bool { (ProcessInfo.processInfo.environment["STAR_EXPECTED_LANGUAGE"] ?? "en") == "ar" }

    private func makeApp() throws -> IosApp {
        let text = try XCTUnwrap(DemoBundleKt.bundledDemoText(), "demo-v1.json is not in the app's bundle")
        return IosApp(demoText: text, appVersion: StarAppState.marketingVersion, demoStore: MemoryDemoProgressStore(),
                      schoolClock: IosShellKt.fixedSchoolClock(atMillis: StarDemoShellRenderTests.fixedAt,
                                                                hour: StarDemoShellRenderTests.fixedHour))
    }

    /// The demo started as [persona] and its shell, once Today has loaded, with its calendar read.
    private func openCalendar(_ core: IosApp, _ persona: String) async throws -> IosShell {
        core.model.startDemo(personaId: persona)
        XCTAssertTrue(core.screenKind().isDemoShell, persona)
        let shell = try XCTUnwrap(core.openDemoShell(), persona)
        let until = Date().addingTimeInterval(10)
        while shell.today(months: StarToday.monthsShort(nil), datePattern: "{d} {m} {y}").todayPhase == TodayPhase.loading,
              Date() < until {
            try await Task.sleep(nanoseconds: 10_000_000)
        }
        _ = try await shell.refreshCalendar()
        return shell
    }

    private func month(_ shell: IosShell, child: String? = nil) -> CalendarFrame {
        shell.calendar(months: StarToday.monthsShort(nil), datePattern: "{d} {m} {y}", chosenChild: child, separator: ", ")
    }

    /// The month moved to has loaded (showMonth reads it on the shell's own scope).
    private func settled(_ shell: IosShell) async throws -> CalendarFrame {
        let until = Date().addingTimeInterval(10)
        while month(shell).listPhase == TodayPhase.loading, Date() < until {
            try await Task.sleep(nanoseconds: 10_000_000)
        }
        return month(shell)
    }

    func testDrawTheCalendar() async throws {
        let language = arabic ? "ar" : "en"
        var drawn: [Bool: [Data]] = [:]
        let personas = ["river-guardian", "arabic-guardian"]
        for persona in personas {
            let core = try makeApp()
            defer { core.close() }
            let shell = try await openCalendar(core, persona)
            defer { shell.close() }
            XCTAssertTrue(shell.showsFamilyCalendar, persona)
            let frame = month(shell)
            XCTAssertEqual(TodayPhase.ready, frame.listPhase, persona)
            XCTAssertNil(frame.keptReading, persona)
            XCTAssertFalse(frame.isEmpty, "\(persona): the demo month has the children's homework and invoices")
            // Two children: "All children" first and chosen, then each child
            XCTAssertEqual(3, frame.childChips.count, persona)
            XCTAssertEqual([true, false, false], frame.childChips.map { $0.isPicked }, persona)
            XCTAssertNil(frame.childChips.first?.childId, persona)
            XCTAssertTrue(frame.monthBar.canGoBack && frame.monthBar.canGoOn, persona)
            XCTAssertEqual(frame.days.map { $0.dayKey }, frame.days.map { $0.dayKey }.sorted(), "\(persona): days in order")
            for day in frame.days {
                XCTAssertTrue(day.dayKey.hasPrefix("2027-01-"), "\(persona): \(day.dayKey) is in January")
                XCTAssertEqual(day.dayKey == "2027-01-05", day.isToday, "\(persona): \(day.dayKey)")
                XCTAssertFalse(day.cards.isEmpty, "\(persona): \(day.dayKey)")
            }
            let shown = core.demoSchoolNow().flatMap { StarLanguage.school($0.languageTag) }
            var looks: [Data] = []
            for isDark in [false, true] {
                let page = StarCalendarView(shell: shell, shown: shown, tick: 0)
                    .modifier(StarShownLanguage(shown: shown))
                    .frame(width: 390, height: 1600)
                    .environment(\.layoutDirection, arabic ? .rightToLeft : .leftToRight)
                    .environment(\.locale, Locale(identifier: language))
                    .environment(\.colorScheme, isDark ? .dark : .light)
                let image = try StarScreenPicture.draw(page, width: 390, height: 1600, isDark: isDark)
                XCTAssertTrue(try StarScreenPicture.drewSomething(image, top: 0.1, bottom: 0.5),
                              "\(persona): the month drew nothing, dark \(isDark)")
                let picture: Data = try XCTUnwrap(image.pngData())
                drawn[isDark, default: []].append(picture)
                looks.append(picture)
                let attachment = XCTAttachment(image: image)
                attachment.name = "calendar_\(persona)_\(isDark ? "dark" : "light")_\(language)"
                attachment.lifetime = .keepAlways
                add(attachment)
            }
            XCTAssertNotEqual(looks[0], looks[1], "\(persona): light and dark drew the same calendar")
        }
        for (isDark, pictures) in drawn {
            XCTAssertEqual(personas.count, Set(pictures).count, "two personas drew the same calendar, dark \(isDark)")
        }
    }

    /// Every role but a guardian sees the screen still to come (Android's Shell.kt:379-386), drawn for a teacher.
    func testOtherRolesSeeTheScreenStillToCome() async throws {
        let language = arabic ? "ar" : "en"
        for persona in ["river-tch-3", "river-office", "river-principal", "river-vice", "river-board", "river-student"] {
            let core = try makeApp()
            defer { core.close() }
            core.model.startDemo(personaId: persona)
            let shell = try XCTUnwrap(core.openDemoShell(), persona)
            defer { shell.close() }
            XCTAssertFalse(shell.showsFamilyCalendar, persona)
            XCTAssertEqual(StarShellTab.calendarTab, StarShellTab.of(Module.calendar, shell), persona)
        }
        let core = try makeApp()
        defer { core.close() }
        core.model.startDemo(personaId: "river-tch-3")
        let shell = try XCTUnwrap(core.openDemoShell())
        defer { shell.close() }
        let shown = core.demoSchoolNow().flatMap { StarLanguage.school($0.languageTag) }
        var looks: [Data] = []
        for isDark in [false, true] {
            let page = StarPendingView(module: Module.calendar, shown: shown)
                .modifier(StarShownLanguage(shown: shown))
                .frame(width: 390, height: 400)
                .environment(\.layoutDirection, arabic ? .rightToLeft : .leftToRight)
                .environment(\.locale, Locale(identifier: language))
                .environment(\.colorScheme, isDark ? .dark : .light)
            let image = try StarScreenPicture.draw(page, width: 390, height: 400, isDark: isDark)
            XCTAssertTrue(try StarScreenPicture.drewSomething(image, top: 0.0, bottom: 0.5),
                          "the screen still to come drew nothing, dark \(isDark)")
            looks.append(try XCTUnwrap(image.pngData()))
            let attachment = XCTAttachment(image: image)
            attachment.name = "calendar_pending_river-tch-3_\(isDark ? "dark" : "light")_\(language)"
            attachment.lifetime = .keepAlways
            add(attachment)
        }
        XCTAssertNotEqual(looks[0], looks[1], "light and dark drew the same screen still to come")
        XCTAssertFalse(StarShellNames.moduleName(Module.calendar, nil).isEmpty)
    }

    /// The arrows move a month at a time and stop at 12 months either side of the school's current month, as the
    /// platform serves; another month's items never show while one loads.
    func testTheArrowsStopAtTwelveMonthsEitherSide() async throws {
        let core = try makeApp()
        defer { core.close() }
        let shell = try await openCalendar(core, "river-guardian")
        defer { shell.close() }
        for _ in 0..<12 {
            shell.showMonthStep(step: 1)
            let moved = try await settled(shell)
            XCTAssertEqual(TodayPhase.ready, moved.listPhase)
        }
        var last = month(shell)
        XCTAssertFalse(last.monthBar.canGoOn, "twelve months on is the last")
        XCTAssertTrue(last.monthBar.canGoBack)
        XCTAssertEqual([StarToday.monthsShort(nil)[0], "2028"], last.monthBar.monthNameWords.args, "twelve months on from January 2027")
        let lastMonth: [String] = last.monthBar.monthNameWords.args
        shell.showMonthStep(step: 1)
        last = try await settled(shell)
        XCTAssertEqual(lastMonth, last.monthBar.monthNameWords.args, "a step past the last moves nothing")
        XCTAssertFalse(last.monthBar.canGoOn)
        XCTAssertEqual(TodayPhase.ready, last.listPhase, "a step past the last asks for nothing the platform refuses")
        for _ in 0..<24 {
            shell.showMonthStep(step: -1)
            _ = try await settled(shell)
        }
        last = month(shell)
        XCTAssertFalse(last.monthBar.canGoBack, "twelve months back is the first")
        XCTAssertEqual([StarToday.monthsShort(nil)[0], "2026"], last.monthBar.monthNameWords.args, "twelve months back from January 2027")
        XCTAssertEqual(TodayPhase.ready, last.listPhase)
        shell.showMonthStep(step: -1)
        let first = try await settled(shell)
        XCTAssertEqual([StarToday.monthsShort(nil)[0], "2026"], first.monthBar.monthNameWords.args, "a step before the first moves nothing")
        XCTAssertFalse(first.monthBar.canGoBack)
        XCTAssertEqual(TodayPhase.ready, first.listPhase, "a step before the first asks for nothing the platform refuses")
    }

    /// A child chosen shows their items and those of no child only, with no whose line; every child shows whose each is.
    func testAChosenChildShowsTheirOwn() async throws {
        let core = try makeApp()
        defer { core.close() }
        let shell = try await openCalendar(core, "river-guardian")
        defer { shell.close() }
        let all = month(shell)
        let second = try XCTUnwrap(all.childChips.last?.childId)
        let own = month(shell, child: second)
        XCTAssertEqual([false, false, true], own.childChips.map { $0.isPicked })
        let cards: [CalendarCard] = own.days.flatMap { $0.cards }
        XCTAssertFalse(cards.isEmpty, "the second child has items this month")
        XCTAssertTrue(cards.allSatisfy { $0.tail.whoseText == nil }, "a chosen child's cards say nobody's name")
        XCTAssertLessThanOrEqual(cards.count, all.days.flatMap { $0.cards }.count)
        let shared: [CalendarCard] = all.days.flatMap { $0.cards }
        XCTAssertTrue(shared.contains { $0.tail.whoseText != nil || !$0.states.isEmpty },
                      "every child shows whose each item is, or each child's state")
        XCTAssertEqual([true, false, false], month(shell, child: "not-a-child").childChips.map { $0.isPicked },
                       "a child who is not the family's shows every child")
    }

    /// The calendar is in the bar of a guardian, staff, a principal, a vice-principal and the board, chosen there
    /// itself; More shows chosen on it for the roles whose bar does not hold it (Android's Shell.kt:212).
    func testTheCalendarShowsChosenInTheBarOrMore() async throws {
        for persona in ["river-guardian", "river-office", "river-tch-3", "river-student"] {
            let core = try makeApp()
            defer { core.close() }
            core.model.startDemo(personaId: persona)
            let shell = try XCTUnwrap(core.openDemoShell(), persona)
            defer { shell.close() }
            let tabs = StarShellTab.barTabs(shell)
            let inBar: Bool = tabs.contains(StarShellTab.calendarTab)
            XCTAssertEqual(persona == "river-guardian" || persona == "river-office", inBar, persona)
            XCTAssertEqual(!inBar, StarShellTab.choosesMore(StarShellTab.calendarTab, tabs), persona)
            let named: (Module) -> String = { module in StarShellNames.moduleName(module, nil) }
            XCTAssertEqual(!inBar, shell.moreRows(typed: "", names: named).contains(Module.calendar),
                           "\(persona): More lists the calendar when the bar does not")
        }
    }

    /// R3's L4 on #293 (the liaison's ruling 6): the cost of a month's frame, each instant read in the school's zone
    /// through zoneOf, measured for D-374's record; no timing assertion, since timing is not steady under load.
    func testTheMonthsFrameCost() async throws {
        let core = try makeApp()
        defer { core.close() }
        let shell = try await openCalendar(core, "arabic-guardian")
        defer { shell.close() }
        measure {
            for _ in 0..<20 {
                _ = month(shell)
            }
        }
    }
}
