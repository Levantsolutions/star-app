import StarCore
import UIKit
import XCTest

/// The app calls the shared core through plain Kotlin/Native interop (docs/IOS.md section 2.3).
final class StarAppTests: XCTestCase {
    func testTheSharedCoreFormatsMoney() throws {
        XCTAssertEqual("QAR 1,250.00", try StarCoreBridge.shared.formatMoney(minor: 125_000, currency: "QAR"))
        XCTAssertEqual("JOD 1.250", try StarCoreBridge.shared.formatMoney(minor: 1_250, currency: "JOD"))
    }

    /// The test plan (StarApp.xctestplan) runs every test in English and in Arabic. The app ships an ar.lproj, so under
    /// Arabic the app resolves to Arabic and lays out right to left; under English, left to right (D-306).
    func testTheLayoutDirectionFollowsTheLanguage() {
        let language = Locale.preferredLanguages.first ?? ""
        let resolved = Bundle.main.preferredLocalizations.first ?? ""
        XCTAssertTrue(["en", "ar"].contains(resolved), "the app resolved to \(resolved)")
        XCTAssertEqual(language.hasPrefix("ar"), resolved == "ar")
        XCTAssertEqual(resolved == "ar" ? .rightToLeft : .leftToRight, UIApplication.shared.userInterfaceLayoutDirection)
    }

    func testABadCurrencyThrowsInSwift() {
        XCTAssertThrowsError(try StarCoreBridge.shared.formatMoney(minor: 1, currency: "qar"))
    }
}
