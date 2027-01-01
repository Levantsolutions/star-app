import Foundation
import UIKit
@testable import StarApp
import XCTest

/// I5d (D-324): the Keychain store, on the simulator, in its own class (the review of I5d, fix 1), so a Keychain that refuses the
/// app fails these tests only and never hides the others. Each test starts and ends with every store cleared, and a
/// clear that fails fails the test: no error code is skipped or softened.
final class StarSecureStoreTests: XCTestCase {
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
        XCTAssertEqual(.absent, store.read(.sessions))
        XCTAssertTrue(store.put(.sessions, "first"))
        XCTAssertEqual(.found("first"), store.read(.sessions))
        XCTAssertTrue(store.put(.sessions, "second"))  // the duplicate-add path: add, then update
        XCTAssertEqual(.found("second"), store.read(.sessions))
        XCTAssertTrue(store.delete(.sessions))
        XCTAssertEqual(.absent, store.read(.sessions))
        XCTAssertTrue(store.delete(.sessions))  // nothing to delete is success
        XCTAssertTrue(store.put(.owner, "o"))
        XCTAssertTrue(store.put(.held, "h"))
        XCTAssertTrue(store.clear())
        XCTAssertEqual(.absent, store.read(.owner))
        XCTAssertEqual(.absent, store.read(.held))
        XCTAssertTrue(store.clear())  // nothing to clear is success
    }

    func testAStoreReadsNoOtherStoresEntries() {
        XCTAssertTrue(StarSecureStore(store: .offline).put(.owner, "offline owner"))
        XCTAssertEqual(.absent, StarSecureStore(store: .checkout).read(.owner))
        XCTAssertTrue(StarSecureStore(store: .checkout).clear())
        XCTAssertEqual(.found("offline owner"), StarSecureStore(store: .offline).read(.owner))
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
        XCTAssertEqual(.absent, StarSecureStore(store: .session).read(.sessions))
        XCTAssertTrue(FileManager.default.fileExists(atPath: folder.appendingPathComponent("set-up").path))
        let excluded = try folder.appendingPathComponent("set-up").resourceValues(forKeys: [.isExcludedFromBackupKey])
        XCTAssertEqual(true, excluded.isExcludedFromBackup)
        XCTAssertTrue(StarSecureStore(store: .session).put(.sessions, "this install's"))
        StarSecureStore.prepare(folder: folder)  // the marker is there: nothing is cleared
        XCTAssertEqual(.found("this install's"), StarSecureStore(store: .session).read(.sessions))
        StarSecureStore.prepare(folder: nil)  // no folder: fail closed, cleared
        XCTAssertEqual(.absent, StarSecureStore(store: .session).read(.sessions))
    }

    func testAWipeThatFailsWritesNoMarkerSoTheNextLaunchWipesAgain() throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        var wipes = 0
        StarSecureStore.prepare(folder: folder, wipe: { wipes += 1; return false })  // a store that would not clear
        XCTAssertFalse(FileManager.default.fileExists(atPath: folder.appendingPathComponent("set-up").path))
        StarSecureStore.prepare(folder: folder, wipe: { wipes += 1; return false })  // so the next launch wipes again
        XCTAssertEqual(2, wipes)
        XCTAssertTrue(StarSecureStore(store: .session).put(.sessions, "left by an earlier install"))
        StarSecureStore.prepare(folder: folder)  // the real wipe clears every store, and only then the marker
        XCTAssertEqual(.absent, StarSecureStore(store: .session).read(.sessions))
        XCTAssertTrue(FileManager.default.fileExists(atPath: folder.appendingPathComponent("set-up").path))
        XCTAssertTrue(StarSecureStore.clearAll())
    }

    /// D-333 (the liaison's conditions on the wipe): the stores and the lock key are both cleared whichever fails, and a
    /// lock key that would not go leaves no marker, so the next launch wipes again; the default wipe clears the lock's
    /// wrapped data key with the rest, and no lock key kept counts as gone.
    func testAFailedLockKeyDeleteWritesNoMarker() throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        var ran: [String] = []
        StarSecureStore.prepare(folder: folder, wipe: {
            ran.append("stores")
            let stores = true
            ran.append("lock key")
            let key = false
            return stores && key
        })
        XCTAssertEqual(["stores", "lock key"], ran)
        XCTAssertFalse(FileManager.default.fileExists(atPath: folder.appendingPathComponent("set-up").path))
        XCTAssertTrue(StarEnclaveLockKey().delete(), "no lock key kept counts as gone, so a phone with none writes the marker")
        XCTAssertTrue(StarSecureStore(store: .lock).put(.lockDataKey, "left by an earlier install"))
        StarSecureStore.prepare(folder: folder)
        XCTAssertEqual(.absent, StarSecureStore(store: .lock).read(.lockDataKey))
        XCTAssertTrue(FileManager.default.fileExists(atPath: folder.appendingPathComponent("set-up").path))
    }

    // Not executed: a read while the device is locked fails (WhenUnlockedThisDeviceOnly); the simulator cannot lock.
}

/// The review of I5d: a read comes back three ways, and a Keychain that does not answer is never "nothing stored". These need
/// no Keychain, so they have no store set-up.
final class StarStoreReadingTests: XCTestCase {
    func testNotFoundIsAbsentAndAnyOtherFailureIsUnavailable() {
        XCTAssertEqual(.absent, StarSecureStore.reading(errSecItemNotFound, nil))
        XCTAssertEqual(.unavailable, StarSecureStore.reading(errSecInteractionNotAllowed, nil))
        XCTAssertEqual(.unavailable, StarSecureStore.reading(errSecMissingEntitlement, nil))
        XCTAssertEqual(.unavailable, StarSecureStore.reading(errSecAuthFailed, nil))
        XCTAssertEqual(.unavailable, StarSecureStore.reading(errSecSuccess, nil))  // success with no item
        XCTAssertEqual(.unavailable, StarSecureStore.reading(errSecSuccess, Data([0xFF, 0xFE]) as CFTypeRef))  // not text
        XCTAssertEqual(.found("kept"), StarSecureStore.reading(errSecSuccess, Data("kept".utf8) as CFTypeRef))
        XCTAssertNotEqual(StarSecureStore.reading(errSecItemNotFound, nil), StarSecureStore.reading(errSecInteractionNotAllowed, nil))
    }
}

