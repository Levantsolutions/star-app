@testable import StarApp
import SwiftUI
import UIKit
import XCTest

/// I9c2a (D-352): the chip, the segmented choice and the family tile. Each control is at least its Android height,
/// the tile's count keeps Western digits in every language and shows "99+" past 99, and the pieces are drawn as the
/// app draws them (StarScreenPicture, D-331) in light and dark as kit_choices_<light|dark>_<en|ar>, which differ by
/// language. Android's own English and Arabic words from the catalogue (Appearance.kt's), no new string.
@MainActor
final class StarChoicesRenderTests: XCTestCase {
    private var arabic: Bool { (ProcessInfo.processInfo.environment["STAR_EXPECTED_LANGUAGE"] ?? "en") == "ar" }

    private func size<V: View>(_ view: V, width: CGFloat = 360) throws -> CGSize {
        let renderer = ImageRenderer(content: view.frame(width: width)
            .environment(\.locale, Locale(identifier: arabic ? "ar" : "en")))
        return try XCTUnwrap(renderer.uiImage, "the view did not draw").size
    }

    /// [view]'s own ideal size, with nothing proposed.
    private func ideal<V: View>(_ view: V) throws -> CGSize {
        let renderer = ImageRenderer(content: view.fixedSize().environment(\.locale, Locale(identifier: arabic ? "ar" : "en")))
        return try XCTUnwrap(renderer.uiImage, "the view did not draw").size
    }

    func testEachControlIsAtLeastItsAndroidHeight() throws {
        XCTAssertGreaterThanOrEqual(try size(StarChip(saying: "Ocean", marked: false) {}.fixedSize()).height, StarTouch.minTarget)
        XCTAssertGreaterThanOrEqual(try size(StarChip(saying: "Ocean", marked: true) {}.fixedSize()).height, StarTouch.minTarget)
        // Android's TileMinTouch, 56 dp: the segments are the large choice
        XCTAssertGreaterThanOrEqual(try size(StarSegmentedChoice(picks: ["Light", "Dark"], marked: 0) { _ in }).height, 56)
        XCTAssertGreaterThanOrEqual(try size(StarTile(titled: "Homework", icon: StarSymbols.homework,
                                                      colours: StarAccents.purpleAccent(isDark: false), waiting: 2) {},
                                             width: 200).height, 44 + 2 * StarSpace.lg)
    }

    /// Four long labels at a narrow width do not fit side by side: one segment per row, each still 56 pt tall.
    func testSegmentsThatDoNotFitStackOnePerRow() throws {
        let four: [String] = ["Extra large", "Extra large", "Extra large", "Extra large"]
        let across = try size(StarSegmentedChoice(picks: ["S", "M"], marked: nil) { _ in }, width: 320).height
        let stacked = try size(StarSegmentedChoice(picks: four, marked: 1) { _ in }, width: 200).height
        XCTAssertLessThan(across, 56 * 2)
        XCTAssertGreaterThanOrEqual(stacked, 56 * 4 + StarSpace.sm * 3)
    }

    /// R2's M1 on #285: side by side only when every label fits its equal share with its tick's room, else stacked.
    /// Android's own words (its XML, all four languages) at 358 pt, the sheet's width on a 390 pt phone.
    func testSegmentsNeverCutALabelSideBySide() throws {
        let sets: [[String]] = [
            ["Small", "Default", "Large", "Extra large"], ["صغير", "افتراضي", "كبير", "كبير جدًا"],
            ["Petite", "Par défaut", "Grande", "Très grande"], ["Klein", "Standard", "Groß", "Sehr groß"],
            ["Same as phone", "Light", "Dark"], ["مثل الهاتف", "فاتح", "داكن"],
            ["Comme le téléphone", "Clair", "Sombre"], ["Wie das Telefon", "Hell", "Dunkel"],
            ["S", "M"],
        ]
        let width: CGFloat = 358
        for words in sets {
            for marked in [0, words.count - 1] {
                var widest: CGFloat = 0
                for place in words.indices {
                    // each label chosen, with its tick, as the segment's sizing stack draws it
                    let one = try ideal(StarSegment(words: words[place], on: true, sizing: []) {})
                    widest = max(widest, one.width)
                }
                let parts = CGFloat(words.count)
                let fits = widest * parts + StarSpace.sm * (parts - 1) <= width
                let drawn = try size(StarSegmentedChoice(picks: words, marked: marked) { _ in }, width: width).height
                let stacked = drawn >= 56 * parts + StarSpace.sm * (parts - 1)
                XCTAssertEqual(!fits, stacked, "\(words) chosen \(marked): fits \(fits), height \(drawn)")
            }
        }
    }

