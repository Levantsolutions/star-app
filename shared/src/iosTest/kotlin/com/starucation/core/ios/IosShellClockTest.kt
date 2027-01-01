package com.starucation.core.ios

import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import com.starucation.core.platform.schoolClockAt
import com.starucation.core.state.AppModel
import com.starucation.core.state.FakeServices
import com.starucation.core.state.Screen
import com.starucation.core.state.testPlatform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import platform.Foundation.NSTimeZone
import platform.Foundation.timeZoneWithName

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

    // The Vancouver question (run 53122490903 failed aSchoolsOwnZoneIsKept alone). One claim a test, on the app's own
    // clock at the same instant, so the failing names tell the zone's rules (H1) from a look-up that does not resolve
    // and falls back to the phone's zone (H2). A diagnostic step.
    private val real = schoolClockAt { fixedAt }

    @Test
    fun theVancouverZoneResolvesOnIos() {
        assertNotNull(NSTimeZone.timeZoneWithName("America/Vancouver"), "NSTimeZone knows America/Vancouver")
    }

    @Test
    fun vancouverDiffersFromTheUnknownZoneFallback() {
        assertNotEquals(real.timeOfDay("Not/A_Zone"), real.timeOfDay("America/Vancouver"),
            "Vancouver is not the phone's zone the clock falls back to")
    }

    @Test
    fun vancouverIsNineThirtyInJanuary2027() {
        assertEquals("09:30", real.timeOfDay("America/Vancouver"), "Vancouver at 2027-01-05T16:30Z, if at UTC-7")
    }

    @Test
    fun losAngelesIsEightThirtyInJanuary2027() {
        assertEquals("08:30", real.timeOfDay("America/Los_Angeles"), "Los Angeles at 2027-01-05T16:30Z, at UTC-8")
    }

    @Test
    fun vancouverEqualsLosAngelesInDecember2026() {
        val december = schoolClockAt { 1_798_529_400_000L } // 2026-12-29T07:30:00Z
        assertEquals(december.timeOfDay("America/Los_Angeles"), december.timeOfDay("America/Vancouver"),
            "Vancouver and Los Angeles at SchoolClockTest's instant, 2026-12-29T07:30Z")
    }
}
