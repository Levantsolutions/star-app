import CryptoKit
import Foundation
import StarCore

/// I5e (D-330): the offline copy's files, as Android's SecureStore keeps them (platform/SecureStore.kt): one file per
/// entry, sealed with AES-GCM under a key held in the Keychain (the offline store's one key entry), the entry's name as
/// the seal's authenticated data, so a file moved onto another entry's name does not open. Each file is written
/// atomically with complete file protection, in one folder excluded from backup, and named `offline-` and the hex of its
/// entry name's SHA-256: no name, id or pupil's text reaches a file name. A file that does not open reads as nothing and
/// is deleted, as on Android. A Keychain that does not answer keeps no copy. Sealing under the app lock is I5f's (D-142).
/// CryptoKit chooses every nonce. Nothing is logged.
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

    private static let digits = Array("0123456789abcdef")

    /// `offline-` and the lower-case hex of the entry name's SHA-256: the one form a file here is named.
    static func fileName(_ entry: String) -> String {
        SHA256.hash(data: Data(entry.utf8)).reduce(into: "offline-") { hex, byte in
            hex.append(StarEncryptedFiles.digits[Int(byte >> 4)])
            hex.append(StarEncryptedFiles.digits[Int(byte & 15)])
        }
    }

    /// The key from the Keychain; made once when [making] and none is kept. Add-only: a key another first write added
    /// meanwhile is read back and used, never replaced, so no file is orphaned (the liaison's Q1).
    private func key(making: Bool) -> SymmetricKey? {
        switch StarSecureStore(store: StarStoreName.offline).read(StarStoreEntry.offlineKey) {
        case StarStoreRead.found(let kept):
            return StarEncryptedFiles.symmetric(kept)
        case StarStoreRead.absent:
            guard making else {
                return nil
            }
            let made = SymmetricKey(size: .bits256)
            let encoded = made.withUnsafeBytes { bytes in Data(bytes) }.base64EncodedString()
            guard case StarStoreRead.found(let kept) = StarSecureStore(store: StarStoreName.offline)
                .add(StarStoreEntry.offlineKey, encoded) else {
                return nil
            }
            return StarEncryptedFiles.symmetric(kept)
        case StarStoreRead.unavailable:
            return nil
        }
    }

    private static func symmetric(_ kept: String) -> SymmetricKey? {
        Data(base64Encoded: kept).map { data in SymmetricKey(data: data) }
    }

    func read(entry: String) -> String? {
        guard let folder, let key = key(making: false) else {
            return nil
        }
        let file = folder.appendingPathComponent(StarEncryptedFiles.fileName(entry))
        guard let sealed = try? Data(contentsOf: file) else {
            return nil
        }
        guard let box = try? AES.GCM.SealedBox(combined: sealed),
              let plain = try? AES.GCM.open(box, using: key, authenticating: Data(entry.utf8)),
              let opened = String(data: plain, encoding: .utf8) else {
            try? FileManager.default.removeItem(at: file)
            return nil
        }
        return opened
    }

    func put(entry: String, words: String) -> Bool {
        guard let folder, let key = key(making: true),
              let box = try? AES.GCM.seal(Data(words.utf8), using: key, authenticating: Data(entry.utf8)),
              let sealed = box.combined else {
            return false
        }
        let file = folder.appendingPathComponent(StarEncryptedFiles.fileName(entry))
        return (try? sealed.write(to: file, options: [.atomic, .completeFileProtection])) != nil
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
}
