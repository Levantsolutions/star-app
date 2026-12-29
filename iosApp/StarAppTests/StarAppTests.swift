import StarCore
import XCTest

/// The app calls the shared core through plain Kotlin/Native interop (docs/IOS.md section 2.3).
final class StarAppTests: XCTestCase {
    func testTheSharedCoreFormatsMoney() throws {
        XCTAssertEqual("QAR 1,250.00", try StarCoreBridge.shared.formatMoney(minor: 125_000, currency: "QAR"))
        XCTAssertEqual("JOD 1.250", try StarCoreBridge.shared.formatMoney(minor: 1_250, currency: "JOD"))
    }

    func testABadCurrencyThrowsInSwift() {
        XCTAssertThrowsError(try StarCoreBridge.shared.formatMoney(minor: 1, currency: "qar"))
    }
}
