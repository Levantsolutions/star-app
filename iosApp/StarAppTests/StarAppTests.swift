import StarCore
import UIKit
import XCTest

/// The app calls the shared core through plain Kotlin/Native interop (docs/IOS.md section 2.3).
final class StarAppTests: XCTestCase {
    func testTheSharedCoreFormatsMoney() throws {
        XCTAssertEqual("QAR 1,250.00", try StarCoreBridge.shared.formatMoney(minor: 125_000, currency: "QAR"))
        XCTAssertEqual("JOD 1.250", try StarCoreBridge.shared.formatMoney(minor: 1_250, currency: "JOD"))
    }

    /// The test plan (StarApp.xctestplan) runs every test in English and in Arabic, and tells each run which language it
    /// set (STAR_EXPECTED_LANGUAGE), so a run whose language did not apply fails instead of passing on English. The
    /// app ships an ar.lproj, so under Arabic it resolves to Arabic and lays out right to left (D-306).
    @MainActor
    func testTheLayoutDirectionFollowsTheLanguage() {
        guard let expected = ProcessInfo.processInfo.environment["STAR_EXPECTED_LANGUAGE"] else {
            return XCTFail("run through StarApp.xctestplan, which sets STAR_EXPECTED_LANGUAGE")
        }
        let language = Locale.preferredLanguages.first ?? ""
        let resolved = Bundle.main.preferredLocalizations.first ?? ""
        XCTAssertTrue(language.hasPrefix(expected), "the device language is \(language)")
        XCTAssertEqual(expected, resolved)
        XCTAssertEqual(expected == "ar" ? .rightToLeft : .leftToRight, UIApplication.shared.userInterfaceLayoutDirection)
    }

    func testABadCurrencyThrowsInSwift() {
        XCTAssertThrowsError(try StarCoreBridge.shared.formatMoney(minor: 1, currency: "qar"))
    }
}
