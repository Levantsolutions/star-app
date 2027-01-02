import StarCore
import SwiftUI

/// The demo's shell (I9b2b, D-348; Android's DemoShell, MainActivity.kt:556-575, and Shell.kt): the top bar with the
/// mark and the school's name, the demo line under it, Today, and the bar with the modules the app has built (Today
/// alone until I9b3). In the demo school's language, as Android's InLanguage. A module the app has not built never
/// shows in the bar, and a line on Today whose module is not built opens nothing (the liaison's decision, D-348).
struct StarDemoShell: View {
    let app: IosApp
    /// The language chosen under More > Language (D-351), watched so a pick draws the shell again.
    @ObservedObject var hold: StarLanguageHold
    /// The appearance chosen on this phone (D-353), for the top bar's Appearance sheet.
    @ObservedObject var looks: StarAppearanceHold
    @StateObject private var held: StarShellState

    /// Explicit, so the shell's file can build it (memberwise labels are this file's alone, D-341); on the main actor,
    /// as the state it makes is.
    @MainActor
    init(app: IosApp, hold: StarLanguageHold, looks: StarAppearanceHold) {
        self.app = app
        _hold = ObservedObject(wrappedValue: hold)
        _looks = ObservedObject(wrappedValue: looks)
        _held = StateObject(wrappedValue: StarShellState(app: app))
    }

