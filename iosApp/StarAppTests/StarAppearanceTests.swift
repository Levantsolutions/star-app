@testable import StarApp
import StarCore
import SwiftUI
import XCTest

/// I9c2b (D-353): the Appearance sheet's choices. Each reads only as one of its closed set; the display sizes read
/// strictly and are rewritten whole; a pick the phone did not keep changes nothing; the display size steps the phone's
/// own text size within Dynamic Type's range. At Extra large, in Android's words in four languages, every one-line
/// label fits its share or takes its stacked form. The sheet is drawn at Default and at Extra large, and one shell
/// screen at Extra large, in light and dark (attachments appearance_, appearance_xl_ and demo_shell_xl_), each pair
/// differing by language.
@MainActor
final class StarAppearanceTests: XCTestCase {
    private var arabic: Bool { (ProcessInfo.processInfo.environment["STAR_EXPECTED_LANGUAGE"] ?? "en") == "ar" }
    private let device: String = StarAppearanceKeep.sizeKey("device")
    private let persona: String = StarAppearanceKeep.sizeKey("demo:river-guardian")

    func testTheThemeAndModeReadOnlyTheirSets() {
        XCTAssertEqual(StarThemeName.ocean, StarAppearanceKeep.theme(StarStoreRead.found("OCEAN")))
        for other in ["Ocean", "ocean", "neon", "", " PLUM"] {
            XCTAssertNil(StarAppearanceKeep.theme(StarStoreRead.found(other)), other)
        }
        XCTAssertNil(StarAppearanceKeep.theme(StarStoreRead.unavailable))
        XCTAssertEqual(StarDarkMode.alwaysDark, StarAppearanceKeep.mode(StarStoreRead.found("DARK")))
        for other in ["dark", "Dark", "night", ""] {
            XCTAssertNil(StarAppearanceKeep.mode(StarStoreRead.found(other)), other)
        }
        for theme in StarAppearanceOrder.themes {
            XCTAssertEqual(theme, StarAppearanceKeep.theme(StarStoreRead.found(StarAppearanceKeep.themeTag(theme))))
        }
    }

    /// The kept sizes' lines, or nil when the Keychain could not tell.
    private func lines(_ book: StarSizeBook) -> [String]? {
        guard case StarSizeBook.kept(let kept) = book else { return nil }
        var shown: [String] = []
        for line in kept {
            shown.append(line.personKey + "=" + line.keptSize)
        }
        return shown
    }

    func testTheKeysAreTheCoresAndTheSizesReadStrictly() {
        XCTAssertTrue(DisplaySizesKt.isDisplaySizeKey(text: device))
        XCTAssertTrue(DisplaySizesKt.isDisplaySizeKey(text: persona))
        XCTAssertNotEqual(device, persona)
        XCTAssertFalse(device.contains("device"))  // a hash, never the words
        let good: String = device + "=LARGE\n" + persona + "=SMALL"
        XCTAssertEqual([device + "=LARGE", persona + "=SMALL"], lines(StarAppearanceKeep.sizes(StarStoreRead.found(good))))
        var many: [String] = []
        for place in 0..<17 {
            many.append(StarAppearanceKeep.sizeKey("demo:p" + StarCounts.bare(place)) + "=LARGE")
        }
        let malformed: [String] = [device + "=HUGE", device + "=large", "displaySize.abc=LARGE", device,
                                   device + "=LARGE\n" + device + "=SMALL", device + "=LARGE\n",
                                   many.joined(separator: "\n"), "user:someone=LARGE"]
        for text in malformed {
            XCTAssertEqual([], lines(StarAppearanceKeep.sizes(StarStoreRead.found(text))), text)
        }
        XCTAssertEqual([], lines(StarAppearanceKeep.sizes(StarStoreRead.absent)))
        XCTAssertNil(lines(StarAppearanceKeep.sizes(StarStoreRead.unavailable)))
    }

