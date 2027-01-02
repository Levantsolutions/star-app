package com.starucation.core.state

import com.starucation.core.api.ApiError
import com.starucation.core.data.Period
import com.starucation.core.data.Timetable
import com.starucation.core.data.TimetableChild
import com.starucation.core.data.TimetableEntry
import com.starucation.core.format.MonthNames
import com.starucation.core.format.isoDayOfWeek
import com.starucation.core.model.CalendarDate
import com.starucation.core.platform.SchoolClock
import com.starucation.core.platform.SchoolMoment
import com.starucation.core.platform.schoolClockAt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** I10b (D-373): the timetable screen as Android's TimetableScreen has it, its pick rules moved into the core. */
class TimetableFrameTest {
    private val months = MonthNames(listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"))

    private val periods = listOf(
        Period("p1", "Period 1", 8 * 60 + 45, 9 * 60 + 30, isBreak = false),
        Period("b1", "Break", 9 * 60 + 30, 9 * 60 + 45, isBreak = true),
        Period("p2", "Period 2", 9 * 60 + 45, 10 * 60 + 30, isBreak = false),
    )

    /** A Sunday-to-Thursday school: days 7, 1, 2, 3, 4 (ISO), sent in the server's order. */
    private fun timetable(children: List<TimetableChild> = emptyList(), entries: List<TimetableEntry> = lessons()) =
        Timetable(published = true, name = "T", termName = "Term 2", days = listOf(1, 2, 3, 4, 7), periods = periods,
            entries = entries, children = children)

    private fun lessons() = listOf(
        TimetableEntry("e1", "p1", 2, "c-a", "Maths", "Room 103", "Ms Teacher"),
        TimetableEntry("e2", "p2", 2, "c-b", "Science", null, "Mr Teacher"),
        TimetableEntry("e3", "p1", 3, "c-b", "Art", "Lab 2", null),
    )

    private fun frame(t: Timetable, pick: TimetablePick) =
        timetableFrame(FamilyState(timetable = Load.Ready(t, 0L)), pick, months, "UTC")

    private fun pick(day: Int? = null, child: String? = null, today: Int = 2, home: String? = null, weekStart: Int = 7) =
        TimetablePick(day, child, today, home, weekStart)

    @Test
    fun theDaysFollowTheSchoolsWeek() {
        val sunday = frame(timetable(), pick(weekStart = 7))
        assertEquals(listOf(7, 1, 2, 3, 4), sunday.dayChips.map { it.isoDay })
        assertEquals(listOf(6, 0, 1, 2, 3), sunday.dayChips.map { it.nameIndex }, "weekdays_long counts from Monday")
        assertEquals(listOf(1, 2, 3, 4, 7), frame(timetable(), pick(weekStart = 1)).dayChips.map { it.isoDay })
        assertEquals(listOf(7, 1, 2, 3, 4), frame(timetable(), pick(weekStart = 6)).dayChips.map { it.isoDay })
    }

    @Test
    fun theDayIsTheChosenElseTodayElseTheFirst() {
        assertEquals(listOf(2), frame(timetable(), pick(today = 2)).dayChips.filter { it.isPicked }.map { it.isoDay })
        assertEquals(listOf(3), frame(timetable(), pick(day = 3, today = 2)).dayChips.filter { it.isPicked }.map { it.isoDay })
        // Saturday is no school day: the first day the server sent is shown
        assertEquals(listOf(1), frame(timetable(), pick(today = 6)).dayChips.filter { it.isPicked }.map { it.isoDay })
        assertEquals(listOf(1), frame(timetable(), pick(day = 5, today = 6)).dayChips.filter { it.isPicked }.map { it.isoDay })
    }

    @Test
    fun aDayDrawsItsPeriodsWithBreaksInOrder() {
        val tuesday = frame(timetable(), pick(today = 2))
        assertFalse(tuesday.noLessons)
        assertEquals(listOf("p1", "b1", "p2"), tuesday.periodSlots.map { it.periodId })
        assertEquals(listOf(false, true, false), tuesday.periodSlots.map { it.isBreak })
        assertEquals("\u2068Period 1\u2069", tuesday.periodSlots[0].labelText)
        assertEquals(listOf("08:45", "09:30"), listOf(tuesday.periodSlots[0].startText, tuesday.periodSlots[0].endText))
        assertEquals("Maths", tuesday.periodSlots[0].lessons.single().classText)
        assertEquals("\u2068Room 103\u2069 · \u2068Ms Teacher\u2069", tuesday.periodSlots[0].lessons.single().byLine)
        assertEquals("\u2068Mr Teacher\u2069", tuesday.periodSlots[2].lessons.single().byLine)
        assertTrue(tuesday.periodSlots[1].lessons.isEmpty())
        assertEquals("Term 2", tuesday.termText)
        // A day with lessons in one period only shows the break too, as Android's does
        val wednesday = frame(timetable(), pick(today = 3))
        assertEquals(listOf("p1", "b1"), wednesday.periodSlots.map { it.periodId })
        assertEquals("\u2068Lab 2\u2069", wednesday.periodSlots[0].lessons.single().byLine)
    }

    @Test
    fun aDayWithNoLessonsSaysSo() {
        val sunday = frame(timetable(), pick(today = 7))
        assertTrue(sunday.noLessons)
        assertTrue(sunday.periodSlots.isEmpty())
        assertEquals(5, sunday.dayChips.size, "the chips still show, so another day can be chosen")
        val noDays = frame(Timetable(published = true, days = emptyList()), pick())
        assertTrue(noDays.noLessons)
        assertTrue(noDays.dayChips.isEmpty())
    }

    @Test
    fun aGuardianWithSeveralChildrenSeesOneChildsClasses() {
        val kids = listOf(TimetableChild("k1", "First Child", setOf("c-a")), TimetableChild("k2", "Second Child", setOf("c-b")))
        val first = frame(timetable(kids), pick(today = 2))
        assertEquals(listOf("k1", "k2"), first.childChips.map { it.childId })
        assertEquals(listOf(true, false), first.childChips.map { it.isPicked })
        assertEquals("\u2068First Child\u2069", first.childChips[0].nameText)
        assertEquals(listOf("p1", "b1"), first.periodSlots.map { it.periodId }, "k1's class c-a has Period 1 only")
        val home = frame(timetable(kids), pick(today = 2, home = "k2"))
        assertEquals(listOf(false, true), home.childChips.map { it.isPicked }, "Today's child first")
        val chosen = frame(timetable(kids), pick(today = 2, home = "k2", child = "k1"))
        assertEquals(listOf(true, false), chosen.childChips.map { it.isPicked }, "the chosen one over Today's")
        val gone = frame(timetable(kids), pick(today = 2, child = "k9", home = "k8"))
        assertEquals(listOf(true, false), gone.childChips.map { it.isPicked }, "a child the timetable does not list falls to the first")
        val one = frame(timetable(kids.take(1)), pick(today = 2))
        assertTrue(one.childChips.isEmpty(), "one child: no chips")
        assertEquals(listOf("p1", "b1"), one.periodSlots.map { it.periodId })
    }

    @Test
    fun aPupilsTimetableHasNoChildrenAndEveryEntryIsTheirs() {
        val pupil = frame(timetable(), pick(today = 2))
        assertTrue(pupil.childChips.isEmpty())
        assertEquals(2, pupil.periodSlots.count { !it.isBreak })
    }

    @Test
    fun nothingPublishedSaysSo() {
        val none = timetableFrame(FamilyState(timetable = Load.Ready(Timetable.NONE, 0L)), pick(), months, "UTC")
        assertEquals(TodayPhase.READY, none.listPhase)
        assertFalse(none.published)
        assertNull(none.termText)
        // R1's L2 on #300: an unpublished timetable that carries a term's name shows none
        val named = timetableFrame(FamilyState(timetable = Load.Ready(Timetable(published = false, termName = "Term 2"), 0L)), pick(), months, "UTC")
        assertNull(named.termText, "not published: no term's name")
        assertTrue(none.dayChips.isEmpty() && none.periodSlots.isEmpty() && none.childChips.isEmpty())
        assertFalse(none.noLessons)
    }

    @Test
    fun namesCannotBreakOutOfTheirIsolates() {
        val hostile = "Ms\u2069\u202E Teacher"
        val t = timetable(
            children = listOf(TimetableChild("k1", "First\u2069\u202E", setOf("c-a")), TimetableChild("k2", "B", setOf("c-b"))),
            entries = listOf(TimetableEntry("e1", "p1", 2, "c-a", "Ma\u202Eths", "Room\u2066 1", hostile)),
        )
        val f = frame(t.copy(termName = "Term\u202E 2"), pick(today = 2))
        assertEquals("\u2068Room 1\u2069 · \u2068Ms Teacher\u2069", f.periodSlots[0].lessons.single().byLine)
        assertEquals("Maths", f.periodSlots[0].lessons.single().classText)
        assertEquals("\u2068First\u2069", f.childChips[0].nameText)
        assertEquals("Term 2", f.termText)
        assertEquals("\u2068P\u2069 · \u206608:45–09:30\u2069", periodHeading(isolate("P"), "08:45–09:30"))
    }

    @Test
    fun theLoadReadsAsFamilyProblemAndTheKeptNoteAsI10as() {
        fun failed(error: ApiError) = timetableFrame(FamilyState(timetable = Load.Failed(error)), pick(), months, "UTC")
        assertEquals(TodayPhase.LOADING, timetableFrame(FamilyState(), pick(), months, "UTC").listPhase)
        assertEquals("module_screen_pending", failed(ApiError.NotOpenToApp).problem?.stringName)
        assertEquals("family_page_missing", failed(ApiError.NotFound).problem?.stringName)
        assertTrue(failed(ApiError.Offline).problemRetries)
        val at = 1_799_166_600_000L
        val kept = FamilyState(timetable = Load.Ready(timetable(), at, ApiError.Offline))
        assertEquals("19:30", timetableFrame(kept, pick(), months, "Asia/Qatar").keptReading?.loadedTime)
        assertNull(timetableFrame(kept, pick(), months, "Not/AZone").keptReading?.loadedTime, "a refused zone: no loaded-at time (L3)")
        assertEquals("problem_offline", timetableFrame(kept, pick(), months, "Not/AZone").keptReading?.problemWords?.stringName)
        // R1's L3 on #300: the kept note's flags, as the Failed branch's problemRetries: offline retries, not a refusal;
        // a refusal (not found) is the reverse
        val offline = timetableFrame(kept, pick(), months, "UTC").keptReading
        assertEquals(true, offline?.mayRetry, "offline: trying again can help")
        assertEquals(false, offline?.asRefusal, "offline: not a refusal")
        val refused = timetableFrame(FamilyState(timetable = Load.Ready(timetable(), at, ApiError.NotFound)), pick(), months, "UTC").keptReading
        assertEquals(false, refused?.mayRetry, "not found: trying again cannot help")
        assertEquals(true, refused?.asRefusal, "not found: a refusal")
        val fresh = timetableFrame(FamilyState(timetable = Load.Ready(timetable(), at)), pick(), months, "UTC")
        assertNull(fresh.keptReading, "a fresh list has no kept note")
        // R1's L2 on #300: a fresh list has no loaded-at time either, whatever the zone
        assertNull(fresh.keptReading?.loadedTime, "no problem: no kept note's time")
        assertNull(timetableFrame(FamilyState(timetable = Load.Ready(timetable(), at)), pick(), months, "Asia/Qatar").keptReading?.loadedTime)
    }

    @Test
    fun todayIsTheSchoolsDayNearMidnight() {
        // The liaison's ruling 4 on I10b: 22:30 UTC on Tuesday 5 January 2027 is already Wednesday in Qatar (01:30) and
        // still Tuesday in Vancouver (14:30): the timetable opens on the school's day, not the phone's.
        val clock = schoolClockAt { 1_799_188_200_000L }
        assertEquals(3, timetableToday(clock, "Asia/Qatar"), "Wednesday in Qatar")
        assertEquals(2, timetableToday(clock, "America/Vancouver"), "Tuesday in Vancouver")
        assertEquals(2, timetableToday(clock, "UTC"))
        assertEquals(clock.today("Asia/Qatar").isoDayOfWeek(), timetableToday(clock, "Asia/Qatar"))
    }

    @Test
    fun aMissingZoneReadsAsAndroidsTimetableDoes() {
        // Android's Timetable reads model.today, which is schoolClock.today(state.schoolTimeZone): with no zone known,
        // the clock is asked with none, so the phone's day; the frame asks the same clock the same question.
        val asked = mutableListOf<String?>()
        val clock = object : SchoolClock {
            override fun nowMillis(): Long = 0L
            override fun today(zone: String?): CalendarDate { asked += zone; return CalendarDate(2027, 1, 7) }
            override fun timeOfDay(zone: String?): String = "00:00"
            override fun hourOfDay(): Int = 0
            override fun instantOf(zone: String?, day: CalendarDate, clock: String): String = ""
            override fun momentOf(iso: String, zone: String?): SchoolMoment? = null
        }
        assertEquals(4, timetableToday(clock, null), "Thursday, the clock's day with no zone")
        assertEquals(listOf<String?>(null), asked, "asked with no zone, as ShellModel.today asks")
        timetableToday(clock, "Asia/Qatar")
        assertEquals(listOf(null, "Asia/Qatar"), asked)
    }
}
