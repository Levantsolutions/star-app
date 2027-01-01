import CryptoKit
import Foundation
import StarCore

/// I5e (D-330): the offline copy's files, as Android's SecureStore keeps them (platform/SecureStore.kt): one file per
/// entry, sealed with AES-GCM under a key held in the Keychain (the offline store's one key entry), the entry's name as
/// the seal's authenticated data, so a file moved onto another entry's name does not open. Each file is written
/// atomically with complete file protection, in one folder excluded from backup, and named `offline-` and the hex of its
/// entry name's SHA-256: no name, id or pupil's text reaches a file name. A file that does not open reads as absent and
/// is deleted, as on Android; one that cannot be read now, or a Keychain that does not answer, is unavailable, never
/// absent (D-324). Sealing under the app lock is I5f's (D-142). CryptoKit chooses every nonce. Nothing is logged.
final class StarEncryptedFiles: NSObject, EncryptedEntries {
    private let folder: URL?

    /// The key is the offline store's one key entry (StarStoreEntry.offlineKey), read through StarSecureStore each time.
    init(folder: URL? = StarEncryptedFiles.home()) {
        self.folder = folder
    }

    /// `Library/Application Support/offline`, made and excluded from backup; nil when it cannot be.
    static func home() -> URL? {
        let files = FileManager.default
        guard let support = try? files.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil,
                                           create: true) else {
            return nil
        }
        var folder = support.appendingPathComponent("offline", isDirectory: true)
        guard (try? files.createDirectory(at: folder, withIntermediateDirectories: true)) != nil else {
            return nil
        }
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        guard (try? folder.setResourceValues(values)) != nil else {
            return nil
        }
        return folder
    }

    /// Every file's one write: atomic, with complete file protection (the liaison's ruling on run 53101320387: the
    /// simulator reports no protection class, so its tests check this constant and a device reads the file's class).
    static let writeOptions: Data.WritingOptions = [.atomic, .completeFileProtection]

    private static let digits = Array("0123456789abcdef")

    /// `offline-` and the lower-case hex of the entry name's SHA-256: the one form a file here is named.
    static func fileName(_ entry: String) -> String {
        SHA256.hash(data: Data(entry.utf8)).reduce(into: "offline-") { hex, byte in
            hex.append(StarEncryptedFiles.digits[Int(byte >> 4)])
            hex.append(StarEncryptedFiles.digits[Int(byte & 15)])
        }
    }

    /// The key from the Keychain, made once when none is kept. Add-only: a key another first write added meanwhile is
    /// read back and used, never replaced, so no file is orphaned (the liaison's Q1). A kept key that is not 32 bytes is
    /// deleted and made anew (R3's E-L2 on #278); a Keychain that does not answer gives none.
    private func key() -> SymmetricKey? {
        switch StarSecureStore(store: StarStoreName.offline).read(StarStoreEntry.offlineKey) {
        case StarStoreRead.found(let kept):
            if let usable = StarEncryptedFiles.symmetric(kept) {
                return usable
            }
            guard StarSecureStore(store: StarStoreName.offline).delete(StarStoreEntry.offlineKey) else {
                return nil
            }
            return madeKey()
        case StarStoreRead.absent:
            return madeKey()
        case StarStoreRead.unavailable:
            return nil
        }
    }

    private func madeKey() -> SymmetricKey? {
        let made = SymmetricKey(size: .bits256)
        let encoded = made.withUnsafeBytes { bytes in Data(bytes) }.base64EncodedString()
        guard case StarStoreRead.found(let kept) = StarSecureStore(store: StarStoreName.offline)
            .add(StarStoreEntry.offlineKey, encoded) else {
            return nil
        }
        return StarEncryptedFiles.symmetric(kept)
    }

    /// A 256-bit key from its kept text, or nil: not base64, or not 32 bytes (R3's E-L2).
    static func symmetric(_ kept: String) -> SymmetricKey? {
        Data(base64Encoded: kept).flatMap { data in data.count == 32 ? SymmetricKey(data: data) : nil }
    }

    func read(entry: String) -> EntryRead {
        StarEncryptedFiles.reading(entry, folder, StarSecureStore(store: StarStoreName.offline).read(StarStoreEntry.offlineKey))
    }

    /// [entry]'s read from [folder] under the Keychain's answer [kept] for the key (R3's E-M1 on #278; unavailable is
    /// never absent, D-324): no folder, a Keychain that does not answer and a file that cannot be read (the device locked
    /// under complete protection) are unavailable and delete nothing; no key, a key that is not 32 bytes and no file are
    /// absent; a file that does not open (wrong key, tampered, moved onto another entry) is deleted, then absent.
    static func reading(_ entry: String, _ folder: URL?, _ kept: StarStoreRead) -> EntryRead {
        guard let folder else {
            return EntryRead(outcome: EntryOutcome.unreadable, entryText: nil)
        }
        let key: SymmetricKey
        switch kept {
        case StarStoreRead.found(let stored):
            guard let usable = StarEncryptedFiles.symmetric(stored) else {
                return EntryRead(outcome: EntryOutcome.missing, entryText: nil)
            }
            key = usable
        case StarStoreRead.absent:
            return EntryRead(outcome: EntryOutcome.missing, entryText: nil)
        case StarStoreRead.unavailable:
            return EntryRead(outcome: EntryOutcome.unreadable, entryText: nil)
        }
        let file = folder.appendingPathComponent(StarEncryptedFiles.fileName(entry))
        guard FileManager.default.fileExists(atPath: file.path) else {
            return EntryRead(outcome: EntryOutcome.missing, entryText: nil)
        }
        guard let sealed = try? Data(contentsOf: file) else {
            return EntryRead(outcome: EntryOutcome.unreadable, entryText: nil)
        }
        guard let box = try? AES.GCM.SealedBox(combined: sealed),
              let plain = try? AES.GCM.open(box, using: key, authenticating: Data(entry.utf8)),
              let opened = StarEncryptedFiles.utf8Words(plain) else {
            try? FileManager.default.removeItem(at: file)
            return EntryRead(outcome: EntryOutcome.missing, entryText: nil)
        }
        return EntryRead(outcome: EntryOutcome.present, entryText: opened)
    }

    func put(entry: String, words: String) -> Bool {
        guard let folder, let key = key(),
              let box = try? AES.GCM.seal(Data(words.utf8), using: key, authenticating: Data(entry.utf8)),
              let sealed = box.combined else {
            return false
        }
        let file = folder.appendingPathComponent(StarEncryptedFiles.fileName(entry))
        return (try? sealed.write(to: file, options: StarEncryptedFiles.writeOptions)) != nil
    }

    /// Every file and the key go, so an account change shreds the old copy; the next write makes a new key.
    func clear() {
        if let folder, let kept = try? FileManager.default.contentsOfDirectory(atPath: folder.path) {
            for listed in kept where listed.hasPrefix("offline-") {
                try? FileManager.default.removeItem(at: folder.appendingPathComponent(listed))
            }
        }
        StarSecureStore(store: StarStoreName.offline).delete(StarStoreEntry.offlineKey)
    }

    /// I5f2a (D-333, the liaison's ruling): the app lock's values sealed under its data key, in Android LockLayer's exact
    /// format, "L1:" and the standard base64 (with padding) of the 12-byte nonce, the ciphertext and the 16-byte tag,
    /// with the entry's name as the authenticated data. The key is used only inside the call, never kept; nil unless it
    /// is 32 bytes and the entry is named. Called from StarLockLayer alone (LockKeys.swift) and the tests.
    static func lockSeal(_ words: String, _ key: Data, _ entry: String) -> String? {
        guard key.count == 32, !entry.isEmpty,
              let box = try? AES.GCM.seal(Data(words.utf8), using: SymmetricKey(data: key), authenticating: Data(entry.utf8)),
              let sealed = box.combined else {
            return nil
        }
        return "L1:" + sealed.base64EncodedString()
    }

    /// A value lockSeal made for [entry] under [key], or nil: another key or entry, a tampered byte, no "L1:" prefix.
    static func lockOpen(_ stored: String, _ key: Data, _ entry: String) -> String? {
        let parts = stored.components(separatedBy: "L1:")
        guard key.count == 32, !entry.isEmpty, parts.count == 2, parts[0].isEmpty,
              let bytes = Data(base64Encoded: parts[1]),
              let box = try? AES.GCM.SealedBox(combined: bytes),
              let plain = try? AES.GCM.open(box, using: SymmetricKey(data: key), authenticating: Data(entry.utf8)) else {
            return nil
        }
        return StarEncryptedFiles.utf8Words(plain)
    }

    /// A sealed value's bytes read back as the text they sealed: text, never a count (the one excused form, D-347).
    static func utf8Words(_ plain: Data) -> String? {
        String(data: plain, encoding: .utf8)
    }
}