    private func hold(_ book: StarSizeBook, keeps: Bool, kept: @escaping ([DisplaySizeLine]) -> Void = { _ in }) -> StarAppearanceHold {
        StarAppearanceHold(theme: StarThemeName.classic, mode: StarDarkMode.samePhone, book: book,
                           keeping: StarAppearanceKeeping(keepTheme: { _ in keeps }, keepMode: { _ in keeps },
                                                          keepSizes: { next in kept(next); return keeps }))
    }

    func testAPickIsKeptOrChangesNothing() {
        var written: Int = 0
        let keeping = hold(StarSizeBook.kept([]), keeps: true) { _ in written += 1 }
        keeping.chooseTheme(StarThemeName.plum)
        keeping.chooseMode(StarDarkMode.alwaysDark)
        keeping.chooseSize(StarDisplaySize.sizeExtraLarge, under: persona)
        XCTAssertEqual(StarThemeName.plum, keeping.theme)
        XCTAssertEqual(ColorScheme.dark, keeping.scheme)
        XCTAssertEqual(StarDisplaySize.sizeExtraLarge, keeping.sizeFor(persona))
        XCTAssertEqual(StarDisplaySize.sizeDefault, keeping.sizeFor(device))
        XCTAssertEqual(1, written)
        // the phone did not keep it: nothing changes on screen (R2's L3 on #284)
        let refusing = hold(StarSizeBook.kept([]), keeps: false)
        refusing.chooseTheme(StarThemeName.plum)
        refusing.chooseMode(StarDarkMode.alwaysDark)
        refusing.chooseSize(StarDisplaySize.sizeLarge, under: device)
        XCTAssertEqual(StarThemeName.classic, refusing.theme)
        XCTAssertNil(refusing.scheme)
        XCTAssertEqual(StarDisplaySize.sizeDefault, refusing.sizeFor(device))
        // the liaison's ruling 5: a size picked while the entry could not be read is not kept and does not change
        var tried: Int = 0
        let unread = hold(StarSizeBook.cannotTell, keeps: true) { _ in tried += 1 }
        unread.chooseSize(StarDisplaySize.sizeLarge, under: device)
        XCTAssertEqual(0, tried)
        XCTAssertEqual(StarDisplaySize.sizeDefault, unread.sizeFor(device))
        // the untouched hold, the cover's before the app's loads, keeps nothing
        StarAppearanceHold.untouched.chooseMode(StarDarkMode.alwaysDark)
        XCTAssertNil(StarAppearanceHold.untouched.scheme)
    }

    func testTheSizeStepsThePhonesOwnWithinTheRange() {
        XCTAssertEqual(DynamicTypeSize.large, StarAppearanceOrder.stepped(DynamicTypeSize.large, by: StarDisplaySize.sizeDefault.steps))
        XCTAssertEqual(DynamicTypeSize.medium, StarAppearanceOrder.stepped(DynamicTypeSize.large, by: StarDisplaySize.sizeSmall.steps))
        XCTAssertEqual(DynamicTypeSize.xLarge, StarAppearanceOrder.stepped(DynamicTypeSize.large, by: StarDisplaySize.sizeLarge.steps))
        XCTAssertEqual(DynamicTypeSize.xxLarge, StarAppearanceOrder.stepped(DynamicTypeSize.large, by: StarDisplaySize.sizeExtraLarge.steps))
        XCTAssertEqual(DynamicTypeSize.xSmall, StarAppearanceOrder.stepped(DynamicTypeSize.xSmall, by: -1))  // never below
        XCTAssertEqual(DynamicTypeSize.accessibility5, StarAppearanceOrder.stepped(DynamicTypeSize.accessibility4, by: 2))
        XCTAssertEqual(DynamicTypeSize.accessibility5, StarAppearanceOrder.stepped(DynamicTypeSize.accessibility5, by: 2))
        XCTAssertEqual(12, StarAppearanceOrder.typeSizes.count)
    }

