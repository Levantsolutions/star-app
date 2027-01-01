import Foundation
import Security
@testable import StarApp
import XCTest

/// I5f1 (D-332, the liaison's rulings): the lock key's wrap and unwrap, run through the app's own sealing and opening on
/// a software P-256 key, which lives in the test target alone (the app's one kind is the Secure Enclave's). On the
/// simulator the Enclave's key is asked for too: it is made, and then it is the Enclave's and seals, or the provider says
/// it cannot be and seals nothing; it never falls back to a software key. Making and opening refuse the main thread.
/// Demo bytes only.
final class StarLockKeysTests: XCTestCase {
    /// The test target's key: the same contract on a software key kept in memory, never in the app.
    private final class StarSoftwareLockKey: StarLockKeyProvider {
        private(set) var privateKey: SecKey?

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

    /// [work] on a background thread, as the app calls the key (the liaison's ruling b), waited for here.
    private func offMain<T: Sendable>(_ work: @escaping @Sendable () -> T) async -> T {
        await Task.detached { work() }.value
    }

    func testTheDataKeyRoundTrips() {
        let key = StarSoftwareLockKey()
        let made = key.makeKey()
        XCTAssertTrue(made)
        let wrapped = key.wrap(dataKey)
        XCTAssertNotNil(wrapped)
        XCTAssertNotEqual(dataKey, wrapped)
        let opened = key.unwrap(wrapped ?? Data())
        XCTAssertEqual(dataKey, opened)
    }

    func testEachSealIsFresh() {
        let key = StarSoftwareLockKey()
        let made = key.makeKey()
        XCTAssertTrue(made)
        let first = key.wrap(dataKey), second = key.wrap(dataKey)
        XCTAssertNotNil(first)
        XCTAssertNotEqual(first, second, "a fresh ephemeral key each time")
    }

    func testAnotherKeyOpensNothing() {
        let mine = StarSoftwareLockKey(), other = StarSoftwareLockKey()
        let madeMine = mine.makeKey(), madeOther = other.makeKey()
        XCTAssertTrue(madeMine && madeOther)
        let wrapped = mine.wrap(dataKey)
        XCTAssertNotNil(wrapped)
        let opened = other.unwrap(wrapped ?? Data())
        XCTAssertNil(opened)
    }

    func testATamperedSealOpensNothing() throws {
        let key = StarSoftwareLockKey()
        let made = key.makeKey()
        XCTAssertTrue(made)
        var wrapped = try XCTUnwrap(key.wrap(dataKey))
        wrapped[wrapped.count - 1] ^= 0x01
        let opened = key.unwrap(wrapped)
        XCTAssertNil(opened)
    }

    func testAKeyThatIsGoneOpensNothing() throws {
        let key = StarSoftwareLockKey()
        let made = key.makeKey()
        XCTAssertTrue(made)
        let wrapped = try XCTUnwrap(key.wrap(dataKey))
        let deleted = key.delete()
        XCTAssertTrue(deleted)
        let opened = key.unwrap(wrapped), resealed = key.wrap(dataKey)
        XCTAssertNil(opened)
        XCTAssertNil(resealed)
    }

    func testTheAlgorithmIsTheOneTheKeyTakes() {
        let key = StarSoftwareLockKey()
        let made = key.makeKey()
        XCTAssertTrue(made)
        XCTAssertEqual(SecKeyAlgorithm.eciesEncryptionCofactorVariableIVX963SHA256AESGCM, StarLockAlgorithm.wrapping)
        let wrapped = key.wrap(dataKey)
        XCTAssertNotNil(wrapped)
    }

