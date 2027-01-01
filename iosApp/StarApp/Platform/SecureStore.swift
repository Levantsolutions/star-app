import Foundation
import Security

/// I5d (D-324): the app's small entries in the Keychain, the stores and entries Android's SecureStore keeps and no
/// others (the owner's approval, 2026-12-30), and the offline files' key, the counterpart of Android's keyset (D-330). Each item can be read only on this device while it is unlocked, is never
/// synchronised and has no access group. A read comes back found, absent or unavailable (the review of I5d): a Keychain that
/// does not answer is never taken for nothing stored, so I6 neither writes nor deletes on it and asks again at the next
/// foreground. Nothing is logged and no status reaches the user. The offline copy (`copy:`) is I5e's files.
enum StarStoreRead: Equatable {
    case found(String), absent, unavailable
}

enum StarStoreName: String, CaseIterable {
    case session, demo, pending, pending2, offline, checkout, lock
    // I9c1 (D-351, the liaison's ruling 2): the person's choices on this phone, Android's preferences' counterpart;
    // only the language's tag until I9c2's appearance choices. Cleared by every wipe, as clearAll clears every store.
    case choices
}

enum StarStoreEntry: String, CaseIterable {
    case sessions, sessionKey = "session-key", held, checkoutHeld = "checkout:held", lockInfo = "lock-info"
    case appLock, appLockOwner = "appLock.owner", appLockEarlierOwner = "appLock.earlierOwner", expiredTryAt, owner
    case demoProgress = "demo-progress", pendingSignOut = "pending-sign-out"
    // I5e (D-330, the liaison's Q1): the offline files' AES key, in the offline store; Android's counterpart is the
    // Keystore-wrapped keyset in its preferences, not a SecureStore entry.
    case offlineKey = "offline-key"
    // I5f2a (D-333, the liaison's ruling under D-324): the lock's wrapped data key, Android LockLayer's WRAPPED
    // ("lock-data-key") in the lock store, base64 of the lock key's wrap and nothing else.
    case lockDataKey = "lock-data-key"
    // I9c1 (D-351): the language chosen under More > Language, one of en, ar, fr and de, in the choices store
    case chosenLanguage = "language"
    // I9c2b (D-353): the colour theme, light or dark, and each person's display size (at most 16 hashed keys), in the
    // choices store
    case chosenTheme = "theme"
    case chosenDarkMode = "darkMode"
    case displaySizes
}

final class StarSecureStore {
    static let servicePrefix = "com.starucation.app.store."
    private let store: StarStoreName

    init(store: StarStoreName) {
        self.store = store
    }

    private func query(_ entry: StarStoreEntry?) -> [CFString: Any] {
        var base: [CFString: Any] = [kSecClass: kSecClassGenericPassword,
                                     kSecAttrService: StarSecureStore.servicePrefix + store.rawValue,
                                     kSecAttrSynchronizable: kCFBooleanFalse as Any]
        if let entry {
            base[kSecAttrAccount] = entry.rawValue
        }
        return base
    }

    func read(_ entry: StarStoreEntry) -> StarStoreRead {
        var search = query(entry)
        search[kSecReturnData] = true
        search[kSecMatchLimit] = kSecMatchLimitOne
        var found: CFTypeRef?
        let status = SecItemCopyMatching(search as CFDictionary, &found)
        return StarSecureStore.reading(status, found)
    }

    /// Only "not found" is absent; any other status, or an item that is not text, is unavailable.
    static func reading(_ status: OSStatus, _ found: CFTypeRef?) -> StarStoreRead {
        if status == errSecItemNotFound {
            return StarStoreRead.absent
        }
        guard status == errSecSuccess, let data = found as? Data, let kept = String(data: data, encoding: .utf8) else {
            return StarStoreRead.unavailable
        }
        return StarStoreRead.found(kept)
    }

    @discardableResult
    func put(_ entry: StarStoreEntry, _ secret: String) -> Bool {
        let data = Data(secret.utf8)
        var item = query(entry)
        item[kSecValueData] = data
        item[kSecAttrAccessible] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        let added = SecItemAdd(item as CFDictionary, nil)
        guard added == errSecDuplicateItem else {
            return added == errSecSuccess
        }
        let change: [CFString: Any] = [kSecValueData: data, kSecAttrAccessible: kSecAttrAccessibleWhenUnlockedThisDeviceOnly]
        return SecItemUpdate(query(entry) as CFDictionary, change as CFDictionary) == errSecSuccess
    }

    /// Add-only (D-330, the liaison's Q1): an entry already kept is read back and returned, never replaced, so two
    /// first writes that race both end with the one value the Keychain holds. Unavailable when neither lands.
    func add(_ entry: StarStoreEntry, _ secret: String) -> StarStoreRead {
        var item = query(entry)
        item[kSecValueData] = Data(secret.utf8)
        item[kSecAttrAccessible] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        let added = SecItemAdd(item as CFDictionary, nil)
        if added == errSecSuccess {
            return StarStoreRead.found(secret)
        }
        return added == errSecDuplicateItem ? read(entry) : StarStoreRead.unavailable
    }

    @discardableResult
    func delete(_ entry: StarStoreEntry) -> Bool {
        StarSecureStore.gone(SecItemDelete(query(entry) as CFDictionary))
    }

    @discardableResult
    func clear() -> Bool {
        StarSecureStore.gone(SecItemDelete(query(nil) as CFDictionary))
    }

    private static func gone(_ status: OSStatus) -> Bool {
        status == errSecSuccess || status == errSecItemNotFound
    }

    /// Run at launch, before anything reads (D-324). Keychain items outlive the app, unlike Android's files, so a
    /// reinstall could find an old session: without the set-up marker in the app's own container, every store is
    /// cleared first, with the app lock's key (D-333: both always run), and only when every one cleared is the marker
    /// written (empty, excluded from backup), so a wipe
    /// that fails is tried again at the next launch (the review of I5d, S-M2). A folder that cannot be found, or a marker that
    /// cannot be written, clears every launch: fail closed, and the user is signed out each time.
    static func prepare(folder: URL? = try? FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                                                     appropriateFor: nil, create: true),
                        wipe: () -> Bool = { let stores = StarSecureStore.clearAll(); let key = StarEnclaveLockKey().delete(); return stores && key }) {
        let files = FileManager.default
        guard var marker = folder?.appendingPathComponent("set-up") else {
            _ = wipe()
            return
        }
        if files.fileExists(atPath: marker.path) {
            return
        }
        guard wipe() else {
            return
        }
        if files.createFile(atPath: marker.path, contents: Data()) {
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try? marker.setResourceValues(values)
        }
    }

    /// Every store is cleared, whichever fails; true only when all of them did.
    static func clearAll() -> Bool {
        var cleared = true
        for kind in StarStoreName.allCases {
            cleared = StarSecureStore(store: kind).clear() && cleared
        }
        return cleared
    }
}
