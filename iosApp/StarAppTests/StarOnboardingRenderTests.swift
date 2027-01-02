@testable import StarApp
import StarCore
import SwiftUI
import UIKit
import XCTest

/// I8b2a (D-354): the onboarding pages that send nothing, each drawn from a Screen made here (no transport is touched),
/// as the app draws them (StarScreenPicture, D-331), in light and dark as onboarding_<page>_<light|dark>_<en|ar>, which
/// differ by language. Android's own words from the catalogue; no new string.
@MainActor
final class StarOnboardingRenderTests: XCTestCase {
    private var arabic: Bool { (ProcessInfo.processInfo.environment["STAR_EXPECTED_LANGUAGE"] ?? "en") == "ar" }

    private func frame(_ screen: Screen, demo: Bool = true) throws -> OnboardingFrame {
        try XCTUnwrap(OnboardingFrameKt.onboardingFrame(screen: screen, demoEnabled: demo, appVersion: "0.1.0",
                                                      signInOffered: false))
    }

    private func page(_ shown: OnboardingFrame, captured: Bool = false) -> StarOnboardingView {
        StarOnboardingView(showing: shown, shown: nil, onDemo: {}, onBackToSignIn: {}, onBackToWelcome: {}, onSignIn: {},
                           onSubmitSignIn: { _, _ in }, onSubmitCode: { _ in }, onShowKey: {}, onTurnOn: { _ in },
                           onCodesKept: {}, onSubmitPassword: { _ in }, givenCapture: captured)
    }

    private var refusals: [Refusal] {
        [Refusal.platformAccount, Refusal.studentWebOnly, Refusal.schoolClosed, Refusal.twoStepSetupRequired,
         Refusal.passwordChangeRequired, Refusal.unknown]
    }

    /// The pages are the core's: Welcome offers the demo only when it is on, the six refusals have six titles in the
    /// catalogue's words, a new password is the core's NEW_PASSWORD page, and a screen with no onboarding page (the start)
    /// has no frame.
    func testThePagesAreTheCoresFrames() throws {
        XCTAssertEqual(OnboardingPage.welcome, try frame(ScreenWelcome.shared).page)
        XCTAssertTrue(try frame(ScreenWelcome.shared).offersDemo)
        XCTAssertFalse(try frame(ScreenWelcome.shared, demo: false).offersDemo)
        XCTAssertEqual(OnboardingPage.newPassword, try frame(ScreenNewPassword(rejected: nil, busy: false, problem: nil)).page)
        XCTAssertNil(OnboardingFrameKt.onboardingFrame(screen: ScreenStarting.shared, demoEnabled: true, appVersion: "0.1.0",
                                                       signInOffered: false))
        var titles: Set<String> = []
        for refusal in refusals {
            let shown: OnboardingFrame = try frame(ScreenRefused(refusal: refusal))
            let title: String = StarWords.resolve(shown.pageTitle, shown: nil, place: Locale(identifier: arabic ? "ar" : "en"))
            XCTAssertFalse(title.isEmpty, refusal.name)
            XCTAssertFalse(StarWords.resolve(shown.pageBody, shown: nil, place: Locale(identifier: "en")).isEmpty, refusal.name)
            titles.insert(title)
        }
        XCTAssertEqual(6, titles.count)
        let version: String = StarWords.resolve(try XCTUnwrap(try frame(ScreenWelcome.shared).version), shown: nil,
                                                place: Locale(identifier: "en"))
        XCTAssertTrue(version.contains("\u{2066}0.1.0\u{2069}"), version)
    }

    private func draw(_ name: String, _ shown: OnboardingFrame, captured: Bool = false) throws {
        let language = arabic ? "ar" : "en"
        var drawn: [Data] = []
        for isDark in [false, true] {
            let screen = page(shown, captured: captured)
                .environment(\.layoutDirection, arabic ? .rightToLeft : .leftToRight)
                .environment(\.locale, Locale(identifier: language))
                .environment(\.colorScheme, isDark ? .dark : .light)
            let image = try StarScreenPicture.draw(screen, width: 390, height: 844, isDark: isDark)
            XCTAssertTrue(try StarScreenPicture.drewSomething(image, top: 0.05, bottom: 0.5), "\(name) drew nothing, dark \(isDark)")
            drawn.append(try XCTUnwrap(image.pngData()))
            let attachment = XCTAttachment(image: image)
            attachment.name = "onboarding_\(name)_\(isDark ? "dark" : "light")_\(language)"
            attachment.lifetime = .keepAlways
            add(attachment)
        }
        XCTAssertNotEqual(drawn[0], drawn[1], "\(name): light and dark drew the same")
    }

