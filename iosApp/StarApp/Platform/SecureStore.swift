import Foundation
import Security

/// I5d (D-324): the app's small entries in the Keychain, the stores and entries Android's SecureStore keeps and no
/// others (the owner's approval, 2026-12-30). Each item can be read only on this device while it is unlocked, is never
/// synchronised and has no access group. A read that fails is nothing stored, so the app shows signed out; nothing is
/// logged and no status reaches the user. The offline copy (`copy:`) is I5e's files, not these items.
enum StarStoreName: String, CaseIterable {
    case session, demo, pending, pending2, offline, checkout, lock
}

enum StarStoreEntry: String, CaseIterable {
    case sessions, sessionKey = "session-key", held, checkoutHeld = "checkout:held", lockInfo = "lock-info"
    case appLock, appLockOwner = "appLock.owner", appLockEarlierOwner = "appLock.earlierOwner", expiredTryAt, owner
    case demoProgress = "demo-progress", pendingSignOut = "pending-sign-out"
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

    func read(_ entry: StarStoreEntry) -> String? {
        var search = query(entry)
        search[kSecReturnData] = true
        search[kSecMatchLimit] = kSecMatchLimitOne
        var found: CFTypeRef?
        guard SecItemCopyMatching(search as CFDictionary, &found) == errSecSuccess, let data = found as? Data else {
            return nil
        }
        return String(data: data, encoding: .utf8)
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
    /// cleared first, then the marker is written (empty, excluded from backup). A folder that cannot be found clears
    /// every launch: fail closed.
    static func prepare(folder: URL? = try? FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                                                     appropriateFor: nil, create: true)) {
        let files = FileManager.default
        guard var marker = folder?.appendingPathComponent("set-up") else {
            StarSecureStore.clearAll()
            return
        }
        if files.fileExists(atPath: marker.path) {
            return
        }
        StarSecureStore.clearAll()
        if files.createFile(atPath: marker.path, contents: Data()) {
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try? marker.setResourceValues(values)
        }
    }

    private static func clearAll() {
        for name in StarStoreName.allCases {
            StarSecureStore(store: name).clear()
        }
    }
}
