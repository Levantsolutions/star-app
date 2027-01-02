import Foundation
@testable import StarApp
import StarCore
import XCTest

/// I8b1 (D-338): the session's Keychain seam on the simulator, in its own class, as the store's own tests (D-324). Each
/// test starts and ends with the two stores it may touch cleared, and a clear that fails fails the test. Every call but
/// the main-thread test's runs off the main thread, as the shared core's start does.
final class StarSessionEntriesTests: XCTestCase {
    override func setUp() {
        super.setUp()
        XCTAssertTrue(StarSecureStore(store: .session).clear())
        XCTAssertTrue(StarSecureStore(store: .pending).clear())
    }

    override func tearDown() {
        _ = StarSecureStore(store: .session).clear()
        _ = StarSecureStore(store: .pending).clear()
        super.tearDown()
    }

    private func offMain<T: Sendable>(_ work: @escaping @Sendable () -> T) async -> T {
        await Task.detached { work() }.value
    }

    func testAnEntryRoundTripsAndIsOverwritten() async {
        let first = await offMain { StarSessionEntries.stores("session").put(entry: "sessions", words: "first") }
        XCTAssertTrue(first)
        let read = await offMain { StarSessionEntries.stores("session").readWords(entry: "sessions") }
        XCTAssertEqual("first", read)
        let second = await offMain { StarSessionEntries.stores("session").put(entry: "sessions", words: "second") }
        XCTAssertTrue(second)
        let again = await offMain { StarSessionEntries.stores("session").readWords(entry: "sessions") }
        XCTAssertEqual("second", again)
        // the same item the store's own API keeps (D-324): nothing of its own
        XCTAssertEqual(.found("second"), StarSecureStore(store: .session).read(.sessions))
        let pending = await offMain { StarSessionEntries.stores("pending").put(entry: "pending-sign-out", words: "p") }
        XCTAssertTrue(pending)
        XCTAssertEqual(.found("p"), StarSecureStore(store: .pending).read(.pendingSignOut))
    }

    func testAMissingEntryReadsAsNone() async {
        let read = await offMain { StarSessionEntries.stores("session").readWords(entry: "session-key") }
        XCTAssertNil(read)
    }

    func testADeleteAndAClearLeaveNothing() async {
        XCTAssertTrue(StarSecureStore(store: .session).put(.sessionKey, "k"))
        XCTAssertTrue(StarSecureStore(store: .session).put(.lockInfo, "GUARDIAN|1"))
        let deleted = await offMain { StarSessionEntries.stores("session").delete(entry: "session-key") }
        XCTAssertTrue(deleted)
        let read = await offMain { StarSessionEntries.stores("session").readWords(entry: "session-key") }
        XCTAssertNil(read)
        XCTAssertEqual(.found("GUARDIAN|1"), StarSecureStore(store: .session).read(.lockInfo))
        XCTAssertTrue(StarSecureStore(store: .pending).put(.pendingSignOut, "p"))
        let cleared = await offMain { StarSessionEntries.stores("session").clearStore() }
        XCTAssertTrue(cleared)
        XCTAssertEqual(.absent, StarSecureStore(store: .session).read(.lockInfo))
        // a clear of the session store leaves the pending sign-outs (D-030)
        XCTAssertEqual(.found("p"), StarSecureStore(store: .pending).read(.pendingSignOut))
    }

    func testAStoreOrEntryItMayNotKeepReadsAsNoneAndWritesNothing() async {
        XCTAssertTrue(StarSecureStore(store: .session).put(.owner, "o"))
        let other = await offMain { StarSessionEntries.stores("session").readWords(entry: "owner") }
        XCTAssertNil(other)
        let written = await offMain { StarSessionEntries.stores("session").put(entry: "owner", words: "x") }
        XCTAssertFalse(written)
        XCTAssertEqual(.found("o"), StarSecureStore(store: .session).read(.owner))
        let unknown = await offMain { StarSessionEntries.stores("session").put(entry: "nothing", words: "x") }
        XCTAssertFalse(unknown)
        let lock = await offMain { StarSessionEntries.stores("lock").put(entry: "sessions", words: "x") }
        XCTAssertFalse(lock)
        let lockCleared = await offMain { StarSessionEntries.stores("lock").clearStore() }
        XCTAssertFalse(lockCleared)
        let nowhere = await offMain { StarSessionEntries.stores("nowhere").readWords(entry: "sessions") }
        XCTAssertNil(nowhere)
        XCTAssertEqual(.absent, StarSecureStore(store: .lock).read(.sessions))
    }

    @MainActor
    func testTheMainThreadReadsNoneAndWritesNothing() {
        XCTAssertTrue(Thread.isMainThread)
        XCTAssertTrue(StarSecureStore(store: .session).put(.sessions, "kept"))
        let store: IosSecureStore = StarSessionEntries.stores("session")
        XCTAssertNil(store.readWords(entry: "sessions"))
        XCTAssertFalse(store.put(entry: "sessions", words: "other"))
        XCTAssertFalse(store.delete(entry: "sessions"))
        XCTAssertFalse(store.clearStore())
        XCTAssertEqual(.found("kept"), StarSecureStore(store: .session).read(.sessions))
    }
}
