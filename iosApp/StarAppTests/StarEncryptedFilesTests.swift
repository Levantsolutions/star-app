import Foundation
@testable import StarApp
import StarCore
import XCTest

/// I5e (D-330): the offline copy's files on the simulator: AES-GCM under the Keychain's key, the entry's name bound to
/// each file, files named by a hash only, complete file protection, the folder out of backup, and a clear that shreds
/// the copy with its key. Each test starts and ends with the folder and the offline store cleared. Demo text only.
final class StarEncryptedFilesTests: XCTestCase {
    private let keys = StarSecureStore(store: StarStoreName.offline)

    private func folder() throws -> URL {
        try XCTUnwrap(StarEncryptedFiles.home(), "the offline folder could not be made")
    }

    private func fileURL(_ name: String) throws -> URL {
        try folder().appendingPathComponent(StarEncryptedFiles.fileName(name))
    }

    private func listed() throws -> [String] {
        try FileManager.default.contentsOfDirectory(atPath: folder().path)
    }

    /// The entry's words when it was found, else nil.
    private func words(_ files: StarEncryptedFiles, _ entry: String) -> String? {
        let answer = files.read(entry: entry)
        return answer.outcome == EntryOutcome.present ? answer.entryText : nil
    }

    private func outcome(_ files: StarEncryptedFiles, _ entry: String) -> EntryOutcome {
        files.read(entry: entry).outcome
    }

    override func setUpWithError() throws {
        try super.setUpWithError()
        StarEncryptedFiles().clear()
        XCTAssertTrue(keys.clear())
        XCTAssertEqual([], try listed())
    }

    override func tearDown() {
        StarEncryptedFiles().clear()
        _ = keys.clear()
        super.tearDown()
    }

    func testEntriesRoundTripAndOverwrite() throws {
        let files = StarEncryptedFiles()
        XCTAssertEqual(EntryOutcome.missing, outcome(files, "copy:homework"))
        XCTAssertTrue(files.put(entry: "copy:homework", words: "first"))
        XCTAssertEqual("first", words(files, "copy:homework"))
        XCTAssertTrue(files.put(entry: "copy:homework", words: "second"))
        XCTAssertEqual("second", words(files, "copy:homework"))
        XCTAssertTrue(files.put(entry: "copy:grades", words: "واجب الرياضيات"))
        XCTAssertEqual("واجب الرياضيات", words(files, "copy:grades"))
        XCTAssertEqual("second", words(StarEncryptedFiles(), "copy:homework"), "a new instance reads the same key")
    }

    func testFileNamesAreAHashOnly() throws {
        let files = StarEncryptedFiles()
        XCTAssertTrue(files.put(entry: "copy:Maths homework of Demo Pupil", words: "demo"))
        let names = try listed()
        XCTAssertEqual(1, names.count)
        for name in names {
            XCTAssertNotNil(name.range(of: "^offline-[0-9a-f]{64}$", options: .regularExpression), name)
            XCTAssertFalse(name.contains("Demo"), name)
        }
        XCTAssertEqual(StarEncryptedFiles.fileName("copy:Maths homework of Demo Pupil"), names.first)
    }

    func testATamperedFileReadsAsNothingAndGoes() throws {
        let files = StarEncryptedFiles()
        XCTAssertTrue(files.put(entry: "copy:homework", words: "demo"))
        let file = try fileURL("copy:homework")
        var bytes = try Data(contentsOf: file)
        bytes[bytes.count - 1] ^= 0x01
        try bytes.write(to: file)
        XCTAssertEqual(EntryOutcome.missing, outcome(files, "copy:homework"))
        XCTAssertFalse(FileManager.default.fileExists(atPath: file.path), "a file that does not open is deleted")
    }

    func testAFileMovedOntoAnotherEntryDoesNotOpen() throws {
        let files = StarEncryptedFiles()
        XCTAssertTrue(files.put(entry: "copy:homework", words: "demo"))
        let moved = try Data(contentsOf: fileURL("copy:homework"))
        try moved.write(to: fileURL("copy:grades"))
        XCTAssertEqual(EntryOutcome.missing, outcome(files, "copy:grades"), "the entry's name is the seal's authenticated data")
        XCTAssertEqual("demo", words(files, "copy:homework"))
    }

