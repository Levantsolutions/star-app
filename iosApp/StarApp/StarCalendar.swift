import StarCore
import SwiftUI

/// The family calendar (I10c, D-374; Android's CalendarScreen, Calendar.kt:69-132) from the shared core's frame: the
/// title, the month bar with its two arrows, the kept note, a loading block or why it did not load, the child chips when
/// there are several, "more than fits", and the month's days, each with its cards, or "nothing this month".
/// The child chosen lives in this view's state only, as Android's `remember`; the month lives in the family model, in
/// memory only. An event's "Open" waits for the events screen (I10d), so it does not show yet.
struct StarCalendarView: View {
    let shell: IosShell
    let shown: StarLanguage?
    /// The shell's change count: a new value draws the calendar again from the shell's state.
    let tick: Int
    @State private var pickedChild: String? = nil
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    var body: some View {
        let here: IosShell = shell
        let words: StarLanguage? = shown
        let look: StarLook = StarLook.reading(scheme, region, friendly: true, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let month: CalendarFrame = here.calendar(months: StarToday.monthsShort(words),
                                                 datePattern: StarWords.phrase(StarWordKey.dateDayMonthYear, shown: words),
                                                 chosenChild: pickedChild,
                                                 separator: StarWords.phrase(StarWordKey.familyListSeparator, shown: words))
        let say: (Words) -> String = { given in StarWords.resolve(given, shown: words, place: region) }
        ScrollView {
            VStack(alignment: .leading, spacing: StarSpace.md) {
                StarText(words: StarWords.phrase(StarWordKey.moduleCalendar, shown: words),
                         which: StarTextRole.headlineSmall, paint: colors.ink, look: look)
                    .accessibilityAddTraits(.isHeader)
                StarCalendar.monthRow(month.monthBar, say, words, look) { step in
                    here.showMonthStep(step: Int32(step))
                }
                if let kept = month.keptReading {
                    let retry: (() async -> Void)? = kept.mayRetry ? { _ = try? await here.refreshCalendar() } : nil
                    StarErrorState(saying: StarAnnouncements.keptWords(say(kept.problemWords), kept.loadedTime, words),
                                   asInfo: kept.asRefusal,
                                   retryLabel: StarWords.phrase(StarWordKey.attendanceTryAgain, shown: words),
                                   friendly: true, onRetry: retry)
                }
                if month.listPhase == TodayPhase.loading {
                    StarLoadingBlock(rows: 3, look: look)
                } else if month.listPhase == TodayPhase.failed, let trouble = month.problem {
                    let retry: (() async -> Void)? = month.problemRetries ? { _ = try? await here.refreshCalendar() } : nil
                    StarErrorState(saying: say(trouble), asInfo: month.problemIsRefusal,
                                   retryLabel: StarWords.phrase(StarWordKey.attendanceTryAgain, shown: words),
                                   friendly: true, onRetry: retry)
                } else {
                    if !month.childChips.isEmpty {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: StarSpace.sm) {
                                ForEach(0..<month.childChips.count, id: \.self) { at in
                                    StarCalendar.childChip(month.childChips[at], words) { picked in
                                        pickedChild = picked
                                    }
                                }
                            }
                        }
                    }
                    if month.truncated {
                        StarNotice(words: StarWords.phrase(StarWordKey.calendarTruncated, shown: words),
                                   tone: StarTone.info, friendly: true)
                    }
                    if month.isEmpty {
                        StarTimetable.centred(StarWords.phrase(StarWordKey.calendarEmpty, shown: words), look)
                    }
                    ForEach(month.days, id: \.dayKey) { day in
                        StarCalendar.dayPart(day, say, words, look)
                    }
                }
            }
            .padding(StarSpace.lg)
        }
        .task {
            // As Android's LaunchedEffect: the month shown is read again each time the screen opens.
            _ = try? await here.refreshCalendar()
        }
    }
}

/// The calendar's parts, each from the frame the core built.
enum StarCalendar {
    /// The month's name and year between its arrows; an arrow past the 12 months served shows, but does nothing.
    static func monthRow(_ bar: CalendarMonthBar, _ say: @escaping (Words) -> String, _ words: StarLanguage?,
                         _ look: StarLook, _ onStep: @escaping (Int) -> Void) -> some View {
        let shownBar: CalendarMonthBar = bar
        let seen: StarLook = look
        let colors: StarColorSet = seen.colors
        return HStack(spacing: StarSpace.sm) {
            StarIconButton(drawing: StarSymbols.previous, telling: StarWords.phrase(StarWordKey.calendarPrevious, shown: words),
                           allowed: shownBar.canGoBack) {
                onStep(-1)
            }
            StarText(words: say(shownBar.monthNameWords), which: StarTextRole.titleMedium, paint: colors.ink, look: seen)
                .frame(maxWidth: .infinity)
                .multilineTextAlignment(.center)
                .accessibilityAddTraits(.isHeader)
            StarIconButton(drawing: StarSymbols.forward, telling: StarWords.phrase(StarWordKey.calendarNext, shown: words),
                           allowed: shownBar.canGoOn) {
                onStep(1)
            }
        }
    }

    /// A child's chip, or the first, "All children"; a tap shows that child, or every child.
    static func childChip(_ chip: CalendarChildChip, _ words: StarLanguage?, _ onPick: @escaping (String?) -> Void) -> StarChip {
        let shownChip: CalendarChildChip = chip
        let saying: String = shownChip.nameText ?? StarWords.phrase(StarWordKey.calendarAllChildren, shown: words)
        return StarChip(saying: saying, marked: shownChip.isPicked) {
            onPick(shownChip.childId)
        }
    }

