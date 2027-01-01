import StarCore
import SwiftUI

/// The demo's shell (I9b2b, D-348; Android's DemoShell, MainActivity.kt:548-566, and Shell.kt): the top bar with the
/// mark and the school's name, the demo line under it, Today, and the bar with the modules the app has built (Today
/// alone until I9b3). In the demo school's language, as Android's InLanguage. A module the app has not built never
/// shows in the bar, and a line on Today whose module is not built opens nothing (the liaison's decision, D-348).
struct StarDemoShell: View {
    let app: IosApp
    @StateObject private var held: StarShellState

    /// Explicit, so the shell's file can build it (memberwise labels are this file's alone, D-341); on the main actor,
    /// as the state it makes is.
    @MainActor
    init(app: IosApp) {
        self.app = app
        _held = StateObject(wrappedValue: StarShellState(app: app))
    }

    var body: some View {
        let core: IosApp = app
        let state: StarShellState = held
        let shown: StarLanguage? = StarDemoShell.shownLanguage(core)
        Group {
            if let shell = state.shell {
                StarShellPage(app: core, shell: shell, shown: shown, tick: state.tick)
            }
        }
        .modifier(StarShownLanguage(shown: shown))
    }

    /// The demo school's language, when the catalogue has it (a view's body may not assign, so it is worked out here).
    static func shownLanguage(_ core: IosApp) -> StarLanguage? {
        guard let school = core.demoSchoolNow() else { return nil }
        return StarLanguage.school(school.languageTag)
    }
}

/// The demo shell's state: the shared core's shell for the Demo screen, and a tick for each change of its state, so
/// the page draws again. It ends the shell's work when it goes with its screen (StarShellEnd's deinit).
@MainActor
final class StarShellState: ObservableObject {
    let shell: IosShell?
    @Published private(set) var tick = 0
    private let ending: StarShellEnd

    init(app: IosApp) {
        let core: IosApp = app
        let opened: IosShell? = core.openDemoShell()
        let closer: StarShellEnd = StarShellEnd(shell: opened)
        shell = opened
        ending = closer
        closer.watch = opened?.watchChanges { [weak self] in
            self?.tick += 1
        }
    }
}

/// What the demo shell's state ends when it goes: its watch and the shell's work, from its own deinit, as
/// StarWindowEnd ends the app's model (D-345).
final class StarShellEnd {
    let shell: IosShell?
    var watch: Watch?

    init(shell: IosShell?) {
        self.shell = shell
    }

    deinit {
        watch?.cancel()
        shell?.close()
    }
}

/// The shell's page in its shown language: the top bar, the demo line, a hairline, then the bar's one screen.
struct StarShellPage: View {
    let app: IosApp
    let shell: IosShell
    let shown: StarLanguage?
    let tick: Int
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region

    var body: some View {
        let core: IosApp = app
        let here: IosShell = shell
        let look: StarLook = StarLook.reading(scheme, region, friendly: false)
        let colors: StarColorSet = look.colors
        let words: StarLanguage? = shown
        VStack(spacing: 0) {
            HStack(spacing: StarSpace.md) {
                StarMark(32)
                StarText(words: here.schoolName(), which: StarTextRole.titleMedium, paint: colors.ink, look: look,
                         ownDirection: true)
                    .accessibilityAddTraits(.isHeader)
            }
            .padding(.horizontal, StarSpace.lg)
            .padding(.vertical, StarSpace.sm)
            .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
            StarDemoLine(app: core, shown: words)
            Rectangle()
                .fill(colors.line)
                .frame(height: 1)
            StarTodayView(shell: here, shown: words, tick: tick)
            Rectangle()
                .fill(colors.line)
                .frame(height: 1)
            // The bar holds the modules the app has built: Today alone until I9b3 (D-348).
            StarText(words: StarWords.phrase(StarWordKey.moduleToday, shown: words), which: StarTextRole.labelMedium,
                     paint: colors.emerald, look: look)
                .frame(maxWidth: .infinity, minHeight: 56)
                .accessibilityAddTraits(.isSelected)
        }
        .background(colors.canvas.ignoresSafeArea())
    }
}

/// The demo line under the school row (Android's DemoBar, Demo.kt:99-130): the Demo tag, who you are, and "Switch
/// role" and "End demo" as quiet buttons.
struct StarDemoLine: View {
    let app: IosApp
    let shown: StarLanguage?
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region

    var body: some View {
        let core: IosApp = app
        let look: StarLook = StarLook.reading(scheme, region, friendly: false)
        let colors: StarColorSet = look.colors
        let words: StarLanguage? = shown
        let who: String = StarDemoLine.roleName(core, words)
        HStack(spacing: StarSpace.xs) {
            StarText(words: StarWords.phrase(StarWordKey.demoBadge, shown: words), which: StarTextRole.labelSmall,
                     paint: colors.warning, look: look)
                .padding(.horizontal, StarSpace.sm)
                .padding(.vertical, StarSpace.xxs)
                .background(colors.sunSurface)
                .cornerRadius(StarRadius.pill)
            StarText(words: who, which: StarTextRole.labelMedium, paint: colors.textMuted, look: look)
                .padding(.leading, StarSpace.sm)
            Spacer(minLength: 0)
            StarQuietButton(words: StarWords.phrase(StarWordKey.demoSwitchRole, shown: words)) {
                core.model.switchDemoRole()
            }
            StarQuietButton(words: StarWords.phrase(StarWordKey.demoEnd, shown: words)) {
                core.model.endDemo()
            }
        }
        .padding(.leading, StarSpace.lg)
        .padding(.trailing, StarSpace.sm)
        .padding(.bottom, StarSpace.xs)
    }

    /// Who the demo is as, in the shown language (Android's roleName); nothing for a role the list does not hold.
    static func roleName(_ core: IosApp, _ words: StarLanguage?) -> String {
        guard let row = core.demoRoleRow(), let known = StarDemoRoleStep.roleKey(row) else { return "" }
        return StarWords.phrase(known, shown: words)
    }
}
