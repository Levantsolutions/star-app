@testable import StarApp
import StarCore
import XCTest

/// I9c1 (D-351, the liaison's ruling 2): the chosen language's one Keychain entry, in a class of its own so a Keychain
/// that refuses fails these alone (D-324). Reading writes nothing, whatever it finds; "Same as phone" deletes the kept
/// language; and every wipe clears it, the launch wipe (clearAll) and the reinstall wipe (prepare) alike.
@MainActor
final class StarLanguageKeepTests: XCTestCase {
    override func setUp() {
        super.setUp()
        StarStoreName.allCases.forEach { XCTAssertTrue(StarSecureStore(store: $0).clear()) }
    }

    override func tearDown() {
        StarStoreName.allCases.forEach { XCTAssertTrue(StarSecureStore(store: $0).clear()) }
        super.tearDown()
    }

    func testReadingWritesNothingEvenForAValueOutsideTheSet() {
        let place = StarSecureStore(store: StarStoreName.choices)
        XCTAssertTrue(place.put(StarStoreEntry.chosenLanguage, "es"))
        XCTAssertNil(StarLanguageKeep.onPhone())
        XCTAssertEqual(StarStoreRead.found("es"), place.read(StarStoreEntry.chosenLanguage))  // read, never repaired
    }

    func testAPickIsKeptOnThisPhoneAndSameAsPhoneRemovesIt() {
        XCTAssertNil(StarLanguageKeep.onPhone())
        XCTAssertTrue(StarLanguageKeep.keep(StarLanguage.french))
        XCTAssertEqual(StarLanguage.french, StarLanguageKeep.onPhone())
        XCTAssertEqual(StarStoreRead.found("fr"), StarSecureStore(store: StarStoreName.choices).read(StarStoreEntry.chosenLanguage))
        XCTAssertTrue(StarLanguageKeep.keep(nil))
        XCTAssertEqual(StarStoreRead.absent, StarSecureStore(store: StarStoreName.choices).read(StarStoreEntry.chosenLanguage))
    }

    func testEveryWipeClearsTheKeptLanguage() throws {
        XCTAssertTrue(StarLanguageKeep.keep(StarLanguage.arabic))
        XCTAssertTrue(StarSecureStore.clearAll())
        XCTAssertNil(StarLanguageKeep.onPhone())
        // the reinstall wipe: no set-up marker, so every store is cleared before anything reads
        XCTAssertTrue(StarLanguageKeep.keep(StarLanguage.german))
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        StarSecureStore.prepare(folder: folder)
        XCTAssertNil(StarLanguageKeep.onPhone())
    }
}