    /// R2's L1 on #287: the chosen theme reaches the look.
    func testTheLookReadsItsTheme() {
        let plum = StarLook.reading(ColorScheme.light, Locale(identifier: "en"), friendly: false, theme: StarThemeName.plum)
        let classic = StarLook.reading(ColorScheme.light, Locale(identifier: "en"), friendly: false, theme: StarThemeName.classic)
        XCTAssertNotEqual(plum.accent.brand, classic.accent.brand)
        XCTAssertEqual(StarThemes.accents(StarThemeName.plum).brand, plum.accent.brand)
    }

    func testTheReadableFloorIsAndroids() {
        XCTAssertEqual(0.6, StarTile.readableFloor(0.6, 1))
        XCTAssertEqual(0.6, StarTile.readableFloor(0.6, 0.85))
        XCTAssertEqual(1 / 1.3, StarTile.readableFloor(0.6, 1.3), accuracy: 0.0001)
        XCTAssertEqual(0.6, StarTile.readableFloor(0.6, 2))  // 60% of 200% is already above the standard size
    }

    private func ideal<V: View>(_ view: V, _ size: DynamicTypeSize) throws -> CGSize {
        let renderer = ImageRenderer(content: view.fixedSize().dynamicTypeSize(size)
            .environment(\.locale, Locale(identifier: arabic ? "ar" : "en")))
        return try XCTUnwrap(renderer.uiImage, "the view did not draw").size
    }

    private func fitted<V: View>(_ view: V, _ size: DynamicTypeSize, width: CGFloat) throws -> CGSize {
        let renderer = ImageRenderer(content: view.frame(width: width).dynamicTypeSize(size)
            .environment(\.locale, Locale(identifier: arabic ? "ar" : "en")))
        return try XCTUnwrap(renderer.uiImage, "the view did not draw").size
    }

    /// The liaison's ruling 3: at Extra large (two steps above the standard size), at the sheet's width, every one-line
    /// label fits its share at its ideal width or takes its stacked or wrapped form: the segments, the chips and the tile.
    func testNothingIsCutAtExtraLargeInAndroidsWords() throws {
        let extra: DynamicTypeSize = StarAppearanceOrder.stepped(DynamicTypeSize.large, by: StarDisplaySize.sizeExtraLarge.steps)
        let width: CGFloat = 390 - 40
        let segmentSets: [[String]] = [
            ["Small", "Default", "Large", "Extra large"], ["صغير", "افتراضي", "كبير", "كبير جدًا"],
            ["Petite", "Par défaut", "Grande", "Très grande"], ["Klein", "Standard", "Groß", "Sehr groß"],
            ["Same as phone", "Light", "Dark"], ["مثل الهاتف", "فاتح", "داكن"],
            ["Comme le téléphone", "Clair", "Sombre"], ["Wie das Telefon", "Hell", "Dunkel"],
        ]
        for words in segmentSets {
            var widest: CGFloat = 0
            for one in words {
                widest = max(widest, try ideal(StarSegment(words: one, on: true, sizing: []) {}, extra).width)
            }
            let parts = CGFloat(words.count)
            let fits = widest * parts + StarSpace.sm * (parts - 1) <= width
            let drawn = try fitted(StarSegmentedChoice(picks: words, marked: 0) { _ in }, extra, width: width).height
            XCTAssertEqual(!fits, drawn >= 56 * parts + StarSpace.sm * (parts - 1), "\(words): fits \(fits), height \(drawn)")
        }
        let chipSets: [[String]] = [
            ["Classic navy", "Ocean", "Plum", "Graphite"], ["الكحلي الكلاسيكي", "المحيط", "البرقوقي", "الجرافيت"],
            ["Marine classique", "Océan", "Prune", "Graphite"], ["Klassisches Marineblau", "Ozean", "Pflaume", "Graphit"],
        ]
        for names in chipSets {
            var widths: [CGFloat] = []
            for (place, one) in names.enumerated() {
                widths.append(try ideal(StarChip(saying: one, marked: place == 0) {}, extra).width)
            }
            // every chip is whole at its ideal width in the narrowest form: one column, each as wide as it needs
            XCTAssertLessThanOrEqual(widths.max() ?? 0, width, "\(names): a chip wider than the sheet")
            let chips = StarThemeChips(chosen: StarThemeName.classic, shown: nil) { _ in }
            XCTAssertGreaterThan(try fitted(chips, extra, width: width).height, 0)
        }
        // the tile's label, one word on one line, fits the preview's 200 pt tile at the readable floor for this text
        // scale (R2's L3 on #287: the floor is StarTile.readableFloor's, not 60%, and a one-word label has one line)
        for label in ["Homework", "الواجبات", "Devoirs", "Hausaufgaben"] {
            let words = StarText(words: label, which: StarTextRole.titleLarge, paint: StarColorSet.lightSet.onSolid,
                                 look: StarLook.of(isDark: false, arabic: false, friendly: true, theme: StarThemes.defaultTheme))
            let one: CGSize = try ideal(words, extra)
            let standard: CGSize = try ideal(words, DynamicTypeSize.large)
            let scale: CGFloat = one.height / standard.height
            XCTAssertGreaterThan(scale, 1, label)
            XCTAssertLessThanOrEqual(one.width * StarTile.readableFloor(0.6, scale), 200 - 2 * StarSpace.lg, label)
        }
    }