    /// R2's L2 on #285: VoiceOver reads the count's words after the label, as Android's countDescription.
    func testTheTileReadsItsCountWords() {
        let said: String = StarCounts.words(StarCountKey.homeTileWaiting, tally: 2, place: Locale(identifier: arabic ? "ar" : "en"))
        XCTAssertEqual(arabic ? "بانتظارك: 2" : "2 waiting", said)
        XCTAssertEqual("Homework, " + said, StarTile.spoken("Homework", 2, said))
        XCTAssertEqual("Homework", StarTile.spoken("Homework", 0, said))  // nothing waiting: the label alone
        XCTAssertEqual("Homework", StarTile.spoken("Homework", 2, nil))  // no words given (the preview)
    }

    func testTheCountKeepsWesternDigitsAndStopsAt99() {
        XCTAssertEqual("2", StarCounts.bare(2))
        XCTAssertEqual("99", StarCounts.bare(99))
        XCTAssertEqual("100", StarCounts.bare(100))
        XCTAssertEqual("99+", StarWords.phrase(StarWordKey.badgeOverflow, shown: nil))
        XCTAssertEqual("99+", StarWords.phrase(StarWordKey.badgeOverflow, shown: StarLanguage.arabic))
    }

    func testDrawTheChoices() throws {
        let language = arabic ? "ar" : "en"
        // Appearance.kt's own words, in the run's language (the Android catalogue's English and Arabic)
        let sizes: [String] = arabic ? ["صغير", "افتراضي", "كبير", "كبير جدًا"] : ["Small", "Default", "Large", "Extra large"]
        let modes: [String] = arabic ? ["مثل الهاتف", "فاتح", "داكن"] : ["Same as phone", "Light", "Dark"]
        let themes: [String] = arabic ? ["الكحلي الكلاسيكي", "المحيط", "البرقوقي", "الجرافيت"] : ["Classic navy", "Ocean", "Plum", "Graphite"]
        let homework: String = arabic ? "الواجبات" : "Homework"
        var drawn: [Data] = []
        for isDark in [false, true] {
            let gallery = VStack(alignment: .leading, spacing: StarSpace.md) {
                StarSegmentedChoice(picks: sizes, marked: 1) { _ in }
                StarSegmentedChoice(picks: modes, marked: 0) { _ in }
                HStack(spacing: StarSpace.sm) {
                    StarChip(saying: themes[0], marked: true) {}
                    StarChip(saying: themes[1], marked: false) {}
                }
                HStack(spacing: StarSpace.sm) {
                    StarChip(saying: themes[2], marked: false) {}
                    StarChip(saying: themes[3], marked: false) {}
                }
                StarTile(titled: homework, icon: StarSymbols.homework, colours: StarAccents.purpleAccent(isDark: isDark),
                         waiting: 2) {}
                    .frame(maxWidth: 200)
            }
            .padding(StarSpace.lg)
            .frame(width: 390, alignment: .topLeading)
            .background(StarColorSet.of(isDark: isDark).canvas)
            .environment(\.layoutDirection, arabic ? .rightToLeft : .leftToRight)
            .environment(\.locale, Locale(identifier: language))
            .environment(\.colorScheme, isDark ? .dark : .light)
            let image = try StarScreenPicture.draw(gallery, width: 390, isDark: isDark)
            XCTAssertTrue(try StarScreenPicture.drewSomething(image, top: 0.05, bottom: 0.95),
                          "the choices drew nothing, dark \(isDark)")
            drawn.append(try XCTUnwrap(image.pngData()))
            let attachment = XCTAttachment(image: image)
            attachment.name = "kit_choices_\(isDark ? "dark" : "light")_\(language)"
            attachment.lifetime = .keepAlways
            add(attachment)
        }
        XCTAssertNotEqual(drawn[0], drawn[1], "light and dark drew the same choices")
    }
}
