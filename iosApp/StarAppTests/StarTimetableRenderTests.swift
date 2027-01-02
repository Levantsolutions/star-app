@testable import StarApp
import StarCore
import SwiftUI
import XCTest

/// I10b (D-373): the timetable for the River school's student and guardian and the Arabic school's guardian, in light
/// and dark, drawn as the app draws it (StarScreenPicture, D-350) on the demo shell's fixed clock; the test plan's
/// English and Arabic runs give each image in both (timetable_<persona>_<light|dark>_<en|ar>), the same in both by
/// design, since the screen takes its school's language whatever the app's. It opens on the school's day, Tuesday.
@MainActor
final class StarTimetableRenderTests: XCTestCase {
    private var arabic: Bool { (ProcessInfo.processInfo.environment["STAR_EXPECTED_LANGUAGE"] ?? "en") == "ar" }

    private func makeApp() throws -> IosApp {
        let text = try XCTUnwrap(DemoBundleKt.bundledDemoText(), "demo-v1.json is not in the app's bundle")
        return IosApp(demoText: text, appVersion: StarAppState.marketingVersion, demoStore: MemoryDemoProgressStore(),
                      schoolClock: IosShellKt.fixedSchoolClock(atMillis: StarDemoShellRenderTests.fixedAt,
                                                                hour: StarDemoShellRenderTests.fixedHour))
    }

    /// The demo started as [persona] and its shell, once Today has loaded, with its timetable read.
    private func openTimetable(_ core: IosApp, _ persona: String) async throws -> IosShell {
        core.model.startDemo(personaId: persona)
        XCTAssertTrue(core.screenKind().isDemoShell, persona)
        let shell = try XCTUnwrap(core.openDemoShell(), persona)
        let until = Date().addingTimeInterval(10)
        while shell.today(months: StarToday.monthsShort(nil), datePattern: "{d} {m} {y}").todayPhase == TodayPhase.loading,
              Date() < until {
            try await Task.sleep(nanoseconds: 10_000_000)
        }
        _ = try await shell.refreshTimetable()
        return shell
    }

    private func week(_ shell: IosShell, day: Int32 = 0, child: String? = nil) -> TimetableFrame {
        shell.timetable(months: StarToday.monthsShort(nil), datePattern: "{d} {m} {y}", chosenDay: day, chosenChild: child)
    }

    func testDrawTheTimetable() async throws {
        let language = arabic ? "ar" : "en"
        var drawn: [Bool: [Data]] = [:]
        let personas = ["river-student", "river-guardian", "arabic-guardian"]
        for persona in personas {
            let core = try makeApp()
            defer { core.close() }
            let shell = try await openTimetable(core, persona)
            defer { shell.close() }
            let frame = week(shell)
            XCTAssertEqual(TodayPhase.ready, frame.listPhase, persona)
            XCTAssertTrue(frame.published, persona)
            // The fixed clock is Tuesday 5 January 2027 at every demo school: the timetable opens on Tuesday (ISO 2).
            XCTAssertEqual([2], frame.dayChips.filter { $0.isPicked }.map { $0.isoDay }, persona)
            XCTAssertEqual([1, 2, 3, 4, 5], frame.dayChips.map { $0.isoDay }, "\(persona): the demo's school days")
            XCTAssertFalse(frame.noLessons, "\(persona): Tuesday has lessons")
            XCTAssertFalse(frame.periodSlots.isEmpty, persona)
            XCTAssertNil(frame.keptReading, persona)
            let shown = core.demoSchoolNow().flatMap { StarLanguage.school($0.languageTag) }
            var looks: [Data] = []
            for isDark in [false, true] {
                let page = StarTimetableView(shell: shell, shown: shown, tick: 0)
                    .modifier(StarShownLanguage(shown: shown))
                    .frame(width: 390, height: 1400)
                    .environment(\.layoutDirection, arabic ? .rightToLeft : .leftToRight)
                    .environment(\.locale, Locale(identifier: language))
                    .environment(\.colorScheme, isDark ? .dark : .light)
                let image = try StarScreenPicture.draw(page, width: 390, height: 1400, isDark: isDark)
                XCTAssertTrue(try StarScreenPicture.drewSomething(image, top: 0.1, bottom: 0.5),
                              "\(persona): the periods drew nothing, dark \(isDark)")
                let picture: Data = try XCTUnwrap(image.pngData())
                drawn[isDark, default: []].append(picture)
                looks.append(picture)
                let attachment = XCTAttachment(image: image)
                attachment.name = "timetable_\(persona)_\(isDark ? "dark" : "light")_\(language)"
                attachment.lifetime = .keepAlways
                add(attachment)
            }
            XCTAssertNotEqual(looks[0], looks[1], "\(persona): light and dark drew the same timetable")
        }
        for (isDark, pictures) in drawn {
            XCTAssertEqual(personas.count, Set(pictures).count, "two personas drew the same timetable, dark \(isDark)")
        }
    }

