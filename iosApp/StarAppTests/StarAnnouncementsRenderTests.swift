@testable import StarApp
import StarCore
import SwiftUI
import XCTest

/// I10a (D-372): Announcements for the River and Arabic schools' guardians, in light and dark, drawn as the app draws
/// it (StarScreenPicture, D-350) on the demo shell's fixed clock; the test plan's English and Arabic runs give each image
/// in both (announcements_<persona>_<light|dark>_<en|ar>), the same in both by design, since the screen takes its
/// school's language whatever the app's. A notification's row opens the screen, and the kept note with no time is the
/// reason alone (R3's L3 on #293).
@MainActor
final class StarAnnouncementsRenderTests: XCTestCase {
    private var arabic: Bool { (ProcessInfo.processInfo.environment["STAR_EXPECTED_LANGUAGE"] ?? "en") == "ar" }

    private func makeApp() throws -> IosApp {
        let text = try XCTUnwrap(DemoBundleKt.bundledDemoText(), "demo-v1.json is not in the app's bundle")
        return IosApp(demoText: text, appVersion: StarAppState.marketingVersion, demoStore: MemoryDemoProgressStore(),
                      schoolClock: IosShellKt.fixedSchoolClock(atMillis: StarDemoShellRenderTests.fixedAt,
                                                                hour: StarDemoShellRenderTests.fixedHour))
    }

    /// The demo started as [persona] and its shell, once Today has loaded, with its announcements read.
    private func openAnnouncements(_ core: IosApp, _ persona: String) async throws -> IosShell {
        core.model.startDemo(personaId: persona)
        XCTAssertTrue(core.screenKind().isDemoShell, persona)
        let shell = try XCTUnwrap(core.openDemoShell(), persona)
        let until = Date().addingTimeInterval(10)
        while shell.today(months: StarToday.monthsShort(nil), datePattern: "{d} {m} {y}").todayPhase == TodayPhase.loading,
              Date() < until {
            try await Task.sleep(nanoseconds: 10_000_000)
        }
        _ = try await shell.refreshAnnouncements()
        return shell
    }

    func testDrawTheAnnouncements() async throws {
        let language = arabic ? "ar" : "en"
        var drawn: [Bool: [Data]] = [:]
        var looks: [String: [Data]] = [:]
        for persona in ["river-guardian", "arabic-guardian"] {
            let core = try makeApp()
            defer { core.close() }
            let shell = try await openAnnouncements(core, persona)
            defer { shell.close() }
            let list = shell.announcements(months: StarToday.monthsShort(nil), datePattern: "{d} {m} {y}")
            XCTAssertEqual(TodayPhase.ready, list.listPhase, persona)
            XCTAssertEqual(3, list.cards.count, persona)
            XCTAssertEqual([true, false, false], list.cards.map { $0.pinned }, "\(persona): the pinned one first")
            // Each demo announcement has a publishing time, so each card's line gives its date on the fixed clock.
            XCTAssertTrue(list.cards.allSatisfy { !$0.byLine.isEmpty }, "\(persona): a card drew no date")
            XCTAssertNil(list.keptProblem, "\(persona): the demo's list is fresh")
            let shown = core.demoSchoolNow().flatMap { StarLanguage.school($0.languageTag) }
            for isDark in [false, true] {
                let page = StarAnnouncementsView(shell: shell, shown: shown, tick: 0)
                    .modifier(StarShownLanguage(shown: shown))
                    .frame(width: 390, height: 1400)
                    .environment(\.layoutDirection, arabic ? .rightToLeft : .leftToRight)
                    .environment(\.locale, Locale(identifier: language))
                    .environment(\.colorScheme, isDark ? .dark : .light)
                let image = try StarScreenPicture.draw(page, width: 390, height: 1400, isDark: isDark)
                // The cards drew under the title (points 140 to 700 of 1400): a screen of its title alone is flat canvas there.
                XCTAssertTrue(try StarScreenPicture.drewSomething(image, top: 0.1, bottom: 0.5),
                              "\(persona): the cards drew nothing, dark \(isDark)")
                let picture: Data = try XCTUnwrap(image.pngData())
                drawn[isDark, default: []].append(picture)
                looks[persona, default: []].append(picture)
                let attachment = XCTAttachment(image: image)
                attachment.name = "announcements_\(persona)_\(isDark ? "dark" : "light")_\(language)"
                attachment.lifetime = .keepAlways
                add(attachment)
            }
        }
        // The two schools' lists are different words in different directions: a blank drawing would make them one.
        for (isDark, pictures) in drawn {
            XCTAssertEqual(2, Set(pictures).count, "the two schools drew the same announcements, dark \(isDark)")
        }
        // Light and dark are two looks of one screen: the same picture in both would mean the scheme did not reach it.
        for (persona, pair) in looks {
            XCTAssertEqual(2, pair.count, persona)
            XCTAssertNotEqual(pair[0], pair[1], "\(persona): light and dark drew the same announcements")
        }
    }

