import StarCore
import SwiftUI

/// Today (I9b2b, D-348; Android's HomeScreen, Home.kt:157-270) from the shared core's TodayFrame: the greeting, the
/// offline note, the children's chips, "Needs you today", "Coming up" and the lessons. The tiles, the child card, the
/// family notices and raise concern are not shown until their modules are built, and a line whose module is not built
/// has no tap and no arrow; the amber button shows only when the line it opens is built (the liaison's decision).
struct StarTodayView: View {
    let shell: IosShell
    let shown: StarLanguage?
    /// The shell's change count: a new value draws Today again from the shell's state.
    let tick: Int
    /// Opens a module's screen; the shell opens only those the app has built (D-349).
    let onOpen: (Module) -> Void
    @State private var showAll = false
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    var body: some View {
        let here: IosShell = shell
        let words: StarLanguage? = shown
        let family: Bool = here.familyFace
        let look: StarLook = StarLook.reading(scheme, region, friendly: family, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let monthWords: [String] = StarToday.monthsShort(words)
        let order: String = StarWords.phrase(StarWordKey.dateDayMonthYear, shown: words)
        let day: TodayFrame = here.today(months: monthWords, datePattern: order)
        let saved: [String] = here.offlineParts(months: monthWords, datePattern: order)
        let say: (Words) -> String = { given in StarWords.resolve(given, shown: words, place: region) }
        ScrollView {
            VStack(alignment: .leading, spacing: family ? StarSpace.lg : StarSpace.md) {
                StarText(words: say(day.greeting),
                         which: family ? StarTextRole.headlineMedium : StarTextRole.headlineSmall, paint: colors.ink,
                         look: look)
                    .padding(.top, StarSpace.xs)
                    .accessibilityAddTraits(.isHeader)
                if saved.count == 2 {
                    StarNotice(words: StarToday.offlineWords(saved, words), tone: StarTone.info, friendly: family)
                }
                if !day.children.isEmpty {
                    StarToday.chips(day.children, here, look)
                }
                StarToday.needsPart(day, here, say, words, look, onOpen)
                // The amber button does the first waiting thing (Android's NeedsYouCard): only when the app has the
                // screen it opens, which the core holds behind actionLine (D-348, D-349).
                if day.showsAmber {
                    StarPrimaryButton(saying: say(day.amberShown), amber: true, friendly: family) {
                        onOpen(day.amberTarget)
                    }
                }
                StarToday.comingUpPart(day, say, words, look, region, $showAll, onOpen)
                if !day.lessons.isEmpty {
                    StarToday.section(StarWords.phrase(StarWordKey.todayLessons, shown: words), look)
                    ForEach(day.lessons, id: \.itemId) { line in
                        StarToday.row(line, say, look, onOpen)
                    }
                }
            }
            .padding(.horizontal, family ? 20 : StarSpace.lg)
            .padding(.vertical, StarSpace.lg)
        }
    }
}

/// Today's parts, each from the frame the core built.
enum StarToday {
    /// The twelve short month names of the shown language, January first.
    static func monthsShort(_ words: StarLanguage?) -> [String] {
        let keys: [StarWordKey] = [
            StarWordKey.monthsShort0, StarWordKey.monthsShort1, StarWordKey.monthsShort2, StarWordKey.monthsShort3,
            StarWordKey.monthsShort4, StarWordKey.monthsShort5, StarWordKey.monthsShort6, StarWordKey.monthsShort7,
            StarWordKey.monthsShort8, StarWordKey.monthsShort9, StarWordKey.monthsShort10, StarWordKey.monthsShort11,
        ]
        var names: [String] = []
        for known in keys {
            names.append(StarWords.phrase(known, shown: words))
        }
        return names
    }

    /// Android's OfflineNote (Components.kt:368-375): "You're offline. Last updated" with the saved date and time.
    static func offlineWords(_ saved: [String], _ words: StarLanguage?) -> String {
        let moment: String = TodayFrameKt.fillSlots(
            catalogued: StarWords.phrase(StarWordKey.offlineDateTime, shown: words), args: saved)
        return TodayFrameKt.fillSlots(catalogued: StarWords.phrase(StarWordKey.offlineLastUpdated, shown: words),
                                      args: [moment])
    }

    /// A line's words and its detail parts joined by " · ", as Android joins them.
    static func joinedDetail(_ line: TodayLine, _ say: (Words) -> String) -> String {
        let shownLine: TodayLine = line
        var joined: String = ""
        for part in shownLine.lineDetail {
            let shownPart: String = say(part)
            if shownPart.isEmpty {
                continue
            }
            joined = joined.isEmpty ? shownPart : joined + " · " + shownPart
        }
        return joined
    }

