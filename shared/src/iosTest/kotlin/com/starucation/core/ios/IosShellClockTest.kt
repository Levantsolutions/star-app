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

/**
 * D-350: IosShell passes the app's one school clock to its ShellModel, for the greeting's hour and its "now".
 *
 * One claim a test (the liaison, G8, after run 53120416628 failed the whole test with no message in the log): each
 * name says its claim, so the failing name is the finding. The claims and their messages are as they were; the shell
 * and the clock are set up by the helpers below, as the one test set them up. This split is a diagnostic step.
 */
class IosShellClockTest {
    private val fixedAt = 1_799_166_600_000L
    private val clock = fixedSchoolClock(fixedAt, hour = 9)

    /** The Demo screen's shell on [clock], as the one test opened it. */
    private fun openShell(): IosShell {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val model = AppModel(FakeServices(), scope, Dispatchers.Unconfined, testPlatform())
        model.startDemo("river-guardian")
        return IosShell((model.screen.value as Screen.Demo).source, Role.GUARDIAN, clock)
    }

    @Test
    fun theShellsNowIsTheFixedClocks() {
        val shell = openShell()
        assertEquals(fixedAt, shell.model.nowMillis)
        shell.close()
    }

    @Test
    fun theShellsGreetingHourIsTheFixedHour() {
        val shell = openShell()
        assertEquals(9, shell.model.hourOfDay(), "the greeting's hour is the fixed one, whatever the simulator's zone")
        shell.close()
    }

    @Test
    fun theFixedClocksNowIsItsInstant() {
        assertEquals(fixedAt, clock.nowMillis())
    }

    @Test
    fun aDayAskedInThePhonesZoneIsTheUtcDay() {
        // A day or time asked in the phone's zone is taken in UTC; a school's own zone is kept.
        assertEquals(CalendarDate(2027, 1, 5), clock.today(null))
    }

    @Test
    fun aTimeAskedInThePhonesZoneIsTheUtcTime() {
        assertEquals("16:30", clock.timeOfDay(null))
    }

    @Test
    fun aSchoolsOwnZoneIsKept() {
        assertEquals("08:30", clock.timeOfDay("America/Vancouver"))
    }

    @Test
    fun anotherFixedHourIsKept() {
        assertEquals(18, fixedSchoolClock(fixedAt, hour = 18).hourOfDay())
    }
}