    func testClearShredsTheFilesAndTheKey() throws {
        let files = StarEncryptedFiles()
        XCTAssertTrue(files.put(entry: "copy:homework", words: "demo"))
        let kept = try Data(contentsOf: fileURL("copy:homework"))
        guard case .found(let oldKey) = keys.read(StarStoreEntry.offlineKey) else {
            return XCTFail("no key after a write")
        }
        files.clear()
        XCTAssertEqual([], try listed())
        XCTAssertEqual(StarStoreRead.absent, keys.read(StarStoreEntry.offlineKey))
        // a file kept from before the clear does not open afterwards, before or after a new key is made
        try kept.write(to: fileURL("copy:homework"))
        XCTAssertEqual(EntryOutcome.missing, outcome(files, "copy:homework"))
        XCTAssertTrue(files.put(entry: "copy:grades", words: "new copy"))
        guard case .found(let newKey) = keys.read(StarStoreEntry.offlineKey) else {
            return XCTFail("no key after the next write")
        }
        XCTAssertNotEqual(oldKey, newKey)
        try kept.write(to: fileURL("copy:homework"))
        XCTAssertEqual(EntryOutcome.missing, outcome(files, "copy:homework"))
    }

    func testWithNoKeyNothingReads() throws {
        let files = StarEncryptedFiles()
        XCTAssertTrue(files.put(entry: "copy:homework", words: "demo"))
        XCTAssertTrue(keys.delete(StarStoreEntry.offlineKey))
        XCTAssertEqual(EntryOutcome.missing, outcome(files, "copy:homework"))
    }

    func testTheKeyIsAddedOnceAndNeverReplaced() throws {
        XCTAssertEqual(StarStoreRead.found("first"), keys.add(StarStoreEntry.offlineKey, "first"))
        XCTAssertEqual(StarStoreRead.found("first"), keys.add(StarStoreEntry.offlineKey, "second"), "a duplicate reads back the kept one")
        XCTAssertTrue(keys.delete(StarStoreEntry.offlineKey))
        // two first writes at once end with one key, and both entries open under it
        let names = ["copy:homework", "copy:grades"]
        DispatchQueue.concurrentPerform(iterations: names.count) { index in
            XCTAssertTrue(StarEncryptedFiles().put(entry: names[index], words: "demo \(index)"))
        }
        let files = StarEncryptedFiles()
        XCTAssertEqual("demo 0", words(files, "copy:homework"))
        XCTAssertEqual("demo 1", words(files, "copy:grades"))
    }

    func testEachFileIsProtectedAndTheFolderIsOutOfBackup() throws {
        // Every target: the one write asks for complete protection, atomically, and the folder is out of backup.
        XCTAssertTrue(StarEncryptedFiles.writeOptions.contains(.completeFileProtection))
        XCTAssertTrue(StarEncryptedFiles.writeOptions.contains(.atomic))
        XCTAssertTrue(StarEncryptedFiles().put(entry: "copy:homework", words: "demo"))
        XCTAssertTrue(FileManager.default.fileExists(atPath: try fileURL("copy:homework").path), "a file was written")
        let values = try folder().resourceValues(forKeys: [.isExcludedFromBackupKey])
        XCTAssertEqual(true, values.isExcludedFromBackup)
        // A device only: the simulator reports no protection class (nil in run 53101320387), so the file's own class
        // is read on a device (docs/DEVICE-ROUND.md), never skipped there.
        #if !targetEnvironment(simulator)
        let attributes = try FileManager.default.attributesOfItem(atPath: fileURL("copy:homework").path)
        XCTAssertEqual(FileProtectionType.complete, attributes[.protectionKey] as? FileProtectionType)
        #endif
    }

    func testAReadThatCannotTellNowDeletesNothing() throws {
        // R3's E-M1 on #278: a Keychain that does not answer, or no folder, is unavailable, never absent, and deletes nothing
        XCTAssertTrue(StarEncryptedFiles().put(entry: "copy:homework", words: "demo"))
        let file = try fileURL("copy:homework")
        guard case .found(let kept) = keys.read(StarStoreEntry.offlineKey) else {
            return XCTFail("no key after a write")
        }
        XCTAssertEqual(EntryOutcome.unreadable, StarEncryptedFiles.reading("copy:homework", try folder(), .unavailable).outcome)
        XCTAssertEqual(EntryOutcome.unreadable, StarEncryptedFiles.reading("copy:homework", nil, .found(kept)).outcome)
        XCTAssertTrue(FileManager.default.fileExists(atPath: file.path), "a read that cannot tell now deletes nothing")
        XCTAssertEqual("demo", StarEncryptedFiles.reading("copy:homework", try folder(), .found(kept)).entryText)
        // no key and no file are absent
        XCTAssertEqual(EntryOutcome.missing, StarEncryptedFiles.reading("copy:homework", try folder(), .absent).outcome)
        XCTAssertEqual(EntryOutcome.missing, StarEncryptedFiles.reading("copy:grades", try folder(), .found(kept)).outcome)
        XCTAssertTrue(FileManager.default.fileExists(atPath: file.path))
    }

