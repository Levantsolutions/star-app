@testable import StarApp
import StarCore
import SwiftUI
import XCTest

/// I9b1 (D-346): the demo picker drawn as the app draws it (StarScreenPicture, D-331), the school list and each school's role step, in light and
/// dark; the test plan's English and Arabic runs give each image in both (attachments named demo_picker_<step>_<light|
/// dark>_<en|ar>). The role step takes its school's language whatever the app's: an Arabic school in an English app is
/// right to left with the Arabic face, an English school in an Arabic app left to right (the liaison's cross cases).
@MainActor
final class StarDemoPickerRenderTests: XCTestCase {
    private var arabic: Bool { (ProcessInfo.processInfo.environment["STAR_EXPECTED_LANGUAGE"] ?? "en") == "ar" }

    private func makeApp() throws -> IosApp {
        let text = try XCTUnwrap(DemoBundleKt.bundledDemoText(), "demo-v1.json is not in the app's bundle")
        return IosApp(demoText: text, appVersion: StarAppState.marketingVersion, demoStore: MemoryDemoProgressStore())
    }

    func testDrawThePicker() throws {
        let core = try makeApp()
        defer { core.close() }
        let language = arabic ? "ar" : "en"
        var drawnSteps: [Bool: [Data]] = [:]
        for school in [nil, "river", "lycee", "arabic"] as [String?] {
            for isDark in [false, true] {
                let picker = StarDemoPicker(app: core, chosenSchool: school)
                    .frame(width: 390, height: 1000)
                    .environment(\.layoutDirection, arabic ? .rightToLeft : .leftToRight)
                    .environment(\.locale, Locale(identifier: language))
                    .environment(\.colorScheme, isDark ? .dark : .light)
                // D-331: drawn as the app draws it; ImageRenderer leaves a ScrollView's content out
                let image = try StarScreenPicture.draw(picker, width: 390, height: 1000, isDark: isDark)
                XCTAssertGreaterThan(image.size.height, 600)
                // R2's L3 on #279: the list under the header drew, not the title alone (points 200 to 500 of 1000)
                XCTAssertTrue(try StarScreenPicture.drewSomething(image, top: 0.2, bottom: 0.5),
                              "the picker's list under its header drew nothing, \(school ?? "schools"), dark \(isDark)")
                drawnSteps[isDark, default: []].append(try XCTUnwrap(image.pngData(), "the picker has no PNG"))
                let attachment = XCTAttachment(image: image)
                attachment.name = "demo_picker_\(school ?? "schools")_\(isDark ? "dark" : "light")_\(language)"
                attachment.lifetime = .keepAlways
                add(attachment)
            }
        }
        // D-331 (R2's L2 on #279): a blank or placeholder drawing would make every step the same image; the school
        // list and the three role steps must each differ from the others, in each look
        for (isDark, steps) in drawnSteps {
            XCTAssertEqual(4, steps.count)
            XCTAssertEqual(4, Set(steps).count, "the picker's four steps drew the same image, dark \(isDark)")
        }
    }

    func testTheRoleStepTakesItsSchoolsLanguage() throws {
        let core = try makeApp()
        defer { core.close() }
        XCTAssertEqual(.arabic, StarDemoPicker.shownLanguage(core, "arabic"))
        XCTAssertEqual(.english, StarDemoPicker.shownLanguage(core, "river"))
        XCTAssertEqual(.french, StarDemoPicker.shownLanguage(core, "lycee"))
        XCTAssertNil(StarDemoPicker.shownLanguage(core, nil), "the school list keeps the app's language")
        XCTAssertNil(StarDemoPicker.shownLanguage(core, "nowhere"))
        // R2's L1 on #268: on the real picker, as drawn. An Arabic school's role step in an English app, an English
        // school's in an Arabic app, and the school list, which keeps the app's.
        for (school, context, direction, place) in [("arabic", "en", LayoutDirection.rightToLeft, "ar@numbers=latn"),
                                                    ("river", "ar", LayoutDirection.leftToRight, "en@numbers=latn"),
                                                    (nil, "ar", LayoutDirection.rightToLeft, "ar"),
                                                    (nil, "en", LayoutDirection.leftToRight, "en")] as [(String?, String, LayoutDirection, String)] {
            var drawnDirection: LayoutDirection?
            var drawnPlace: Locale?
            let picker = StarDemoPicker(app: core, chosenSchool: school) { side, region in
                drawnDirection = side
                drawnPlace = region
            }
            .frame(width: 390, height: 800)
            .environment(\.locale, Locale(identifier: context))
            .environment(\.layoutDirection, context == "ar" ? .rightToLeft : .leftToRight)
            _ = ImageRenderer(content: picker).uiImage
            let named = "\(school ?? "the list") in a \(context) app"
            XCTAssertEqual(direction, drawnDirection, named)
            XCTAssertEqual(place, drawnPlace?.identifier, named)
            let region = try XCTUnwrap(drawnPlace, named)
            XCTAssertEqual(place.hasPrefix("ar"), StarLook.reading(.light, region, friendly: true, theme: StarThemes.defaultTheme).arabic, "the face, \(named)")
        }
    }
}
