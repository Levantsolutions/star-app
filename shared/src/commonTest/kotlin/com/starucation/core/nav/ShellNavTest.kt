package com.starucation.core.nav

import com.starucation.core.capability.Module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The back stack's rules (D-105, D-065), in common code since step I3a so they hold on Android and iOS alike. */
class ShellNavTest {
    private val today = ShellNav.TODAY
    private val fees = Tab.Feature(Module.FEES)
    private val events = Tab.Feature(Module.EVENTS)
    private val concern = Tab.Feature(Module.SAFEGUARDING_RAISE)

    @Test
    fun aBarTabStartsAgainFromToday() {
        val nav = ShellNav.HOME.open(events).open(fees, fromBottomBar = true)
        assertEquals(listOf(today, fees), nav.stack)
    }

    @Test
    fun anythingElseOpensOnTopAndGoesBackToAScreenAlreadyThere() {
        val nav = ShellNav.HOME.open(Tab.More).open(Tab.Language).open(Tab.More)
        assertEquals(listOf(today, Tab.More), nav.stack)
        assertEquals(listOf(today, Tab.More, events), nav.open(events).stack)
    }

    @Test
    fun todayClearsTheStackAndBackStopsThere() {
        val nav = ShellNav.HOME.open(Tab.More).open(events)
        assertEquals(ShellNav.HOME, nav.open(today))
        assertEquals(listOf(today, Tab.More), nav.back().stack)
        assertFalse(ShellNav.HOME.canGoBack)
        assertEquals(ShellNav.HOME, ShellNav.HOME.back())
        assertTrue(nav.canGoBack)
        assertEquals(nav, nav.open(events))
    }

    @Test
    fun theStackAlwaysStartsWithToday() {
        assertFailsWith<IllegalArgumentException> { ShellNav(listOf(fees)) }
        assertFailsWith<IllegalArgumentException> { ShellNav(emptyList()) }
    }

    @Test
    fun theConcernScreenAndWhatIsAboveItAreNeverRestored() {
        val nav = ShellNav.HOME.open(Tab.More).open(concern).open(Tab.Settings)
        assertEquals(listOf(today, Tab.More), nav.restorable().stack)
        assertEquals(listOf(today, Tab.More), ShellNav.of(nav.stack).stack)
    }

    @Test
    fun languageOpensUnderMore() {
        assertEquals(listOf(today, Tab.More, Tab.Language), ShellNav.startingAt(Tab.Language).stack)
        assertEquals(listOf(today, fees), ShellNav.startingAt(fees).stack)
        assertEquals(ShellNav.HOME, ShellNav.startingAt(today))
    }
}
