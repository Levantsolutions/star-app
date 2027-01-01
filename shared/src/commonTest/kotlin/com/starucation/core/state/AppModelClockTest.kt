package com.starucation.core.state

import com.starucation.core.api.ApiResult
import com.starucation.core.capability.KillSwitches
import com.starucation.core.data.TodaySnapshot
import com.starucation.core.model.CalendarDate
import com.starucation.core.offline.StoreThread
import com.starucation.core.platform.schoolClockAt
import com.starucation.core.platform.systemNowMillis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** D-350: one school clock on AppPlatform, the system's by default, behind the demo's day and the shell's greeting. */
class AppModelClockTest {
    /** Tuesday 5 January 2027, 16:30 UTC: that morning at the River school, in Vancouver (the date, by any offset). */
    private val fixedAt = 1_799_166_600_000L
    private val fixed = schoolClockAt { fixedAt }
    private val thread = object : StoreThread { override suspend fun <T> run(block: () -> T): T = block() }

    @Test
    fun theDefaultIsTheSystemClock() {
        val given = AppPlatform(storeThread = thread, clearConcern = {}, schoolDay = { _, _ -> null }, demoEnabled = true)
        val before = systemNowMillis()
        val read = given.schoolClock.nowMillis()
        val after = systemNowMillis()
        assertTrue(read in before..after, "the default clock reads the system's time")
    }

    @Test
    fun aFixedClockReachesTheDemosDayAndTheShellsGreeting() {
        val given = AppPlatform(storeThread = thread, clearConcern = {}, schoolDay = { _, _ -> null }, demoEnabled = true,
            schoolClock = fixed)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val model = AppModel(FakeServices(), scope, Dispatchers.Unconfined, given)
        model.startDemo("river-guardian")
        val demo = model.screen.value as Screen.Demo
        var snapshot: TodaySnapshot? = null
        scope.launch { snapshot = (demo.source.today(null) as ApiResult.Ok).value }
        assertEquals(CalendarDate(2027, 1, 5), snapshot?.date, "the demo's today is the fixed clock's, in the school's zone")
        assertEquals(fixed.today("America/Vancouver"), snapshot?.date)
        // The shell on the same clock, as IosShell builds it: its "now" and the greeting's hour are the fixed clock's.
        val shell = ShellModel(
            demo.source, scope, killSwitches = { KillSwitches.NONE }, onSignInAgain = {}, onUpdateRequired = {},
            now = fixed::nowMillis, hourOfDay = { fixed.hourOfDay() }, schoolClock = fixed,
        )
        assertEquals(fixedAt, shell.nowMillis)
        assertEquals(fixed.hourOfDay(), shell.hourOfDay())
        assertEquals(greeting("Chloe Hughes", fixed.hourOfDay()).stringName, greeting("Chloe Hughes", shell.hourOfDay()).stringName)
    }
}
