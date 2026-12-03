package com.starucation.core.capability

import com.starucation.core.model.Role
import com.starucation.core.nav.BottomItem
import com.starucation.core.nav.RoleNavigation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CapabilityTest {
    private fun answer(allowed: Set<Module>, school: Set<Module>, app: Set<Module>) =
        CapabilityAnswer(allowed, school, app, emptySet(), null, null, null, "2")

    @Test
    fun moduleNeedsAllThreeConditions() {
        val all = Module.entries.toSet()
        assertTrue(CapabilityEngine(answer(all, all, all)).isVisible(Module.FEES))
        assertFalse(CapabilityEngine(answer(all - Module.FEES, all, all)).isVisible(Module.FEES))
        assertFalse(CapabilityEngine(answer(all, all - Module.FEES, all)).isVisible(Module.FEES))
        assertFalse(CapabilityEngine(answer(all, all, all - Module.FEES)).isVisible(Module.FEES))
    }

    @Test
    fun killSwitchPauses() {
        val all = Module.entries.toSet()
        assertFalse(CapabilityEngine(answer(all, all, all), killSwitches = setOf(Module.FEES)).isVisible(Module.FEES))
    }

    @Test
    fun studentsNeverSeeFees() {
        val all = Module.entries.toSet()
        assertFalse(CapabilityEngine(answer(all, all, all)).isVisibleFor(Role.STUDENT, Module.FEES))
    }

    @Test
    fun contractV1ShowsOnlyTodayAndNotifications() {
        val e = CapabilityEngine(CapabilityAnswer.contractV1Only())
        assertEquals(setOf(Module.TODAY, Module.NOTIFICATIONS), e.visibleModules())
        assertEquals(listOf(BottomItem.Feature(Module.TODAY), BottomItem.More), RoleNavigation.bottomBar(Role.GUARDIAN, e))
        assertEquals(listOf(Module.NOTIFICATIONS), RoleNavigation.moreList(Role.GUARDIAN, e))
    }

    @Test
    fun bottomBarPerRoleHasAtMostFiveItems() {
        val all = Module.entries.toSet()
        val e = CapabilityEngine(answer(all, all, all))
        for (role in Role.entries) {
            val bar = RoleNavigation.bottomBar(role, e)
            assertTrue(bar.size <= 5)
            assertEquals(BottomItem.More, bar.last())
            assertEquals(BottomItem.Feature(Module.TODAY), bar.first())
        }
        assertEquals(
            listOf(Module.TODAY, Module.CALENDAR, Module.MESSAGES, Module.FEES),
            RoleNavigation.bottomBar(Role.GUARDIAN, e).filterIsInstance<BottomItem.Feature>().map { it.module },
        )
        assertEquals(
            listOf(Module.TODAY, Module.CLASSES, Module.ATTENDANCE, Module.MESSAGES),
            RoleNavigation.bottomBar(Role.TEACHER, e).filterIsInstance<BottomItem.Feature>().map { it.module },
        )
    }

    @Test
    fun parsesCapabilityAnswerIgnoringUnknownModules() {
        val a = CapabilityAnswer.parse(
            """{"contractVersion":"2","modules":{"allowed":["fees","teleport"],"school":["fees"],"app":["fees"]},"actions":["x.y"],"school":{"language":"ar","timeZone":"Asia/Amman","theme":"ocean"},"new":true}"""
        )
        assertEquals(setOf(Module.FEES), a.allowedModules)
        assertEquals("ar", a.schoolLanguage)
        assertTrue(CapabilityEngine(a).can("x.y"))
    }
}