    /// The sheet grows with the display size: taller at Extra large than at the standard size (its content, as a scroll
    /// view has no ideal height).
    func testTheSheetGrowsWithTheDisplaySize() throws {
        let keeping = hold(StarSizeBook.kept([]), keeps: true)
        let sheet = StarAppearanceContent(hold: keeping, sizeKey: device, shown: nil)
        let standard = try fitted(sheet, DynamicTypeSize.large, width: 390).height
        let extra = try fitted(sheet, DynamicTypeSize.xxLarge, width: 390).height
        XCTAssertGreaterThan(extra, standard)
    }

    private func draw(_ name: String, _ size: DynamicTypeSize, theme: StarThemeName) throws {
        let language = arabic ? "ar" : "en"
        var drawn: [Data] = []
        for isDark in [false, true] {
            let keeping = StarAppearanceHold(theme: theme, mode: isDark ? StarDarkMode.alwaysDark : StarDarkMode.alwaysLight,
                                             book: StarSizeBook.kept([]),
                                             keeping: StarAppearanceKeeping(keepTheme: { _ in true }, keepMode: { _ in true },
                                                                            keepSizes: { _ in true }))
            let page = StarAppearanceView(hold: keeping, sizeKey: device, shown: nil)
                .frame(width: 390)
                .dynamicTypeSize(size)
                .environment(\.starTheme, theme)
                .environment(\.layoutDirection, arabic ? .rightToLeft : .leftToRight)
                .environment(\.locale, Locale(identifier: language))
                .environment(\.colorScheme, isDark ? .dark : .light)
            let image = try StarScreenPicture.draw(page, width: 390, height: 1100, isDark: isDark)
            XCTAssertTrue(try StarScreenPicture.drewSomething(image, top: 0.05, bottom: 0.6), "\(name) drew nothing, dark \(isDark)")
            drawn.append(try XCTUnwrap(image.pngData()))
            let attachment = XCTAttachment(image: image)
            attachment.name = name + "_" + (isDark ? "dark" : "light") + "_" + language
            attachment.lifetime = .keepAlways
            add(attachment)
        }
        XCTAssertNotEqual(drawn[0], drawn[1], "\(name): light and dark drew the same")
    }

    /// At the standard size in the Plum theme, so a theme that does not reach the look shows (the plan's review, b).
    func testDrawTheSheet() throws {
        try draw("appearance", DynamicTypeSize.large, theme: StarThemeName.plum)
    }

    func testDrawTheSheetAtExtraLarge() throws {
        try draw("appearance_xl", StarAppearanceOrder.stepped(DynamicTypeSize.large, by: StarDisplaySize.sizeExtraLarge.steps),
                 theme: StarThemes.defaultTheme)
    }
}
