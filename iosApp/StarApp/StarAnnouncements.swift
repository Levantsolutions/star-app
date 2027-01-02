import StarCore
import SwiftUI

/// Announcements (I10a, D-372; Android's AnnouncementsScreen, Family.kt:207-243) from the shared core's frame: the
/// title, the kept note when a refresh failed with the list on screen, a loading block or why the list did not load,
/// the empty message, and the cards, pinned first as the school sends them. A card's title and body are the school's
/// plain text in their own direction, never read as markdown or a link (StarText takes them as a String, D-349).
struct StarAnnouncementsView: View {
    let shell: IosShell
    let shown: StarLanguage?
    /// The shell's change count: a new value draws the list again from the shell's state.
    let tick: Int
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    var body: some View {
        let here: IosShell = shell
        let words: StarLanguage? = shown
        let family: Bool = here.familyFace
        let look: StarLook = StarLook.reading(scheme, region, friendly: family, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let list: AnnouncementsFrame = here.announcements(months: StarToday.monthsShort(words),
                                                          datePattern: StarWords.phrase(StarWordKey.dateDayMonthYear,
                                                                                        shown: words))
        let say: (Words) -> String = { given in StarWords.resolve(given, shown: words, place: region) }
        ScrollView {
            VStack(alignment: .leading, spacing: StarSpace.md) {
                StarText(words: StarWords.phrase(StarWordKey.moduleAnnouncements, shown: words),
                         which: StarTextRole.headlineSmall, paint: colors.ink, look: look)
                    .accessibilityAddTraits(.isHeader)
                if let reason = list.keptProblem {
                    let retry: (() async -> Void)? = list.keptRetries ? { _ = try? await here.refreshAnnouncements() } : nil
                    StarErrorState(saying: StarAnnouncements.keptWords(say(reason), list.keptTime, words),
                                   asInfo: list.keptIsRefusal,
                                   retryLabel: StarWords.phrase(StarWordKey.attendanceTryAgain, shown: words),
                                   friendly: family, onRetry: retry)
                }
                StarAnnouncements.listPart(list, here, say, words, look)
            }
            .padding(StarSpace.lg)
        }
        .task {
            // As Android's LaunchedEffect: the list is read again each time the screen opens.
            _ = try? await here.refreshAnnouncements()
        }
    }
}

/// The screen's parts, each from the frame the core built.
enum StarAnnouncements {
    /// Android's keptNote (LoadProblem.kt:63-75): the reason and when the list on screen was loaded; the reason alone
    /// when the school's zone gives no time (R3's L3 on #293, D-372), so no "loaded at" shows a time it cannot give.
    static func keptWords(_ reason: String, _ loadedAt: String?, _ words: StarLanguage?) -> String {
        guard let time = loadedAt else { return reason }
        return TodayFrameKt.fillSlots(catalogued: StarWords.phrase(StarWordKey.keptNote, shown: words), args: [reason, time])
    }

    /// A loading block, why the list did not load, the empty message, or the cards.
    @ViewBuilder
    static func listPart(_ shownList: AnnouncementsFrame, _ here: IosShell, _ say: @escaping (Words) -> String,
                         _ words: StarLanguage?, _ look: StarLook) -> some View {
        let list: AnnouncementsFrame = shownList
        let seen: StarLook = look
        let colors: StarColorSet = seen.colors
        if list.listPhase == TodayPhase.loading {
            StarLoadingBlock(rows: 3, look: seen)
        } else if list.listPhase == TodayPhase.failed, let trouble = list.problem {
            let retry: (() async -> Void)? = list.problemRetries ? { _ = try? await here.refreshAnnouncements() } : nil
            StarErrorState(saying: say(trouble), asInfo: list.problemIsRefusal,
                           retryLabel: StarWords.phrase(StarWordKey.attendanceTryAgain, shown: words),
                           friendly: seen.friendly, onRetry: retry)
        } else {
            if list.isEmpty {
                StarText(words: StarWords.phrase(StarWordKey.announcementsNone, shown: words),
                         which: StarTextRole.bodyMedium, paint: colors.textMuted, look: seen)
                    .frame(maxWidth: .infinity)
                    .multilineTextAlignment(.center)
            }
            ForEach(list.cards, id: \.itemId) { line in
                card(line, words, seen)
            }
        }
    }

    /// One announcement as a card: "Pinned" when pinned, the title, its date, class and author, and the body; one
    /// VoiceOver stop, as Android's FamilyCard merges its lines.
    static func card(_ line: AnnouncementLine, _ words: StarLanguage?, _ look: StarLook) -> some View {
        let shownLine: AnnouncementLine = line
        let seen: StarLook = look
        let colors: StarColorSet = seen.colors
        return VStack(alignment: .leading, spacing: StarSpace.xs) {
            if shownLine.pinned {
                StarText(words: StarWords.phrase(StarWordKey.announcementsPinned, shown: words),
                         which: StarTextRole.labelSmall, paint: colors.textMuted, look: seen)
            }
            StarText(words: shownLine.titleText, which: StarTextRole.titleMedium, paint: colors.ink, look: seen,
                     ownDirection: true)
            if !shownLine.byLine.isEmpty {
                StarText(words: shownLine.byLine, which: StarTextRole.bodySmall, paint: colors.textMuted, look: seen)
            }
            StarText(words: shownLine.bodyText, which: StarTextRole.bodyMedium, paint: colors.ink, look: seen,
                     ownDirection: true)
        }
        .modifier(StarCardFrame(friendly: seen.friendly))
        .accessibilityElement(children: .combine)
    }
}
