import StarCore
import SwiftUI

/// The two-step page (I8b2b's wiring, D-356; Android's TwoStepContent, Onboarding.kt): the code from the authenticator
/// app, or a recovery code instead, each in the one-time-code field; the wrong code with the attempts left and a
/// problem's kind below it; and Continue. The code is held in this view's memory alone, never kept or restored (D-139);
/// Continue is ready only within Android's 64 characters (D-356).
struct StarTwoStepPage: View {
    let parts: TwoStepParts
    let lead: Words
    let shown: StarLanguage?
    let whenSent: (String) -> Void
    @State private var code = ""
    @State private var recovery = false
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    /// Explicit, so the onboarding file can build it (memberwise labels are this file's alone, D-341).
    init(showing: TwoStepParts, lead: Words, shown: StarLanguage?, onSubmit: @escaping (String) -> Void) {
        self.parts = showing
        self.lead = lead
        self.shown = shown
        self.whenSent = onSubmit
    }

    var body: some View {
        let given: TwoStepParts = parts
        let words: StarLanguage? = shown
        let look: StarLook = StarLook.reading(scheme, region, friendly: false, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let digits: String = code
        VStack(alignment: .leading, spacing: StarSpace.lg) {
            if !recovery {
                StarText(words: StarOnboardingView.say(lead, words, region), which: StarTextRole.bodyLarge,
                         paint: colors.ink, look: look)
            }
            StarTextField(labelled: StarWords.phrase(recovery ? StarWordKey.twoStepRecoveryLabel : StarWordKey.twoStepCodeLabel,
                                                     shown: words),
                          holding: $code, kind: StarFieldKind.signInCode)
            if let miss = given.wrongCode {
                StarNotice(words: StarOnboardingView.say(miss, words, region), tone: StarTone.error)
            }
            if let trouble = given.problem {
                StarNotice(words: StarOnboardingView.say(trouble, words, region), tone: StarTone.error)
            }
            StarPrimaryButton(saying: StarWords.phrase(StarWordKey.twoStepVerify, shown: words), amber: false,
                              ready: !given.busy && !digits.trimmingCharacters(in: .whitespaces).isEmpty
                                  && OnboardingFrameKt.withinCap(typed: digits, most: 64)) {
                whenSent(OnboardingFrameKt.typedUpTo(typed: digits, most: 64))
            }
            StarQuietButton(saying: StarWords.phrase(recovery ? StarWordKey.twoStepUseAuthenticator : StarWordKey.twoStepUseRecovery,
                                                     shown: words)) {
                recovery.toggle()
                code = ""
            }
        }
    }
}
