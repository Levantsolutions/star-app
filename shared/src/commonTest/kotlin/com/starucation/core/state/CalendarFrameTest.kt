package com.starucation.core.state

import com.starucation.core.api.ApiError
import com.starucation.core.data.CalendarItem
import com.starucation.core.data.CalendarMonth
import com.starucation.core.data.Child
import com.starucation.core.data.HomeworkState
import com.starucation.core.data.MonthId
import com.starucation.core.data.WorkState
import com.starucation.core.format.MonthNames
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import com.starucation.core.platform.schoolClockAt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** I10c (D-374): the calendar as Android's CalendarScreen has it, each time in the school's zone. */
class CalendarFrameTest {
    private val months = MonthNames(listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"))
    private val today = CalendarDate(2027, 1, 5)
    private val first = Child("k1", "First Child", "Year 4")
    private val second = Child("k2", "Second Child", "Year 2")
    private val jan5 = CalendarDate(2027, 1, 5)
    private val jan6 = CalendarDate(2027, 1, 6)

    private fun view(children: List<Child> = listOf(first, second), chosen: String? = null, zone: String? = "UTC") =
        CalendarView(children, chosen, zone, today, schoolClockAt { 0L }, months, ", ")

    private fun event(key: String = "event:e1", days: List<CalendarDate> = listOf(jan5), start: String = "2027-01-05T16:00:00Z",
                      end: String = "2027-01-05T18:00:00Z", cancelled: Boolean = false, children: List<String> = listOf("k1")) =
        CalendarItem.Event(key, "e1", days, children, "Winter\u202E concert", "Hall", start, end, cancelled, "Year 4")

    private fun homework(states: List<HomeworkState>) = CalendarItem.Homework(
        "homework:h1", "h1", listOf(jan6), states.mapNotNull { it.childId }, "Reading log", "2027-01-06T15:30:00Z", "Year 4", "English", states,
    )

    private val payment = CalendarItem.Payment("payment:p1", "p1", listOf(jan6), listOf("k1"), "INV-7", "Trip", "2027-01-06",
        Money(2500, "CAD"), canPay = true)

    private fun month(items: List<CalendarItem>, truncated: Boolean = false) =
        CalendarMonth(MonthId(2027, 1), today, CalendarDate(2027, 1, 1), CalendarDate(2027, 1, 31), items, truncated)

    private fun ready(items: List<CalendarItem>, truncated: Boolean = false) =
        FamilyState(calendar = Load.Ready(month(items, truncated), 0L))

    @Test
    fun theMonthBarIsBoundedAtTwelveMonthsEitherSide() {
        val now = calendarFrame(ready(emptyList()), view())
        assertEquals("calendar_month", now.monthBar.monthNameWords.stringName)
        assertEquals(listOf("Jan", "2027"), now.monthBar.monthNameWords.args)
        assertTrue(now.monthBar.canGoBack && now.monthBar.canGoOn)
        fun at(m: MonthId) = calendarFrame(FamilyState(calendarMonth = m), view()).monthBar
        assertTrue(at(MonthId(2027, 12)).canGoOn, "eleven months on can go on")
        assertFalse(at(MonthId(2028, 1)).canGoOn, "twelve months on is the last")
        assertTrue(at(MonthId(2028, 1)).canGoBack)
        assertFalse(at(MonthId(2026, 1)).canGoBack, "twelve months back is the first")
        assertEquals(listOf("Jan", "2026"), at(MonthId(2026, 1)).monthNameWords.args)
        assertEquals(MonthId(2026, 3), calendarShownMonth(FamilyState(calendarMonth = MonthId(2026, 3)), today))
        assertEquals(MonthId(2027, 1), calendarShownMonth(FamilyState(), today), "the school's current month by default")
        assertEquals(MonthId(2027, 2), calendarMonthStep(FamilyState(), today, 1))
        assertEquals(MonthId(2026, 12), calendarMonthStep(FamilyState(), today, -1))
        assertNull(calendarMonthStep(FamilyState(), today, 0), "no step moves nothing")
        assertEquals(MonthId(2028, 1), calendarMonthStep(FamilyState(calendarMonth = MonthId(2027, 12)), today, 1))
        assertNull(calendarMonthStep(FamilyState(calendarMonth = MonthId(2028, 1)), today, 1), "no step past twelve on")
        assertEquals(MonthId(2027, 12), calendarMonthStep(FamilyState(calendarMonth = MonthId(2028, 1)), today, -1))
        assertNull(calendarMonthStep(FamilyState(calendarMonth = MonthId(2026, 1)), today, -1), "no step past twelve back")
        assertEquals(MonthId(2026, 1), calendarMonthStep(FamilyState(calendarMonth = MonthId(2026, 2)), today, -1))
    }

    @Test
    fun theChipsShowForSeveralChildrenOnly() {
        val all = calendarFrame(ready(emptyList()), view())
        assertEquals(listOf(null, "k1", "k2"), all.childChips.map { it.childId })
        assertEquals(listOf(true, false, false), all.childChips.map { it.isPicked })
        assertEquals(listOf(null, "\u2068First Child\u2069", "\u2068Second Child\u2069"), all.childChips.map { it.nameText })
        assertEquals(listOf(false, false, true), calendarFrame(ready(emptyList()), view(chosen = "k2")).childChips.map { it.isPicked })
        assertEquals(listOf(true, false, false), calendarFrame(ready(emptyList()), view(chosen = "k9")).childChips.map { it.isPicked },
            "a child who is not the family's shows every child")
        assertTrue(calendarFrame(ready(emptyList()), view(children = listOf(first))).childChips.isEmpty())
        assertTrue(calendarFrame(FamilyState(), view()).childChips.isEmpty(), "no chips while the month loads")
    }

    @Test
    fun theDaysComeInOrderWithTodayMarked() {
        val f = calendarFrame(ready(listOf(payment, event())), view())
        assertEquals(listOf("2027-01-05", "2027-01-06"), f.days.map { it.dayKey })
        assertEquals(listOf(true, false), f.days.map { it.isToday })
        assertEquals(listOf(1, 2), f.days.map { it.weekdayIndex }, "Tuesday and Wednesday, Monday 0")
        assertEquals("5 Jan 2027", f.days[0].dateText)
        assertFalse(f.isEmpty)
    }

    @Test
    fun anEventReadsItsTimesInTheSchoolsZone() {
        val card = calendarFrame(ready(listOf(event())), view(zone = "Asia/Qatar")).days.single().cards.single()
        assertEquals("calendar_event", card.kindWords.stringName)
        assertEquals("Winter concert", card.titleText, "the title's bidi controls are out")
        assertFalse(card.quiet)
        assertEquals("timetable_times", card.lineParts[0].partWords.stringName)
        assertEquals(listOf("19:00", "21:00"), card.lineParts[0].partWords.args, "16:00 UTC is 19:00 in Qatar")
        assertTrue(card.lineParts[0].leftToRight)
        assertEquals(listOf("\u2068Hall\u2069", "\u2068Year 4\u2069"), card.lineParts.drop(1).map { it.partWords.args.single() })
        // Over two days, the dates and times; cancelled, quiet
        val span = calendarFrame(ready(listOf(event(days = listOf(jan5, jan6), end = "2027-01-06T10:00:00Z", cancelled = true))), view())
            .days[0].cards.single()
        assertEquals("calendar_event_cancelled", span.kindWords.stringName)
        assertTrue(span.quiet)
        assertEquals("calendar_event_span", span.lineParts[0].partWords.stringName)
        assertEquals(listOf("5 Jan 2027 \u206616:00\u2069", "6 Jan 2027 \u206610:00\u2069"), span.lineParts[0].partWords.args)
        assertFalse(span.lineParts[0].leftToRight)
    }

    @Test
    fun aRefusedZoneOrNoInstantGivesNoTimes() {
        // D-371: a zone that is not a region name gives no time, never the phone's
        val refused = calendarFrame(ready(listOf(event())), view(zone = "Not/AZone")).days.single().cards.single()
        assertEquals(listOf("\u2068Hall\u2069", "\u2068Year 4\u2069"), refused.lineParts.map { it.partWords.args.single() })
        val noInstant = calendarFrame(ready(listOf(event(start = "soon"))), view()).days.single().cards.single()
        assertEquals(2, noInstant.lineParts.size)
        val due = calendarFrame(ready(listOf(homework(listOf(HomeworkState("k1", WorkState.TODO))))), view(zone = "Not/AZone"))
        assertTrue(due.days.single().cards.single().lineParts.none { it.partWords.stringName == "today_due" })
    }

    @Test
    fun homeworkNamesEachChildsStateWhenEveryChildShows() {
        val h = homework(listOf(HomeworkState("k1", WorkState.TODO), HomeworkState("k2", WorkState.HANDED_IN)))
        val all = calendarFrame(ready(listOf(h)), view()).days.single().cards.single()
        assertEquals("calendar_homework", all.kindWords.stringName)
        assertEquals(listOf("\u2068English\u2069", "\u2068Year 4\u2069"), all.lineParts.take(2).map { it.partWords.args.single() })
        assertEquals("today_due", all.lineParts[2].partWords.stringName)
        assertEquals(listOf("\u206615:30\u2069"), all.lineParts[2].partWords.args)
        assertEquals(listOf("\u2068First Child\u2069", "\u2068Second Child\u2069"), all.states.map { it.nameText })
        assertEquals(listOf("calendar_state_todo", "homework_handed_in"), all.states.map { it.stateWords.stringName })
        assertNull(all.tail.whoseText, "homework names each child beside the state, so no whose line")
        val one = calendarFrame(ready(listOf(h)), view(chosen = "k2")).days.single().cards.single()
        assertEquals(listOf(null), one.states.map { it.nameText })
        assertEquals(listOf("homework_handed_in"), one.states.map { it.stateWords.stringName })
        val only = calendarFrame(ready(listOf(homework(listOf(HomeworkState("k1", WorkState.GRADED))))), view(children = listOf(first)))
        assertEquals(listOf("calendar_state_graded"), only.days.single().cards.single().states.map { it.stateWords.stringName })
        assertEquals(listOf(null), only.days.single().cards.single().states.map { it.nameText }, "an only child is not named")
    }

    @Test
    fun everyWorkStateHasItsWords() {
        assertEquals(listOf("calendar_state_todo", "calendar_state_started", "homework_handed_in", "calendar_state_graded", "calendar_state_missing"),
            WorkState.entries.map { workStateWords(it).stringName })
    }

    @Test
    fun aPaymentAbsenceAndPickupDrawTheirParts() {
        val absence = CalendarItem.Absence("absence:a1", "a1", listOf(jan5, jan6), listOf("k2"), jan5, jan6, "Dentist\u202E", "approved")
        val oneDay = CalendarItem.Absence("absence:a2", "a2", listOf(jan6), listOf("k2"), jan6, jan6, " ", "approved")
        val pickup = CalendarItem.Pickup("pickup:c1", "c1", listOf(jan6), listOf("k1"), jan6, "Aunt Sam", "aunt", "approved")
        val f = calendarFrame(ready(listOf(payment, absence, oneDay, pickup)), view())
        val pay = f.days[1].cards.first { it.cardKey.endsWith("payment:p1") }
        assertEquals("Trip", pay.titleText)
        assertEquals(listOf(true, true), pay.lineParts.map { it.leftToRight })
        assertEquals("INV-7", pay.lineParts[1].partWords.args.single())
        val span = f.days[0].cards.single()
        assertEquals("calendar_absence", span.kindWords.stringName)
        assertEquals("calendar_event_span", span.titleWords?.stringName)
        assertEquals(listOf("5 Jan 2027", "6 Jan 2027"), span.titleWords?.args)
        assertEquals("Dentist", span.tail.noteText)
        val single = f.days[1].cards.first { it.cardKey.endsWith("absence:a2") }
        assertEquals(listOf("6 Jan 2027"), single.titleWords?.args)
        assertNull(single.tail.noteText, "a blank reason shows none")
        val collect = f.days[1].cards.first { it.cardKey.endsWith("pickup:c1") }
        assertEquals("calendar_pickup", collect.kindWords.stringName)
        assertEquals("\u2068Aunt Sam\u2069", collect.tail.collector?.nameText)
        assertEquals("\u2068aunt\u2069", collect.tail.collector?.relationText)
    }

    @Test
    fun theWhoseLineShowsOnlyWhenEveryChildShows() {
        val f = calendarFrame(ready(listOf(payment, event(children = listOf("k1", "k2")))), view())
        assertEquals("\u2068First Child\u2069, \u2068Second Child\u2069", f.days[0].cards.single().tail.whoseText)
        assertEquals("\u2068First Child\u2069", f.days[1].cards.single().tail.whoseText)
        assertNull(calendarFrame(ready(listOf(payment)), view(chosen = "k1")).days.single().cards.single().tail.whoseText)
        assertNull(calendarFrame(ready(listOf(payment)), view(children = listOf(first))).days.single().cards.single().tail.whoseText)
        // A chosen child sees their own items and those with no child; not another child's
        val chosen = calendarFrame(ready(listOf(payment, event(children = listOf("k2")))), view(chosen = "k2"))
        assertEquals(listOf("2027-01-05"), chosen.days.map { it.dayKey })
    }

    @Test
    fun loadingFailureKeptTruncatedAndEmpty() {
        assertEquals(TodayPhase.LOADING, calendarFrame(FamilyState(), view()).listPhase)
        assertFalse(calendarFrame(FamilyState(), view()).isEmpty)
        val failed = calendarFrame(FamilyState(calendar = Load.Failed(ApiError.NotOpenToApp)), view())
        assertEquals(TodayPhase.FAILED, failed.listPhase)
        assertEquals("module_screen_pending", failed.problem?.stringName)
        assertTrue(failed.problemIsRefusal)
        assertEquals("family_page_missing", calendarFrame(FamilyState(calendar = Load.Failed(ApiError.NotFound)), view()).problem?.stringName)
        assertTrue(calendarFrame(FamilyState(calendar = Load.Failed(ApiError.Offline)), view()).problemRetries)
        val kept = calendarFrame(FamilyState(calendar = Load.Ready(month(emptyList()), 1_799_166_600_000L, ApiError.Offline)), view(zone = "Asia/Qatar"))
        assertEquals("19:30", kept.keptReading?.loadedTime)
        assertNull(calendarFrame(ready(emptyList()), view()).keptReading)
        assertTrue(calendarFrame(ready(emptyList(), truncated = true), view()).truncated)
        assertTrue(calendarFrame(ready(emptyList()), view()).isEmpty)
    }
}
