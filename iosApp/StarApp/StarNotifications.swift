import StarCore
import SwiftUI

/// Notifications (I9b3, D-349; Android's NotificationsScreen, Shell.kt:473-528) from the shared core's frame: the title
/// and "Mark all read" while anything is unread, the offline note, why the last mark-as-read failed, a loading block
/// or why the list did not load, the rows, why the next page did not come, and "Show more". A row's body is the
/// sender's plain text, never read as markdown or a link (StarText takes it as a String). A tap marks an unread row
/// read and opens its module only when the app has built it; a read row with nowhere to go has no tap and no arrow.
struct StarNotificationsView: View {
    let shell: IosShell
    let shown: StarLanguage?
    /// The shell's change count: a new value draws the list again from the shell's state.
    let tick: Int
    let onOpen: (Module) -> Void
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    var body: some View {
        let here: IosShell = shell
        let words: StarLanguage? = shown
        let family: Bool = here.familyFace
        let look: StarLook = StarLook.reading(scheme, region, friendly: family, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let list: NotificationsFrame = here.notifications()
        let say: (Words) -> String = { given in StarWords.resolve(given, shown: words, place: region) }
        let saved: [String] = here.notificationsOfflineParts(months: StarToday.monthsShort(words),
                                                             datePattern: StarWords.phrase(StarWordKey.dateDayMonthYear,
                                                                                           shown: words))
        ScrollView {
            VStack(alignment: .leading, spacing: StarSpace.md) {
                HStack(spacing: StarSpace.sm) {
                    StarText(words: StarWords.phrase(StarWordKey.moduleNotifications, shown: words),
                             which: StarTextRole.headlineSmall, paint: colors.ink, look: look)
                        .accessibilityAddTraits(.isHeader)
                    Spacer(minLength: 0)
                    if list.marksAll {
                        StarQuietButton(words: StarWords.phrase(StarWordKey.notificationsMarkAll, shown: words),
                                        friendly: family) {
                            here.markAllRead()
                        }
                    }
                }
                if saved.count == 2 {
                    StarNotice(words: StarToday.offlineWords(saved, words), tone: StarTone.info, friendly: family)
                }
                if let reason = list.readProblem {
                    StarNotice(words: TodayFrameKt.fillSlots(
                        catalogued: StarWords.phrase(StarWordKey.notificationsReadFailed, shown: words),
                        args: [say(reason)]), tone: StarTone.error, friendly: family)
                }
                StarNotifications.listPart(list, here, say, words, look, onOpen)
            }
            .padding(StarSpace.lg)
        }
        .task {
            // As Android's LaunchedEffect: the list is read again each time the screen opens.
            _ = try? await here.refreshNotifications()
        }
    }
}

/// The list's parts, each from the frame the core built.
enum StarNotifications {
    /// A loading block, why the list did not load, the empty message, or the rows with what follows them.
    @ViewBuilder
    static func listPart(_ shownList: NotificationsFrame, _ here: IosShell, _ say: @escaping (Words) -> String,
                         _ words: StarLanguage?, _ look: StarLook, _ onOpen: @escaping (Module) -> Void) -> some View {
        let list: NotificationsFrame = shownList
        let seen: StarLook = look
        let colors: StarColorSet = seen.colors
        if list.listPhase == TodayPhase.loading {
            ForEach(0..<4, id: \.self) { _ in
                Rectangle()
                    .fill(colors.surfaceMuted)
                    .frame(height: seen.friendly ? 72 : 60)
                    .cornerRadius(StarRadius.xxl)
                    .accessibilityHidden(true)
            }
        } else if list.listPhase == TodayPhase.failed, let trouble = list.problem {
            let retry: (() async -> Void)? = list.problemRetries ? { _ = try? await here.refreshNotifications() } : nil
            StarErrorState(saying: say(trouble), asInfo: list.problemIsRefusal,
                           retryLabel: StarWords.phrase(StarWordKey.attendanceTryAgain, shown: words),
                           friendly: seen.friendly, onRetry: retry)
        } else {
            if list.isEmpty {
                StarText(words: StarWords.phrase(StarWordKey.notificationsEmpty, shown: words),
                         which: StarTextRole.bodyMedium, paint: colors.textMuted, look: seen)
                    .frame(maxWidth: .infinity)
                    .multilineTextAlignment(.center)
            }
            ForEach(list.noticeLines, id: \.itemId) { line in
                row(line, here, words, seen, onOpen)
            }
            if let later = list.moreProblem {
                StarNotice(words: say(later), tone: StarTone.error, friendly: seen.friendly)
            }
            if list.hasMore {
                StarQuietButton(words: StarWords.phrase(StarWordKey.loadMore, shown: words), friendly: seen.friendly) {
                    here.loadMoreNotifications()
                }
            }
        }
    }

