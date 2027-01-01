@testable import StarApp
import StarCore
import SwiftUI
import XCTest

/// I9c1 (D-351): More > Language. The kept language reads only as one of the four, else "Same as phone" (its Keychain
/// tests are StarLanguageKeepTests, a class of their own); a pick is kept exactly when Android keeps it; the demo takes
/// its school's language unless one was chosen; and the screen is drawn in light and dark (attachments language_<light|dark>_<en|ar>,
/// which differ by language: the note and "Same as phone" are translated).
@MainActor
final class StarLanguageTests: XCTestCase {
    private var arabic: Bool { (ProcessInfo.processInfo.environment["STAR_EXPECTED_LANGUAGE"] ?? "en") == "ar" }
    private let river = DemoSchoolRow(id: "river", name: "River", languageTag: "en")
    private let lycee = DemoSchoolRow(id: "lycee", name: "Lycée", languageTag: "fr")
    private let arabicSchool = DemoSchoolRow(id: "arabic", name: "Arabic", languageTag: "ar")

    func testAKeptValueIsOneOfTheFourElseSameAsPhone() {
        XCTAssertEqual(StarLanguage.arabic, StarLanguageKeep.reading(StarStoreRead.found("ar")))
        XCTAssertEqual(StarLanguage.german, StarLanguageKeep.reading(StarStoreRead.found("de")))
        for other in ["system", "", "es", "EN", "en-GB", " fr"] {
            XCTAssertNil(StarLanguageKeep.reading(StarStoreRead.found(other)), other)
        }
        XCTAssertNil(StarLanguageKeep.reading(StarStoreRead.absent))
        // D-324's three-way read: a Keychain that cannot tell (locked before the first unlock) is "Same as phone"
        XCTAssertNil(StarLanguageKeep.reading(StarStoreRead.unavailable))
    }

    /// A hold whose picks are counted, not kept in the Keychain.
    private func counting() -> (StarLanguageHold, () -> [StarLanguage?]) {
        var kept: [StarLanguage?] = []
        let hold = StarLanguageHold(picked: nil) { pick in
            kept.append(pick)
            return true
        }
        return (hold, { kept })
    }

    func testOutsideADemoEveryPickIsKept() {
        let (hold, kept) = counting()
        hold.choose(StarLanguage.german, inDemoOf: nil)
        XCTAssertEqual(StarLanguage.german, hold.picked)
        hold.choose(nil, inDemoOf: nil)  // MainActivity.kt:303: "Same as phone" removes the kept one
        XCTAssertNil(hold.picked)
        XCTAssertEqual([StarLanguage.german, nil], kept())
    }

    func testSameAsPhoneInADemoFollowsThePhoneForThatSchoolAndIsNeverKept() {
        let (hold, kept) = counting()
        let app: StarLanguage = StarWords.appLanguage()
        let other: DemoSchoolRow = app == StarLanguage.french ? arabicSchool : lycee
        XCTAssertNotNil(hold.demoShown(other))  // the school's language, which is not the app's
        hold.choose(nil, inDemoOf: other.id)  // MainActivity.kt:316: nothing chosen, so the demo follows the phone
        XCTAssertEqual([], kept())
        XCTAssertNil(hold.picked)
        XCTAssertNil(hold.demoShown(other))
        XCTAssertNil(hold.rowInUse(other))  // "Same as phone" is the row in use
        // another school starts afresh, as Android's LaunchedEffect(demoSchool)
        let third: DemoSchoolRow = other.id == lycee.id ? arabicSchool : lycee
        if StarLanguage.school(third.languageTag) != app {
            XCTAssertEqual(StarLanguage.school(third.languageTag), hold.demoShown(third))
        }
        // a language picked inside a demo is kept, as Android's setLanguage(c)
        hold.choose(StarLanguage.german, inDemoOf: other.id)
        XCTAssertEqual([StarLanguage.german], kept())
        XCTAssertEqual(StarLanguage.german, hold.rowInUse(other))
    }

    /// R2's L3 on #284: a pick the phone did not keep (the put or the delete failed) changes nothing on screen.
    func testAPickThePhoneDidNotKeepChangesNothing() {
        let refusing = StarLanguageHold(picked: nil) { _ in false }
        refusing.choose(StarLanguage.german, inDemoOf: nil)  // the put fails
        XCTAssertNil(refusing.picked)
        refusing.choose(StarLanguage.arabic, inDemoOf: lycee.id)
        XCTAssertNil(refusing.picked)
        let kept = StarLanguageHold(picked: StarLanguage.french) { _ in false }
        kept.choose(nil, inDemoOf: nil)  // the delete fails
        XCTAssertEqual(StarLanguage.french, kept.picked)
        kept.choose(nil, inDemoOf: lycee.id)  // "Same as phone" with a kept language is a delete in a demo too
        XCTAssertEqual(StarLanguage.french, kept.picked)
        XCTAssertNil(kept.phoneFollowedAt)
    }

    /// R2's M1 on #284: a demo's "Same as phone" ends when the demo's school changes, leaving the demo included, as
    /// Android's LaunchedEffect(demoSchool) (MainActivity.kt:402).
    func testSameAsPhoneEndsWhenTheDemosSchoolChanges() {
        let (hold, kept) = counting()
        let school: StarLanguage? = StarLanguage.school(lycee.languageTag)
        XCTAssertEqual(school, hold.demoShown(lycee))  // French: neither run's app language
        hold.choose(nil, inDemoOf: lycee.id)
        XCTAssertNil(hold.demoShown(lycee))
        hold.demoSchoolChanged()
        XCTAssertEqual(school, hold.demoShown(lycee))  // the school's language again
        XCTAssertEqual([], kept())
    }