    /// One line as a card row: it opens its module when the app has built it, else it has no tap and no arrow
    /// (D-348, D-349).
    static func row(_ line: TodayLine, _ say: (Words) -> String, _ look: StarLook,
                    _ onOpen: @escaping (Module) -> Void) -> StarListRow {
        let shownLine: TodayLine = line
        let seen: StarLook = look
        var shownLabel: String = ""
        if let given = shownLine.lineLabel {
            shownLabel = say(given)
        }
        let goal: Module = shownLine.target
        let tap: (() -> Void)? = shownLine.opens ? { onOpen(goal) } : nil
        return StarListRow(heading: say(shownLine.lineWords), note: joinedDetail(shownLine, say), above: shownLabel,
                           friendly: seen.friendly, onTap: tap)
    }

    static func section(_ heading: String, _ look: StarLook) -> some View {
        let seen: StarLook = look
        let colors: StarColorSet = seen.colors
        return StarText(words: heading, which: StarTextRole.titleMedium, paint: colors.ink, look: seen)
            .padding(.top, StarSpace.sm)
            .accessibilityAddTraits(.isHeader)
    }

    /// The children's chips for a guardian with more than one child: a tap loads Today for that child.
    static func chips(_ kids: [ChildChip], _ here: IosShell, _ look: StarLook) -> some View {
        let seen: StarLook = look
        let colors: StarColorSet = seen.colors
        return ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: StarSpace.sm) {
                ForEach(kids, id: \.id) { child in
                    Button {
                        here.selectChild(id: child.id)
                    } label: {
                        StarText(words: child.name, which: StarTextRole.labelMedium,
                                 paint: child.isChosen ? colors.onSolid : colors.ink, look: seen)
                            .padding(.horizontal, StarSpace.lg)
                            .frame(minHeight: 44)
                            .background(child.isChosen ? colors.action : colors.surfaceMuted)
                            .cornerRadius(StarRadius.pill)
                    }
                    .buttonStyle(StarPressStyle())
                    .accessibilityAddTraits(child.isChosen ? .isSelected : [])
                }
            }
        }
    }

    /// "Needs you today", a loading block, or why the day did not load (Android's Needs and LoadProblem).
    @ViewBuilder
    static func needsPart(_ shownDay: TodayFrame, _ here: IosShell, _ say: @escaping (Words) -> String,
                          _ words: StarLanguage?, _ look: StarLook, _ onOpen: @escaping (Module) -> Void) -> some View {
        let day: TodayFrame = shownDay
        let seen: StarLook = look
        let colors: StarColorSet = seen.colors
        if day.todayPhase == TodayPhase.loading {
            Rectangle()
                .fill(colors.surfaceMuted)
                .frame(height: seen.friendly ? 72 : 60)
                .cornerRadius(StarRadius.xxl)
                .accessibilityHidden(true)
        } else if day.todayPhase == TodayPhase.failed, let trouble = day.problem {
            // A retry only where trying again can help, one try at a time (Android's LoadProblem).
            let retry: (() async -> Void)? = day.problemRetries ? { _ = try? await here.refreshToday() } : nil
            StarErrorState(saying: say(trouble), asInfo: day.problemIsRefusal,
                           retryLabel: StarWords.phrase(StarWordKey.attendanceTryAgain, shown: words),
                           friendly: seen.friendly, onRetry: retry)
        } else if day.allClear {
            StarNotice(words: StarWords.phrase(StarWordKey.todayAllClear, shown: words), tone: StarTone.success,
                       friendly: seen.friendly)
        } else if !day.needs.isEmpty {
            VStack(alignment: .leading, spacing: StarSpace.sm) {
                section(StarWords.phrase(StarWordKey.homeNeedsYou, shown: words), look)
                ForEach(day.needs, id: \.itemId) { line in
                    row(line, say, look, onOpen)
                }
                if let others = day.needsMore {
                    StarText(words: say(others), which: StarTextRole.bodySmall, paint: colors.textMuted, look: look)
                }
            }
        }
    }

    /// "Coming up": three lines, and "See all (n)" or "Show fewer" when there are more (Android's comingUp).
    @ViewBuilder
    static func comingUpPart(_ shownDay: TodayFrame, _ say: @escaping (Words) -> String, _ words: StarLanguage?,
                             _ look: StarLook, _ place: Locale, _ showAll: Binding<Bool>,
                             _ onOpen: @escaping (Module) -> Void) -> some View {
        let day: TodayFrame = shownDay
        let seen: StarLook = look
        let rest: [TodayLine] = day.comingUp
        let many: Bool = rest.count > Int(TodayFrameKt.COMING_UP_SHOWN)
        if !rest.isEmpty {
            section(StarWords.phrase(StarWordKey.homeComingUp, shown: words), look)
            ForEach(showAll.wrappedValue || !many ? rest : Array(rest.prefix(Int(TodayFrameKt.COMING_UP_SHOWN))),
                    id: \.itemId) { line in
                row(line, say, look, onOpen)
            }
            if many {
                StarQuietButton(words: showAll.wrappedValue
                                ? StarWords.phrase(StarWordKey.homeShowFewer, shown: words)
                                : StarCounts.words(StarCountKey.homeSeeAll, tally: rest.count, place: place,
                                                   shown: words),
                                friendly: seen.friendly) {
                    showAll.wrappedValue.toggle()
                }
            }
        }
    }
}
