import StarCore
import SwiftUI

/// The onboarding pages that send nothing (I8b2a, D-354; Android's Onboarding.kt): Welcome, the two-step challenge
/// that ended, the six refusals and Update required, each drawn from the shared core's OnboardingFrame. Each action
/// only changes the screen. Sign in and the pages that send come with I8b2b, after the sign-in switch (I8b1a); the
/// privacy, website and store links come later, each with its own ruling (the liaison's, D-354).
struct StarOnboardingView: View {
    let shownPage: OnboardingFrame
    /// The language shown: the one chosen under More > Language, or nil for the app's own (D-351).
    let shown: StarLanguage?
    let onDemo: () -> Void
    let onBackToSignIn: () -> Void
    let onBackToWelcome: () -> Void
    /// D-356: Welcome's Sign in (only while requests may be sent), Sign in's submit and the two-step code's.
    let onSignIn: () -> Void
    let onSubmitSignIn: (String, String) -> Void
    let onSubmitCode: (String) -> Void
    /// D-357: set-up's key (shown or replaced) and its confirming code, the codes kept, and the new password.
    let onShowKey: () -> Void
    let onTurnOn: (String) -> Void
    let onCodesKept: () -> Void
    let onSubmitPassword: (String) -> Void
    /// Whether the screen is captured, given by a test; nil in the app, which reads it from StarCaptureWatch.
    let givenCapture: Bool?
    /// The watch's last reading; nil until its first, which counts as captured, so a key or codes wait for it (R2's L1).
    @State private var watchedCapture: Bool? = nil
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    /// Explicit, so the shell's file and the tests can build it (memberwise labels are this file's alone, D-341).
    init(showing: OnboardingFrame, shown: StarLanguage?, onDemo: @escaping () -> Void,
         onBackToSignIn: @escaping () -> Void, onBackToWelcome: @escaping () -> Void, onSignIn: @escaping () -> Void,
         onSubmitSignIn: @escaping (String, String) -> Void, onSubmitCode: @escaping (String) -> Void,
         onShowKey: @escaping () -> Void, onTurnOn: @escaping (String) -> Void, onCodesKept: @escaping () -> Void,
         onSubmitPassword: @escaping (String) -> Void, givenCapture: Bool? = nil) {
        self.shownPage = showing
        self.shown = shown
        self.onDemo = onDemo
        self.onBackToSignIn = onBackToSignIn
        self.onBackToWelcome = onBackToWelcome
        self.onSignIn = onSignIn
        self.onSubmitSignIn = onSubmitSignIn
        self.onSubmitCode = onSubmitCode
        self.onShowKey = onShowKey
        self.onTurnOn = onTurnOn
        self.onCodesKept = onCodesKept
        self.onSubmitPassword = onSubmitPassword
        self.givenCapture = givenCapture
    }

    var body: some View {
        let onboard: OnboardingFrame = shownPage
        let words: StarLanguage? = shown
        let look: StarLook = StarLook.reading(scheme, region, friendly: false, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let isWelcome: Bool = onboard.page == OnboardingPage.welcome
        let ended: Bool = onboard.page == OnboardingPage.challengeEnded
        let captured: Bool = givenCapture ?? watchedCapture ?? true
        let ownPage: Bool = onboard.signInParts != nil || onboard.twoStepParts != nil || onboard.setupParts != nil
            || onboard.codesParts != nil || onboard.passwordParts != nil
        VStack(alignment: .leading, spacing: StarSpace.lg) {
            if let signing = onboard.signInParts {
                // D-355: Sign in, its own page inside the same form (Back to Welcome, the title)
                StarSignInPage(showing: signing, shown: words, onSubmit: onSubmitSignIn)
            }
            if let coding = onboard.twoStepParts {
                // D-356: the two-step page, its own page inside the same form (Back starts again at Sign in)
                StarTwoStepPage(showing: coding, lead: onboard.pageBody, shown: words, onSubmit: onSubmitCode)
            }
            if let keying = onboard.setupParts {
                // D-357: set-up, its key hidden while the screen is captured
                StarSetUpTwoStepPage(showing: keying, lead: onboard.pageBody, shown: words, captured: captured,
                                     whenKey: onShowKey, whenSent: onTurnOn)
            }
            if let kept = onboard.codesParts {
                // D-357: the recovery codes, hidden while the screen is captured
                StarRecoveryCodesPage(showing: kept, lead: onboard.pageBody, shown: words, captured: captured,
                                      whenKept: onCodesKept)
            }
            if let changing = onboard.passwordParts {
                // D-357: a new password for a temporary one
                StarNewPasswordPage(showing: changing, lead: onboard.pageBody, shown: words, whenSent: onSubmitPassword)
            }
            if isWelcome {
                StarBrandLockup()
                StarWelcomePicture(180)
                    .frame(maxWidth: .infinity)
            }
            if ended {
                StarNotice(words: StarOnboardingView.say(onboard.pageBody, words, region), tone: StarTone.warning)
                StarPrimaryButton(saying: StarWords.phrase(StarWordKey.startAgainWords, shown: words), amber: false) {
                    onBackToSignIn()
                }
            } else if !ownPage {
                StarText(words: StarOnboardingView.say(onboard.pageBody, words, region), which: StarTextRole.bodyLarge,
                         paint: colors.ink, look: look)
                if onboard.backToSignIn {
                    StarSecondaryButton(saying: StarWords.phrase(StarWordKey.startAgainWords, shown: words)) {
                        onBackToSignIn()
                    }
                }
            }
            if onboard.offersSignIn {
                StarWelcomeSignIn(shown: words, onSignIn: onSignIn)
            }
            if onboard.offersDemo {
                StarSecondaryButton(saying: StarWords.phrase(StarWordKey.welcomeExploreDemo, shown: words)) {
                    onDemo()
                }
            }
            if let versionWords = onboard.version {
                StarText(words: StarOnboardingView.say(versionWords, words, region), which: StarTextRole.bodySmall,
                         paint: colors.textMuted, look: look)
            }
        }
        .modifier(StarFormScreen(titled: StarOnboardingView.say(onboard.pageTitle, words, region),
                                 backSaying: StarWords.phrase(StarWordKey.cdBack, shown: words),
                                 whenBack: onboard.backToWelcome ? onBackToWelcome
                                     : (onboard.backStartsAgain ? onBackToSignIn : nil)))
        // D-357: the capture watch, behind the two pages that show a key or codes
        .background(StarCaptureWatch { now in
            watchedCapture = now
        })
    }

    /// A frame's words in the shown language, through the one catalogue reader.
    static func say(_ given: Words, _ words: StarLanguage?, _ place: Locale) -> String {
        StarWords.resolve(given, shown: words, place: place)
    }
}