    /// Every demo notification routes to an announcement, so with Announcements built each row opens it (D-349, D-372).
    func testANotificationsRowOpensTheAnnouncements() async throws {
        let core = try makeApp()
        defer { core.close() }
        let shell = try await openAnnouncements(core, "river-guardian")
        defer { shell.close() }
        _ = try await shell.refreshNotifications()
        let rows = shell.notifications().noticeLines
        XCTAssertFalse(rows.isEmpty, "the demo has notifications")
        for row in rows {
            XCTAssertEqual(Module.announcements, row.opensModule, row.itemId)
            XCTAssertTrue(row.tappable, row.itemId)
        }
        XCTAssertTrue(shell.opens(module: Module.announcements))
        XCTAssertEqual(StarShellTab.announcementsTab, StarShellTab.of(Module.announcements, shell))
        XCTAssertTrue(StarShellTab.choosesMore(StarShellTab.announcementsTab), "More stays chosen on a screen it opens")
        XCTAssertFalse(StarShellTab.choosesMore(StarShellTab.homeTab))
        XCTAssertTrue(shell.moreRows(typed: "", names: { _ in "" }).contains(Module.announcements), "More lists it")
    }

    /// More's rows are the built modules with their names (the reviewer's H1 on I10a): each row has words, and a typed
    /// search finds Announcements by its name, as Android's More matches moduleName.
    func testMoreNamesEveryBuiltRowAndItsSearchFindsAnnouncements() async throws {
        for persona in ["river-guardian", "river-tch-3", "river-student", "arabic-guardian"] {
            let core = try makeApp()
            defer { core.close() }
            let shell = try await openAnnouncements(core, persona)
            defer { shell.close() }
            let shown = core.demoSchoolNow().flatMap { StarLanguage.school($0.languageTag) }
            let named: (Module) -> String = { module in StarShellNames.moduleName(module, shown) }
            let rows = shell.moreRows(typed: "", names: named)
            XCTAssertTrue(rows.contains(Module.announcements), "\(persona): More lists Announcements")
            for module in rows {
                XCTAssertFalse(named(module).isEmpty, "\(persona): More draws a row with no name for \(module)")
            }
            let word = StarWords.phrase(StarWordKey.moduleAnnouncements, shown: shown)
            XCTAssertFalse(word.isEmpty, persona)
            XCTAssertEqual([Module.announcements], shell.moreRows(typed: String(word.prefix(4)), names: named),
                           "\(persona): More's search finds Announcements by its name")
        }
    }

    /// R3's L3 on #293: with no time (a school zone that is not a region name) the kept note is the reason alone, with
    /// no "loaded at"; with one, the catalogue's kept_note holds both.
    func testTheKeptNoteWithoutATimeIsTheReasonAlone() {
        XCTAssertEqual("You're offline.", StarAnnouncements.keptWords("You're offline.", nil, .english))
        let both = StarAnnouncements.keptWords("You're offline.", "08:15", .english)
        XCTAssertTrue(both.hasPrefix("You're offline."), both)
        XCTAssertTrue(both.contains("08:15"), both)
        XCTAssertNotEqual("You're offline.", both)
    }
}
