package com.starucation.core.ios

import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import com.starucation.core.state.AppModel
import com.starucation.core.state.FakeServices
import com.starucation.core.state.Screen
import com.starucation.core.state.testPlatform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** D-350: IosShell passes the app's one school clock to its ShellModel, for the greeting's hour and its "now". */
class IosShellClockTest {
    @Test
    fun theShellTakesTheClockItIsGiven() {
        val fixedAt = 1_799_166_600_000L
        val clock = fixedSchoolClock(fixedAt, hour = 9)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val model = AppModel(FakeServices(), scope, Dispatchers.Unconfined, testPlatform())
        model.startDemo("river-guardian")
        val shell = IosShell((model.screen.value as Screen.Demo).source, Role.GUARDIAN, clock)
        assertEquals(fixedAt, shell.model.nowMillis)
        assertEquals(9, shell.model.hourOfDay(), "the greeting's hour is the fixed one, whatever the simulator's zone")
        assertEquals(fixedAt, clock.nowMillis())
        // A day or time asked in the phone's zone is taken in UTC; a school's own zone is kept.
        assertEquals(CalendarDate(2027, 1, 5), clock.today(null))
        assertEquals("16:30", clock.timeOfDay(null))
        assertEquals("08:30", clock.timeOfDay("America/Vancouver"))
        assertEquals(18, fixedSchoolClock(fixedAt, hour = 18).hourOfDay())
        shell.close()
    }
}
