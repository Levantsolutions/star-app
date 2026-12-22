package com.starucation.core.capability

import com.starucation.core.data.CapabilityHolder
import com.starucation.core.update.AppConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** SEC-1: the config's kill switches use the platform's feature keys, and both the screens and the data calls obey them. */
class KillSwitchesTest {
    private fun answer(features: String) = CapabilityAnswer.parse(
        """{"contract":{"version":1,"steps":["1.1","1.2"]},"role":"GUARDIAN","features":{$features},
        "school":{"name":"S","timeZone":"Asia/Qatar","locale":"en"}}""",
    )

    private val rw = """{"read":true,"write":true}"""
    private val guardian = answer(
        """"notifications":$rw,"family":$rw,"notices":$rw,"inbox":$rw,"signing":$rw,"fees":$rw,"fees.checkout":$rw,"timetable":$rw,"forms":$rw""",
    )

    @Test
    fun thePlatformsKeysSwitchOffSigningPaymentsAndMessages() {
        val e = CapabilityEngine(guardian, KillSwitches(setOf("signing", "inbox", "fees.checkout")))
        assertFalse(e.isVisible(Module.SIGNATURES), "signing")
        assertFalse(e.isVisible(Module.MESSAGES), "inbox")
        assertFalse(e.canWriteFeature(PlatformFeatures.INBOX))
        assertTrue(e.isVisible(Module.FEES), "fees stay readable")
        assertFalse(e.canWriteFeature(PlatformFeatures.FEES_CHECKOUT), "payments stop")
        assertTrue(e.isVisible(Module.FORMS))
        assertTrue(CapabilityEngine(guardian).isVisible(Module.SIGNATURES), "nothing switched off without the config")
    }

    @Test
    fun keysWithNoAreaOfTheirOwnAreSwitchedOffTooForEveryDataCall() {
        val holder = CapabilityHolder()
        holder.value = guardian
        assertTrue(holder.value.has(PlatformFeatures.FAMILY))
        holder.killSwitches = KillSwitches(setOf("family", "notices", "account.password"))
        assertFalse(holder.value.has(PlatformFeatures.FAMILY), "children and child pages are not called")
        assertFalse(holder.value.canWrite(PlatformFeatures.NOTICES))
        assertFalse(holder.value.has(PlatformFeatures.NOTICES))
        assertTrue(holder.value.has(PlatformFeatures.FORMS))
        holder.killSwitches = KillSwitches.NONE
        assertTrue(holder.value.has(PlatformFeatures.FAMILY), "a newer config without the switch restores it")
    }

    @Test
    fun anAreaOpenedByTwoKeysStaysOpenWhileOneIsLeft() {
        val principal = answer(""""approvals":{"read":true,"write":true},"events.fees":{"read":true,"write":false}""")
        val e = CapabilityEngine(principal, KillSwitches(setOf("approvals")))
        assertTrue(e.isVisible(Module.APPROVALS), "fee reviews still show")
        assertFalse(e.canWrite(Module.APPROVALS), "write came only from the switched-off key")
        assertFalse(e.hasFeature(PlatformFeatures.APPROVALS, Module.APPROVALS))
        assertTrue(e.hasFeature(PlatformFeatures.EVENTS_FEES, Module.APPROVALS))
    }

    @Test
    fun switchingOffPupilLeavesAGuardiansTimetable() {
        val e = CapabilityEngine(guardian, KillSwitches(setOf("pupil")))
        assertTrue(e.isVisible(Module.TIMETABLE))
    }

    @Test
    fun theAppsOwnAreaNamesStillWorkAndTodayStays() {
        val e = CapabilityEngine(guardian, KillSwitches(setOf("signatures", "fees")))
        assertFalse(e.isVisible(Module.SIGNATURES))
        assertFalse(e.isVisible(Module.FEES))
        assertTrue(e.isVisible(Module.TODAY))
    }

