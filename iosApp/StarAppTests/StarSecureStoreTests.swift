import Foundation
import UIKit
@testable import StarApp
import XCTest

/// I5d (D-324): the Keychain store, on the simulator, in its own class (#269 fix 1), so a Keychain that refuses the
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
