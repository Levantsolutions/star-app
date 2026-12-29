package com.starucation.app

import com.starucation.core.state.ShellMemory
import com.starucation.core.state.ShellModel
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.Refusal
import com.starucation.core.capability.KillSwitches
import com.starucation.core.capability.Module
import com.starucation.core.data.Child
import com.starucation.core.data.SchoolDataSource
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.demo.DemoSource
import com.starucation.core.model.CalendarDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** SEC-7 and STATE-9: refusals of mark-as-read and of the children list reach the shell; SEC-1 reaches the source. */
class ShellReadAndKillTest {
    private val data = DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())

    private object Memory : DemoProgressStore {
        override fun load(): String? = null
        override fun save(json: String) = Unit
        override fun clear() = Unit
    }

    private class Recorded(val ended: MutableList<Refusal?> = mutableListOf(), var updates: Int = 0, var used: KillSwitches? = null)

    private fun model(read: ApiResult<Unit>, children: ApiResult<List<Child>>? = null, switches: KillSwitches = KillSwitches.NONE): Pair<ShellModel, Recorded> {
        val demo = DemoSource(data, DemoProgress(Memory), "river-guardian", today = { CalendarDate(2026, 12, 7) }, nowIso = { "" })
        val rec = Recorded()
        val source = object : SchoolDataSource by demo {
            override suspend fun markAllRead(): ApiResult<Unit> = read
            override suspend fun markRead(ids: List<String>): ApiResult<Unit> = read
            override suspend fun children(): ApiResult<List<Child>> = children ?: demo.children()
            override fun useKillSwitches(switches: KillSwitches) { rec.used = switches }
        }
        val m = ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { switches }, { rec.ended += it }, { rec.updates++ })
        return m to rec
    }

    @Test
    fun aSignedOutAnswerToMarkAllReadEndsTheSession() {
        val (m, rec) = model(ApiResult.Failed(ApiError.SignInAgain))
        m.markAllRead()
        assertEquals(listOf<Refusal?>(null), rec.ended)
    }

    @Test
    fun anUpdateRequiredAnswerShowsTheUpdateScreen() {
        val (m, rec) = model(ApiResult.Failed(ApiError.UpdateRequired))
        m.markRead(listOf("n1"))
        assertEquals(1, rec.updates)
    }

    @Test
    fun anOfflineMarkReadLeavesALineUntilOneWorks() {
        val (m, _) = model(ApiResult.Failed(ApiError.Offline))
        m.markAllRead()
        assertEquals(ApiError.Offline, m.state.value.readProblem)
    }

    @Test
    fun aWorkingMarkReadClearsTheLine() {
        val (m, _) = model(ApiResult.Ok(Unit))
        m.markAllRead()
        assertNull(m.state.value.readProblem)
    }

    @Test
    fun aSignedOutChildrenListEndsTheSessionAndNotOpenToAppDoesNot() {
        val (m, rec) = model(ApiResult.Ok(Unit), children = ApiResult.Failed(ApiError.SignInAgain))
        m.start()
        assertEquals(listOf<Refusal?>(null), rec.ended)
        val (m2, rec2) = model(ApiResult.Ok(Unit), children = ApiResult.Failed(ApiError.NotOpenToApp))
        m2.start()
        assertTrue(rec2.ended.isEmpty())
        assertTrue(m2.state.value.children.isEmpty())
    }

    @Test
    fun theKillSwitchesReachTheSourceAndTheScreens() {
        val off = KillSwitches(setOf("fees"))
        val (m, rec) = model(ApiResult.Ok(Unit), switches = off)
        m.start()
        assertEquals(off, rec.used, "every data call obeys them")
        assertFalse(m.state.value.engine.isVisible(Module.FEES))
    }

    @Test
    fun theSwitchesAreInForceBeforeTheFirstCall() {
        val off = KillSwitches(setOf("notifications"))
        val (_, rec) = model(ApiResult.Ok(Unit), switches = off)
        assertEquals(off, rec.used, "set when the shell is made, before start reads the answer")
    }

    @Test
    fun aColdStartWithNoNetworkUsesTheSavedPersonAndStillLoadsToday() {
        val demo = DemoSource(data, DemoProgress(Memory), "river-guardian", today = { CalendarDate(2026, 12, 7) }, nowIso = { "" })
        var online = false
        var todays = 0
        val source = object : SchoolDataSource by demo {
            override suspend fun me() = if (online) demo.me() else ApiResult.Failed(ApiError.Offline)
            override suspend fun today(childId: String?): ApiResult<com.starucation.core.data.TodaySnapshot> { todays++; return demo.today(childId) }
        }
        val saved = com.starucation.core.model.Me("u1", "Saved Name", com.starucation.core.model.Role.GUARDIAN, "River", null)
        val m = ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { KillSwitches.NONE }, {}, {}, memory = com.starucation.core.state.ShellMemory(knownMe = saved))
        m.start()
        assertEquals(saved, m.state.value.me, "the saved person, not an endless skeleton")
        assertEquals(1, todays, "Today still loads (its offline copy when there is one)")
        online = true
        m.refreshAll()
        assertEquals("river-guardian", m.state.value.me?.id, "pull to refresh starts again once the network is back")
    }

    @Test
    fun everyLiveMeAnswerAtTheStartIsHandedOnAndAnOfflineStartHandsNone() {
        // D-199: so a session saved without its school can learn it.
        val demo = DemoSource(data, DemoProgress(Memory), "river-guardian", today = { CalendarDate(2026, 12, 7) }, nowIso = { "" })
        var online = false
        val source = object : SchoolDataSource by demo {
            override suspend fun me() = if (online) demo.me() else ApiResult.Failed(ApiError.Offline)
        }
        val heard = mutableListOf<String>()
        val saved = com.starucation.core.model.Me("u1", "Saved Name", com.starucation.core.model.Role.GUARDIAN, "River", null)
        val memory = com.starucation.core.state.ShellMemory(knownMe = saved, onMe = { heard += it.id })
        val m = ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { KillSwitches.NONE }, {}, {}, memory = memory)
        m.start()
        assertEquals(emptyList(), heard, "the saved person is not an answer")
        online = true
        m.refreshAll()
        assertEquals(listOf("river-guardian"), heard)
    }

    private fun withFees(vararg answers: ApiResult<List<com.starucation.core.data.Invoice>>): ShellModel {
        val demo = DemoSource(data, DemoProgress(Memory), "river-guardian", today = { CalendarDate(2026, 12, 7) }, nowIso = { "" })
        val queue = ArrayDeque(answers.toList())
        val source = object : SchoolDataSource by demo {
            override suspend fun fees() = queue.removeFirst()
        }
        return ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { KillSwitches.NONE }, {}, {})
    }

    @Test
    fun aPassingFailureKeepsWhatIsOnScreenAndSaysSo() = kotlinx.coroutines.runBlocking {
        for (error in listOf(ApiError.Offline, ApiError.ServiceUnreachable, ApiError.Server(503), ApiError.TooManyRequests(30))) {
            val m = withFees(ApiResult.Ok(emptyList()), ApiResult.Failed(error))
            m.refreshFees()
            m.refreshFees()
            val kept = m.state.value.fees as com.starucation.core.state.Load.Ready
            assertEquals(error, kept.problem, "$error keeps the list, marked (STATE-7)")
        }
        val m = withFees(ApiResult.Ok(emptyList()), ApiResult.Failed(ApiError.NotFound), ApiResult.Ok(emptyList()))
        m.refreshFees()
        m.refreshFees()
        assertEquals(com.starucation.core.state.Load.Failed(ApiError.NotFound), m.state.value.fees, "a refusal is not kept")
        m.refreshFees()
        assertNull((m.state.value.fees as com.starucation.core.state.Load.Ready).problem, "a fresh load clears the note")
    }

    @Test
    fun aFailedSignKeepsTheListAndShowsTheActionsProblem() {
        val demo = DemoSource(data, DemoProgress(Memory), "river-guardian", today = { CalendarDate(2026, 12, 7) }, nowIso = { "" })
        val source = object : SchoolDataSource by demo {
            override suspend fun sign(id: String): ApiResult<Unit> = ApiResult.Failed(ApiError.Offline)
        }
        val m = ShellModel(source, CoroutineScope(Dispatchers.Unconfined), { KillSwitches.NONE }, {}, {})
        kotlinx.coroutines.runBlocking { m.refreshSignRequests() }
        assertTrue(m.state.value.signRequests is com.starucation.core.state.Load.Ready)
        m.sign("any")
        assertTrue(m.state.value.signRequests is com.starucation.core.state.Load.Ready, "STATE-4: the list stays")
        assertEquals(ApiError.Offline, m.state.value.actionProblem)
    }
}
