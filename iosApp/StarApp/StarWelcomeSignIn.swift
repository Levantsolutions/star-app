import SwiftUI

/// Welcome's Sign in (D-356; Android's WelcomeContent, Onboarding.kt): the brand orange on this one button only (owner,
/// Step C). The onboarding page draws it only while the platform may send requests (the frame's offersSignIn), so a
/// button that can only fail is never shown (the liaison's ruling).
struct StarWelcomeSignIn: View {
    let shown: StarLanguage?
    let onSignIn: () -> Void

    /// Explicit, so the onboarding file can build it (memberwise labels are this file's alone, D-341).
    init(shown: StarLanguage?, onSignIn: @escaping () -> Void) {
        self.shown = shown
        self.onSignIn = onSignIn
    }

    var body: some View {
        StarPrimaryButton(saying: StarWords.phrase(StarWordKey.signInTitle, shown: shown), amber: true) {
            onSignIn()
        }
    }
}
