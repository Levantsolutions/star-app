import SwiftUI
import UIKit
import XCTest
@testable import StarApp

/// I7b (D-341): the kit's controls are at least 44 pt tall, its text grows with Dynamic Type, and a gallery of the kit
/// is drawn as the app draws it (StarScreenPicture, D-331) in light and dark. The test plan's English and Arabic runs
/// give the four images, kept as attachments in the test results (tests.xcresult), named kit_<light|dark>_<en|ar>. Demo
/// wording only, from the Android catalogue's English and Arabic.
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
            ("row", AnyView(StarListRow(heading: "Row", onTap: {}))),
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
        // R2 P2: exactly Android's firstStrongDirection, the shared core's own vectors (FormatTest): Arabic-Indic digits
        // are strong right to left, a letter above the first plane that is not right to left is none.
        XCTAssertEqual(.rightToLeft, StarDirection.resolved("  ١٢ مرحبا hello"))
        XCTAssertEqual(.leftToRight, StarDirection.resolved("123 Hello مرحبا"))
        XCTAssertNil(StarDirection.resolved("123 !?"))
        XCTAssertEqual(.leftToRight, StarDirection.resolved("Élève"))
        XCTAssertEqual("abc", StarDirection.plain("a\u{202E}b\u{2066}c"))
        XCTAssertEqual(.rightToLeft, StarDirection.resolved("\u{0663}\u{0664} Maths"))
        XCTAssertEqual(.rightToLeft, StarDirection.resolved("\u{0663}\u{0664}"))
        XCTAssertEqual(.rightToLeft, StarDirection.resolved("\u{1E900}\u{1E901}"))
        XCTAssertEqual(.leftToRight, StarDirection.resolved("\u{10400} Maths"))  // Deseret, above the first plane: no strong letter
        XCTAssertEqual(.leftToRight, StarDirection.resolved("Ωmega"))
        let hidden = "\u{202B}Maths homework\u{202C}"
        XCTAssertEqual("Maths homework", StarDirection.plain(hidden))
        XCTAssertEqual(.leftToRight, StarDirection.resolved(StarDirection.plain(hidden)))
        for control in ["\u{202A}", "\u{202B}", "\u{202C}", "\u{202D}", "\u{202E}", "\u{2066}", "\u{2067}", "\u{2068}", "\u{2069}"] {
            XCTAssertEqual("ab", StarDirection.plain("a" + control + "b"), control)
        }
        for mark in ["\u{200E}", "\u{200F}", "\u{061C}"] {
            XCTAssertEqual("a" + mark + "b", StarDirection.plain("a" + mark + "b"), "a mark stays, as on Android")
        }
        // On a screen in either direction, a row of each title draws.
        for screen in [LayoutDirection.leftToRight, LayoutDirection.rightToLeft] {
            for title in ["Maths homework", "واجب الرياضيات"] {
                let renderer = ImageRenderer(content: StarListRow(heading: title).frame(width: 360)
                    .environment(\.layoutDirection, screen))
                XCTAssertNotNil(renderer.uiImage, title)
            }
        }
    }

    /// R2 on #262 (N1): the private field offers Paste and Select All only; Copy, Cut and Share are refused.
    func testThePrivateFieldNeverLetsItsTextOut() {
        let field = StarPrivateField()
        field.text = "a private note"
        XCTAssertTrue(field.canPerformAction(#selector(UIResponderStandardEditActions.paste(_:)), withSender: nil))
        XCTAssertTrue(field.canPerformAction(#selector(UIResponderStandardEditActions.selectAll(_:)), withSender: nil))
        for refused in [#selector(UIResponderStandardEditActions.copy(_:)), #selector(UIResponderStandardEditActions.cut(_:)),
                        Selector(("_share:")), Selector(("_define:")), Selector(("_translate:")), Selector(("_lookup:"))] {
            XCTAssertFalse(field.canPerformAction(refused, withSender: nil), "\(refused)")
        }
    }

    /// R2 on #262 (N2): in a real window, a hidden password keeps its text when the field is focused again and typed
    /// in, after Show and Hide; the keeper is the field's delegate, as in the app.
    func testAHiddenPasswordTypedInAgainKeepsItsText() throws {
        var kept = "secret"
        var typing = false
        let keeper = StarSecretKeeper(entry: Binding(get: { kept }, set: { kept = $0 }),
                                      typing: Binding(get: { typing }, set: { typing = $0 }))
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.first as? UIWindowScene)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = UIViewController()
        window.makeKeyAndVisible()
        let field = StarPrivateField(frame: CGRect(x: 0, y: 0, width: 200, height: 44))
        field.delegate = keeper
        field.isSecureTextEntry = true
        field.text = kept
        window.rootViewController?.view.addSubview(field)
        XCTAssertTrue(field.becomeFirstResponder())
        XCTAssertTrue(typing)  // R2 P5: the field says where the typing is
        field.isSecureTextEntry = false  // Show
        field.isSecureTextEntry = true  // Hide
        field.resignFirstResponder()
        XCTAssertFalse(typing)
        XCTAssertTrue(field.becomeFirstResponder())
        XCTAssertTrue(typing)
        // R2's Q2: the restore leaves no undo step; a field with no undo manager fails here rather than passing.
        let undo = try XCTUnwrap(field.undoManager)
        XCTAssertFalse(undo.canUndo)
        // Where the typing goes, just before it (R2's probe): the caret at the end of the kept text.
        let picked = try XCTUnwrap(field.selectedTextRange)
        XCTAssertEqual(6, field.offset(from: field.beginningOfDocument, to: picked.start))
        XCTAssertEqual(6, field.offset(from: field.beginningOfDocument, to: picked.end))
        field.insertText("1")
        XCTAssertEqual("secret1", field.text)
        XCTAssertEqual("secret1", kept)
        field.resignFirstResponder()
        window.isHidden = true
    }

    /// R2 P1 and P4: the field a StarTextField shows for private text is a StarPrivateField, with no text drag and,
    /// from iOS 18, no Writing Tools, so its text has no way out.
    func testTheFieldShownForPrivateTextIsThePrivateOne() throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.first as? UIWindowScene)
        let window = UIWindow(windowScene: scene)
        for kind in [StarFieldKind.privateText, StarFieldKind.existingPassword] {
            let host = UIHostingController(rootView: StarTextField(fieldName: "Note", entry: .constant("a note"), kind: kind))
            window.rootViewController = host
            window.makeKeyAndVisible()
            host.view.layoutIfNeeded()
            var found: [UITextField] = []
            var queue: [UIView] = [host.view]
            while let next = queue.popLast() {
                if let field = next as? UITextField {
                    found.append(field)
                }
                queue += next.subviews
            }
            XCTAssertEqual(1, found.count, "\(kind)")
            let field = try XCTUnwrap(found.first)
            XCTAssertTrue(field is StarPrivateField, "\(kind)")
            // R2's Q1: an iPhone has no text drag (nil), so this can only fail on an iPad; on an iPhone the Python test,
            // which pins the line in makeUIView, is the guard.
            if UIDevice.current.userInterfaceIdiom == .pad {
                XCTAssertEqual(false, field.textDragInteraction?.isEnabled)
            }
            if #available(iOS 18, *) {
                XCTAssertEqual(UIWritingToolsBehavior.none, field.writingToolsBehavior)
            }
        }
        window.isHidden = true
    }

    /// R2 on #262 (N3): private text, and a shown password, are edited by UIKit itself (caret, undo, dictation),
    /// and the binding follows.
    func testPrivateTextIsEditedByUIKit() {
        var kept = ""
        var typing = false
        let keeper = StarSecretKeeper(entry: Binding(get: { kept }, set: { kept = $0 }),
                                      typing: Binding(get: { typing }, set: { typing = $0 }))
        let field = StarPrivateField()
        field.isSecureTextEntry = false
        XCTAssertTrue(keeper.textField(field, shouldChangeCharactersIn: NSRange(location: 0, length: 0), replacementString: "n"))
        field.text = "note"
        keeper.textFieldDidChangeSelection(field)
        XCTAssertEqual("note", kept)
    }

    /// I7c (D-342, R2 on #262): a face's own line height is read once and kept; the same face and size give the same
    /// height, and the face's is a real one (the fonts are registered on first use).
    func testAFacesLineHeightIsReadOnceAndKept() {
        let first = StarFonts.naturalLine(StarFonts.familyName, points: 16)
        XCTAssertGreaterThan(first, 16)
        XCTAssertEqual(first, StarFonts.naturalLine(StarFonts.familyName, points: 16))
        XCTAssertNotEqual(first, StarFonts.naturalLine(StarFonts.familyName, points: 24))
    }

    func testTextGrowsWithDynamicType() throws {
        let row = StarListRow(heading: "Maths homework", note: "3 questions", onTap: {})
        XCTAssertGreaterThan(try height(row, size: .accessibility3), try height(row) + 20)
        let button = StarPrimaryButton(words: "Sign in") {}
        XCTAssertGreaterThan(try height(button, size: .accessibility3), try height(button))
    }

    /// #262 review L5: the empty state's picture keeps its light colours in dark too (like Android's drawings): the
    /// tick's round is the light emerald and the tray the light surface in both themes, and outside the soft round
    /// the picture leaves the screen's own colour.
    func testThePictureKeepsItsLightColoursInBothThemes() throws {
        for isDark in [false, true] {
            let renderer = ImageRenderer(content: StarNothingWaitingPicture(across: 100)
                .environment(\.colorScheme, isDark ? .dark : .light))
            renderer.scale = 1
            let image = try XCTUnwrap(renderer.cgImage, "the picture did not draw")
            XCTAssertEqual(100, image.width)
            XCTAssertEqual(100, image.height)
            let pixels = try rgba(image)
            func at(_ x: Int, _ y: Int) -> [UInt8] { Array(pixels[(y * 100 + x) * 4 ..< (y * 100 + x) * 4 + 4]) }
            let theme = isDark ? "dark" : "light"
            func near(_ want: [UInt8], _ got: [UInt8]) -> Bool { zip(want, got).allSatisfy { abs(Int($0) - Int($1)) <= 2 } }
            XCTAssertTrue(near([0x06, 0x5F, 0x46, 0xFF], at(50, 33)), "the tick's round, \(theme): \(at(50, 33))")
            XCTAssertTrue(near([0xFF, 0xFF, 0xFF, 0xFF], at(50, 76)), "the tray, \(theme): \(at(50, 76))")
            // The review's M1: a tag colour too, the pair Android's LightTag swaps back in dark.
            XCTAssertTrue(near([0xD1, 0xFA, 0xE5, 0xFF], at(50, 20)), "the soft round, \(theme): \(at(50, 20))")
            XCTAssertEqual(0, at(1, 1)[3], "outside the picture, \(theme)")
        }
    }

    /// The image's pixels as 8-bit RGBA, unpremultiplied where opaque, in sRGB.
    private func rgba(_ image: CGImage) throws -> [UInt8] {
        var bytes = [UInt8](repeating: 0, count: image.width * image.height * 4)
        let space = try XCTUnwrap(CGColorSpace(name: CGColorSpace.sRGB))
        let drawn = bytes.withUnsafeMutableBytes { raw -> Bool in
            guard let context = CGContext(data: raw.baseAddress, width: image.width, height: image.height,
                                          bitsPerComponent: 8, bytesPerRow: image.width * 4, space: space,
                                          bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { return false }
            context.draw(image, in: CGRect(x: 0, y: 0, width: image.width, height: image.height))
            return true
        }
        XCTAssertTrue(drawn, "no bitmap to read the picture into")
        return bytes
    }

    func testDrawTheKitGallery() throws {
        let language = arabic ? "ar" : "en"
        for isDark in [false, true] {
            let gallery = StarKitGallery(arabic: arabic)
                .frame(width: 390)
                .environment(\.layoutDirection, arabic ? .rightToLeft : .leftToRight)
                .environment(\.locale, Locale(identifier: language))
                .environment(\.colorScheme, isDark ? .dark : .light)
            // D-331: the evidence image drawn as the app draws it (StarScreenPicture)
            let image = try StarScreenPicture.draw(gallery, width: 390, isDark: isDark)
            XCTAssertGreaterThan(image.size.height, 600)
            // R2's L2 on #279: the fitted height drew all the way down (the bottom fifth holds more than one colour)
            XCTAssertTrue(try StarScreenPicture.drewSomething(image, top: 0.8, bottom: 1), "the gallery's bottom drew nothing")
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
            StarListRow(heading: pick("Maths homework", "واجب الرياضيات"), note: pick("3 questions", "3 أسئلة"),
                        above: pick("New", "جديد"), friendly: true, onTap: {})
            StarListRow(heading: pick("Timetable", "الجدول الدراسي"))
            StarNotice(words: pick("Signed", "تم التوقيع"), tone: .success)
            StarNotice(words: pick("The school service is busy. Try again in a minute.",
                                   "خدمة المدرسة مشغولة. حاول مرة أخرى بعد دقيقة."), tone: .warning)
            StarErrorState(saying: pick("The school service is busy. Try again in a minute.",
                                        "خدمة المدرسة مشغولة. حاول مرة أخرى بعد دقيقة."),
                           retryLabel: pick("Try again", "إعادة المحاولة"), onRetry: {})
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