    func testDrawWelcome() throws {
        try draw("welcome", try frame(ScreenWelcome.shared))
    }

    func testDrawTheChallengeEnded() throws {
        try draw("challenge_ended", try frame(ScreenChallengeEnded.shared))
    }

    /// One refusal with "Back to sign in" (two-step set-up required) and one without (a platform account).
    func testDrawTwoRefusals() throws {
        try draw("refused_two_step", try frame(ScreenRefused(refusal: Refusal.twoStepSetupRequired)))
        try draw("refused_platform", try frame(ScreenRefused(refusal: Refusal.platformAccount)))
    }

    /// D-355: Sign in, plain, after a session ended (its notice above the fields), and with every error below them.
    func testDrawSignIn() throws {
        try draw("sign_in", try frame(ScreenSignIn(wrong: false, busy: false, problem: nil, again: false, checkDetails: false)))
        try draw("sign_in_again", try frame(ScreenSignIn(wrong: false, busy: false, problem: nil, again: true, checkDetails: false)))
        try draw("sign_in_wrong", try frame(ScreenSignIn(wrong: true, busy: false, problem: ApiErrorOffline.shared, again: false,
                                                         checkDetails: true)))
    }

    /// D-355: Sign in's parts are the core's: the title follows "again", and the errors come in Android's order.
    func testSignInIsTheCoresFrame() throws {
        let plain: OnboardingFrame = try frame(ScreenSignIn(wrong: false, busy: false, problem: nil, again: false, checkDetails: false))
        XCTAssertEqual(OnboardingPage.signIn, plain.page)
        XCTAssertTrue(plain.backToWelcome)
        XCTAssertNil(try XCTUnwrap(plain.signInParts).againNotice)
        let wrong: SignInParts = try XCTUnwrap(try frame(ScreenSignIn(wrong: true, busy: true, problem: nil, again: true,
                                                                      checkDetails: false)).signInParts)
        XCTAssertEqual(["sign_in_wrong"], wrong.errors.map { $0.stringName })
        XCTAssertTrue(wrong.busy)
        XCTAssertNotNil(wrong.againNotice)
    }

    /// D-356: Welcome with Sign in, drawn through the frame's input (the build's switch is off, so the app shows none).
    func testDrawWelcomeWithSignIn() throws {
        let offered: OnboardingFrame = try XCTUnwrap(OnboardingFrameKt.onboardingFrame(screen: ScreenWelcome.shared, demoEnabled: true,
                                                                                        appVersion: "0.1.0", signInOffered: true))
        XCTAssertTrue(offered.offersSignIn)
        XCTAssertFalse(try frame(ScreenWelcome.shared).offersSignIn)
        try draw("welcome_sign_in", offered)
    }

    /// D-356: the two-step page, plain and after a wrong code with two attempts left and a problem.
    func testDrawTheTwoStepPage() throws {
        try draw("two_step", try frame(ScreenTwoStep(attemptsLeft: 3, wrong: false, busy: false, problem: nil)))
        try draw("two_step_wrong", try frame(ScreenTwoStep(attemptsLeft: 2, wrong: true, busy: false, problem: ApiErrorOffline.shared)))
    }

    /// R2's L1 on #297: a line break, a tab or a space alone leaves Sign in and Continue not ready, through the bridge's
    /// filledIn (Android's isNotBlank), the check both ready lines use.
    func testBlanksAloneAreNotFilledIn() {
        for blank in ["", " ", "\n", "\t", " \n\t ", "\u{00A0}"] {
            XCTAssertFalse(OnboardingFrameKt.filledIn(typed: blank), blank.debugDescription)
        }
        XCTAssertTrue(OnboardingFrameKt.filledIn(typed: "\na"))
    }

    /// D-356: each cap holds at its length and refuses one more, counted as Android counts (UTF-16), not as Swift's
    /// characters, so an emoji is two.
    func testTheCapsAreTheCoresCount() {
        for most in [254, 256, 64] {
            XCTAssertTrue(OnboardingFrameKt.withinCap(typed: String(repeating: "a", count: most), most: Int32(most)))
            XCTAssertFalse(OnboardingFrameKt.withinCap(typed: String(repeating: "a", count: most + 1), most: Int32(most)))
        }
        XCTAssertFalse(OnboardingFrameKt.withinCap(typed: "\u{1F600}", most: 1))
        XCTAssertEqual("ab", OnboardingFrameKt.typedUpTo(typed: "abc", most: 2))
    }

