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

    // I5d (D-324): the Keychain store, on the simulator. Each test starts and ends with every store cleared.
    override func setUp() {
        super.setUp()
        StarStoreName.allCases.forEach { XCTAssertTrue(StarSecureStore(store: $0).clear()) }
    }

    override func tearDown() {
        StarStoreName.allCases.forEach { _ = StarSecureStore(store: $0).clear() }
        super.tearDown()
    }

    func testTheStoreWritesReadsOverwritesAndDeletes() {
        let store = StarSecureStore(store: .session)
        XCTAssertNil(store.read(.sessions))
        XCTAssertTrue(store.put(.sessions, "first"))
        XCTAssertEqual("first", store.read(.sessions))
        XCTAssertTrue(store.put(.sessions, "second"))  // the duplicate-add path: add, then update
        XCTAssertEqual("second", store.read(.sessions))
        XCTAssertTrue(store.delete(.sessions))
        XCTAssertNil(store.read(.sessions))
        XCTAssertTrue(store.delete(.sessions))  // nothing to delete is success
        XCTAssertTrue(store.put(.owner, "o"))
        XCTAssertTrue(store.put(.held, "h"))
        XCTAssertTrue(store.clear())
        XCTAssertNil(store.read(.owner))
        XCTAssertNil(store.read(.held))
        XCTAssertTrue(store.clear())  // nothing to clear is success
    }

    func testAStoreReadsNoOtherStoresEntries() {
        XCTAssertTrue(StarSecureStore(store: .offline).put(.owner, "offline owner"))
        XCTAssertNil(StarSecureStore(store: .checkout).read(.owner))
        XCTAssertTrue(StarSecureStore(store: .checkout).clear())
        XCTAssertEqual("offline owner", StarSecureStore(store: .offline).read(.owner))
    }

    func testAnItemIsThisDeviceOnlyAndNeverSynchronised() {
        XCTAssertTrue(StarSecureStore(store: .lock).put(.lockInfo, "x"))
        let query: [CFString: Any] = [kSecClass: kSecClassGenericPassword,
                                      kSecAttrService: StarSecureStore.servicePrefix + "lock",
                                      kSecAttrAccount: "lock-info", kSecReturnAttributes: true,
                                      kSecMatchLimit: kSecMatchLimitOne]
        var found: CFTypeRef?
        XCTAssertEqual(errSecSuccess, SecItemCopyMatching(query as CFDictionary, &found))
        let attributes = found as? [String: Any] ?? [:]
        XCTAssertEqual(kSecAttrAccessibleWhenUnlockedThisDeviceOnly as String, attributes[kSecAttrAccessible as String] as? String)
        XCTAssertEqual(false, (attributes[kSecAttrSynchronizable as String] as? NSNumber)?.boolValue ?? false)
    }

    func testAReinstallClearsTheKeychainBeforeAnythingReads() throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        XCTAssertTrue(StarSecureStore(store: .session).put(.sessions, "left by an earlier install"))
        StarSecureStore.prepare(folder: folder)  // no marker: a fresh install, so every store is cleared
        XCTAssertNil(StarSecureStore(store: .session).read(.sessions))
        XCTAssertTrue(FileManager.default.fileExists(atPath: folder.appendingPathComponent("set-up").path))
        let excluded = try folder.appendingPathComponent("set-up").resourceValues(forKeys: [.isExcludedFromBackupKey])
        XCTAssertEqual(true, excluded.isExcludedFromBackup)
        XCTAssertTrue(StarSecureStore(store: .session).put(.sessions, "this install's"))
        StarSecureStore.prepare(folder: folder)  // the marker is there: nothing is cleared
        XCTAssertEqual("this install's", StarSecureStore(store: .session).read(.sessions))
        StarSecureStore.prepare(folder: nil)  // no folder: fail closed, cleared
        XCTAssertNil(StarSecureStore(store: .session).read(.sessions))
    }

    // Not executed: a read while the device is locked fails (WhenUnlockedThisDeviceOnly); the simulator cannot lock.
}

