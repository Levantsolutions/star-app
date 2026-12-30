import SwiftUI
import UIKit
import XCTest
@testable import StarApp

/// I7b (D-341): the kit's controls are at least 44 pt tall, its text grows with Dynamic Type, and a gallery of the kit is
/// drawn with ImageRenderer in light and dark. The test plan's English and Arabic runs give the four images, kept as
/// attachments in the test results (tests.xcresult), named kit_<light|dark>_<en|ar>. Demo wording only, from the
/// Android catalogue's English and Arabic.
@MainActor
final class StarKitRenderTests: XCTestCase {
    private var arabic: Bool { (ProcessInfo.processInfo.environment["STAR_EXPECTED_LANGUAGE"] ?? "en") == "ar" }

    private func height<V: View>(_ view: V, size: DynamicTypeSize = .large) throws -> CGFloat {
        let renderer = ImageRenderer(content: view.frame(width: 360).environment(\.dynamicTypeSize, size)
            .environment(\.locale, Locale(identifier: arabic ? "ar" : "en")))
        return try XCTUnwrap(renderer.uiImage, "the view did not draw").size.height
    }

    func testEveryControlIsAtLeastATouchTargetTall() throws {
        let controls: [(String, AnyView)] = [
            ("primary", AnyView(StarPrimaryButton(words: "OK") {})),
            ("secondary", AnyView(StarSecondaryButton(words: "OK") {})),
            ("quiet", AnyView(StarQuietButton(words: "OK") {})),
            ("field", AnyView(StarTextField(fieldName: "Name", entry: .constant("")))),
            ("row", AnyView(StarListRow(title: "Row", onTap: {}))),
        ]
        for (name, view) in controls {
            XCTAssertGreaterThanOrEqual(try height(view), StarTouch.minTarget, name)
        }
    }

    /// A short quiet action ("OK") is still a 44 pt target across, not only tall (the I7b review's L3).
    func testAShortQuietActionIsATouchTargetWide() throws {
        let renderer = ImageRenderer(content: StarQuietButton(words: "OK") {}.fixedSize())
        let size = try XCTUnwrap(renderer.uiImage, "the button did not draw").size
        XCTAssertGreaterThanOrEqual(size.width, StarTouch.minTarget)
        XCTAssertGreaterThanOrEqual(size.height, StarTouch.minTarget)
    }

    /// R2 on #262 (M2): a person's words take their own direction, whatever the screen's: an English title on an
    /// Arabic screen reads left to right, an Arabic one on an English screen right to left, and a bidi control a
    /// sender hid in front cannot turn it.
    func testWordsTakeTheirOwnDirection() {
        XCTAssertEqual(.leftToRight, StarDirection.resolved("Maths homework"))
        XCTAssertEqual(.rightToLeft, StarDirection.resolved("واجب الرياضيات"))
        XCTAssertEqual(.leftToRight, StarDirection.resolved("3 questions"))
        XCTAssertEqual(.rightToLeft, StarDirection.resolved("3 أسئلة"))
        XCTAssertNil(StarDirection.resolved("2026-12-30"))
        let hidden = "\u{202B}\u{200F}Maths homework\u{202C}"
        XCTAssertEqual("Maths homework", StarDirection.plain(hidden))
        XCTAssertEqual(.leftToRight, StarDirection.resolved(StarDirection.plain(hidden)))
        for control in ["\u{200E}", "\u{200F}", "\u{061C}", "\u{202A}", "\u{202E}", "\u{2066}", "\u{2069}"] {
            XCTAssertEqual("ab", StarDirection.plain("a" + control + "b"), control)
        }
        // On a screen in either direction, a row of each title draws.
        for screen in [LayoutDirection.leftToRight, LayoutDirection.rightToLeft] {
            for title in ["Maths homework", "واجب الرياضيات"] {
                let renderer = ImageRenderer(content: StarListRow(title: title).frame(width: 360)
                    .environment(\.layoutDirection, screen))
                XCTAssertNotNil(renderer.uiImage, title)
            }
        }
    }

    /// R2 on #262 (M3): typing in a secure field after Show and Hide keeps the text, because the keeper makes every
    /// edit itself, and switching secure entry keeps it too.
    func testAPasswordKeepsItsTextAfterShowAndHide() {
        var kept = "secret"
        var typing = false
        let keeper = StarSecretKeeper(entry: Binding(get: { kept }, set: { kept = $0 }),
                                      typing: Binding(get: { typing }, set: { typing = $0 }))
        let field = UITextField()
        field.text = kept
        field.isSecureTextEntry = false  // Show
        field.isSecureTextEntry = true  // Hide
        field.text = kept
        XCTAssertEqual("secret", field.text)
        XCTAssertFalse(keeper.textField(field, shouldChangeCharactersIn: NSRange(location: 6, length: 0), replacementString: "1"))
        XCTAssertEqual("secret1", field.text)
        XCTAssertEqual("secret1", kept)
        XCTAssertFalse(keeper.textField(field, shouldChangeCharactersIn: NSRange(location: 6, length: 1), replacementString: ""))
        XCTAssertEqual("secret", kept)
        keeper.textFieldDidBeginEditing(field)
        XCTAssertTrue(typing)
        keeper.textFieldDidEndEditing(field)
        XCTAssertFalse(typing)
    }

