import StarCore
import SwiftUI

/// The first iOS screen (step I2b): the wordmark and one amount formatted by the shared core, so a build shows that
/// the app links the Kotlin framework and calls it. Since I7a (D-340) it draws in the app's own colours and fonts:
/// the canvas and ink of the light or dark set, the wordmark in Plus Jakarta Sans.
struct ShellView: View {
    @Environment(\.colorScheme) private var scheme
    /// The shared core's app model (I8a, D-345), from the window's first frame: the demo picker (I9b1, D-346), and the
    /// wordmark for every other screen until its own view comes (the welcome and sign-in screens in I8b, the shell in I9b2).
    @StateObject private var state = StarAppState()
    /// The language chosen under More > Language, kept on this phone (I9c1, D-351): the whole app shows it.
    @StateObject private var tongue = StarLanguageHold.onPhone()
    private let sample = (try? StarCoreBridge.shared.formatMoney(minor: 125_000, currency: "QAR")) ?? ""

    var body: some View {
        let held: StarAppState = state
        let talk: StarLanguageHold = tongue
        let colors: StarColorSet = StarColorSet.of(isDark: scheme == .dark)
        let wordmark: StarTextStyle = StarType.style(StarTextRole.headlineMedium, friendly: false, arabic: false)
        let amount: StarTextStyle = StarType.style(StarTextRole.titleMedium, friendly: false, arabic: false)
        Group {
        if held.screen == ScreenKind.demoPicker {
            // I9b1 (D-346): the demo picker; the other screens keep the wordmark until their own views (I8b).
            // One picker per step: the reset notice is the step's own, as Android keys it to the school (Demo.kt:66).
            StarDemoPicker(app: held.app, chosenSchool: held.pickerSchool, hold: talk)
                .id(held.pickerSchool ?? "")
        } else if held.screen.isDemoShell {
            // I9b2b (D-348): the demo's shell with Today; a new shell for each role started, as Android keys one per
            // persona, and its work ends when the screen goes.
            StarDemoShell(app: held.app, hold: talk)
                .id(held.app.demoRoleRow()?.personaId ?? "")
        } else {
            ShellWordmark(colors: colors, wordmark: wordmark, amount: amount, sample: sample)
        }
        }
        // D-351: the chosen language, or the app's own when none; a demo school's screens set their own inside
        .modifier(StarShownLanguage(shown: talk.picked))
    }
}

/// The wordmark and one amount formatted by the shared core (step I2b), for every screen whose own view has not come.
struct ShellWordmark: View {
    let colors: StarColorSet
    let wordmark: StarTextStyle
    let amount: StarTextStyle
    let sample: String

    var body: some View {
        let paint: StarColorSet = colors
        let mark: StarTextStyle = wordmark
        let figure: StarTextStyle = amount
        VStack(spacing: StarSpace.lg) {
            Text(verbatim: "STARUCATION")
                .font(mark.starFont)
                .foregroundColor(paint.ink)
            Text(verbatim: sample)
                .font(figure.starFont)
                .foregroundColor(paint.textMuted)
                .environment(\.layoutDirection, .leftToRight)
        }
        .padding()
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(paint.canvas.ignoresSafeArea())
    }
}

/// The cover (I5a, D-321): the wordmark on the system background, filling the window, over whatever screen is open
/// while the scene is not active. System colours and fonts only until the design system (I7). Z3b: VoiceOver reads the
/// wordmark from the catalogue's brand_wordmark in the app's language (ستاريوكيشن in Arabic), not the Latin letters.
struct ShellCover: View {
    var body: some View {
        Text(verbatim: "STARUCATION")
            .font(.largeTitle.bold())
            .accessibilityLabel(StarWords.phrase(StarWordKey.brandWordmark, shown: nil))
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(.background)
    }
}
