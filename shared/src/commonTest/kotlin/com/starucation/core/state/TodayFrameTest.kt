package com.starucation.core.state

import com.starucation.core.api.ApiError
import com.starucation.core.capability.Module
import com.starucation.core.data.Child
import com.starucation.core.data.Lesson
import com.starucation.core.data.TodayItem
import com.starucation.core.data.TodaySnapshot
import com.starucation.core.format.MonthNames
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Me
import com.starucation.core.model.Money
import com.starucation.core.model.Role
import com.starucation.core.nav.BottomItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** I9b2b (D-348): Today's lines, as Android's Home.kt has them, and which open while their modules are not built. */
class TodayFrameTest {
    private val months = MonthNames(listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"))
    private val day = CalendarDate(2026, 12, 29)

    private fun item(kind: TodayItem.Kind, id: String, target: Module, count: Int = 1, amount: Money? = null, due: CalendarDate? = null) =
        TodayItem(kind, id, "Title $id", "Detail $id", count, due, amount, target)

    private fun state(items: List<TodayItem>, lessons: List<Lesson> = emptyList(), children: List<Child> = emptyList(), name: String = "Ms Laila Brennan") =
        ShellState(
            me = Me("u1", name, Role.GUARDIAN, "River School", null, "river"),
            children = children, selectedChild = children.firstOrNull()?.id,
            today = Load.Ready(TodaySnapshot(day, items, lessons), 0L),
        )

    @Test
    fun theGreetingTakesTheNameRuleAndTheHour() {
        assertEquals("Ms Laila", greetingName("Ms Laila Brennan"))
        assertEquals("أ. هالة", greetingName("أ. هالة المنصور"))
        assertEquals("Chloe", greetingName("Chloe Hughes"))
        assertEquals("", greetingName(null))
        assertEquals("home_greeting_morning", greeting("Chloe Hughes", 9).stringName)
        assertEquals("home_greeting_afternoon", greeting("Chloe Hughes", 12).stringName)
        assertEquals("home_greeting_evening", greeting("Chloe Hughes", 18).stringName)
        assertEquals(listOf("\u2068Chloe\u2069"), greeting("Chloe Hughes", 9).args)
        assertEquals("today_title", greeting(" ", 9).stringName)
    }

    @Test
    fun needsYouTodayShowsThreeAndTheRestAsMore() {
        val items = listOf(
            item(TodayItem.Kind.TO_SIGN, "s1", Module.SIGNATURES, due = day),
            item(TodayItem.Kind.TO_PAY, "p1", Module.FEES, amount = Money(125_000, "QAR")),
            item(TodayItem.Kind.FORM_TO_FILL, "f1", Module.FORMS),
            item(TodayItem.Kind.APPROVALS_WAITING, "a1", Module.APPROVALS, count = 4),
            item(TodayItem.Kind.UNREAD_MESSAGES, "m1", Module.MESSAGES, count = 2),
        )
        val frame = todayFrame(state(items), Role.GUARDIAN, 9, months, built = setOf(Module.TODAY))
        assertEquals(TodayPhase.READY, frame.todayPhase)
        assertEquals(listOf("home_need_sign", "home_need_pay", "home_need_fill"), frame.needs.map { it.lineWords.stringName })
        assertEquals(listOf("\u2068Title s1\u2069"), frame.needs[0].lineWords.args)
        assertEquals("today_due", frame.needs[0].lineDetail.single().stringName)
        assertEquals(listOf("29 Dec 2026"), frame.needs[0].lineDetail.single().args)
        assertEquals("\u2066QAR 1,250.00\u2069", frame.needs[1].lineDetail.single().args.single())
        assertEquals("home_need_more", frame.needsMore?.stringName)
        assertEquals(1, frame.needsMore?.count)
        // Nothing of Needs is built, so nothing opens, and there is no amber button.
        assertTrue(frame.needs.none { it.opens })
        assertNull(frame.amberWords)
        assertFalse(frame.allClear)
        assertEquals(listOf("today_unread_messages"), frame.comingUp.map { it.lineWords.stringName })
        assertEquals(2, frame.comingUp.single().lineWords.count)
    }

    @Test
    fun theButtonAndTheTapsComeWithTheirModules() {
        val items = listOf(item(TodayItem.Kind.TO_SIGN, "s1", Module.SIGNATURES), item(TodayItem.Kind.HOMEWORK_DUE, "h1", Module.HOMEWORK))
        val frame = todayFrame(state(items), Role.GUARDIAN, 9, months, built = setOf(Module.TODAY, Module.SIGNATURES))
        assertEquals("home_action_sign", frame.amberWords?.stringName)
        assertEquals("s1", frame.actionLine?.itemId)
        assertTrue(frame.needs.single().opens)
        assertFalse(frame.comingUp.single().opens)
        assertNull(frame.comingUp.single().lineLabel)  // homework with no due date: no label, as Android's todayText
        assertEquals(listOf("Detail h1"), frame.comingUp.single().lineDetail.map { it.args.single() })
    }

    @Test
    fun allClearOnlyWhenTheDayIsReadAndNothingWaits() {
        assertTrue(todayFrame(state(emptyList()), Role.GUARDIAN, 9, months, setOf(Module.TODAY)).allClear)
        val loading = ShellState(me = Me("u1", "Chloe Hughes", Role.GUARDIAN, "River School", null, "river"))
        val frame = todayFrame(loading, Role.GUARDIAN, 9, months, setOf(Module.TODAY))
        assertEquals(TodayPhase.LOADING, frame.todayPhase)
        assertFalse(frame.allClear)
        val failed = loading.copy(today = Load.Failed(ApiError.Offline))
        val failedFrame = todayFrame(failed, Role.GUARDIAN, 9, months, setOf(Module.TODAY))
        assertEquals(TodayPhase.FAILED, failedFrame.todayPhase)
        assertEquals("problem_offline", failedFrame.problem?.stringName)
        assertTrue(failedFrame.problemRetries)
        assertFalse(failedFrame.problemIsRefusal)
        assertEquals("problem_screen_unavailable", loadProblemWords(ApiError.NotFound).stringName)
        assertTrue(isRefusal(ApiError.Forbidden(null)))
        assertEquals("problem_screen_busy", loadProblemWords(ApiError.TooManyRequests(5)).stringName)
    }

    @Test
    fun childrenChipsOnlyForAGuardianWithMoreThanOne() {
        val two = listOf(Child("c1", "Ava Hughes", "Grade 4A"), Child("c2", "Leo Hughes", "Grade 5B"))
        val frame = todayFrame(state(emptyList(), children = two), Role.GUARDIAN, 9, months, setOf(Module.TODAY))
        assertEquals(listOf("c1", "c2"), frame.children.map { it.id })
        assertEquals(listOf(true, false), frame.children.map { it.isChosen })
        assertTrue(todayFrame(state(emptyList(), children = two.take(1)), Role.GUARDIAN, 9, months, setOf(Module.TODAY)).children.isEmpty())
        assertTrue(todayFrame(state(emptyList(), children = two), Role.TEACHER, 9, months, setOf(Module.TODAY)).children.isEmpty())
    }

    @Test
    fun lessonsShowTheirTimesAndOpenTheTimetableOnlyWhenBuilt() {
        val lessons = listOf(Lesson("08:00", "08:45", "Maths", "R2", "Mr Leo Brooks"))
        val frame = todayFrame(state(emptyList(), lessons), Role.STUDENT, 9, months, setOf(Module.TODAY))
        val row = frame.lessons.single()
        assertEquals(listOf("08:00", "08:45"), row.lineLabel?.args)
        assertEquals(listOf("\u2068R2\u2069", "\u2068Mr Leo Brooks\u2069"), row.lineDetail.map { it.args.single() })
        assertFalse(row.opens)
        assertTrue(todayFrame(state(emptyList(), lessons), Role.STUDENT, 9, months, setOf(Module.TODAY, Module.TIMETABLE)).lessons.single().opens)
    }

    @Test
    fun theBarHoldsOnlyWhatIsBuilt() {
        val s = state(emptyList())
        assertEquals(listOf(BottomItem.Feature(Module.TODAY)), builtBottomBar(Role.GUARDIAN, s, setOf(Module.TODAY), moreBuilt = false))
        assertEquals(listOf(BottomItem.Feature(Module.TODAY), BottomItem.More), builtBottomBar(Role.GUARDIAN, s, setOf(Module.TODAY), moreBuilt = true))
        assertFalse(Module.TODAY in hiddenItems(Role.GUARDIAN, s, setOf(Module.TODAY)))
    }

    @Test
    fun slotsFillInOrderAndNoArgIsReadAsAFormat() {
        assertEquals("Due 3 Jan · 50%", fillSlots("Due %1\$@ · %2\$@%%", listOf("3 Jan", "50")))
        assertEquals("b then a", fillSlots("%2\$@ then %1\$@", listOf("a", "b")))
        // An arg holding a slot or %% stays as given: the pattern is read once, never the words put in it.
        assertEquals("%2\$@ %% x", fillSlots("%1\$@ %2\$@", listOf("%2\$@ %%", "x")))
        assertEquals("left ", fillSlots("left %1\$@", emptyList()))
        assertEquals("100% %s", fillSlots("100%% %s", emptyList()))
    }
}
