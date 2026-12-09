package com.starucation.core.capability

import com.starucation.core.model.Role
import com.starucation.core.nav.BottomItem
import com.starucation.core.nav.RoleNavigation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CapabilityTest {
    private fun all(read: Boolean = true, write: Boolean = true) =
        CapabilityAnswer(Module.entries.associateWith { Access(read, write) }, "1.1")

    @Test
    fun onlyFeaturesTheAnswerGrantsAreVisible() {
        val a = CapabilityAnswer(mapOf(Module.FEES to Access(read = true, write = false)), "1.1")
        val e = CapabilityEngine(a)
        assertTrue(e.isVisible(Module.FEES))
        assertFalse(e.canWrite(Module.FEES))
        assertFalse(e.isVisible(Module.LEAVE))
        assertFalse(CapabilityEngine(CapabilityAnswer(mapOf(Module.FEES to Access(false, false)), "1.1")).isVisible(Module.FEES))
    }

    @Test
    fun killSwitchHidesButNeverGrants() {
        assertFalse(CapabilityEngine(all(), killSwitches = setOf(Module.FEES)).isVisible(Module.FEES))
    }

    @Test
    fun studentsNeverSeeFees() {
        assertFalse(CapabilityEngine(all()).isVisibleFor(Role.STUDENT, Module.FEES))
    }

    @Test
    fun contractV1ShowsOnlyTodayAndNotifications() {
        val e = CapabilityEngine(CapabilityAnswer.contractV1Only())
        assertEquals(setOf(Module.TODAY, Module.NOTIFICATIONS), e.visibleModules())
        assertEquals(listOf(BottomItem.Feature(Module.TODAY), BottomItem.More), RoleNavigation.bottomBar(Role.GUARDIAN, e))
        assertEquals(listOf(Module.NOTIFICATIONS), RoleNavigation.moreList(Role.GUARDIAN, e))
    }

    @Test
    fun oneEntryPerTask() {
        val e = CapabilityEngine(all())
        for (role in Role.entries) {
            val more = RoleNavigation.moreList(role, e)
            assertFalse(Module.EXPENSE_APPROVALS in more, "$role: expense claims wait in Approvals")
            assertFalse(Module.DOCUMENTS in more, "$role: Documents to sign is the documents entry")
        }
        // Without the first of a pair, the second stays.
        val noApprovals = CapabilityEngine(CapabilityAnswer(Module.entries.filter { it != Module.APPROVALS }.associateWith { Access(true, true) }, "1.1"))
        assertTrue(Module.EXPENSE_APPROVALS in RoleNavigation.moreList(Role.TEACHER, noApprovals))
        val noSigning = CapabilityEngine(CapabilityAnswer(Module.entries.filter { it != Module.SIGNATURES }.associateWith { Access(true, true) }, "1.1"))
        assertTrue(Module.DOCUMENTS in RoleNavigation.moreList(Role.GUARDIAN, noSigning))
    }

    @Test
    fun bottomBarPerRoleHasAtMostFiveItems() {
        val e = CapabilityEngine(all())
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
    }

    @Test
    fun parsesThePlatformShapeIgnoringUnknownFeatures() {
        val a = CapabilityAnswer.parse(
            """{"contract":{"version":"1.2","steps":["1.1","1.2"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"GUARDIAN",
              "features":{"fees":{"read":true,"write":false},"teleport":{"read":true,"write":true}},
              "stepUp":{"proofs":["code","recovery"],"windowSeconds":300},"uploads":{"maxBytes":4194304,"maxFiles":5,"types":["application/pdf"]},
              "school":{"name":"Sample","timeZone":"Asia/Qatar","locale":"en-AE","currency":"QAR"}}"""
        )
        assertEquals(Access(true, false), a.features[Module.FEES])
        assertEquals(setOf("1.1", "1.2"), a.steps)
        assertEquals("QAR", a.schoolCurrency)
        assertEquals(4194304L, a.uploadMaxBytes)
        assertTrue(CapabilityEngine(a).isVisible(Module.TODAY))
    }
}
