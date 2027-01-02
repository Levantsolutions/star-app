import StarCore
import SwiftUI

/// Turning on two-step sign-in (D-357; Android's SetUpTwoStepContent, AccountSetup.kt): the body, then "Show the set-up
/// key", or the key in groups of four, its hint, the code from the authenticator app and "Show a new key". The key is a
/// secret: plain text, never selectable, with no copy, share or QR code (D-073), hidden while the screen is captured and
/// then not read by VoiceOver; the cover hides it in the switcher (D-327). The code is held in this view's memory alone,
/// and Turn on is ready with six to eight digits, as Android's field takes.
struct StarSetUpTwoStepPage: View {
    let parts: SetupParts
    let lead: Words
    let shown: StarLanguage?
    let captured: Bool
    let whenKey: () -> Void
    let whenSent: (String) -> Void
    @State private var code = ""
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    /// Explicit, so the onboarding file can build it (memberwise labels are this file's alone, D-341).
    init(showing: SetupParts, lead: Words, shown: StarLanguage?, captured: Bool, whenKey: @escaping () -> Void,
         whenSent: @escaping (String) -> Void) {
        self.parts = showing
        self.lead = lead
        self.shown = shown
        self.captured = captured
        self.whenKey = whenKey
        self.whenSent = whenSent
    }

    var body: some View {
        let given: SetupParts = parts
        let words: StarLanguage? = shown
        let look: StarLook = StarLook.reading(scheme, region, friendly: false, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let digits: String = code
        let keyed: Bool = given.groupedKey != nil
        VStack(alignment: .leading, spacing: StarSpace.lg) {
            StarText(words: StarOnboardingView.say(lead, words, region), which: StarTextRole.bodyLarge, paint: colors.ink,
                     look: look)
            if let key = given.groupedKey {
                StarText(words: StarWords.phrase(StarWordKey.setupTwoStepKeyLabel, shown: words), which: StarTextRole.titleMedium,
                         paint: colors.ink, look: look)
                if captured {
                    // blank while captured, and nothing for VoiceOver (the liaison's ruling)
                    Spacer()
                        .frame(height: 32)
                        .accessibilityHidden(true)
                } else {
                    StarText(words: key, which: StarTextRole.headlineSmall, paint: colors.ink, look: look)
                        .environment(\.layoutDirection, .leftToRight)
                }
                StarText(words: StarWords.phrase(StarWordKey.setupTwoStepKeyHint, shown: words), which: StarTextRole.bodyMedium,
                         paint: colors.ink, look: look)
                StarTextField(labelled: StarWords.phrase(StarWordKey.twoStepCodeLabel, shown: words), holding: $code,
                              kind: StarFieldKind.signInCode)
                if let miss = given.wrongCode {
                    StarNotice(words: StarOnboardingView.say(miss, words, region), tone: StarTone.error)
                }
            }
            if let trouble = given.problem {
                StarNotice(words: StarOnboardingView.say(trouble, words, region), tone: StarTone.error)
            }
            StarPrimaryButton(saying: StarWords.phrase(keyed ? StarWordKey.setupTwoStepTurnOn : StarWordKey.setupTwoStepShowKey,
                                                       shown: words), amber: false,
                              ready: !given.busy && (!keyed || OnboardingFrameKt.setupCodeReady(typed: digits))) {
                if keyed {
                    whenSent(OnboardingFrameKt.typedUpTo(typed: digits, most: 8))
                } else {
                    whenKey()
                }
            }
            if keyed {
                // a new key replaces the one in the authenticator, so a tap while a request runs is ignored (Android's)
                StarQuietButton(saying: StarWords.phrase(StarWordKey.setupTwoStepNewKey, shown: words)) {
                    if !given.busy {
                        whenKey()
                    }
                }
            }
        }
    }
}
