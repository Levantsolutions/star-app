import Foundation
import Security

/// I5f1 (D-332): the app lock's key, the counterpart of Android's AndroidLockKeys (D-142). An asymmetric key: the
/// public half seals the lock's data key with no prompt, so a save while locked or in the background works, and the
/// private half opens it only after the system's own prompt (Face ID or Touch ID, then the passcode). The app holds one
/// provider, and its only kind is the Secure Enclave's key: a phone that cannot make one has no lock key, and the lock
/// then asks to sign in again (fail closed). A software key lives in the test target alone. No prompt is shown here and
/// no usage text is added: that is I5f3's (Q6). Nothing is logged.
protocol StarLockKeyProvider {
    /// The key, made once when none is kept; false when it cannot be made (no Secure Enclave, no passcode, a Keychain
    /// that does not answer). Called only under the caller's lock (I5f2: the graph's account lock), so two first calls
    /// never make two keys; a key is found by its tag.
    func makeKey() -> Bool

    /// [dataKey] sealed with the public half, with no prompt; nil when no key is kept or it does not seal.
    func wrap(_ dataKey: Data) -> Data?

    /// The data key opened with the private half, after the system's prompt; nil when the prompt is cancelled or fails,
    /// the key is gone (the passcode was removed), or the data does not open.
    func unwrap(_ wrapped: Data) -> Data?

    /// The key goes; true when none is kept afterwards.
    func delete() -> Bool
}

/// The one algorithm every seal and open uses, checked with SecKeyIsAlgorithmSupported before each use.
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
        kept().flatMap { privateKey in StarEnclaveLockKey.opening(wrapped, privateKey) }
    }

    func delete() -> Bool {
        let status = SecItemDelete(query() as CFDictionary)
        return status == errSecSuccess || status == errSecItemNotFound
    }

    /// [dataKey] sealed with [publicKey] by the one algorithm; nil when the key does not take it.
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
