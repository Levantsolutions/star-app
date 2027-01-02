import StarCore
import SwiftUI

/// The recovery codes, shown once (D-357; Android's RecoveryCodesContent, AccountSetup.kt): the body, the codes, the
/// once-only warning, "sign in again" when sign-in starts again after, and "I have kept them", which only moves on and
/// sends nothing. The codes are secrets: plain text, never selectable, with no copy or share, hidden while the screen is
/// captured and then not read by VoiceOver; the cover hides them in the switcher (D-327).
struct StarRecoveryCodesPage: View {
    let parts: CodesParts
    let lead: Words
    let shown: StarLanguage?
    let captured: Bool
    let whenKept: () -> Void
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    /// Explicit, so the onboarding file can build it (memberwise labels are this file's alone, D-341).
    init(showing: CodesParts, lead: Words, shown: StarLanguage?, captured: Bool, whenKept: @escaping () -> Void) {
        self.parts = showing
        self.lead = lead
        self.shown = shown
        self.captured = captured
        self.whenKept = whenKept
    }

    var body: some View {
        let given: CodesParts = parts
        let words: StarLanguage? = shown
        let look: StarLook = StarLook.reading(scheme, region, friendly: false, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        VStack(alignment: .leading, spacing: StarSpace.lg) {
            StarText(words: StarOnboardingView.say(lead, words, region), which: StarTextRole.bodyLarge, paint: colors.ink,
                     look: look)
            if captured {
                // blank while captured, and nothing for VoiceOver (the liaison's ruling)
                Spacer()
                    .frame(height: 32)
                    .accessibilityHidden(true)
            } else {
                VStack(alignment: .leading, spacing: StarSpace.xs) {
                    ForEach(Array(given.codes.enumerated()), id: \.offset) { item in
                        StarText(words: item.element, which: StarTextRole.titleMedium, paint: colors.ink, look: look)
                    }
                }
                .environment(\.layoutDirection, .leftToRight)
            }
            StarNotice(words: StarWords.phrase(StarWordKey.recoveryCodesOnce, shown: words), tone: StarTone.warning)
            if given.signInAgain {
                StarNotice(words: StarWords.phrase(StarWordKey.recoveryCodesSignInAgain, shown: words), tone: StarTone.info)
            }
            StarPrimaryButton(saying: StarWords.phrase(StarWordKey.recoveryCodesKept, shown: words), amber: false) {
                whenKept()
            }
        }
    }
}