    /// A day's heading, "Tuesday, 5 Jan 2027", with " · Today" on the school's today, in ink then; muted otherwise.
    static func dayHeading(_ day: CalendarDayLine, _ words: StarLanguage?) -> String {
        let shownDay: CalendarDayLine = day
        let heading: String = TodayFrameKt.fillSlots(catalogued: StarWords.phrase(StarWordKey.calendarDay, shown: words),
                                                     args: [StarTimetable.dayName(Int(shownDay.weekdayIndex), words), shownDay.dateText])
        guard shownDay.isToday else { return heading }
        return TodayFrameKt.fillSlots(catalogued: StarWords.phrase(StarWordKey.calendarDayToday, shown: words), args: [heading])
    }

    /// A day: its heading, then its cards.
    @ViewBuilder
    static func dayPart(_ day: CalendarDayLine, _ say: @escaping (Words) -> String, _ words: StarLanguage?,
                        _ look: StarLook) -> some View {
        let shownDay: CalendarDayLine = day
        let seen: StarLook = look
        let colors: StarColorSet = seen.colors
        StarText(words: dayHeading(shownDay, words), which: StarTextRole.titleSmall,
                 paint: shownDay.isToday ? colors.ink : colors.textMuted, look: seen)
            .padding(.top, StarSpace.sm)
            .accessibilityAddTraits(.isHeader)
        ForEach(shownDay.cards, id: \.cardKey) { card in
            cardPart(card, say, words, seen)
        }
    }

    /// A card's title: the item's own words in their direction; an absence's days; a pickup's collector.
    static func titleOf(_ card: CalendarCard, _ say: (Words) -> String, _ words: StarLanguage?) -> String {
        let shownCard: CalendarCard = card
        if let own = shownCard.titleText {
            return own
        }
        if let given = shownCard.titleWords {
            return say(given)
        }
        guard let taker = shownCard.tail.collector else {
            return StarWords.phrase(StarWordKey.calendarPickup, shown: words)
        }
        var who: String = taker.nameText
        if let relation = taker.relationText {
            who = TodayFrameKt.fillSlots(catalogued: StarWords.phrase(StarWordKey.calendarCollectorRelation, shown: words),
                                         args: [taker.nameText, relation])
        }
        return TodayFrameKt.fillSlots(catalogued: StarWords.phrase(StarWordKey.calendarCollectedBy, shown: words), args: [who])
    }

    /// The card's line, "16:00–18:00 · Hall · Year 4": each part in the shown language, a left-to-right one kept so.
    static func lineOf(_ card: CalendarCard, _ say: (Words) -> String) -> String {
        let shownCard: CalendarCard = card
        var parts: [String] = []
        for part in shownCard.lineParts {
            let saying: String = say(part.partWords)
            parts.append(part.leftToRight ? TodayFrameKt.leftToRight(text: saying) : saying)
        }
        return StarCalendar.dotted(parts)
    }

    /// Homework's states: the one child's, "Handed in", or each named child's, with the child's name before it.
    static func statesOf(_ card: CalendarCard, _ say: (Words) -> String, _ words: StarLanguage?) -> String {
        let shownCard: CalendarCard = card
        var parts: [String] = []
        for childState in shownCard.states {
            let saying: String = say(childState.stateWords)
            if let childName = childState.nameText {
                parts.append(TodayFrameKt.fillSlots(catalogued: StarWords.phrase(StarWordKey.calendarChildState, shown: words),
                                                    args: [childName, saying]))
            } else {
                parts.append(saying)
            }
        }
        return StarCalendar.dotted(parts)
    }

    /// [parts] with " · " between them, as Android joins a card's line.
    static func dotted(_ parts: [String]) -> String {
        var together: String = ""
        for part in parts {
            together += together.isEmpty ? part : " · " + part
        }
        return together
    }

    /// One item as a family card (Android's ItemCard): its kind, its title, its line, its states, an absence's reason
    /// and, when every child shows, whose it is; one VoiceOver stop per card.
    static func cardPart(_ card: CalendarCard, _ say: @escaping (Words) -> String, _ words: StarLanguage?,
                         _ look: StarLook) -> some View {
        let shownCard: CalendarCard = card
        let seen: StarLook = look
        let colors: StarColorSet = seen.colors
        let lineText: String = lineOf(shownCard, say)
        let stateText: String = statesOf(shownCard, say, words)
        return VStack(alignment: .leading, spacing: StarSpace.xs) {
            StarText(words: say(shownCard.kindWords), which: StarTextRole.bodySmall, paint: colors.textMuted, look: seen)
            StarText(words: titleOf(shownCard, say, words), which: StarTextRole.titleMedium,
                     paint: shownCard.quiet ? colors.textMuted : colors.ink, look: seen,
                     ownDirection: shownCard.titleText != nil)
            if !lineText.isEmpty {
                StarText(words: lineText, which: StarTextRole.bodyMedium, paint: colors.ink, look: seen)
            }
            if !stateText.isEmpty {
                StarText(words: stateText, which: StarTextRole.bodySmall, paint: colors.textMuted, look: seen)
            }
            if let note = shownCard.tail.noteText {
                StarText(words: note, which: StarTextRole.bodyMedium, paint: colors.ink, look: seen, ownDirection: true)
            }
            if let whose = shownCard.tail.whoseText {
                StarText(words: whose, which: StarTextRole.bodySmall, paint: colors.textMuted, look: seen)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .modifier(StarCardFrame(friendly: seen.friendly))
        .accessibilityElement(children: .combine)
    }
}
