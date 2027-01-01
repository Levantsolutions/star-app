import Foundation
import Security
@testable import StarApp
import XCTest

/// I5f1 (D-332, the liaison's ruling): the lock key's wrap and unwrap, run through the app's own sealing and opening on
/// a software P-256 key, which lives in the test target alone (the app's one kind is the Secure Enclave's). On the
/// simulator the Enclave's key is asked for too: it is made, or the provider says it cannot be and seals nothing, and
/// it never falls back to a software key. Demo bytes only.
final class StarLockKeysTests: XCTestCase {
    /// The test target's key: the same contract on a software key kept in memory, never in the app.
    private final class StarSoftwareLockKey: StarLockKeyProvider {
        private var privateKey: SecKey?

        func makeKey() -> Bool {
            if privateKey == nil {
                let attributes: [CFString: Any] = [kSecAttrKeyType: kSecAttrKeyTypeECSECPrimeRandom, kSecAttrKeySizeInBits: 256]
                privateKey = SecKeyCreateRandomKey(attributes as CFDictionary, nil)
            }
            return privateKey != nil
        }

        func wrap(_ dataKey: Data) -> Data? {
            privateKey.flatMap { key in SecKeyCopyPublicKey(key) }.flatMap { key in StarEnclaveLockKey.sealing(dataKey, key) }
        }

        func unwrap(_ wrapped: Data) -> Data? {
            privateKey.flatMap { key in StarEnclaveLockKey.opening(wrapped, key) }
        }

        func delete() -> Bool {
            privateKey = nil
            return true
        }
    }

    private let dataKey = Data((0 ..< 32).map { UInt8($0) })

    override func tearDown() {
        _ = StarEnclaveLockKey().delete()
        super.tearDown()
    }

    func testTheDataKeyRoundTrips() {
        let key = StarSoftwareLockKey()
        XCTAssertTrue(key.makeKey())
        let wrapped = key.wrap(dataKey)
        XCTAssertNotNil(wrapped)
        XCTAssertNotEqual(dataKey, wrapped)
        XCTAssertEqual(dataKey, wrapped.flatMap { sealed in key.unwrap(sealed) })
    }

    func testEachSealIsFresh() {
        let key = StarSoftwareLockKey()
        XCTAssertTrue(key.makeKey())
        XCTAssertNotEqual(key.wrap(dataKey), key.wrap(dataKey), "a fresh ephemeral key and IV each time")
    }

    func testAnotherKeyOpensNothing() {
        let mine = StarSoftwareLockKey(), other = StarSoftwareLockKey()
        XCTAssertTrue(mine.makeKey())
        XCTAssertTrue(other.makeKey())
        let wrapped = mine.wrap(dataKey)
        XCTAssertNotNil(wrapped)
        XCTAssertNil(wrapped.flatMap { sealed in other.unwrap(sealed) })
    }

    func testATamperedSealOpensNothing() throws {
        let key = StarSoftwareLockKey()
        XCTAssertTrue(key.makeKey())
        var wrapped = try XCTUnwrap(key.wrap(dataKey))
        wrapped[wrapped.count - 1] ^= 0x01
        XCTAssertNil(key.unwrap(wrapped))
    }

    func testAKeyThatIsGoneOpensNothing() throws {
        let key = StarSoftwareLockKey()
        XCTAssertTrue(key.makeKey())
        let wrapped = try XCTUnwrap(key.wrap(dataKey))
        XCTAssertTrue(key.delete())
        XCTAssertNil(key.unwrap(wrapped))
        XCTAssertNil(key.wrap(dataKey))
    }

    func testTheAlgorithmIsTheOneTheKeyTakes() throws {
        let key = StarSoftwareLockKey()
        XCTAssertTrue(key.makeKey())
        XCTAssertEqual(SecKeyAlgorithm.eciesEncryptionCofactorVariableIVX963SHA256AESGCM, StarLockAlgorithm.wrapping)
        XCTAssertNotNil(key.wrap(dataKey))
    }

    func testTheEnclaveKeyIsMadeOnceOrSealsNothing() {
        let key = StarEnclaveLockKey()
        if key.makeKey() {
            XCTAssertTrue(key.makeKey(), "a kept key is used again")
            XCTAssertNotNil(key.wrap(dataKey), "the public half seals with no prompt")
        } else {
            XCTAssertNil(key.wrap(dataKey), "no Enclave key, so nothing is sealed: no software fallback")
        }
        XCTAssertTrue(key.delete())
        XCTAssertNil(key.wrap(dataKey), "a deleted key seals nothing")
    }
}
