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
}
