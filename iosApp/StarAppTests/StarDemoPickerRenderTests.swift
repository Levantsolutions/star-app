@testable import StarApp
import StarCore
import SwiftUI
import XCTest

/// I9b1 (D-346): the demo picker drawn with ImageRenderer, the school list and each school's role step, in light and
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
        for school in [nil, "river", "lycee", "arabic"] as [String?] {
            for isDark in [false, true] {
                let picker = StarDemoPicker(app: core, chosenSchool: school)
                    .frame(width: 390, height: 1000)
                    .environment(\.layoutDirection, arabic ? .rightToLeft : .leftToRight)
                    .environment(\.locale, Locale(identifier: language))
                    .environment(\.colorScheme, isDark ? .dark : .light)
                let renderer = ImageRenderer(content: picker)
                renderer.scale = 2
                let image = try XCTUnwrap(renderer.uiImage, "the picker did not draw")
                XCTAssertGreaterThan(image.size.height, 600)
                let attachment = XCTAttachment(image: image)
                attachment.name = "demo_picker_\(school ?? "schools")_\(isDark ? "dark" : "light")_\(language)"
                attachment.lifetime = .keepAlways
                add(attachment)
            }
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
        // An Arabic school in an English app, and an English school in an Arabic app.
        for (shown, context, direction) in [(StarLanguage.arabic, "en", LayoutDirection.rightToLeft),
                                            (StarLanguage.english, "ar", LayoutDirection.leftToRight)] {
            let seen = StarSeen()
            let probe = StarProbe(seen: seen)
                .modifier(StarShownLanguage(shown: shown))
                .environment(\.locale, Locale(identifier: context))
                .environment(\.layoutDirection, context == "ar" ? .rightToLeft : .leftToRight)
            _ = ImageRenderer(content: probe).uiImage
            XCTAssertEqual(direction, seen.direction, "\(shown.rawValue) in a \(context) app")
            // The shown language with Western digits (Android's withLatinDigits): "ar@numbers=latn".
            XCTAssertEqual(shown.rawValue + "@numbers=latn", seen.place)
            XCTAssertEqual(shown == .arabic, seen.arabicFace, "\(shown.rawValue)'s face in a \(context) app")
        }
        // Nil leaves the app's own.
        let seen = StarSeen()
        _ = ImageRenderer(content: StarProbe(seen: seen).modifier(StarShownLanguage(shown: nil))
            .environment(\.locale, Locale(identifier: "ar")).environment(\.layoutDirection, .rightToLeft)).uiImage
        XCTAssertEqual(.rightToLeft, seen.direction)
        XCTAssertEqual("ar", seen.place)
    }
}

/// What a probe saw of its environment when it drew.
private final class StarSeen {
    var direction: LayoutDirection?
    var place: String?
    var arabicFace: Bool?
}

private struct StarProbe: View {
    let seen: StarSeen
    @Environment(\.layoutDirection) private var direction
    @Environment(\.locale) private var region
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        seen.direction = direction
        seen.place = region.identifier
        seen.arabicFace = StarLook.reading(scheme, region, friendly: false).arabic
        return Color.clear.frame(width: 1, height: 1)
    }
}
