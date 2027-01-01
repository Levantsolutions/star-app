import CoreText
import SwiftUI
import UIKit
import XCTest
@testable import StarApp

/// I7a (D-340): the iOS tokens are Android's values, the three fonts are registered on first use, and a sheet of the
/// tokens is drawn as the app draws it (StarScreenPicture, D-331) in light and dark. The test plan runs every test in
/// English and in Arabic, so the four sheets (light, dark; EN, AR) come from the two runs. Each image is kept as an
/// attachment in the test results (tests.xcresult, which the macOS job keeps), named tokens_<light|dark>_<en|ar>.
@MainActor
final class StarDesignRenderTests: XCTestCase {
    /// Registered on first use from the app's own bundle (R2 L3): a system font of the same PostScript name would not do.
    func testTheThreeFontsAreRegisteredOnFirstUseFromTheApp() throws {
        XCTAssertTrue(StarFonts.ready)
        for name in [StarFonts.uiName, StarFonts.familyName, StarFonts.arabicName] {
            let font = try XCTUnwrap(UIFont(name: name, size: 16), "\(name) is not registered")
            let url = try XCTUnwrap(CTFontCopyAttribute(font as CTFont, kCTFontURLAttribute) as? URL, "\(name) has no file")
            // Both sides with links resolved: a device may give /private/var for one and /var for the other (R2 L3).
            XCTAssertTrue(url.resolvingSymlinksInPath().path.hasPrefix(Bundle.main.bundleURL.resolvingSymlinksInPath().path),
                          "\(name) comes from \(url.path), not the app")
        }
    }

    func testTheColoursAreTheTokenFilesValues() {
        assertColour(StarColorSet.lightSet.canvas, 0xF6F8FC)
        assertColour(StarColorSet.lightSet.ink, 0x0F172A)
        assertColour(StarColorSet.lightSet.action, 0x2563EB)
        assertColour(StarColorSet.darkSet.canvas, 0x0B1220)
        assertColour(StarColorSet.darkSet.onActionText, 0x0B1220)
        assertColour(StarColorSet.of(isDark: true).ink, 0xF8FAFC)
        // In dark a tag's pair swaps, and an accent keeps its solid fill.
        assertColour(StarTags.blueTag(isDark: false).ink, 0x1E40AF)
        assertColour(StarTags.blueTag(isDark: true).ink, 0xDBEAFE)
        assertColour(StarAccents.greenAccent(isDark: true).solid, 0x0F8546)
        assertColour(StarAccents.greenAccent(isDark: true).strong, 0xBBF7D0)
        assertColour(StarThemes.accents(StarThemes.defaultTheme).brand, 0x1E3A8A)
        XCTAssertEqual(8, StarTags.all(isDark: false).count)
        XCTAssertEqual(10, StarAccents.all(isDark: false).count)
    }

    func testTheSizesAreAndroidsValues() {
        XCTAssertEqual([2, 4, 8, 12, 16, 24, 32, 48],
                       [StarSpace.xxs, StarSpace.xs, StarSpace.sm, StarSpace.md, StarSpace.lg, StarSpace.xl, StarSpace.xxl,
                        StarSpace.xxxl])
        XCTAssertEqual([6, 8, 12, 16, 20, 24, 999],
                       [StarRadius.sm, StarRadius.md, StarRadius.lg, StarRadius.xl, StarRadius.xxl, StarRadius.xxxl,
                        StarRadius.pill])
        XCTAssertEqual(44, StarTouch.minTarget)
    }

    func testTheTypeScaleIsAndroids() {
        let greeting = StarType.style(.headlineMedium, friendly: true, arabic: false)
        XCTAssertEqual([24, 30, -0.3], [greeting.pointSize, greeting.rowHeight, greeting.letterSpacing])
        XCTAssertEqual(StarFonts.uiName, greeting.fontName)
        let staffRow = StarType.style(.titleSmall, friendly: false, arabic: false)
        XCTAssertEqual([15, 20], [staffRow.pointSize, staffRow.rowHeight])
        XCTAssertEqual(StarFonts.uiName, staffRow.fontName)
        XCTAssertEqual(StarFonts.familyName, StarType.style(.bodyLarge, friendly: true, arabic: false).fontName)
        // Arabic: Noto Sans Arabic throughout, lines 4 taller, no letter spacing.
        let badge = StarType.style(.labelSmall, friendly: true, arabic: true)
        XCTAssertEqual([12, 20, 0], [badge.pointSize, badge.rowHeight, badge.letterSpacing])
        XCTAssertEqual(StarFonts.arabicName, badge.fontName)
    }