    /// A day chosen on a chip shows that day; a day the school does not teach falls back to today (Android's pick).
    func testAChosenDayShowsAndAnUnknownOneFallsBack() async throws {
        let core = try makeApp()
        defer { core.close() }
        let shell = try await openTimetable(core, "river-student")
        defer { shell.close() }
        XCTAssertEqual([4], week(shell, day: 4).dayChips.filter { $0.isPicked }.map { $0.isoDay })
        XCTAssertEqual([2], week(shell, day: 7).dayChips.filter { $0.isPicked }.map { $0.isoDay }, "Sunday: no school, today")
        XCTAssertEqual([2], week(shell, day: 9).dayChips.filter { $0.isPicked }.map { $0.isoDay }, "no such day: today")
    }

    /// More names the timetable and opens it; Today's lessons open it now that it is built (D-373).
    func testTheTimetableOpensFromMoreAndTodaysLessons() async throws {
        let core = try makeApp()
        defer { core.close() }
        let shell = try await openTimetable(core, "river-guardian")
        defer { shell.close() }
        XCTAssertTrue(shell.opens(module: Module.timetable))
        XCTAssertEqual(StarShellTab.timetableTab, StarShellTab.of(Module.timetable, shell))
        XCTAssertFalse(StarShellNames.moduleName(Module.timetable, nil).isEmpty)
        let named: (Module) -> String = { module in StarShellNames.moduleName(module, nil) }
        XCTAssertTrue(shell.moreRows(typed: "", names: named).contains(Module.timetable), "a guardian's More lists it")
        let day = shell.today(months: StarToday.monthsShort(nil), datePattern: "{d} {m} {y}")
        for line in day.lessons {
            XCTAssertEqual(Module.timetable, line.target, line.itemId)
            XCTAssertTrue(line.opens, "a lesson line opens the timetable: \(line.itemId)")
        }
    }

    /// The bar is barModules() (D-373, the liaison's ruling 3): the student's holds Today then the timetable, whose item
    /// shows chosen on the timetable while More does not; D-374: a guardian's, staff's, a principal's, a vice-principal's
    /// and the board's hold Today then the calendar, a teacher's Today alone; More shows chosen when it opened the
    /// timetable for every role but the student.
    func testTheBarIsTheRolesBuiltModules() async throws {
        let bars: [String: [Module]] = [
            "river-student": [Module.today, Module.timetable], "river-guardian": [Module.today, Module.calendar],
            "river-tch-3": [Module.today], "river-principal": [Module.today, Module.calendar],
            "river-vice": [Module.today, Module.calendar], "river-board": [Module.today, Module.calendar],
            "river-office": [Module.today, Module.calendar], "arabic-guardian": [Module.today, Module.calendar],
        ]
        for (persona, bar) in bars {
            let core = try makeApp()
            defer { core.close() }
            let shell = try await openTimetable(core, persona)
            defer { shell.close() }
            XCTAssertEqual(bar, shell.barModules(), persona)
            let tabs = StarShellTab.barTabs(shell)
            XCTAssertEqual(bar.count, tabs.count, persona)
            XCTAssertEqual(StarShellTab.homeTab, tabs.first, persona)
            let timetableInBar: Bool = tabs.contains(StarShellTab.timetableTab)
            XCTAssertEqual(persona == "river-student", timetableInBar, persona)
            XCTAssertEqual(!timetableInBar, StarShellTab.choosesMore(StarShellTab.timetableTab, tabs),
                           "\(persona): More shows chosen on the timetable only when it is in no bar item")
            XCTAssertTrue(StarShellTab.choosesMore(StarShellTab.announcementsTab, tabs), persona)
            XCTAssertFalse(StarShellTab.choosesMore(StarShellTab.homeTab, tabs), persona)
            for module in bar {
                XCTAssertFalse(StarShellNames.moduleName(module, nil).isEmpty, "\(persona): a bar item with no name")
            }
        }
    }

    /// The day names are the catalogue's weekdays_long, Monday first, in the shown language; none past the seventh.
    func testTheDayNamesAreTheCataloguesWeek() {
        XCTAssertEqual("Monday", StarTimetable.dayName(0, .english))
        XCTAssertEqual("Sunday", StarTimetable.dayName(6, .english))
        XCTAssertEqual("", StarTimetable.dayName(7, .english))
        XCTAssertEqual("", StarTimetable.dayName(-1, .english))
        XCTAssertNotEqual(StarTimetable.dayName(0, .english), StarTimetable.dayName(0, .arabic))
    }
}
