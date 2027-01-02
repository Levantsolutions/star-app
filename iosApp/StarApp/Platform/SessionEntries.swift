import Foundation
import StarCore

/// I8b1 (D-338): the shared core's Keychain seam (IosSecureStore) over StarSecureStore (D-324), for the saved session
/// and the pending sign-outs only: the session store's sessions, session-key and lock-info, and the pending store's
/// pending-sign-out. Any other store or entry, a Keychain that does not answer, or a call on the main thread reads as
/// no answer and writes false, so nothing waits on the main thread and nothing unknown is touched. Nothing is logged.
final class StarSessionEntries: NSObject, IosSecureStore {
    private let kind: StarStoreName?
    private let allowed: [StarStoreEntry]

    init(store: String) {
        let named: StarStoreName? = StarStoreName(rawValue: store)
        allowed = StarSessionEntries.entries(named)
        kind = allowed.isEmpty ? nil : named
    }

    /// The entries each store may keep through this seam; none for any other store.
    static func entries(_ kind: StarStoreName?) -> [StarStoreEntry] {
        guard let kind else {
            return []
        }
        switch kind {
        case StarStoreName.session:
            return [StarStoreEntry.sessions, StarStoreEntry.sessionKey, StarStoreEntry.lockInfo]
        case StarStoreName.pending:
            return [StarStoreEntry.pendingSignOut]
        default:
            return []
        }
    }

    /// The store for one name: what IosApp's constructor hands the process's session run.
    static func stores(_ store: String) -> IosSecureStore {
        StarSessionEntries(store: store)
    }

    private func known(_ entry: String) -> StarStoreEntry? {
        guard !Thread.isMainThread, let listed = StarStoreEntry(rawValue: entry) else {
            return nil
        }
        return allowed.contains(listed) ? listed : nil
    }

    /// The entry as the Keychain answers (D-400): found, none kept, or no answer; a store or entry it may not keep, or
    /// the main thread, is no answer, never none kept.
    func readKept(entry: String) -> EntryRead {
        guard let kind, let listed = known(entry) else {
            return EntryRead(outcome: EntryOutcome.unreadable, entryText: nil)
        }
        switch StarSecureStore(store: kind).read(listed) {
        case StarStoreRead.found(let words):
            return EntryRead(outcome: EntryOutcome.present, entryText: words)
        case StarStoreRead.absent:
            return EntryRead(outcome: EntryOutcome.missing, entryText: nil)
        case StarStoreRead.unavailable:
            return EntryRead(outcome: EntryOutcome.unreadable, entryText: nil)
        }
    }

    func put(entry: String, words: String) -> Bool {
        guard let kind, let listed = known(entry) else {
            return false
        }
        return StarSecureStore(store: kind).put(listed, words)
    }

    func delete(entry: String) -> Bool {
        guard let kind, let listed = known(entry) else {
            return false
        }
        return StarSecureStore(store: kind).delete(listed)
    }

    func clearStore() -> Bool {
        guard let kind, !Thread.isMainThread else {
            return false
        }
        return StarSecureStore(store: kind).clear()
    }
}