    /// One notification as a card row: the body as written, "Unread" above it while unread; a tap marks it read and
    /// opens its module when the app has it (D-349).
    static func row(_ line: NotificationLine, _ here: IosShell, _ words: StarLanguage?, _ look: StarLook,
                    _ onOpen: @escaping (Module) -> Void) -> StarListRow {
        let shownLine: NotificationLine = line
        let seen: StarLook = look
        let unreadWords: String = shownLine.unread ? StarWords.phrase(StarWordKey.notificationsUnread, shown: words) : ""
        let tap: (() -> Void)? = shownLine.tappable ? { StarNotifications.follow(shownLine, here, onOpen) } : nil
        return StarListRow(heading: shownLine.bodyText, above: unreadWords, friendly: seen.friendly, onTap: tap)
    }

    /// A row tapped: marked read while unread, then its module opened when it has one.
    static func follow(_ line: NotificationLine, _ here: IosShell, _ onOpen: (Module) -> Void) {
        let shownLine: NotificationLine = line
        if shownLine.unread {
            here.markRead(id: shownLine.itemId)
        }
        if let module = shownLine.opensModule {
            onOpen(module)
        }
    }
}

/// More (I9b3, D-349; Android's MoreScreen, Shell.kt:531-552): the title, the search, the rows of the modules the app
/// has built in RoleNavigation's More list, and the web-only note. The search text lives in this view's state alone:
/// never logged, kept or named to accessibility, and gone when More closes.
struct StarMoreView: View {
    let shell: IosShell
    let shown: StarLanguage?
    let onOpen: (Module) -> Void
    /// D-351: the Language row's note (the language in use, or "Same as phone"), or nil for no row; and its tap.
    var languageNote: String? = nil
    var onLanguage: () -> Void = {}
    /// The search text: this view's state alone, gone when More closes; the core matches its first 60 characters.
    @State private var entered = ""
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    var body: some View {
        let here: IosShell = shell
        let words: StarLanguage? = shown
        let family: Bool = here.familyFace
        let look: StarLook = StarLook.reading(scheme, region, friendly: family, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let shownRows: [Module] = here.moreRows(typed: entered) { module in StarShellNames.moduleName(module, words) }
        ScrollView {
            VStack(alignment: .leading, spacing: StarSpace.md) {
                StarText(words: StarWords.phrase(StarWordKey.navMore, shown: words), which: StarTextRole.headlineSmall,
                         paint: colors.ink, look: look)
                    .accessibilityAddTraits(.isHeader)
                // More > Language first, above the search and never filtered by it, so it can be found whatever
                // language shows (Android's Shell.kt:545-547)
                if let note = languageNote {
                    StarListRow(heading: StarWords.phrase(StarWordKey.settingsLanguage, shown: words), note: note,
                                friendly: family) {
                        onLanguage()
                    }
                }
                StarTextField(labelled: StarWords.phrase(StarWordKey.moreSearch, shown: words), holding: $entered,
                              kind: StarFieldKind.privateText, friendly: family)
                ForEach(shownRows, id: \.self) { module in
                    StarListRow(heading: StarShellNames.moduleName(module, words), friendly: family) {
                        onOpen(module)
                    }
                }
                StarText(words: StarWords.phrase(StarWordKey.moreWebOnly, shown: words), which: StarTextRole.bodySmall,
                         paint: colors.textMuted, look: look)
            }
            .padding(StarSpace.lg)
        }
    }
}

/// The names of the modules the app has built, in the shown language (Android's moduleName, Shell.kt:582-611): a
/// module the app has not built has no row anywhere, so it needs no name here.
enum StarShellNames {
    static func moduleName(_ module: Module, _ words: StarLanguage?) -> String {
        if module == Module.notifications {
            return StarWords.phrase(StarWordKey.moduleNotifications, shown: words)
        }
        if module == Module.today {
            return StarWords.phrase(StarWordKey.moduleToday, shown: words)
        }
        // D-372: Announcements, which More lists for every role once it is built
        if module == Module.announcements {
            return StarWords.phrase(StarWordKey.moduleAnnouncements, shown: words)
        }
        // D-373: the timetable, in the student's bar and More for the other roles
        if module == Module.timetable {
            return StarWords.phrase(StarWordKey.moduleTimetable, shown: words)
        }
        // D-374: the calendar, in the bar of a guardian, staff, a principal, a vice-principal and the board
        if module == Module.calendar {
            return StarWords.phrase(StarWordKey.moduleCalendar, shown: words)
        }
        return ""
    }
}