    func testTextGrowsWithDynamicType() throws {
        let row = StarListRow(title: "Maths homework", detail: "3 questions", onTap: {})
        XCTAssertGreaterThan(try height(row, size: .accessibility3), try height(row) + 20)
        let button = StarPrimaryButton(words: "Sign in") {}
        XCTAssertGreaterThan(try height(button, size: .accessibility3), try height(button))
    }

    func testDrawTheKitGallery() throws {
        let language = arabic ? "ar" : "en"
        for isDark in [false, true] {
            let gallery = StarKitGallery(arabic: arabic)
                .frame(width: 390)
                .environment(\.layoutDirection, arabic ? .rightToLeft : .leftToRight)
                .environment(\.locale, Locale(identifier: language))
                .environment(\.colorScheme, isDark ? .dark : .light)
            let renderer = ImageRenderer(content: gallery)
            renderer.scale = 2
            let image = try XCTUnwrap(renderer.uiImage, "the gallery did not draw")
            XCTAssertGreaterThan(image.size.height, 600)
            let attachment = XCTAttachment(image: image)
            attachment.name = "kit_\(isDark ? "dark" : "light")_\(language)"
            attachment.lifetime = .keepAlways
            add(attachment)
        }
    }
}

/// Every component once, as a screen would use it: one primary action, the others secondary or quiet.
private struct StarKitGallery: View {
    let arabic: Bool
    @State private var email = ""
    @State private var password = "demo-password"
    @State private var toast = ""
    @Environment(\.colorScheme) private var scheme

    private func pick(_ english: String, _ arabicWords: String) -> String { arabic ? arabicWords : english }

    var body: some View {
        let colours = StarColorSet.of(isDark: scheme == .dark)
        VStack(alignment: .leading, spacing: StarSpace.lg) {
            StarTextField(fieldName: pick("Email or sign-in ID", "البريد الإلكتروني أو معرّف الدخول"), entry: $email,
                          kind: .accountName)
            StarTextField(fieldName: pick("Password", "كلمة المرور"), entry: $password, kind: .existingPassword,
                          showWords: pick("Show", "إظهار"), hideWords: pick("Hide", "إخفاء"))
            StarTextField(fieldName: pick("Your note", "ملاحظتك"), entry: .constant(pick("A private note", "ملاحظة خاصة")),
                          kind: .privateText)
            StarPrimaryButton(words: pick("Sign in", "تسجيل الدخول")) {}
            StarSecondaryButton(words: pick("Try again", "إعادة المحاولة")) {}
            StarQuietButton(words: pick("Cancel", "إلغاء")) {}
            StarListRow(title: pick("Maths homework", "واجب الرياضيات"), detail: pick("3 questions", "3 أسئلة"),
                        eyebrow: pick("New", "جديد"), friendly: true, onTap: {})
            StarListRow(title: pick("Timetable", "الجدول الدراسي"))
            StarNotice(words: pick("Signed", "تم التوقيع"), tone: .success)
            StarNotice(words: pick("The school service is busy. Try again in a minute.",
                                   "خدمة المدرسة مشغولة. حاول مرة أخرى بعد دقيقة."), tone: .warning)
            StarErrorState(words: pick("The school service is busy. Try again in a minute.",
                                       "خدمة المدرسة مشغولة. حاول مرة أخرى بعد دقيقة."),
                           retryWords: pick("Try again", "إعادة المحاولة"), onRetry: {})
            StarEmptyState(title: pick("Nothing to sign right now", "لا يوجد ما يلزم توقيعه الآن"))
            Color.clear.frame(height: 72)
                .modifier(StarToastHost(words: .constant(pick("Sign out?", "تسجيل الخروج؟"))))
                .modifier(StarConfirm(title: pick("Sign out?", "تسجيل الخروج؟"), shown: .constant(false),
                                      cancelWords: pick("Cancel", "إلغاء"), actionWords: pick("Sign out", "تسجيل الخروج"),
                                      removes: true, onAction: {}))
        }
        .padding(StarSpace.lg)
        .background(colours.canvas)
    }
}
