package com.starucation.core.state

import com.starucation.core.api.ApiError
import com.starucation.core.capability.Access
import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.capability.CapabilityEngine
import com.starucation.core.capability.Module
import com.starucation.core.model.Me
import com.starucation.core.model.NotificationItem
import com.starucation.core.model.NotificationRoute
import com.starucation.core.model.Role
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** I9b3 (D-349): the notifications list and More, as Android's Shell.kt has them, with only built modules opening. */
class NotificationsFrameTest {
    private val me = Me("u1", "Ms Laila Brennan", Role.GUARDIAN, "River School", null, "river")
    private val built = setOf(Module.TODAY, Module.NOTIFICATIONS)

    private fun note(id: String, read: Boolean, route: NotificationRoute? = null, body: String = "Body $id", link: String? = null) =
        NotificationItem(id, "general", body, link, if (read) "2026-12-29T07:00:00Z" else null, "2026-12-29T06:00:00Z", route)

    /** A school whose answer opens Today, Notifications and Fees, so a fees route is this guardian's to open. */
    private val withFeesOpen = CapabilityEngine(
        CapabilityAnswer(
            features = mapOf(Module.TODAY to Access(true, false), Module.NOTIFICATIONS to Access(true, true), Module.FEES to Access(true, true)),
            contractVersion = "1",
        ),
    )

    private fun ready(items: List<NotificationItem>, unread: Int = 0, next: String? = null) =
        ShellState(me = me, engine = withFeesOpen, notifications = Load.Ready(items, 0L), unread = unread, nextCursor = next)

    @Test
    fun aTapMarksUnreadReadAndOpensOnlyABuiltModule() {
        val items = listOf(
            note("n1", read = false, route = NotificationRoute("fees", null)),
            note("n2", read = true, route = NotificationRoute("fees", null)),
            note("n3", read = true),
            note("n4", read = false, link = "/portal/notices"),
        )
        val frame = notificationsFrame(ready(items, unread = 2), Role.GUARDIAN, built)
        assertEquals(TodayPhase.READY, frame.listPhase)
        assertEquals(listOf("n1", "n2", "n3", "n4"), frame.noticeLines.map { it.itemId })
        assertEquals(listOf(true, false, false, true), frame.noticeLines.map { it.unread })
        assertTrue(frame.noticeLines.all { it.opensModule == null }, "fees is not built, and the demo opens no web page")
        // An unread row still marks itself read; a read row with nowhere to go does nothing.
        assertEquals(listOf(true, false, false, true), frame.noticeLines.map { it.tappable })
        assertTrue(frame.marksAll)
        val withFees = notificationsFrame(ready(items, unread = 2), Role.GUARDIAN, built + Module.FEES)
        assertEquals(Module.FEES, withFees.noticeLines[0].opensModule)
        assertEquals(Module.FEES, withFees.noticeLines[1].opensModule)
        assertTrue(withFees.noticeLines[1].tappable, "a read row that opens a built module still opens it")
        assertNull(withFees.noticeLines[3].opensModule, "a web path never opens in the demo")
    }

    @Test
    fun theBodyLosesItsBidiControls() {
        val frame = notificationsFrame(ready(listOf(note("n1", read = false, body = "\u202EHello\u202C"))), Role.GUARDIAN, built)
        assertEquals("Hello", frame.noticeLines.single().bodyText)
    }

    @Test
    fun theListsStatesAreAndroids() {
        val empty = notificationsFrame(ready(emptyList()), Role.GUARDIAN, built)
        assertTrue(empty.isEmpty)
        assertFalse(empty.marksAll)
        assertFalse(empty.hasMore)
        assertTrue(notificationsFrame(ready(listOf(note("n1", read = true)), next = "c2"), Role.GUARDIAN, built).hasMore)
        val loading = notificationsFrame(ShellState(me = me), Role.GUARDIAN, built)
        assertEquals(TodayPhase.LOADING, loading.listPhase)
        assertFalse(loading.isEmpty)
        assertFalse(loading.hasMore)
        val failed = notificationsFrame(ShellState(me = me, notifications = Load.Failed(ApiError.Offline)), Role.GUARDIAN, built)
        assertEquals(TodayPhase.FAILED, failed.listPhase)
        assertEquals("problem_offline", failed.problem?.stringName)
        assertTrue(failed.problemRetries)
        assertFalse(failed.problemIsRefusal)
        val refused = notificationsFrame(ShellState(me = me, notifications = Load.Failed(ApiError.Forbidden(null))), Role.GUARDIAN, built)
        assertEquals("problem_not_open", refused.problem?.stringName)
        assertTrue(refused.problemIsRefusal)
        assertFalse(refused.problemRetries)
        // The read problem takes the problem's kind alone (problemText); the next page's takes a load's (loadProblemText).
        val problems = ready(emptyList()).copy(readProblem = ApiError.TooManyRequests(5), moreProblem = ApiError.TooManyRequests(5))
        val shown = notificationsFrame(problems, Role.GUARDIAN, built)
        assertEquals("problem_busy", shown.readProblem?.stringName)
        assertEquals("problem_screen_busy", shown.moreProblem?.stringName)
        assertEquals(1_000L, notificationsFrame(ready(emptyList()).copy(notificationsSavedAt = 1_000L), Role.GUARDIAN, built).savedAt)
    }

    @Test
    fun moreHoldsOnlyBuiltModulesMatchedByName() {
        val state = ShellState(me = me)
        val names = mapOf(Module.NOTIFICATIONS to "Notifications")
        val name = { m: Module -> names[m] ?: m.name }
        val all = moreModules(Role.GUARDIAN, state, built, "", name)
        assertEquals(listOf(Module.NOTIFICATIONS), all)
        assertEquals(listOf(Module.NOTIFICATIONS), moreModules(Role.GUARDIAN, state, built, "NOTIF", name))
        assertEquals(emptyList(), moreModules(Role.GUARDIAN, state, built, "fees", name))
        assertEquals(emptyList(), moreModules(Role.GUARDIAN, state, setOf(Module.TODAY), "", name))
        assertEquals(60, MORE_QUERY_MAX)
    }

    @Test
    fun theBarTakesMoreOnceBuilt() {
        val state = ShellState(me = me)
        for (role in Role.entries) {
            val bar = builtBottomBar(role, state, built, moreBuilt = true)
            assertEquals(com.starucation.core.nav.BottomItem.Feature(Module.TODAY), bar.first(), role.name)
            assertEquals(com.starucation.core.nav.BottomItem.More, bar.last(), role.name)
            assertEquals(2, bar.size, "${role.name}: Notifications is in no role's bar, so only Today and More")
        }
    }
}