    @Test
    fun beforeTheCapabilityAnswerTheSwitchesStillHide() {
        val e = CapabilityEngine(CapabilityAnswer.contractV1Only(), KillSwitches(setOf("notifications")))
        assertFalse(e.isVisible(Module.NOTIFICATIONS))
        assertTrue(e.isVisible(Module.TODAY))
    }

    @Test
    fun aSwitchNeverGrants() {
        val e = CapabilityEngine(answer(""""fees":{"read":true,"write":false}"""), KillSwitches(setOf("signing", "unknown.key")))
        assertFalse(e.isVisible(Module.SIGNATURES))
        assertFalse(e.canWrite(Module.FEES))
        assertEquals(setOf(Module.FEES, Module.TODAY), e.visibleModules())
    }

    @Test
    fun theConfigReadsOnlyFalseAsOff() {
        val kill = AppConfig.parse(CONFIG.replace("KILL", """"signing":false,"inbox":"false","fees":true,"chat":null,"forms":0""")).killSwitches
        assertEquals(KillSwitches(setOf("signing", "inbox")), kill)
    }

    private companion object {
        const val CONFIG = """{"v":1,"typ":"starucation.app-config","env":"dev","kid":"k1","epoch":1,"seq":1,
            "issuedAt":"2026-12-01T00:00:00Z","expiresAt":"2026-12-31T00:00:00Z",
            "minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"contractVersion":"1","strings":{},"kill":{KILL}}"""
    }

    @Test
    fun anAppAreaNameAlsoStopsTheDataCallsBehindIt() {
        val holder = CapabilityHolder()
        holder.value = guardian
        holder.killSwitches = KillSwitches(setOf("signatures", "messages"))
        assertFalse(holder.value.has(PlatformFeatures.SIGNING))
        assertFalse(holder.value.has(PlatformFeatures.INBOX))
        assertTrue(holder.value.has(PlatformFeatures.FORMS))
    }

    @Test
    fun aSwitchNeverGivesBackWhatANarrowerAnswerLeftOut() {
        val narrow = CapabilityAnswer.parse(
            """{"contract":{"version":1,"steps":["1.1"]},"role":"GUARDIAN","features":{"signing":$rw,"forms":$rw},"school":{"name":"S"}}""",
            wired = PlatformFeatures.WIRED - PlatformFeatures.SIGNING,
        )
        val e = CapabilityEngine(narrow, KillSwitches(setOf("forms")))
        assertFalse(e.isVisible(Module.SIGNATURES), "not wired in this answer, so not shown under a switch either")
        assertFalse(e.isVisible(Module.FORMS))
    }

    @Test
    fun aSwitchedOffKeySendsNothingFromTheRealSource() = com.starucation.core.runSuspend {
        val t = com.starucation.core.FakeTransport()
        val source = com.starucation.core.data.PlatformSource(
            com.starucation.core.api.MobileApi(t, com.starucation.core.host.ApiHost.production, "0.1.0", delay = {}),
            { "tok" }, { com.starucation.core.model.CalendarDate(2026, 12, 7) },
            capabilityFetcher = { com.starucation.core.api.ApiResult.Ok(guardian) },
        )
        val wrapped = com.starucation.core.offline.OfflineSource(source, object : com.starucation.core.offline.OfflineStore {
            override fun read(name: String): String? = null
            override fun write(name: String, value: String) = Unit
            override fun clear() = Unit
        }, now = { 0L })
        wrapped.useKillSwitches(KillSwitches(setOf("signing", "notifications")))
        val notOpen = com.starucation.core.api.ApiResult.Failed(com.starucation.core.api.ApiError.NotOpenToApp)
        assertEquals(notOpen, wrapped.notifications(null, 20, false))
        assertEquals(notOpen, wrapped.markAllRead())
        assertTrue(t.sent.isEmpty(), "nothing sent before the answer either")
    }
}
