@testable import StarApp
import StarCore
import XCTest

/// I9c2b (D-353): the appearance's three Keychain entries, in a class of its own so a Keychain that refuses fails these
/// alone (D-324). Each is kept and read back, reading writes nothing whatever it finds, and every wipe clears them.
@MainActor
final class StarAppearanceKeepTests: XCTestCase {
    override func setUp() {
        super.setUp()
        StarStoreName.allCases.forEach { XCTAssertTrue(StarSecureStore(store: $0).clear()) }
    }

    override func tearDown() {
        StarStoreName.allCases.forEach { XCTAssertTrue(StarSecureStore(store: $0).clear()) }
        super.tearDown()
    }

    func testEachChoiceIsKeptAndReadBack() {
        XCTAssertNil(StarAppearanceKeep.theme(StarAppearanceKeep.readTheme()))
        XCTAssertTrue(StarAppearanceKeep.keepTheme(StarThemeName.plum))
        XCTAssertEqual(StarThemeName.plum, StarAppearanceKeep.theme(StarAppearanceKeep.readTheme()))
        XCTAssertTrue(StarAppearanceKeep.keepMode(StarDarkMode.alwaysDark))
        XCTAssertEqual(StarDarkMode.alwaysDark, StarAppearanceKeep.mode(StarAppearanceKeep.readMode()))
        let key: String = StarAppearanceKeep.sizeKey("device")
        XCTAssertTrue(StarAppearanceKeep.keepSizes([DisplaySizeLine(personKey: key, keptSize: "LARGE")]))
        XCTAssertEqual(StarStoreRead.found(key + "=LARGE"), StarAppearanceKeep.readSizes())
        XCTAssertEqual(StarDisplaySize.sizeLarge, StarAppearanceHold(
            theme: StarThemeName.classic, mode: StarDarkMode.samePhone,
            book: StarAppearanceKeep.sizes(StarAppearanceKeep.readSizes()),
            keeping: StarAppearanceKeeping(keepTheme: { _ in true }, keepMode: { _ in true }, keepSizes: { _ in true }))
            .sizeFor(key))
    }

    func testReadingWritesNothingEvenForValuesOutsideTheSets() {
        let place = StarSecureStore(store: StarStoreName.choices)
        XCTAssertTrue(place.put(StarStoreEntry.chosenTheme, "neon"))
        XCTAssertTrue(place.put(StarStoreEntry.displaySizes, "displaySize.x=HUGE"))
        XCTAssertNil(StarAppearanceKeep.theme(StarAppearanceKeep.readTheme()))
        XCTAssertEqual(StarDisplaySize.sizeDefault, StarAppearanceHold(
            theme: StarThemeName.classic, mode: StarDarkMode.samePhone,
            book: StarAppearanceKeep.sizes(StarAppearanceKeep.readSizes()),
            keeping: StarAppearanceKeeping(keepTheme: { _ in true }, keepMode: { _ in true }, keepSizes: { _ in true }))
            .sizeFor(StarAppearanceKeep.sizeKey("device")))
        XCTAssertEqual(StarStoreRead.found("neon"), place.read(StarStoreEntry.chosenTheme))  // read, never repaired
        XCTAssertEqual(StarStoreRead.found("displaySize.x=HUGE"), place.read(StarStoreEntry.displaySizes))
    }

    func testEveryWipeClearsTheChoices() throws {
        XCTAssertTrue(StarAppearanceKeep.keepTheme(StarThemeName.ocean))
        XCTAssertTrue(StarAppearanceKeep.keepMode(StarDarkMode.alwaysLight))
        XCTAssertTrue(StarAppearanceKeep.keepSizes([DisplaySizeLine(personKey: StarAppearanceKeep.sizeKey("device"),
                                                                    keptSize: "SMALL")]))
        XCTAssertTrue(StarSecureStore.clearAll())
        XCTAssertNil(StarAppearanceKeep.theme(StarAppearanceKeep.readTheme()))
        XCTAssertNil(StarAppearanceKeep.mode(StarAppearanceKeep.readMode()))
        XCTAssertEqual(StarStoreRead.absent, StarAppearanceKeep.readSizes())
        // the reinstall wipe: no set-up marker, so every store is cleared before anything reads
        XCTAssertTrue(StarAppearanceKeep.keepTheme(StarThemeName.graphite))
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        StarSecureStore.prepare(folder: folder)
        XCTAssertNil(StarAppearanceKeep.theme(StarAppearanceKeep.readTheme()))
    }
}
