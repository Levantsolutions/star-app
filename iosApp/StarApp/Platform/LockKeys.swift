import Foundation
import Security

/// I5f1 (D-332): the app lock's key, the counterpart of Android's AndroidLockKeys (D-142). An asymmetric key: the
/// public half seals the lock's data key with no prompt, so a save while locked or in the background works, and the
/// private half opens it only after the system's own prompt (Face ID or Touch ID, then the passcode). The app holds one
/// provider, and its only kind is the Secure Enclave's key: a phone that cannot make one has no lock key, and the lock
/// then asks to sign in again (fail closed). A software key lives in the test target alone. No prompt is shown here and
/// no usage text is added: that is I5f3's (Q6). Nothing is logged. Making the key and opening the data key are background
/// calls, as Apple's documentation asks of access-controlled keys ("may block execution on the main thread"): on the main
/// thread they refuse, failing closed (the liaison's ruling b). Sealing and deleting show no prompt and may run anywhere.
protocol StarLockKeyProvider {
    /// The key, made once when none is kept; false when it cannot be made (no Secure Enclave, no passcode, a Keychain
    /// that does not answer). Called only under the caller's lock (I5f2: the graph's account lock), so two first calls
    /// never make two keys; a key is found by its tag. A key that is gone (the passcode was removed) is made anew only
    /// here, at the next sign-in's call, never to open an earlier data key. A background call: false on the main thread.
    func makeKey() -> Bool

    /// [dataKey] sealed with the public half, with no prompt; nil when no key is kept or it does not seal.
    func wrap(_ dataKey: Data) -> Data?

    /// The data key opened with the private half, after the system's prompt; nil when the prompt is cancelled or fails,
    /// the key is gone (the passcode was removed), or the data does not open. A nil is never retried with another key:
    /// the lock asks to sign in again (D-142). A background call: nil on the main thread.
    func unwrap(_ wrapped: Data) -> Data?

    /// The key goes; true when none is kept afterwards.
    func delete() -> Bool
}

/// The one algorithm every seal and open uses, checked with SecKeyIsAlgorithmSupported before each use; its name is read
/// in Apple's documentation, its semantics are Unverified until SecKey.h is read (IOS.md section 9, before I18).
enum StarLockAlgorithm {
    static let wrapping: SecKeyAlgorithm = .eciesEncryptionCofactorVariableIVX963SHA256AESGCM
}

final class StarEnclaveLockKey: StarLockKeyProvider {
    static let keyTag = Data("com.starucation.app.lock-key".utf8)

    private func query() -> [CFString: Any] {
        [kSecClass: kSecClassKey, kSecAttrApplicationTag: StarEnclaveLockKey.keyTag,
         kSecAttrKeyType: kSecAttrKeyTypeECSECPrimeRandom, kSecAttrTokenID: kSecAttrTokenIDSecureEnclave]
    }

    /// The kept private key's reference; reading the reference shows no prompt, only using it does.
    private func kept() -> SecKey? {
        var search = query()
        search[kSecReturnRef] = true
        search[kSecMatchLimit] = kSecMatchLimitOne
        var found: CFTypeRef?
        guard SecItemCopyMatching(search as CFDictionary, &found) == errSecSuccess, let found else {
            return nil
        }
        guard CFGetTypeID(found) == SecKeyGetTypeID() else {
            return nil
        }
        return (found as! SecKey)
    }

    func makeKey() -> Bool {
        guard !Thread.isMainThread else {
            return false
        }
        if kept() != nil {
            return true
        }
        guard let access = SecAccessControlCreateWithFlags(nil, kSecAttrAccessibleWhenPasscodeSetThisDeviceOnly,
                                                           [.privateKeyUsage, .userPresence], nil) else {
            return false
        }
        let privateAttributes: [CFString: Any] = [kSecAttrIsPermanent: true, kSecAttrApplicationTag: StarEnclaveLockKey.keyTag,
                                                  kSecAttrAccessControl: access]
        let attributes: [CFString: Any] = [kSecAttrKeyType: kSecAttrKeyTypeECSECPrimeRandom, kSecAttrKeySizeInBits: 256,
                                           kSecAttrTokenID: kSecAttrTokenIDSecureEnclave,
                                           kSecPrivateKeyAttrs: privateAttributes]
        return SecKeyCreateRandomKey(attributes as CFDictionary, nil) != nil
    }

    func wrap(_ dataKey: Data) -> Data? {
        kept().flatMap { privateKey in SecKeyCopyPublicKey(privateKey) }.flatMap { publicKey in
            StarEnclaveLockKey.sealing(dataKey, publicKey)
        }
    }

    func unwrap(_ wrapped: Data) -> Data? {
        guard !Thread.isMainThread else {
            return nil
        }
        return kept().flatMap { privateKey in StarEnclaveLockKey.opening(wrapped, privateKey) }
    }

    func delete() -> Bool {
        let status = SecItemDelete(query() as CFDictionary)
        return status == errSecSuccess || status == errSecItemNotFound
    }

    /// [dataKey] sealed with [publicKey] by the one algorithm; nil when the key does not take it. Called from the
    /// provider's background calls (and the test target's software key).
    static func sealing(_ dataKey: Data, _ publicKey: SecKey) -> Data? {
        guard SecKeyIsAlgorithmSupported(publicKey, .encrypt, StarLockAlgorithm.wrapping) else {
            return nil
        }
        return SecKeyCreateEncryptedData(publicKey, StarLockAlgorithm.wrapping, dataKey as CFData, nil) as Data?
    }

    /// [wrapped] opened with [privateKey] by the one algorithm; nil when it does not open.
    static func opening(_ wrapped: Data, _ privateKey: SecKey) -> Data? {
        guard SecKeyIsAlgorithmSupported(privateKey, .decrypt, StarLockAlgorithm.wrapping) else {
            return nil
        }
        return SecKeyCreateDecryptedData(privateKey, StarLockAlgorithm.wrapping, wrapped as CFData, nil) as Data?
    }
}
