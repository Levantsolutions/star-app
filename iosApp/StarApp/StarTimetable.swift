import StarCore
import SwiftUI

/// The timetable (I10b, D-373; Android's TimetableScreen, Timetable.kt:55-167) from the shared core's frame: the title,
/// the kept note, a loading block or why it did not load, "not published", the term's name, the child chips when there
/// are several, the day chips in the school's week order, and the chosen day's periods and breaks, or "no lessons".
/// The day and the child chosen live in this view's state only, as Android's `remember`: never kept.
struct StarTimetableView: View {
    let shell: IosShell
    let shown: StarLanguage?
    /// The shell's change count: a new value draws the timetable again from the shell's state.
    let tick: Int
    /// The ISO day chosen on a chip; 0 until one is (the frame then opens on the school's today).
    @State private var pickedDay: Int = 0
    @State private var pickedChild: String? = nil
    @Environment(\.colorScheme) private var scheme
    @Environment(\.locale) private var region
    @Environment(\.starTheme) private var chosenTheme

    var body: some View {
        let here: IosShell = shell
        let words: StarLanguage? = shown
        let family: Bool = here.familyFace
        let look: StarLook = StarLook.reading(scheme, region, friendly: family, theme: chosenTheme)
        let colors: StarColorSet = look.colors
        let week: TimetableFrame = here.timetable(months: StarToday.monthsShort(words),
                                                  datePattern: StarWords.phrase(StarWordKey.dateDayMonthYear, shown: words),
                                                  chosenDay: Int32(pickedDay), chosenChild: pickedChild)
        let say: (Words) -> String = { given in StarWords.resolve(given, shown: words, place: region) }
        ScrollView {
            VStack(alignment: .leading, spacing: StarSpace.md) {
                StarText(words: StarWords.phrase(StarWordKey.moduleTimetable, shown: words),
                         which: StarTextRole.headlineSmall, paint: colors.ink, look: look)
                    .accessibilityAddTraits(.isHeader)
                if let kept = week.keptReading {
                    let retry: (() async -> Void)? = kept.mayRetry ? { _ = try? await here.refreshTimetable() } : nil
                    StarErrorState(saying: StarAnnouncements.keptWords(say(kept.problemWords), kept.loadedTime, words),
                                   asInfo: kept.asRefusal,
                                   retryLabel: StarWords.phrase(StarWordKey.attendanceTryAgain, shown: words),
                                   friendly: family, onRetry: retry)
                }
                if week.listPhase == TodayPhase.loading {
                    StarLoadingBlock(rows: 3, look: look)
                } else if week.listPhase == TodayPhase.failed, let trouble = week.problem {
                    let retry: (() async -> Void)? = week.problemRetries ? { _ = try? await here.refreshTimetable() } : nil
                    StarErrorState(saying: say(trouble), asInfo: week.problemIsRefusal,
                                   retryLabel: StarWords.phrase(StarWordKey.attendanceTryAgain, shown: words),
                                   friendly: family, onRetry: retry)
                } else if !week.published {
                    StarTimetable.centred(StarWords.phrase(StarWordKey.timetableNone, shown: words), look)
                } else {
                    if let term = week.termText {
                        StarText(words: term, which: StarTextRole.bodySmall, paint: colors.textMuted, look: look,
                                 ownDirection: true)
                    }
                    if !week.childChips.isEmpty {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: StarSpace.sm) {
                                ForEach(week.childChips, id: \.childId) { chip in
                                    StarTimetable.childChip(chip) { picked in
                                        pickedChild = picked
                                    }
                                }
                            }
                        }
                    }
                    if !week.dayChips.isEmpty {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: StarSpace.sm) {
                                ForEach(week.dayChips, id: \.isoDay) { chip in
                                    StarTimetable.dayChip(chip, words) { picked in
                                        pickedDay = picked
                                    }
                                }
                            }
                        }
                    }
                    if week.noLessons {
                        StarTimetable.centred(StarWords.phrase(StarWordKey.timetableNoLessons, shown: words), look)
                    }
                    ForEach(week.periodSlots, id: \.periodId) { slot in
                        StarTimetable.slotPart(slot, words, look)
                    }
                }
            }
            .padding(StarSpace.lg)
        }
        .task {
            // As Android's LaunchedEffect: the timetable is read again each time the screen opens.
            _ = try? await here.refreshTimetable()
        }
    }
}

