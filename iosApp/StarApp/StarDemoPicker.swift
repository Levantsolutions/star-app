import StarCore
import SwiftUI

/// "Explore a demo school" (I9b1, D-346): Android's `DemoPickerContent` (Demo.kt:62-90), in the family face as Android's
/// picker is (no role yet, MainActivity.kt:374-390). The school list, or the role
/// step of one school: every role with its demo persona, and Reset demo. The school list is in the app's language;
/// the role step is in the school's (D-107, Android's `InLanguage`), laid out in that language's direction with its
/// font. Demo data only: no email, password, profile or account screen (owner decision).
struct StarDemoPicker: View {
    let app: IosApp
    /// The school whose role step shows, or nil for the school list.
    let chosenSchool: String?
    /// Told the direction and locale the page is drawn in, each time it draws; nil in the app (a render test's probe,
    /// R2's L1 on #268, so the cross cases are checked on the real page).
    let onDrawn: ((LayoutDirection, Locale) -> Void)?
    /// The language chosen under More > Language (D-351); nil in a render test, which draws with nothing chosen.
    let hold: StarLanguageHold?
    @State private var wasReset = false

    /// Explicit, so the shell's file can build it (memberwise labels are this file's alone, D-341).
    init(app: IosApp, chosenSchool: String?, hold: StarLanguageHold? = nil,
         onDrawn: ((LayoutDirection, Locale) -> Void)? = nil) {
        self.app = app
        self.chosenSchool = chosenSchool
        self.hold = hold
        self.onDrawn = onDrawn
    }

    var body: some View {
        let core: IosApp = app
        let shown: StarLanguage? = StarDemoPicker.shownLanguage(core, chosenSchool, hold)
        StarDemoPickerPage(app: core, chosenSchool: chosenSchool, shown: shown, onDrawn: onDrawn, wasReset: $wasReset)
            .modifier(StarShownLanguage(shown: shown))
    }

    /// The role step's language: its school's, unless a language was chosen (the shared core's rule, D-351); the school
    /// list keeps the app's, the chosen one or the phone's.
    @MainActor
    static func shownLanguage(_ core: IosApp, _ school: String?, _ hold: StarLanguageHold? = nil) -> StarLanguage? {
        guard let opened = school, let row = core.demoSchool(schoolId: opened) else {
            guard let given = hold else { return nil }
            let keeper: StarLanguageHold = given
            return keeper.picked
        }
        guard let given = hold else { return StarLanguage.school(row.languageTag) }
        let keeper: StarLanguageHold = given
        return keeper.demoShown(row)
    }
}

/// The picker's page in its shown language (Android's FormScreen: Back, the title, then the content).
struct StarDemoPickerPage: View {
    let app: IosApp
    let chosenSchool: String?
    let shown: StarLanguage?
    let onDrawn: ((LayoutDirection, Locale) -> Void)?
    @Binding var wasReset: Bool
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme
    @Environment(\.layoutDirection) private var direction

    var body: some View {
        let core: IosApp = app
        let look: StarLook = StarLook.reading(scheme, region, friendly: true, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let words: StarLanguage? = shown
        let _ = onDrawn?(direction, region)
        ScrollView {
            VStack(alignment: .leading, spacing: StarSpace.lg) {
                StarQuietButton(words: StarWords.phrase(StarWordKey.cdBack, shown: words), friendly: true) {
                    if chosenSchool == nil {
                        core.model.endDemo()
                    } else {
                        core.model.openDemo(schoolId: nil)
                    }
                }
                StarText(words: StarWords.phrase(chosenSchool == nil ? StarWordKey.demoChooseSchool : StarWordKey.demoChooseRole,
                                                 shown: words),
                         which: StarTextRole.headlineSmall, paint: colors.ink, look: look)
                    .accessibilityAddTraits(.isHeader)
                StarNotice(words: StarWords.phrase(StarWordKey.demoIntro, shown: words), tone: StarTone.info, friendly: true)
                if let picked = chosenSchool {
                    StarDemoRoleStep(app: core, chosenSchool: picked, shown: words, wasReset: $wasReset)
                } else {
                    ForEach(core.demoSchools(), id: \.id) { school in
                        StarListRow(heading: school.name, above: StarWords.phrase(StarWordKey.demoBadge, shown: words), friendly: true) {
                            core.model.openDemo(schoolId: school.id)
                        }
                    }
                }
            }
            .padding(.horizontal, 20)
            .padding(.top, StarSpace.lg)
            .padding(.bottom, StarSpace.xl)
            .frame(maxWidth: 640)  // Android's readable width (FormScreen, D-159), centred on a wide screen
            .frame(maxWidth: .infinity)
        }
        .background(colors.canvas.ignoresSafeArea())
    }
}

/// One school's role step: its name, each role with its persona, and Reset demo (Demo.kt:80-88).
struct StarDemoRoleStep: View {
    let app: IosApp
    let chosenSchool: String
    let shown: StarLanguage?
    @Binding var wasReset: Bool
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    var body: some View {
        let core: IosApp = app
        let look: StarLook = StarLook.reading(scheme, region, friendly: true, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let words: StarLanguage? = shown
        if let school = core.demoSchool(schoolId: chosenSchool) {
            StarText(words: school.name, which: StarTextRole.titleMedium, paint: colors.ink, look: look, ownDirection: true)
                .accessibilityAddTraits(.isHeader)
        }
        ForEach(core.demoRoles(schoolId: chosenSchool), id: \.personaId) { row in
            if let key = StarDemoRoleStep.roleKey(row) {
                StarListRow(heading: StarWords.phrase(key, shown: words), note: row.name, friendly: true) {
                    core.model.startDemo(personaId: row.personaId)
                }
            }
        }
        if wasReset {
            StarNotice(words: StarWords.phrase(StarWordKey.demoResetDone, shown: words), tone: StarTone.success, friendly: true)
        }
        StarQuietButton(words: StarWords.phrase(StarWordKey.demoReset, shown: words), friendly: true) {
            core.model.resetDemoProgress()
            wasReset = true
        }
    }

    /// A role's name in the catalogue: the shared core's exhaustive key (Android's `roleName`, Demo.kt:160-170), one of
    /// the closed keys, or no row (a key the app does not list; a test holds every role's key to the list).
    static func roleKey(_ row: DemoRoleRow) -> StarWordKey? {
        StarWordKey(rawValue: row.nameKey)
    }
}

/// A part of the app shown in another language than the app's (Android's `InLanguage`, Language.kt:85-100): its
/// locale with Western digits (Android's `withLatinDigits`), so the type scale takes that language's face (Arabic's, StarLook), and its direction (Arabic right to
/// left). Nil leaves the app's own.
struct StarShownLanguage: ViewModifier {
    let shown: StarLanguage?

    func body(content: Content) -> some View {
        if let spoken = shown {
            content
                .environment(\.locale, Locale(identifier: spoken.rawValue + "@numbers=latn"))
                .environment(\.layoutDirection, spoken == StarLanguage.arabic ? .rightToLeft : .leftToRight)
        } else {
            content
        }
    }
}
