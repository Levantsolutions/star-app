package com.starucation.core.state

import com.starucation.core.api.ApiError
import com.starucation.core.capability.Module
import com.starucation.core.data.Child
import com.starucation.core.data.Lesson
import com.starucation.core.data.TodayItem
import com.starucation.core.data.TodaySnapshot
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate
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
        // R1's L1 on #298 (D-372): a title's own closing isolate and override are taken out inside its isolate
        assertEquals("\u2068Title s1\u2069", isolate("Title\u2069\u202E s1"))
        assertEquals("today_due", frame.needs[0].lineDetail.single().stringName)
        assertEquals(listOf("29 Dec 2026"), frame.needs[0].lineDetail.single().args)
        assertEquals("\u2066QAR 1,250.00\u2069", frame.needs[1].lineDetail.single().args.single())
        assertEquals("home_need_more", frame.needsMore?.stringName)
        assertEquals(1, frame.needsMore?.count)
        // Nothing of Needs is built, so nothing opens, and there is no amber button.
        assertTrue(frame.needs.none { it.opens })
        assertNull(frame.amberWords)
        assertFalse(frame.showsAmber)
        assertEquals("", frame.amberShown.stringName)
        assertEquals(Module.TODAY, frame.amberTarget)
        assertFalse(frame.allClear)
        assertEquals(listOf("today_unread_messages"), frame.comingUp.map { it.lineWords.stringName })
        assertEquals(2, frame.comingUp.single().lineWords.count)
    }

    @Test
    fun theButtonAndTheTapsComeWithTheirModules() {
        val items = listOf(item(TodayItem.Kind.TO_SIGN, "s1", Module.SIGNATURES), item(TodayItem.Kind.HOMEWORK_DUE, "h1", Module.HOMEWORK))
        val frame = todayFrame(state(items), Role.GUARDIAN, 9, months, built = setOf(Module.TODAY, Module.SIGNATURES))
        assertEquals("home_action_sign", frame.amberWords?.stringName)
        assertTrue(frame.showsAmber)
        assertEquals("home_action_sign", frame.amberShown.stringName)
        assertEquals(Module.SIGNATURES, frame.amberTarget)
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

    // R2's L2 on #276: each reachable restLine kind, every problem's words and refusal, the month names' fallbacks, and
    // the offline note's parts.
    @Test
    fun eachComingUpKindHasAndroidsWordsAndNeverOpensUnbuilt() {
        val items = listOf(
            item(TodayItem.Kind.HOMEWORK_DUE, "h1", Module.HOMEWORK, due = day),
            item(TodayItem.Kind.UNREAD_MESSAGES, "m1", Module.MESSAGES, count = 3),
            item(TodayItem.Kind.UNREAD_NOTIFICATIONS, "n1", Module.NOTIFICATIONS, count = 5),
            item(TodayItem.Kind.LEAVE_STATUS, "l1", Module.LEAVE),
            item(TodayItem.Kind.EXPENSE_STATUS, "e1", Module.EXPENSES),
        )
        val rest = todayFrame(state(items), Role.STAFF, 9, months, setOf(Module.TODAY)).comingUp
        assertEquals(listOf("h1", "m1", "n1", "l1", "e1"), rest.map { it.itemId })
        assertTrue(rest.none { it.opens })
        // Each line by its id, named (D-350: detekt's DestructuringDeclarationWithTooManyEntries, at most three)
        val line = { id: String -> rest.single { it.itemId == id } }
        val homework = line("h1")
        val messages = line("m1")
        val notices = line("n1")
        val leave = line("l1")
        val expense = line("e1")
        assertEquals("", homework.lineWords.stringName)
        assertEquals(listOf("Title h1"), homework.lineWords.args)
        assertEquals(listOf("Detail h1"), homework.lineDetail.map { it.args.single() })
        assertEquals("today_due", homework.lineLabel?.stringName)
        assertEquals(listOf("29 Dec 2026"), homework.lineLabel?.args)
        assertEquals("today_unread_messages", messages.lineWords.stringName)
        assertEquals(3, messages.lineWords.count)
        assertTrue(messages.lineDetail.isEmpty())
        assertNull(messages.lineLabel)
        assertEquals("today_unread_notifications", notices.lineWords.stringName)
        assertEquals(5, notices.lineWords.count)
        for (status in listOf(leave, expense)) {
            assertEquals(listOf("Title ${status.itemId}"), status.lineWords.args)
            assertEquals(listOf("Detail ${status.itemId}"), status.lineDetail.map { it.args.single() })
            assertNull(status.lineLabel)
        }
        assertTrue(todayFrame(state(items), Role.STAFF, 9, months, setOf(Module.TODAY, Module.LEAVE)).comingUp
            .single { it.itemId == "l1" }.opens)
    }

    @Test
    fun eachProblemHasItsWordsAndOnlyTheRefusalsAreInformation() {
        val cases = listOf(
            ApiError.NotFound to ("problem_screen_unavailable" to true),
            ApiError.NotOpenToApp to ("problem_screen_unavailable" to true),
            ApiError.Forbidden("x") to ("problem_not_open" to true),
            ApiError.TooManyRequests(5) to ("problem_screen_busy" to false),
            ApiError.Offline to ("problem_offline" to false),
            ApiError.Server(503) to ("problem_server" to false),
            ApiError.ServiceUnreachable to ("problem_service_unreachable" to false),
            ApiError.Unexpected to ("problem_generic" to false),
            ApiError.Conflict(null) to ("problem_generic" to false),
            ApiError.Invalid(null) to ("problem_generic" to false),
            ApiError.SignInAgain to ("problem_generic" to false),
            ApiError.UpdateRequired to ("problem_generic" to false),
            ApiError.StepUpRequired to ("problem_generic" to false),
        )
        for ((error, expected) in cases) {
            assertEquals(expected.first, loadProblemWords(error).stringName, error.toString())
            assertEquals(expected.second, isRefusal(error), error.toString())
        }
    }

    @Test
    fun theMonthNamesFallBackWithoutEndingTheScreen() {
        val twelve = months.short
        assertEquals(MonthNames(twelve, "{d}. {m} {y}"), monthNamesOf(twelve, "{d}. {m} {y}"))
        assertEquals(MonthNames(twelve), monthNamesOf(twelve, ""))  // a pattern missing {d}, {m} and {y}
        assertEquals(MonthNames(twelve), monthNamesOf(twelve, "{d} {d} {m} {y}"))
        assertEquals(MonthNames(List(12) { "" }), monthNamesOf(twelve.take(11), "{d} {m} {y}"))  // a short list
        assertEquals("29  2026", formatCalendarDate(day, monthNamesOf(emptyList(), "{d} {m} {y}")))
    }

    @Test
    fun theOfflineNoteHasTheSavedDateAndTime() {
        val at = 1_798_527_900_000L  // 2026-12-29T07:05:00Z
        assertEquals(listOf("29 Dec 2026", "07:05"), savedAtParts(at, months, "UTC"))
        assertEquals(listOf("29 Dec 2026", "10:05"), savedAtParts(at, months, "Asia/Qatar"))
        // D-371: an instant's reading; a zone text that is not a region name gives no parts, never the phone's zone.
        assertEquals(emptyList(), savedAtParts(at, months, "GMT+3"))
        assertEquals(listOf("29. Dec 2026", "07:05"), savedAtParts(at, MonthNames(months.short, "{d}. {m} {y}"), "UTC"))
    }
}
