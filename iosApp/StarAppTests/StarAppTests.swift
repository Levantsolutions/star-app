import StarCore
import XCTest

/// The app calls the shared core through plain Kotlin/Native interop (docs/IOS.md section 2.3).
final class StarAppTests: XCTestCase {
    func testTheSharedCoreFormatsMoney() {
        XCTAssertEqual("QAR 1,250.00", StarCoreBridge.shared.formatMoney(minor: 125_000, currency: "QAR"))
        XCTAssertEqual("JOD 1.250", StarCoreBridge.shared.formatMoney(minor: 1_250, currency: "JOD"))
    }
}