    /// R3's M1 on #282: only "not found" is absent; a locked phone's answer, a missing entitlement (-34018) or an item
    /// that is not a key is unavailable, so no second key is made under the tag; a key found is found.
    func testOnlyNotFoundIsAbsent() throws {
        func kind(_ read: StarLockKeyRead) -> String {
            switch read {
            case .found: return "found"
            case .absent: return "absent"
            case .unavailable: return "unavailable"
            }
        }
        XCTAssertEqual("absent", kind(StarEnclaveLockKey.reading(errSecItemNotFound, nil)))
        XCTAssertEqual(-34018, errSecMissingEntitlement)
        for status in [errSecInteractionNotAllowed, errSecMissingEntitlement, errSecAuthFailed, errSecNotAvailable] {
            XCTAssertEqual("unavailable", kind(StarEnclaveLockKey.reading(status, nil)), "\(status)")
        }
        XCTAssertEqual("unavailable", kind(StarEnclaveLockKey.reading(errSecSuccess, nil)), "success with no item")
        XCTAssertEqual("unavailable", kind(StarEnclaveLockKey.reading(errSecSuccess, Data([1]) as CFTypeRef)), "not a key")
        let soft = StarSoftwareLockKey()
        XCTAssertTrue(soft.makeKey())
        let key = try XCTUnwrap(soft.privateKey)
        XCTAssertEqual("found", kind(StarEnclaveLockKey.reading(errSecSuccess, key)))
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
        let made = await offMain { StarEnclaveLockKey().makeKey() }
        let wrapped = await offMain { StarEnclaveLockKey().wrap(Data((0 ..< 32).map { UInt8($0) })) }
        // D-333 (the liaison's low on #282): the branch taken, by name only, no key bytes and no tag, kept in the results
        // R3's L1 on #283: on the main actor, so it compiles whether or not the SDK marks runActivity main-actor
        await MainActor.run { XCTContext.runActivity(named: made ? "Enclave key: made" : "Enclave key: not made on this device") { _ in } }
        if made {
            // the liaison's ruling (3): a key that is made is the Secure Enclave's, and its public half seals
            XCTAssertEqual(kSecAttrTokenIDSecureEnclave as String, keptTokenID())
            let again = await offMain { StarEnclaveLockKey().makeKey() }
            XCTAssertTrue(again, "a kept key is used again")
            XCTAssertNotNil(wrapped, "the public half seals with no prompt")
        } else {
            XCTAssertNil(keptTokenID(), "no key is kept when none could be made")
            XCTAssertNil(wrapped, "no Enclave key, so nothing is sealed: no software fallback")
        }
        let deleted = await offMain { StarEnclaveLockKey().delete() }
        XCTAssertTrue(deleted)
        let resealed = await offMain { StarEnclaveLockKey().wrap(Data([1])) }
        XCTAssertNil(resealed, "a deleted key seals nothing")
    }

    /// The liaison's ruling b: making the key and opening the data key refuse the main thread, failing closed, and work
    /// from a background thread. On the simulator a key may not be made at all, so "works" is "the same answer as from a
    /// background thread", and a made key proves it.
    @MainActor
    func testMakingAndOpeningRefuseTheMainThread() {
        XCTAssertTrue(Thread.isMainThread)
        let key = StarEnclaveLockKey()
        XCTAssertFalse(key.makeKey(), "no key is made on the main thread")
        XCTAssertNil(keptTokenID(), "and none is kept")
        XCTAssertNil(key.unwrap(Data([1, 2, 3])), "nothing is opened on the main thread")
    }

    func testMakingAndOpeningWorkOffTheMainThread() async {
        let onBackground = await offMain { Thread.isMainThread }
        XCTAssertFalse(onBackground)
        let made = await offMain { StarEnclaveLockKey().makeKey() }
        XCTAssertEqual(made, keptTokenID() != nil, "made off the main thread exactly when a key is kept")
        // a seal that does not open is refused off the main thread for its own reason, not for the thread
        let opened = await offMain { StarEnclaveLockKey().unwrap(Data([1, 2, 3])) }
        XCTAssertNil(opened)
    }

    /// D-333: the data-key layer on the test target's software key: on, sealed, closed (nothing opens), opened again,
    /// and off (the wrapped key and the lock key gone). Each call off the main thread, as the app makes them.
    func testTheLockLayerSealsOnlyWhileOpen() async {
        let software = StarSoftwareLockKey()
        let layer = StarLockLayer(keys: software)
        defer { StarSecureStore(store: StarStoreName.lock).delete(StarStoreEntry.lockDataKey) }
        let on = await offMain { layer.turnOn() }
        XCTAssertTrue(on)
        XCTAssertTrue(layer.holdsWrappedKey())
        XCTAssertTrue(layer.isOpen())
        let sealed = layer.sealWords(entry: "sessions", words: "demo session")
        XCTAssertEqual(true, sealed?.hasPrefix("L1:"))
        XCTAssertEqual("demo session", layer.openWords(entry: "sessions", stored: sealed ?? ""))
        layer.closeKey()
        XCTAssertFalse(layer.isOpen())
        XCTAssertNil(layer.openWords(entry: "sessions", stored: sealed ?? ""), "closed: nothing opens")
        XCTAssertNil(layer.sealWords(entry: "sessions", words: "demo"), "closed: nothing seals")
        let opened = await offMain { layer.openKey() }
        XCTAssertTrue(opened)
        XCTAssertEqual("demo session", layer.openWords(entry: "sessions", stored: sealed ?? ""))
        layer.turnOff()
        XCTAssertFalse(layer.holdsWrappedKey())
        XCTAssertFalse(layer.isOpen())
        let reopened = await offMain { layer.openKey() }
        XCTAssertFalse(reopened, "off: the wrapped key is gone")
    }

    func testTheRandomKeyIs32Bytes() throws {
        let first = try XCTUnwrap(StarLockLayer.randomKey()), second = try XCTUnwrap(StarLockLayer.randomKey())
        XCTAssertEqual(32, first.count)
        XCTAssertNotEqual(first, second)
    }
}
