import StarCore
import SwiftUI

/// A new password for a temporary one (D-357; Android's NewPasswordContent, AccountSetup.kt): the body, the new password
/// with Show and Hide (the new-password content type, so a password manager offers to save it), the rules, the rule it
/// broke and a problem's kind, and "Save and continue", ready within Android's 256 characters. The password is held in
/// this view's memory alone, never kept or restored (D-139).
struct StarNewPasswordPage: View {
    let parts: PasswordParts
    let lead: Words
    let shown: StarLanguage?
    let whenSent: (String) -> Void
    @State private var secret = ""
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    /// Explicit, so the onboarding file can build it (memberwise labels are this file's alone, D-341).
    init(showing: PasswordParts, lead: Words, shown: StarLanguage?, whenSent: @escaping (String) -> Void) {
        self.parts = showing
        self.lead = lead
        self.shown = shown
        self.whenSent = whenSent
    }

    var body: some View {
        let given: PasswordParts = parts
        let words: StarLanguage? = shown
        let look: StarLook = StarLook.reading(scheme, region, friendly: false, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let word: String = secret
        VStack(alignment: .leading, spacing: StarSpace.lg) {
            StarText(words: StarOnboardingView.say(lead, words, region), which: StarTextRole.bodyLarge, paint: colors.ink,
                     look: look)
            StarTextField(labelled: StarWords.phrase(StarWordKey.newPasswordLabel, shown: words), holding: $secret,
                          kind: StarFieldKind.freshPassword,
                          showSaying: StarWords.phrase(StarWordKey.signInShowPassword, shown: words),
                          hideSaying: StarWords.phrase(StarWordKey.signInHidePassword, shown: words))
            StarText(words: StarWords.phrase(StarWordKey.passwordRules, shown: words), which: StarTextRole.bodyMedium,
                     paint: colors.ink, look: look)
            if let broke = given.rejected {
                StarNotice(words: StarOnboardingView.say(broke, words, region), tone: StarTone.error)
            }
            if let trouble = given.problem {
                StarNotice(words: StarOnboardingView.say(trouble, words, region), tone: StarTone.error)
            }
            StarPrimaryButton(saying: StarWords.phrase(StarWordKey.newPasswordSave, shown: words), amber: false,
                              ready: !given.busy && !word.isEmpty && OnboardingFrameKt.withinCap(typed: word, most: 256)) {
                whenSent(OnboardingFrameKt.typedUpTo(typed: word, most: 256))
            }
        }
    }
}
