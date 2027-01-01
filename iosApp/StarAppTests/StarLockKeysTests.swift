import Foundation
import Security
@testable import StarApp
import XCTest

/// I5f1 (D-332, the liaison's rulings): the lock key's wrap and unwrap, run through the app's own sealing and opening on
/// a software P-256 key, which lives in the test target alone (the app's one kind is the Secure Enclave's). On the
/// simulator the Enclave's key is asked for too: it is made, and then it is the Enclave's and seals, or the provider says
/// it cannot be and seals nothing; it never falls back to a software key. Every call runs off the main actor. Demo bytes
/// only.
final class StarLockKeysTests: XCTestCase {
    /// The test target's key: the same contract on a software key kept in memory, never in the app.
    private final class StarSoftwareLockKey: StarLockKeyProvider, @unchecked Sendable {
        private var privateKey: SecKey?

        func makeKey() async -> Bool {
            if privateKey == nil {
                let attributes: [CFString: Any] = [kSecAttrKeyType: kSecAttrKeyTypeECSECPrimeRandom, kSecAttrKeySizeInBits: 256]
                privateKey = SecKeyCreateRandomKey(attributes as CFDictionary, nil)
            }
            return privateKey != nil
        }

        func wrap(_ dataKey: Data) async -> Data? {
            privateKey.flatMap { key in SecKeyCopyPublicKey(key) }.flatMap { key in StarEnclaveLockKey.sealing(dataKey, key) }
        }

        func unwrap(_ wrapped: Data) async -> Data? {
            privateKey.flatMap { key in StarEnclaveLockKey.opening(wrapped, key) }
        }

        func delete() async -> Bool {
            privateKey = nil
            return true
        }
    }

    private let dataKey = Data((0 ..< 32).map { UInt8($0) })

    override func tearDown() async throws {
        _ = await StarEnclaveLockKey().delete()
        try await super.tearDown()
    }

    func testTheDataKeyRoundTrips() async {
        let key = StarSoftwareLockKey()
        let made = await key.makeKey()
        XCTAssertTrue(made)
        let wrapped = await key.wrap(dataKey)
        XCTAssertNotNil(wrapped)
        XCTAssertNotEqual(dataKey, wrapped)
        let opened = await key.unwrap(wrapped ?? Data())
        XCTAssertEqual(dataKey, opened)
    }

    func testEachSealIsFresh() async {
        let key = StarSoftwareLockKey()
        let made = await key.makeKey()
        XCTAssertTrue(made)
        let first = await key.wrap(dataKey), second = await key.wrap(dataKey)
        XCTAssertNotNil(first)
        XCTAssertNotEqual(first, second, "a fresh ephemeral key each time")
    }

    func testAnotherKeyOpensNothing() async {
        let mine = StarSoftwareLockKey(), other = StarSoftwareLockKey()
        let madeMine = await mine.makeKey(), madeOther = await other.makeKey()
        XCTAssertTrue(madeMine && madeOther)
        let wrapped = await mine.wrap(dataKey)
        XCTAssertNotNil(wrapped)
        let opened = await other.unwrap(wrapped ?? Data())
        XCTAssertNil(opened)
    }

    func testATamperedSealOpensNothing() async throws {
        let key = StarSoftwareLockKey()
        let made = await key.makeKey()
        XCTAssertTrue(made)
        var wrapped = try XCTUnwrap(await key.wrap(dataKey))
        wrapped[wrapped.count - 1] ^= 0x01
        let opened = await key.unwrap(wrapped)
        XCTAssertNil(opened)
    }

    func testAKeyThatIsGoneOpensNothing() async throws {
        let key = StarSoftwareLockKey()
        let made = await key.makeKey()
        XCTAssertTrue(made)
        let wrapped = try XCTUnwrap(await key.wrap(dataKey))
        let deleted = await key.delete()
        XCTAssertTrue(deleted)
        let opened = await key.unwrap(wrapped), resealed = await key.wrap(dataKey)
        XCTAssertNil(opened)
        XCTAssertNil(resealed)
    }

    func testTheAlgorithmIsTheOneTheKeyTakes() async {
        let key = StarSoftwareLockKey()
        let made = await key.makeKey()
        XCTAssertTrue(made)
        XCTAssertEqual(SecKeyAlgorithm.eciesEncryptionCofactorVariableIVX963SHA256AESGCM, StarLockAlgorithm.wrapping)
        let wrapped = await key.wrap(dataKey)
        XCTAssertNotNil(wrapped)
    }

    /// The kept key's token id, read from the Keychain by the provider's tag, or nil when none is kept.
    private func keptTokenID() -> String? {
        let search: [CFString: Any] = [kSecClass: kSecClassKey, kSecAttrApplicationTag: StarEnclaveLockKey.keyTag,
                                       kSecReturnAttributes: true, kSecMatchLimit: kSecMatchLimitOne]
        var found: CFTypeRef?
        guard SecItemCopyMatching(search as CFDictionary, &found) == errSecSuccess,
              let attributes = found as? [CFString: Any] else {
            return nil
        }
        return attributes[kSecAttrTokenID] as? String
    }

    func testTheEnclaveKeyIsTheEnclavesOrSealsNothing() async {
        let key = StarEnclaveLockKey()
        let made = await key.makeKey()
        if made {
            // the liaison's ruling (3): a key that is made is the Secure Enclave's, and its public half seals
            XCTAssertEqual(kSecAttrTokenIDSecureEnclave as String, keptTokenID())
            let again = await key.makeKey()
            XCTAssertTrue(again, "a kept key is used again")
            let wrapped = await key.wrap(dataKey)
            XCTAssertNotNil(wrapped, "the public half seals with no prompt")
        } else {
            XCTAssertNil(keptTokenID(), "no key is kept when none could be made")
            let wrapped = await key.wrap(dataKey)
            XCTAssertNil(wrapped, "no Enclave key, so nothing is sealed: no software fallback")
        }
        let deleted = await key.delete()
        XCTAssertTrue(deleted)
        let resealed = await key.wrap(dataKey)
        XCTAssertNil(resealed, "a deleted key seals nothing")
    }

    /// The liaison's ruling (4): every call runs off the main actor. Called from the main actor here, each checks with
    /// dispatchPrecondition, so a call that ran on the main queue would stop this test.
    @MainActor
    func testEveryCallRunsOffTheMainActor() async {
        XCTAssertTrue(Thread.isMainThread)
        let key = StarEnclaveLockKey()
        _ = await key.makeKey()
        _ = await key.wrap(dataKey)
        _ = await key.unwrap(Data([1, 2, 3]))
        let deleted = await key.delete()
        XCTAssertTrue(deleted)
    }
}