/// The timetable's parts, each from the frame the core built.
enum StarTimetable {
    /// `weekdays_long`'s name at [index], Monday 0 to Sunday 6, in the shown language.
    static func dayName(_ slot: Int, _ words: StarLanguage?) -> String {
        let keys: [StarWordKey] = [
            StarWordKey.weekdaysLong0, StarWordKey.weekdaysLong1, StarWordKey.weekdaysLong2, StarWordKey.weekdaysLong3,
            StarWordKey.weekdaysLong4, StarWordKey.weekdaysLong5, StarWordKey.weekdaysLong6,
        ]
        guard slot >= 0 && slot < keys.count else { return "" }
        return StarWords.phrase(keys[slot], shown: words)
    }

    /// A child's chip: the child's name isolated; a tap shows that child.
    static func childChip(_ chip: TimetableChildChip, _ onPick: @escaping (String) -> Void) -> StarChip {
        let shownChip: TimetableChildChip = chip
        return StarChip(saying: shownChip.nameText, marked: shownChip.isPicked) {
            onPick(shownChip.childId)
        }
    }

    /// A day's chip: the day's name in the shown language; a tap shows that day.
    static func dayChip(_ chip: TimetableDayChip, _ words: StarLanguage?, _ onPick: @escaping (Int) -> Void) -> StarChip {
        let shownChip: TimetableDayChip = chip
        return StarChip(saying: dayName(Int(shownChip.nameIndex), words), marked: shownChip.isPicked) {
            onPick(Int(shownChip.isoDay))
        }
    }

    /// A period's heading: its label and its times, left to right (Android's PeriodCard and BreakLine).
    static func heading(_ slot: TimetableSlot, _ words: StarLanguage?) -> String {
        let shownSlot: TimetableSlot = slot
        let times: String = TodayFrameKt.fillSlots(catalogued: StarWords.phrase(StarWordKey.timetableTimes, shown: words),
                                                   args: [shownSlot.startText, shownSlot.endText])
        return TimetableFrameKt.periodHeading(labelText: shownSlot.labelText, times: times)
    }

    /// A message centred on its own, as Android's CenteredMessage.
    static func centred(_ saying: String, _ look: StarLook) -> some View {
        let seen: StarLook = look
        let colors: StarColorSet = seen.colors
        return StarText(words: saying, which: StarTextRole.bodyMedium, paint: colors.textMuted, look: seen)
            .frame(maxWidth: .infinity)
            .multilineTextAlignment(.center)
    }

    /// One lesson: its class in its own direction, then its room and teacher.
    @ViewBuilder
    static func lessonPart(_ lesson: TimetableLessonLine, _ look: StarLook) -> some View {
        let shownLesson: TimetableLessonLine = lesson
        let seen: StarLook = look
        let colors: StarColorSet = seen.colors
        StarText(words: shownLesson.classText, which: StarTextRole.titleMedium, paint: colors.ink, look: seen,
                 ownDirection: true)
        if !shownLesson.byLine.isEmpty {
            StarText(words: shownLesson.byLine, which: StarTextRole.bodyMedium, paint: colors.ink, look: seen)
        }
    }

    /// A break as a quiet line, a period as a card with its lessons; one VoiceOver stop per card.
    @ViewBuilder
    static func slotPart(_ slot: TimetableSlot, _ words: StarLanguage?, _ look: StarLook) -> some View {
        let shownSlot: TimetableSlot = slot
        let seen: StarLook = look
        let colors: StarColorSet = seen.colors
        if shownSlot.isBreak {
            StarText(words: heading(shownSlot, words), which: StarTextRole.bodySmall, paint: colors.textMuted, look: seen)
                .padding(.horizontal, StarSpace.lg)
        } else {
            VStack(alignment: .leading, spacing: StarSpace.xs) {
                StarText(words: heading(shownSlot, words), which: StarTextRole.bodySmall, paint: colors.textMuted, look: seen)
                ForEach(0..<shownSlot.lessons.count, id: \.self) { at in
                    lessonPart(shownSlot.lessons[at], seen)
                }
            }
            .modifier(StarCardFrame(friendly: seen.friendly))
            .accessibilityElement(children: .combine)
        }
    }
}
