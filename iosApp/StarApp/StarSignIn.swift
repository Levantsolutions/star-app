import StarCore
import SwiftUI

/// Sign in (I8b2b, D-355; Android's SignInContent, Onboarding.kt): "sign in again" when the session ended, the email
/// or sign-in ID and the password with Show and Hide, each error below, and Sign in. The email and the password are
/// held in this view's memory alone, never kept or restored (D-139). The button stays inert until I8b2b wires it,
/// after the sign-in switch (I8b1a): no send before that switch exists (the liaison's ruling, D-354).
struct StarSignInPage: View {
    let parts: SignInParts
    let shown: StarLanguage?
    @State private var account = ""
    @State private var secret = ""
    @Environment(\.locale) private var region

    /// Explicit, so the onboarding file can build it (memberwise labels are this file's alone, D-341).
    init(showing: SignInParts, shown: StarLanguage?) {
        self.parts = showing
        self.shown = shown
    }

    var body: some View {
        let given: SignInParts = parts
        let words: StarLanguage? = shown
        VStack(alignment: .leading, spacing: StarSpace.lg) {
            if let topNotice = given.againNotice {
                StarNotice(words: StarOnboardingView.say(topNotice, words, region), tone: StarTone.info)
            }
            StarTextField(labelled: StarWords.phrase(StarWordKey.signInEmailLabel, shown: words), holding: $account,
                          kind: StarFieldKind.accountName)
            StarTextField(labelled: StarWords.phrase(StarWordKey.signInPasswordLabel, shown: words), holding: $secret,
                          kind: StarFieldKind.existingPassword,
                          showSaying: StarWords.phrase(StarWordKey.signInShowPassword, shown: words),
                          hideSaying: StarWords.phrase(StarWordKey.signInHidePassword, shown: words))
            ForEach(Array(given.errors.enumerated()), id: \.offset) { item in
                StarNotice(words: StarOnboardingView.say(item.element, words, region), tone: StarTone.error)
            }
            StarPrimaryButton(saying: StarWords.phrase(StarWordKey.signInButton, shown: words), amber: false, ready: false) {}
        }
    }
}