    /// Each face is a variable font whose default instance is light (Nunito's is ExtraLight). Android names the weight
    /// axis for each weight; here the weight is set on the font, so a heavier weight must draw wider text, or the
    /// whole app would draw at the file's default weight.
    func testAWeightMovesTheVariableFontsWeightAxis() throws {
        XCTAssertTrue(StarFonts.ready)  // the fonts register on first use, as the app's type scale does
        for name in [StarFonts.uiName, StarFonts.familyName, StarFonts.arabicName] {
            let sample = name == StarFonts.arabicName ? "واجب الرياضيات" : "Maths homework"
            func width(_ weight: Font.Weight?) throws -> CGFloat {
                let font = Font.custom(name, size: 40)
                let renderer = ImageRenderer(content: Text(verbatim: sample)
                    .font(weight.map { font.weight($0) } ?? font).fixedSize())
                return try XCTUnwrap(renderer.uiImage, name).size.width
            }
            let regular = try width(.regular)
            let heavy = try width(.heavy)
            XCTAssertGreaterThan(heavy, regular + 4, "\(name): \(regular) at regular, \(heavy) at heavy")
            // R2 M2: Nunito's file draws ExtraLight (wght 200) by default, so regular (400) must draw wider than no
            // weight at all, or family body text would stay ExtraLight.
            if name == StarFonts.familyName {
                let unweighted = try width(nil)
                XCTAssertGreaterThan(regular, unweighted + 2, "\(name): \(unweighted) unweighted, \(regular) at regular")
            }
        }
    }

    func testDrawTheTokenSheets() throws {
        let language = ProcessInfo.processInfo.environment["STAR_EXPECTED_LANGUAGE"] ?? "en"
        for isDark in [false, true] {
            let sheet = StarTokenSheet(isDark: isDark, arabic: language == "ar")
                .frame(width: 390)
                .environment(\.layoutDirection, language == "ar" ? .rightToLeft : .leftToRight)
                .environment(\.colorScheme, isDark ? .dark : .light)
            // D-331: the evidence image drawn as the app draws it (StarScreenPicture)
            let image = try StarScreenPicture.draw(sheet, width: 390, isDark: isDark)
            XCTAssertGreaterThan(image.size.height, 400)
            // R2's L2 on #279: the fitted height drew all the way down (the bottom fifth holds more than one colour)
            XCTAssertTrue(try StarScreenPicture.drewSomething(image, top: 0.8, bottom: 1), "the sheet's bottom drew nothing")
            let attachment = XCTAttachment(image: image)
            attachment.name = "tokens_\(isDark ? "dark" : "light")_\(language)"
            attachment.lifetime = .keepAlways
            add(attachment)
        }
    }

    private func assertColour(_ colour: Color, _ rgb: Int, line: UInt = #line) {
        var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
        XCTAssertTrue(UIColor(colour).getRed(&red, green: &green, blue: &blue, alpha: &alpha), line: line)
        let got = (Int((red * 255).rounded()) << 16) | (Int((green * 255).rounded()) << 8) | Int((blue * 255).rounded())
        XCTAssertEqual(String(rgb, radix: 16), String(got, radix: 16), line: line)
        XCTAssertEqual(1, alpha, line: line)
    }
}

/// The tokens on one page, for review: every colour of the set, the tags and accents, the type scale in the face the
/// language uses, the spaces and the radii. Demo text only.
private struct StarTokenSheet: View {
    let isDark: Bool
    let arabic: Bool

    private var colours: StarColorSet { StarColorSet.of(isDark: isDark) }
    private let roles: [(String, StarTextRole)] = [
        ("headlineMedium", .headlineMedium), ("headlineSmall", .headlineSmall), ("titleLarge", .titleLarge),
        ("titleMedium", .titleMedium), ("titleSmall", .titleSmall), ("bodyLarge", .bodyLarge),
        ("bodyMedium", .bodyMedium), ("bodySmall", .bodySmall), ("labelLarge", .labelLarge),
        ("labelMedium", .labelMedium), ("labelSmall", .labelSmall),
    ]

