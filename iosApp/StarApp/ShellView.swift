import StarCore
import SwiftUI

/// The first iOS screen (step I2b): the wordmark and one amount formatted by the shared core, so a build shows that
/// the app links the Kotlin framework and calls it. Since I7a (D-340) it draws in the app's own colours and fonts:
/// the canvas and ink of the light or dark set, the wordmark in Plus Jakarta Sans.
struct ShellView: View {
    @Environment(\.colorScheme) private var scheme
    /// The shared core's app model (I8a, D-345), from the window's first frame: the demo picker (I9b1, D-346), the demo
    /// shell (I9b2), the onboarding pages that send nothing (I8b2a, D-354), and the wordmark for every other screen
    /// until its own view comes (starting, signed in and locked; sign-in and its steps in I8b2b).
    @StateObject private var state = StarAppState()
    /// The language chosen under More > Language, kept on this phone (I9c1, D-351): the whole app shows it.
    @StateObject private var tongue = StarLanguageHold.onPhone()
    /// The appearance chosen on this phone (I9c2b, D-353), read once at launch and shared with the cover.
    @StateObject private var looks = StarAppearanceHold.onPhone()
    private let sample = (try? StarCoreBridge.shared.formatMoney(minor: 125_000, currency: "QAR")) ?? ""

    var body: some View {
        let held: StarAppState = state
        let talk: StarLanguageHold = tongue
        let style: StarAppearanceHold = looks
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
            StarDemoShell(app: held.app, hold: talk, looks: style)
                .id(held.app.demoRoleRow()?.personaId ?? "")
        } else if let showing = held.app.onboarding() {
            // I8b2a (D-354): Welcome, a two-step challenge that ended, a refusal and Update required, each action changing
            // the screen; D-356: Sign in and the two-step code go to the model, whose requests the switch holds (D-339)
            let core: IosApp = held.app
            StarOnboardingView(showing: showing, shown: talk.picked, onDemo: {
                core.model.openDemo(schoolId: nil)
            }, onBackToSignIn: {
                core.model.startAgain()
            }, onBackToWelcome: {
                core.model.backToWelcome()
            }, onSignIn: {
                core.model.chooseSignIn()
            }, onSubmitSignIn: { entered, word in
                core.model.signIn(id: entered, password: word)
            }, onSubmitCode: { digits in
                core.model.submitCode(code: digits)
            }, onShowKey: {
                core.model.setUpTwoStep(code: nil)
            }, onTurnOn: { code in
                core.model.setUpTwoStep(code: code)
            }, onCodesKept: {
                core.model.codesKept()
            }, onSubmitPassword: { fresh in
                core.model.submitNewPassword(password: fresh)
            })
        } else {
            ShellWordmark(colors: colors, wordmark: wordmark, amount: amount, sample: sample)
        }
        }
        // D-351: the chosen language, or the app's own when none; a demo school's screens set their own inside
        .modifier(StarShownLanguage(shown: talk.picked))
        // R2's M1 on #284: each change of the demo's school, leaving the demo included, ends a demo's "Same as phone",
        // as Android's LaunchedEffect(demoSchool) does (MainActivity.kt:403); .task(id:) runs at each change of its id
        .task(id: ShellView.demoSchoolKey(held)) {
            talk.demoSchoolChanged()
        }
        // D-353: the chosen theme, light or dark, and this person's display size as Dynamic Type steps
        .modifier(StarAppearanceApplied(hold: style, sizeKey: ShellView.sizeKey(held)))
    }

    /// Whose display size shows (Android's displaySizeKey(screen), MainActivity.kt:268-275): the demo's persona in its
    /// shell, the device elsewhere; a signed-in person's joins I8b.
    @MainActor
    static func sizeKey(_ held: StarAppState) -> String {
        let state: StarAppState = held
        let core: IosApp = state.app
        guard state.screen.isDemoShell, let row = core.demoRoleRow() else { return StarAppearanceKeep.sizeKey("device") }
        return StarAppearanceKeep.sizeKey("demo:" + row.personaId)
    }

    /// The demo's school in use (Android's `screen.demoSchool`, MainActivity.kt:401): the picker's role step's school
    /// or the demo shell's, and none (empty) on the school list or outside a demo.
    @MainActor
    static func demoSchoolKey(_ held: StarAppState) -> String {
        let state: StarAppState = held
        let core: IosApp = state.app
        if state.screen == ScreenKind.demoPicker {
            return state.pickerSchool ?? ""
        }
        guard state.screen.isDemoShell, let school = core.demoSchoolNow() else { return "" }
        return school.id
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
    /// D-353 (the liaison's ruling 1): the chosen light or dark from the hold in memory, never the Keychain, and no
    /// wait; until the app's hold has loaded, the phone's own style (the untouched hold).
    @ObservedObject private var looks: StarAppearanceHold = StarAppearanceHold.current ?? StarAppearanceHold.untouched
    @Environment(\.colorScheme) private var phone

    var body: some View {
        let keeper: StarAppearanceHold = looks
        Text(verbatim: "STARUCATION")
            .font(.largeTitle.bold())
            .accessibilityLabel(StarWords.phrase(StarWordKey.brandWordmark, shown: nil))
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(.background)
            .environment(\.colorScheme, keeper.scheme ?? phone)
    }
}