    func testAKeptKeyThatIsNot32BytesIsMadeAnew() throws {
        // R3's E-L2 on #278: a 16-byte key is no key; the next write deletes it and makes a 256-bit one
        let short = Data(repeating: 7, count: 16).base64EncodedString()
        XCTAssertNil(StarEncryptedFiles.symmetric(short))
        XCTAssertNotNil(StarEncryptedFiles.symmetric(Data(repeating: 7, count: 32).base64EncodedString()))
        XCTAssertEqual(StarStoreRead.found(short), keys.add(StarStoreEntry.offlineKey, short))
        XCTAssertEqual(EntryOutcome.missing, StarEncryptedFiles.reading("copy:homework", try folder(), .found(short)).outcome)
        let files = StarEncryptedFiles()
        XCTAssertTrue(files.put(entry: "copy:homework", words: "demo"))
        guard case .found(let made) = keys.read(StarStoreEntry.offlineKey) else {
            return XCTFail("no key after the write")
        }
        XCTAssertNotEqual(short, made)
        XCTAssertEqual(32, Data(base64Encoded: made)?.count)
        XCTAssertEqual("demo", words(files, "copy:homework"))
    }

    /// D-333 (the liaison's condition 2): the lock's values in Android LockLayer's format, "L1:" and the standard base64
    /// of nonce (12), ciphertext and tag (16), the entry's name as the authenticated data.
    func testTheLockSealRoundTripsInAndroidsFormat() throws {
        let key = Data((0 ..< 32).map { UInt8($0) })
        let sealed = try XCTUnwrap(StarEncryptedFiles.lockSeal("demo session", key, "sessions"))
        XCTAssertTrue(sealed.hasPrefix("L1:"))
        let bytes = try XCTUnwrap(Data(base64Encoded: sealed.components(separatedBy: "L1:")[1]))
        XCTAssertEqual(12 + Data("demo session".utf8).count + 16, bytes.count, "nonce, ciphertext, tag")
        XCTAssertEqual("demo session", StarEncryptedFiles.lockOpen(sealed, key, "sessions"))
        XCTAssertNotEqual(sealed, StarEncryptedFiles.lockSeal("demo session", key, "sessions"), "a fresh nonce each time")
    }

    func testTheLockSealOpensForItsKeyAndEntryAlone() throws {
        let key = Data((0 ..< 32).map { UInt8($0) })
        let sealed = try XCTUnwrap(StarEncryptedFiles.lockSeal("demo session", key, "sessions"))
        XCTAssertNil(StarEncryptedFiles.lockOpen(sealed, key, "offline-key"), "another entry")
        XCTAssertNil(StarEncryptedFiles.lockOpen(sealed, Data(repeating: 9, count: 32), "sessions"), "another key")
        var bytes = try XCTUnwrap(Data(base64Encoded: sealed.components(separatedBy: "L1:")[1]))
        bytes[bytes.count - 1] ^= 0x01
        XCTAssertNil(StarEncryptedFiles.lockOpen("L1:" + bytes.base64EncodedString(), key, "sessions"), "a tampered byte")
        XCTAssertNil(StarEncryptedFiles.lockOpen(sealed.components(separatedBy: "L1:")[1], key, "sessions"), "no prefix")
        XCTAssertNil(StarEncryptedFiles.lockOpen(sealed, Data(repeating: 1, count: 16), "sessions"), "a short key")
        XCTAssertNil(StarEncryptedFiles.lockSeal("demo", Data(repeating: 1, count: 16), "sessions"), "a short key seals nothing")
        XCTAssertNil(StarEncryptedFiles.lockSeal("demo", key, ""), "an entry with no name seals nothing")
        XCTAssertNil(StarEncryptedFiles.lockOpen(sealed, key, ""))
    }
}