    var body: some View {
        VStack(alignment: .leading, spacing: StarSpace.lg) {
            heading(arabic ? "ألوان ستاريوكيشن" : "STARUCATION colours")
            swatches(Mirror(reflecting: colours).children.compactMap { child in
                (child.value as? Color).map { (child.label ?? "", $0) }
            })
            heading(arabic ? "الوسوم والألوان" : "Tags and accents")
            HStack(spacing: StarSpace.xs) {
                ForEach(Array(StarTags.all(isDark: isDark).enumerated()), id: \.offset) { _, tag in
                    Text(verbatim: "Aa").font(.caption.bold()).foregroundColor(tag.ink)
                        .padding(StarSpace.xs).background(tag.soft).cornerRadius(StarRadius.sm)
                }
            }
            HStack(spacing: StarSpace.xs) {
                ForEach(Array(StarAccents.all(isDark: isDark).enumerated()), id: \.offset) { _, accent in
                    VStack(spacing: 0) {
                        accent.solid.frame(width: 30, height: 18)
                        accent.strong.frame(width: 30, height: 9)
                        accent.soft.frame(width: 30, height: 9)
                    }
                    .cornerRadius(StarRadius.sm)
                }
            }
            heading(arabic ? "الخطوط" : "Type scale")
            ForEach(roles, id: \.0) { name, role in
                let style = StarType.style(role, friendly: true, arabic: arabic)
                Text(verbatim: arabic ? "واجب الرياضيات، 3 أسئلة — \(name)" : "Maths homework, 3 questions — \(name)")
                    .font(style.starFont)
                    .tracking(style.letterSpacing)
                    .foregroundColor(colours.ink)
            }
            let staff = StarType.style(.bodyLarge, friendly: false, arabic: arabic)
            Text(verbatim: arabic ? "شاشات الموظفين: نص المتن" : "Staff screens: body text in Plus Jakarta Sans")
                .font(staff.starFont).foregroundColor(colours.textMuted)
            heading(arabic ? "المسافات والزوايا" : "Spaces and corners")
            HStack(alignment: .bottom, spacing: StarSpace.sm) {
                ForEach([StarSpace.xxs, StarSpace.xs, StarSpace.sm, StarSpace.md, StarSpace.lg, StarSpace.xl,
                         StarSpace.xxl, StarSpace.xxxl], id: \.self) { size in
                    colours.action.frame(width: 8, height: size)
                }
                ForEach([StarRadius.sm, StarRadius.md, StarRadius.lg, StarRadius.xl, StarRadius.xxl, StarRadius.xxxl],
                        id: \.self) { radius in
                    colours.surfaceMuted.frame(width: 40, height: 40).cornerRadius(radius)
                }
            }
        }
        .padding(StarSpace.lg)
        .background(colours.canvas)
    }

    private func heading(_ text: String) -> some View {
        Text(verbatim: text)
            .font(StarType.style(.titleMedium, friendly: true, arabic: arabic).starFont)
            .foregroundColor(colours.ink)
    }

    private func swatches(_ items: [(String, Color)]) -> some View {
        let rows = stride(from: 0, to: items.count, by: 3).map { Array(items[$0..<min($0 + 3, items.count)]) }
        return VStack(alignment: .leading, spacing: StarSpace.xs) {
            ForEach(rows.indices, id: \.self) { row in
                HStack(spacing: StarSpace.xs) {
                    ForEach(rows[row], id: \.0) { name, colour in
                        HStack(spacing: StarSpace.xs) {
                            colour.frame(width: 22, height: 22).cornerRadius(StarRadius.sm)
                                .overlay(RoundedRectangle(cornerRadius: StarRadius.sm).stroke(colours.line))
                            Text(verbatim: name).font(.system(size: 10)).foregroundColor(colours.textMuted)
                                .environment(\.layoutDirection, .leftToRight)
                        }
                        .frame(width: 112, alignment: .leading)
                    }
                }
            }
        }
    }
}
