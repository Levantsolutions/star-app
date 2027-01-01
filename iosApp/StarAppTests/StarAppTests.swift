@testable import StarApp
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

    // I5b (D-322): Ed25519 through CryptoKit against RFC 8032's test vectors 1 to 3 (section 7.1), and the cases
    // Tink's Ed25519Verify refuses on Android: a changed signature, message or key, a wrong length, and a signature
    // whose S is not below the group order (S + L).
    private static let key1 = "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"
    private static let sig1 = "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b"
    private static let key2 = "3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c"
    private static let sig2 = "92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00"
    private static let key3 = "fc51cd8e6218a1a38da47ed00230f0580816ed13ba3303ac5deb911548908025"
    private static let sig3 = "6291d657deec24024827e69c3abe01a30ce548a284743a445e3680d7db5ac3ac18ff9b538d16f290ae67f760984dc6594a7c15e9716ed28dc027beceea1ec40a"
    private static let sig1PlusOrder = "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901554c8c7872aa064e049dbb3013fbf29380d25bf5f0595bbe24655141438e7a101b"

    private func bytes(_ hex: String) -> KotlinByteArray {
        let digits = Array(hex.utf8)
        let out = KotlinByteArray(size: Int32(digits.count / 2))
        for i in 0..<digits.count / 2 {
            let value = UInt8(String(decoding: digits[2 * i ..< 2 * i + 2], as: UTF8.self), radix: 16)!
            out.set(index: Int32(i), value: Int8(bitPattern: value))
        }
        return out
    }

    private func verifies(_ key: String, _ message: String, _ signature: String) -> Bool {
        StarSignatureCheck().verifyEd25519(publicKey: bytes(key), message: bytes(message), signature: bytes(signature))
    }

    func testRfc8032VectorsVerify() {
        XCTAssertTrue(verifies(Self.key1, "", Self.sig1))
        XCTAssertTrue(verifies(Self.key2, "72", Self.sig2))
        XCTAssertTrue(verifies(Self.key3, "af82", Self.sig3))
    }

    func testAChangedSignatureMessageOrKeyFails() {
        XCTAssertFalse(verifies(Self.key1, "", "f5" + String(Self.sig1.dropFirst(2))))  // one bit of R changed
        XCTAssertFalse(verifies(Self.key1, "", String(Self.sig1.dropLast(2)) + "0a"))  // one bit of S changed
        XCTAssertFalse(verifies(Self.key2, "73", Self.sig2))  // the message changed
        XCTAssertFalse(verifies(Self.key2, "", Self.sig1))  // another key
        XCTAssertFalse(verifies(Self.key1, "72", Self.sig2))  // another key's signature
    }

    func testAWrongLengthFails() {
        XCTAssertFalse(verifies(String(Self.key1.dropLast(2)), "", Self.sig1))  // a 31-byte key
        XCTAssertFalse(verifies(Self.key1 + "00", "", Self.sig1))  // a 33-byte key
        XCTAssertFalse(verifies(Self.key1, "", String(Self.sig1.dropLast(2))))  // a 63-byte signature
        XCTAssertFalse(verifies(Self.key1, "", Self.sig1 + "00"))  // a 65-byte signature
        XCTAssertFalse(verifies("", "", ""))
    }

    func testASignatureWithSAboveTheOrderFails() {
        XCTAssertFalse(verifies(Self.key1, "", Self.sig1PlusOrder))
    }

    /// I6 (D-325): the shared updater verifies through the `SignatureVerifier` type, and StarSignatureCheck is that
    /// type's one iOS form: a good signature passes and a changed one is refused through it.
    func testTheUpdatersVerifierIsTheCryptoKitCheck() {
        let verifier: SignatureVerifier = StarSignatureCheck()
        XCTAssertTrue(verifier.verifyEd25519(publicKey: bytes(Self.key1), message: bytes(""), signature: bytes(Self.sig1)))
        XCTAssertFalse(verifier.verifyEd25519(publicKey: bytes(Self.key1), message: bytes(""), signature: bytes(Self.sig1PlusOrder)))
        XCTAssertFalse(verifier.verifyEd25519(publicKey: bytes(Self.key2), message: bytes(""), signature: bytes(Self.sig1)))
    }

    /// I6b (D-334): the test host's launch asked the config run once at the process start (StarApp's init) and once at
    /// its first activation (the phase's onChange), and nothing else asked it. The run is unpinned, so neither asked
    /// anything of the network.
    func testEachTriggerAsksTheConfigRunOnce() {
        let run: IosConfigRun = IosConfig.shared.run
        let asked = expectation(for: NSPredicate { _, _ in run.asked() >= 2 }, evaluatedWith: nil)
        wait(for: [asked], timeout: 10)
        XCTAssertEqual(2, run.asked(), "the process start and the first activation, once each")
        XCTAssertNil(run.verified(), "an iOS build pins no keys: nothing stored is used")
    }
}