    var body: some View {
        let core: IosApp = app
        let state: StarShellState = held
        let keeper: StarLanguageHold = hold
        let school: DemoSchoolRow? = core.demoSchoolNow()
        let shown: StarLanguage? = keeper.demoShown(school)
        Group {
            if let shell = state.shell {
                StarShellPage(app: core, shell: shell, shown: shown, tick: state.tick, hold: keeper,
                              used: keeper.rowInUse(school), looks: looks,
                              sizeKey: StarAppearanceKeep.sizeKey("demo:" + (core.demoRoleRow()?.personaId ?? "")))
            }
        }
        .modifier(StarShownLanguage(shown: shown))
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

/// The shell's page in its shown language: the top bar with the bell, the demo line, a hairline, the open screen, and
/// the bar with Today and More (I9b3, D-349). Notifications opens from the bell, from More and from Today's line.
struct StarShellPage: View {
    let app: IosApp
    let shell: IosShell
    let shown: StarLanguage?
    let tick: Int
    /// The language chosen under More > Language (D-351), and the row in use; nil hides More's Language row (a render
    /// test of another screen), as Android's `language = null`.
    var hold: StarLanguageHold? = nil
    var used: StarLanguage? = nil
    /// The appearance chosen on this phone and this person's display-size key (D-353); nil hides the Appearance button
    /// (a render test of another screen).
    var looks: StarAppearanceHold? = nil
    var sizeKey: String = ""
    @State private var tab = StarShellTab.homeTab
    @State private var appearanceOpen = false
    /// The text size the page is drawn at: the root's display size already stepped, which the sheet takes as it is.
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    var body: some View {
        let core: IosApp = app
        let here: IosShell = shell
        let look: StarLook = StarLook.reading(scheme, region, friendly: false, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let words: StarLanguage? = shown
        let openModule: (Module) -> Void = { module in
            if let next = StarShellTab.of(module, here) {
                tab = next
            }
        }
        VStack(spacing: 0) {
            HStack(spacing: StarSpace.md) {
                StarMark(32)
                StarText(words: here.schoolName(), which: StarTextRole.titleMedium, paint: colors.ink, look: look,
                         ownDirection: true)
                    .accessibilityAddTraits(.isHeader)
                if looks != nil {
                    StarAppearanceButton(shown: words) {
                        appearanceOpen = true
                    }
                }
                if here.showsBell() {
                    StarShellBell(waiting: Int(here.unread()), shown: words) {
                        tab = StarShellTab.noticesTab
                    }
                }
            }
            .padding(.leading, StarSpace.lg)
            .padding(.trailing, StarSpace.xs)
            .padding(.vertical, StarSpace.sm)
            .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
            StarDemoLine(app: core, shown: words)
            Rectangle()
                .fill(colors.line)
                .frame(height: 1)
            Group {
                switch tab {
                case StarShellTab.homeTab:
                    StarTodayView(shell: here, shown: words, tick: tick, onOpen: openModule)
                case StarShellTab.noticesTab:
                    StarNotificationsView(shell: here, shown: words, tick: tick, onOpen: openModule)
                case StarShellTab.announcementsTab:
                    StarAnnouncementsView(shell: here, shown: words, tick: tick)
                case StarShellTab.timetableTab:
                    StarTimetableView(shell: here, shown: words, tick: tick)
                case StarShellTab.calendarTab:
                    // Android's Shell.kt:379-386: a guardian's months; every other role's screen is still to come
                    if here.showsFamilyCalendar {
                        StarCalendarView(shell: here, shown: words, tick: tick)
                    } else {
                        StarPendingView(module: Module.calendar, shown: words)
                    }
                case StarShellTab.moreTab:
                    StarMoreView(shell: here, shown: words, onOpen: openModule, languageNote: StarShellPage.languageNote(hold, used, words)) {
                        tab = StarShellTab.languageTab
                    }
                case StarShellTab.languageTab:
                    if let keeper = hold {
                        StarLanguageView(hold: keeper, school: core.demoSchoolNow(), shown: words) {
                            tab = StarShellTab.moreTab
                        }
                    }
                }
            }
            .frame(maxHeight: .infinity, alignment: .top)
            Rectangle()
                .fill(colors.line)
                .frame(height: 1)
            // The bar holds the role's modules the app has built, in RoleNavigation's order, then More (D-349; D-373:
            // driven by barModules(), as Android's bar is by RoleNavigation): Today, and the timetable for a student;
            // D-374: the calendar for a guardian, staff, a principal, a vice-principal and the board.
            let barHeld: [StarShellTab] = StarShellTab.barTabs(here)
            HStack(spacing: 0) {
                ForEach(here.barModules(), id: \.self) { module in
                    StarShellBarItem(words: StarShellNames.moduleName(module, words),
                                     chosen: StarShellTab.of(module, here) == tab) {
                        openModule(module)
                    }
                }
                // Android's Shell.kt:212: More stays chosen while a screen it opens is open, one in no bar item
                StarShellBarItem(words: StarWords.phrase(StarWordKey.navMore, shown: words),
                                 chosen: StarShellTab.choosesMore(tab, barHeld)) {
                    tab = StarShellTab.moreTab
                }
            }
        }
        .background(colors.canvas.ignoresSafeArea())
        // D-353 (the liaison's ruling Q6): the Appearance sheet, following the root's display size, theme and scheme
        .sheet(isPresented: $appearanceOpen) {
            if let given = looks {
                let keeper: StarAppearanceHold = given
                StarAppearanceView(hold: keeper, sizeKey: sizeKey, shown: words)
                    .modifier(StarShownLanguage(shown: words))
                    .dynamicTypeSize(typeSize)
                    .environment(\.starTheme, keeper.theme)
                    .preferredColorScheme(keeper.scheme)
                    .presentationDetents([PresentationDetent.medium, PresentationDetent.large])
            }
        }
    }

    /// More's Language row's note, the language in use or "Same as phone"; nil hides the row (no hold).
    static func languageNote(_ hold: StarLanguageHold?, _ used: StarLanguage?, _ words: StarLanguage?) -> String? {
        guard hold != nil else { return nil }
        return StarLanguageView.summary(used, words)
    }
}

/// The shell's screens: Today, Notifications and More, the ones the app has built (D-349), More > Language (D-351),
/// Announcements (D-372), which More and a notification's row open, the timetable (D-373), which More and Today's
/// lessons open, and the calendar (D-374), in the bar of five roles and in More for the others.
enum StarShellTab {
    case homeTab
    case noticesTab
    case moreTab
    case languageTab
    case announcementsTab
    case timetableTab
    case calendarTab

    /// Whether More shows chosen in the bar: More itself and the screens it opens, unless the screen is one of the
    /// role's bar items ([held]), which then shows chosen itself (the timetable for a student, D-373).
    static func choosesMore(_ shownTab: StarShellTab, _ held: [StarShellTab] = []) -> Bool {
        guard !held.contains(shownTab) else { return false }
        return shownTab == StarShellTab.moreTab || shownTab == StarShellTab.languageTab
            || shownTab == StarShellTab.announcementsTab || shownTab == StarShellTab.timetableTab
            || shownTab == StarShellTab.calendarTab
    }

    /// The screens of the role's bar items, in the bar's order (barModules, D-373).
    static func barTabs(_ here: IosShell) -> [StarShellTab] {
        let shell: IosShell = here
        var tabs: [StarShellTab] = []
        for module in shell.barModules() {
            if let shownTab = StarShellTab.of(module, shell) {
                tabs.append(shownTab)
            }
        }
        return tabs
    }

    /// The screen that shows [module], when the app has built it; none for any other (the hidden-module rule).
    static func of(_ module: Module, _ here: IosShell) -> StarShellTab? {
        let shell: IosShell = here
        guard shell.opens(module: module) else { return nil }
        if module == Module.notifications {
            return StarShellTab.noticesTab
        }
        if module == Module.today {
            return StarShellTab.homeTab
        }
        if module == Module.announcements {
            return StarShellTab.announcementsTab
        }
        if module == Module.timetable {
            return StarShellTab.timetableTab
        }
        if module == Module.calendar {
            return StarShellTab.calendarTab
        }
        return nil
    }
}

/// One bar item: its words, the reading colour when chosen, 56 pt tall; VoiceOver reads it as a selected tab.
struct StarShellBarItem: View {
    let words: String
    let chosen: Bool
    let onTap: () -> Void
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: false, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        Button {
            onTap()
        } label: {
            StarText(words: words, which: StarTextRole.labelMedium, paint: chosen ? colors.emerald : colors.textMuted,
                     look: look)
                .frame(maxWidth: .infinity, minHeight: 56)
                .contentShape(Rectangle())
        }
        .buttonStyle(StarPressStyle())
        .accessibilityAddTraits(chosen ? [.isSelected, .isButton] : .isButton)
    }
}

/// The top bar's bell (Android's ToolButton with its badge, Shell.kt:428-436): a soft circle in a 44 pt target, the
/// unread count on its corner, and a spoken label with the count in the catalogue's plural, Western digits.
struct StarShellBell: View {
    let waiting: Int
    let shown: StarLanguage?
    let onTap: () -> Void
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    var body: some View {
        let look: StarLook = StarLook.reading(scheme, region, friendly: false, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        Button {
            onTap()
        } label: {
            ZStack(alignment: .topTrailing) {
                Image(systemName: "bell")
                    .foregroundColor(colors.ink)
                    .frame(width: 40, height: 40)
                    .background(Circle().fill(colors.surfaceMuted))
                if waiting > 0 {
                    Circle()
                        .fill(colors.error)
                        .frame(width: 10, height: 10)
                        .overlay(Circle().stroke(colors.surface, lineWidth: 2))
                }
            }
            .frame(width: 44, height: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(StarPressStyle())
        .accessibilityLabel(StarShellBell.spoken(waiting, shown, region))
    }

    /// "Notifications", and the unread count after a comma when there is one, as Android's notificationsLabel.
    static func spoken(_ waitingCount: Int, _ shown: StarLanguage?, _ place: Locale) -> String {
        let called: String = StarWords.phrase(StarWordKey.cdNotifications, shown: shown)
        guard waitingCount > 0 else { return called }
        return called + ", " + StarCounts.words(StarCountKey.unreadBadge, tally: waitingCount, place: place, shown: shown)
    }
}

/// The demo line under the school row (Android's DemoBar, Demo.kt:99-130): the Demo tag, who you are, and "Switch
/// role" and "End demo" as quiet buttons.
struct StarDemoLine: View {
    let app: IosApp
    let shown: StarLanguage?
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    var body: some View {
        let core: IosApp = app
        let look: StarLook = StarLook.reading(scheme, region, friendly: false, theme: chosenTheme)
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