    /// The key ShellView's .task(id:) watches: the picker's role step's school or the shell's, empty elsewhere; leaving
    /// the Lycée demo and opening it again changes it twice, so "Same as phone" ends on the way out.
    func testLeavingTheDemoAndReturningShowsTheSchoolsLanguageAgain() {
        let state = StarAppState()
        defer { state.stop() }
        let hold = StarLanguageHold(picked: nil) { _ in true }
        var keys: [String] = []
        let watch: () -> Void = {
            let key: String = ShellView.demoSchoolKey(state)
            if keys.last != key {
                keys.append(key)
                hold.demoSchoolChanged()  // what the .task(id:) does at each change
            }
        }
        waitFor { state.screen != .starting }
        watch()
        state.app.model.openDemo(schoolId: "lycee")
        waitFor { state.screen == .demoPicker && state.pickerSchool == "lycee" }
        watch()
        state.app.model.startDemo(personaId: "lycee-guardian")
        waitFor { state.screen.isDemoShell }
        watch()
        let school: DemoSchoolRow? = state.app.demoSchoolNow()
        XCTAssertEqual("lycee", school?.id)
        hold.choose(nil, inDemoOf: "lycee")
        XCTAssertNil(hold.demoShown(school))  // the demo follows the phone
        state.app.model.endDemo()
        waitFor { !state.screen.isDemoShell && state.screen != .demoPicker }
        watch()
        state.app.model.openDemo(schoolId: "lycee")
        waitFor { state.screen == .demoPicker && state.pickerSchool == "lycee" }
        watch()
        XCTAssertEqual(["", "lycee", "", "lycee"], keys)
        XCTAssertEqual(StarLanguage.french, StarDemoPicker.shownLanguage(state.app, "lycee", hold))
    }

    private func waitFor(_ done: () -> Bool) {
        let deadline = Date().addingTimeInterval(5)
        while !done() && Date() < deadline {
            RunLoop.main.run(until: Date().addingTimeInterval(0.02))
        }
    }

    func testTheDemoTakesItsSchoolsLanguageUnlessOneWasChosen() {
        let app: StarLanguage = StarWords.appLanguage()
        let free = StarLanguageHold(picked: nil) { _ in true }
        for row in [river, lycee, arabicSchool] {
            let school: StarLanguage? = StarLanguage.school(row.languageTag)
            // the shared core's rule: the school's language, or none when the app already shows it
            XCTAssertEqual(school == app ? nil : school, free.demoShown(row), row.id)
            XCTAssertEqual(school == app ? nil : school, free.rowInUse(row), row.id)
        }
        let set = StarLanguageHold(picked: StarLanguage.german) { _ in true }
        for row in [river, lycee, arabicSchool] {
            XCTAssertEqual(StarLanguage.german, set.demoShown(row), row.id)  // the choice wins
            XCTAssertEqual(StarLanguage.german, set.rowInUse(row), row.id)
        }
        XCTAssertNil(free.demoShown(nil))
        XCTAssertEqual(StarLanguage.german, set.demoShown(nil))
    }

    func testTheRowsAndTheSummaryAreAndroidsWords() {
        let rows = LanguagePickKt.languageRows(usedTag: nil)
        XCTAssertEqual(["Same as phone", "English", "العربية", "Français", "Deutsch"],
                       rows.map { row in StarLanguageView.rowWords(row, StarLanguage.english) })
        XCTAssertEqual("مثل الهاتف", StarLanguageView.rowWords(rows[0], StarLanguage.arabic))
        XCTAssertEqual("Deutsch", StarLanguageView.rowWords(rows[4], StarLanguage.arabic))  // never translated
        XCTAssertEqual("Same as phone", StarLanguageView.summary(nil, StarLanguage.english))
        XCTAssertEqual("العربية", StarLanguageView.summary(StarLanguage.arabic, StarLanguage.english))
        XCTAssertEqual("The app follows your phone's language unless you choose one here.",
                       StarWords.phrase(StarWordKey.languageNote, shown: StarLanguage.english))
    }

    func testTheAppLanguageIsTheRunsLanguage() {
        XCTAssertEqual(arabic ? StarLanguage.arabic : StarLanguage.english, StarWords.appLanguage())
    }

    func testDrawTheLanguageScreen() throws {
        let language = arabic ? "ar" : "en"
        var drawn: [Data] = []
        for isDark in [false, true] {
            let hold = StarLanguageHold(picked: nil) { _ in true }
            let page = StarLanguageView(hold: hold, school: nil, shown: nil) {}
                .frame(width: 390)
                .environment(\.layoutDirection, arabic ? .rightToLeft : .leftToRight)
                .environment(\.locale, Locale(identifier: language))
                .environment(\.colorScheme, isDark ? .dark : .light)
            let image = try StarScreenPicture.draw(page, width: 390, height: 700, isDark: isDark)
            XCTAssertTrue(try StarScreenPicture.drewSomething(image, top: 0.05, bottom: 0.5),
                          "the Language screen drew nothing, dark \(isDark)")
            drawn.append(try XCTUnwrap(image.pngData()))
            let attachment = XCTAttachment(image: image)
            attachment.name = "language_\(isDark ? "dark" : "light")_\(language)"
            attachment.lifetime = .keepAlways
            add(attachment)
        }
        XCTAssertNotEqual(drawn[0], drawn[1], "light and dark drew the same Language screen")
    }
}
