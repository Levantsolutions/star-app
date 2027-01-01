import Foundation
@testable import StarApp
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
        XCTAssertNil(files.read(entry: "copy:homework"))
        XCTAssertTrue(files.put(entry: "copy:homework", words: "first"))
        XCTAssertEqual("first", files.read(entry: "copy:homework"))
        XCTAssertTrue(files.put(entry: "copy:homework", words: "second"))
        XCTAssertEqual("second", files.read(entry: "copy:homework"))
        XCTAssertTrue(files.put(entry: "copy:grades", words: "واجب الرياضيات"))
        XCTAssertEqual("واجب الرياضيات", files.read(entry: "copy:grades"))
        XCTAssertEqual("second", StarEncryptedFiles().read(entry: "copy:homework"), "a new instance reads the same key")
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
        XCTAssertNil(files.read(entry: "copy:homework"))
        XCTAssertFalse(FileManager.default.fileExists(atPath: file.path), "a file that does not open is deleted")
    }

    func testAFileMovedOntoAnotherEntryDoesNotOpen() throws {
        let files = StarEncryptedFiles()
        XCTAssertTrue(files.put(entry: "copy:homework", words: "demo"))
        let moved = try Data(contentsOf: fileURL("copy:homework"))
        try moved.write(to: fileURL("copy:grades"))
        XCTAssertNil(files.read(entry: "copy:grades"), "the entry's name is the seal's authenticated data")
        XCTAssertEqual("demo", files.read(entry: "copy:homework"))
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
        XCTAssertNil(files.read(entry: "copy:homework"))
        XCTAssertTrue(files.put(entry: "copy:grades", words: "new copy"))
        guard case .found(let newKey) = keys.read(StarStoreEntry.offlineKey) else {
            return XCTFail("no key after the next write")
        }
        XCTAssertNotEqual(oldKey, newKey)
        try kept.write(to: fileURL("copy:homework"))
        XCTAssertNil(files.read(entry: "copy:homework"))
    }

    func testWithNoKeyNothingReads() throws {
        let files = StarEncryptedFiles()
        XCTAssertTrue(files.put(entry: "copy:homework", words: "demo"))
        XCTAssertTrue(keys.delete(StarStoreEntry.offlineKey))
        XCTAssertNil(files.read(entry: "copy:homework"))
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
        XCTAssertEqual("demo 0", files.read(entry: "copy:homework"))
        XCTAssertEqual("demo 1", files.read(entry: "copy:grades"))
    }

    func testEachFileIsProtectedAndTheFolderIsOutOfBackup() throws {
        XCTAssertTrue(StarEncryptedFiles().put(entry: "copy:homework", words: "demo"))
        let attributes = try FileManager.default.attributesOfItem(atPath: fileURL("copy:homework").path)
        XCTAssertEqual(FileProtectionType.complete, attributes[.protectionKey] as? FileProtectionType)
        let values = try folder().resourceValues(forKeys: [.isExcludedFromBackupKey])
        XCTAssertEqual(true, values.isExcludedFromBackup)
    }
}
