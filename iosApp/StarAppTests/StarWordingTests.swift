import Foundation
import XCTest
@testable import StarApp

/// I7c (D-342): the wording catalogue, generated from the Android XML, resolves in the app in the run's language: a
/// plain string, a format argument in its place, and an Arabic plural in each of its six forms. The test plan runs
/// every test in English and in Arabic (STAR_EXPECTED_LANGUAGE).
final class StarWordingTests: XCTestCase {
    private var arabic: Bool { (ProcessInfo.processInfo.environment["STAR_EXPECTED_LANGUAGE"] ?? "en") == "ar" }

    private func word(_ key: String) -> String {
        Bundle.main.localizedString(forKey: key, value: "MISSING", table: nil)
    }

    func testAStringResolvesInTheRunsLanguage() {
        XCTAssertEqual(arabic ? "تسجيل الدخول" : "Sign in", word("sign_in_button"))
        XCTAssertEqual(arabic ? "إعادة المحاولة" : "Try again", word("attendance_try_again"))
        XCTAssertNotEqual("MISSING", word("months_short.0"))
    }

    func testAFormatArgumentKeepsItsPlace() {
        XCTAssertEqual(arabic ? "الحضور 92%" : "Attendance 92%", String(format: word("attendance_rate"), "92"))
    }

    func testEveryPluralFormResolves() {
        let wrong = word("two_step_wrong")
        let counts = [0, 1, 2, 3, 11, 100]
        // Western digits in Arabic too (HANDOFF "Arabic", D-050): the plural rule is the language's, the digits Latin, as
        // Android's u-nu-latn; a screen formats a count the same way (I8 on).
        let digits = Locale(identifier: arabic ? "ar@numbers=latn" : "en")
        let shown = counts.map { String(format: wrong, locale: digits, $0) }
        if arabic {
            XCTAssertEqual([
                "لم يُقبل هذا الرمز، ولم تتبقَّ محاولات.",
                "لم يُقبل هذا الرمز. تتبقى محاولة واحدة.",
                "لم يُقبل هذا الرمز. تتبقى محاولتان.",
                "لم يُقبل هذا الرمز. تتبقى 3 محاولات.",
                "لم يُقبل هذا الرمز. تتبقى 11 محاولةً.",
                "لم يُقبل هذا الرمز. تتبقى 100 محاولة.",
            ], shown)
        } else {
            XCTAssertEqual(counts.map { "That code did not work. You can try \($0) more time\($0 == 1 ? "" : "s")." }, shown)
        }
    }
    /// D-344 (I9a): the app's one count helper gives the language's plural form with Western digits, Arabic too: the
    /// same words as the catalogue's at u-nu-latn, and never an Arabic-Indic or Eastern Arabic-Indic digit.
    func testTheCountHelperUsesThePluralFormAndWesternDigits() {
        let place = Locale(identifier: arabic ? "ar" : "en")
        let digits = StarCounts.latin(place).identifier
        XCTAssertTrue(digits.hasPrefix(arabic ? "ar" : "en") && digits.contains("numbers=latn"), digits)
        let counts = [0, 1, 2, 3, 11, 100, 1250]
        for key in StarCountKey.allCases {
            XCTAssertNotEqual(key.rawValue, word(key.rawValue), "\(key.rawValue) is not in the catalogue")
            for count in counts {
                let shown = StarCounts.words(key, tally: count, place: place)
                XCTAssertFalse(shown.unicodeScalars.contains { (0x0660...0x0669).contains($0.value)
                    || (0x06F0...0x06F9).contains($0.value) }, "\(key.rawValue) \(count): \(shown)")
                XCTAssertFalse(shown.contains("%"), "\(key.rawValue) \(count): \(shown)")
            }
        }
        let wrong = { StarCounts.words(.twoStepWrong, tally: $0, place: place) }
        if arabic {
            XCTAssertEqual("لم يُقبل هذا الرمز. تتبقى محاولتان.", wrong(2))
            XCTAssertEqual("لم يُقبل هذا الرمز. تتبقى 3 محاولات.", wrong(3))
            XCTAssertEqual("لم يُقبل هذا الرمز. تتبقى 11 محاولةً.", wrong(11))
        } else {
            XCTAssertEqual("That code did not work. You can try 1 more time.", wrong(1))
            XCTAssertEqual("That code did not work. You can try 3 more times.", wrong(3))
        }
    }
    /// D-347: a count in a shown language (a demo school's) has that language's words, plural rule and Western digits,
    /// whatever the app's language; nil keeps the app's.
    func testACountTakesTheShownLanguage() {
        let english = Locale(identifier: "en")
        // All six Arabic forms in an English app (R2's L4 on #275): zero, one, two, few, many, other.
        XCTAssertEqual([
            "لم يُقبل هذا الرمز، ولم تتبقَّ محاولات.",
            "لم يُقبل هذا الرمز. تتبقى محاولة واحدة.",
            "لم يُقبل هذا الرمز. تتبقى محاولتان.",
            "لم يُقبل هذا الرمز. تتبقى 3 محاولات.",
            "لم يُقبل هذا الرمز. تتبقى 11 محاولةً.",
            "لم يُقبل هذا الرمز. تتبقى 100 محاولة.",
        ], [0, 1, 2, 3, 11, 100].map { StarCounts.words(.twoStepWrong, tally: $0, place: english, shown: .arabic) })
        XCTAssertEqual("That code did not work. You can try 3 more times.",
                       StarCounts.words(.twoStepWrong, tally: 3, place: Locale(identifier: "ar"), shown: .english))
        XCTAssertEqual(StarCounts.words(.twoStepWrong, tally: 3, place: Locale(identifier: arabic ? "ar" : "en")),
                       StarCounts.words(.twoStepWrong, tally: 3, place: Locale(identifier: arabic ? "ar" : "en"), shown: nil))
        for key in StarCountKey.allCases {
            for language in StarLanguage.allCases {
                XCTAssertNotNil(StarWords.countPattern(key, language), "\(key.rawValue) in \(language.rawValue)")
            }
        }
    }
}