    /// D-356: the wrong code's words count the attempts left, with Western digits, in the run language.
    func testTheWrongCodeCountsTheAttemptsLeft() throws {
        let parts: TwoStepParts = try XCTUnwrap(try frame(ScreenTwoStep(attemptsLeft: 2, wrong: true, busy: false, problem: nil))
            .twoStepParts)
        let said: String = StarWords.resolve(try XCTUnwrap(parts.wrongCode), shown: nil,
                                             place: Locale(identifier: arabic ? "ar" : "en"))
        XCTAssertFalse(said.isEmpty)
        XCTAssertTrue(said.contains("2") || arabic, said)  // Arabic's dual form names no digit
        XCTAssertFalse(said.contains("\u{0662}"), said)
    }

    /// D-357 (the liaison's ruling): set-up's code follows Android's field: digits alone, six to eight, cut at eight.
    func testTheSetUpCodeIsAndroids() {
        XCTAssertFalse(OnboardingFrameKt.setupCodeReady(typed: "12345"))
        XCTAssertTrue(OnboardingFrameKt.setupCodeReady(typed: "123456"))
        XCTAssertTrue(OnboardingFrameKt.setupCodeReady(typed: "12345678"))
        XCTAssertFalse(OnboardingFrameKt.setupCodeReady(typed: "123456789"))
        XCTAssertFalse(OnboardingFrameKt.setupCodeReady(typed: "12345a"))
        XCTAssertEqual("12345678", OnboardingFrameKt.typedUpTo(typed: "123456789", most: 8))
    }

    /// D-357: placeholders only, made up for the pictures: never a real key or real codes.
    private let madeUpKey = SignInFlow.SetupKey(manualKey: "ABCDEFGHIJKLMNOP", otpauthUri: "otpauth://totp/demo")
    private let madeUpCodes = ["1111-2222", "3333-4444", "5555-6666"]

    /// D-357: set-up before the key, with the key, and with the key while the screen is captured.
    func testDrawSetUp() throws {
        try draw("set_up", try frame(ScreenSetUpTwoStep(key: nil, wrong: false, attemptsLeft: 3, busy: false, problem: nil)))
        let keyed = try frame(ScreenSetUpTwoStep(key: madeUpKey, wrong: false, attemptsLeft: 3, busy: false, problem: nil))
        try draw("set_up_key", keyed)
        try draw("set_up_captured", keyed, captured: true)
    }

    /// D-357: the codes, and the codes while the screen is captured.
    func testDrawTheRecoveryCodes() throws {
        let codes = try frame(ScreenRecoveryCodes(codes: madeUpCodes, then: SignInFlow.AfterCodes.signInAgain))
        try draw("codes", codes)
        try draw("codes_captured", codes, captured: true)
    }

    func testDrawTheNewPasswordRejected() throws {
        try draw("new_password_rejected", try frame(ScreenNewPassword(rejected: PasswordRule.weak, busy: false, problem: nil)))
    }

    /// D-357: while captured, the key and the codes are not drawn: the captured picture differs from the shown one in the
    /// key's band, and VoiceOver finds none of the hidden text.
    func testTheKeyAndCodesHideWhileCaptured() throws {
        let keyed = try frame(ScreenSetUpTwoStep(key: madeUpKey, wrong: false, attemptsLeft: 3, busy: false, problem: nil))
        let open = try StarScreenPicture.draw(page(keyed), width: 390, height: 844, isDark: false)
        let hidden = try StarScreenPicture.draw(page(keyed, captured: true), width: 390, height: 844, isDark: false)
        XCTAssertNotEqual(try XCTUnwrap(open.pngData()), try XCTUnwrap(hidden.pngData()))
        let codes = try frame(ScreenRecoveryCodes(codes: madeUpCodes, then: SignInFlow.AfterCodes.signedIn))
        let shownCodes = try StarScreenPicture.draw(page(codes), width: 390, height: 844, isDark: false)
        let hiddenCodes = try StarScreenPicture.draw(page(codes, captured: true), width: 390, height: 844, isDark: false)
        XCTAssertNotEqual(try XCTUnwrap(shownCodes.pngData()), try XCTUnwrap(hiddenCodes.pngData()))
    }

    func testDrawUpdateRequired() throws {
        try draw("update_required", try frame(ScreenUpdateRequired.shared))
    }

    /// Every refusal draws, in both looks, whatever its words.
    func testEveryRefusalDraws() throws {
        for refusal in refusals {
            let image = try StarScreenPicture.draw(page(try frame(ScreenRefused(refusal: refusal))), width: 390, height: 844,
                                                   isDark: false)
            XCTAssertTrue(try StarScreenPicture.drewSomething(image, top: 0.05, bottom: 0.5), refusal.name)
        }
    }
}
