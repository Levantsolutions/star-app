package com.starucation.core.capability

import com.starucation.core.FakeTransport
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.DevicePlatform
import com.starucation.core.api.MobileApi
import com.starucation.core.host.ApiHost
import com.starucation.core.model.Role
import com.starucation.core.nav.BottomItem
import com.starucation.core.nav.RoleNavigation
import com.starucation.core.update.AppVersion
import com.starucation.core.ok
import com.starucation.core.runSuspend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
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
        assertFalse(CapabilityEngine(all(), killSwitches = KillSwitches.of(Module.FEES)).isVisible(Module.FEES))
    }

    @Test
    fun newerKillSwitchesReplaceTheOldOnesAndNeverGrant() {
        val switched = CapabilityEngine(all(), killSwitches = KillSwitches.of(Module.FEES)).withKillSwitches(KillSwitches.of(Module.LEAVE))
        assertTrue(switched.isVisible(Module.FEES))
        assertFalse(switched.isVisible(Module.LEAVE))
        val none = CapabilityEngine(CapabilityAnswer(mapOf(Module.FEES to Access(false, false)), "1.1")).withKillSwitches(KillSwitches.NONE)
        assertFalse(none.isVisible(Module.FEES))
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
            """{"contract":{"version":1,"steps":["1.1","1.2"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"GUARDIAN",
              "features":{"fees":{"read":true,"write":false},"teleport":{"read":true,"write":true}},
              "stepUp":{"proofs":["code","recovery"],"windowSeconds":300},"uploads":{"maxBytes":4194304,"maxFiles":5,"types":["application/pdf"]},
              "school":{"name":"Sample","timeZone":"Asia/Qatar","locale":"en-AE","currency":"QAR"}}""",
            wired = setOf("fees"),
        )
        assertEquals("1", a.contractVersion)
        assertEquals(300, a.stepUpWindowSeconds)
        assertEquals(5, a.uploadMaxFiles)
        assertTrue(a.has("teleport"))
        assertEquals(Access(true, false), a.features[Module.FEES])
        assertEquals(setOf("1.1", "1.2"), a.steps)
        assertEquals("QAR", a.schoolCurrency)
        assertEquals(4194304L, a.uploadMaxBytes)
        assertTrue(CapabilityEngine(a).isVisible(Module.TODAY))
    }

    @Test
    fun aReleaseOlderThanTheMinimumIsSentToTheUpdateScreen() = runSuspend {
        suspend fun check(min: String, version: String) =
            MobileApi(FakeTransport(minAnswer(min)), ApiHost.production, version, delay = {}).capabilities("tok")
        assertEquals(ApiResult.Failed(ApiError.UpdateRequired), check("1.2.0", "1.1.9"))
        assertIs<ApiResult.Ok<CapabilityAnswer>>(check("1.2.0", "1.2.0"))
        assertIs<ApiResult.Ok<CapabilityAnswer>>(check("1.2.0", "2.0.0"))
        // The iOS minimum (9.9.9 here) is ignored, also when it is the higher one.
        assertIs<ApiResult.Ok<CapabilityAnswer>>(check("0.0.1", "1.0.0"))
    }

    @Test
    fun aTestBuildIsNeverLockedOutByTheMinimum() = runSuspend {
        suspend fun check(min: String, version: String) =
            MobileApi(FakeTransport(minAnswer(min)), ApiHost.production, version, delay = {}).capabilities("tok")
        // The platform's real answer today ("1.0.0", the first release) against today's builds.
        assertIs<ApiResult.Ok<CapabilityAnswer>>(check("1.0.0", "0.1.0"))
        assertIs<ApiResult.Ok<CapabilityAnswer>>(check("1.0.0", "0.1.0-dev.12"))
        assertIs<ApiResult.Ok<CapabilityAnswer>>(check("1.3.0", "1.2.0-dev.3"))
        // A minimum or a build version that is not x.y.z never locks the app out.
        assertIs<ApiResult.Ok<CapabilityAnswer>>(check("soon", "1.0.0"))
        assertIs<ApiResult.Ok<CapabilityAnswer>>(check("2.0.0", "local"))
    }

    @Test
    fun anAnswerWithoutAMinimumIsKept() = runSuspend {
        val t = FakeTransport(ok("""{"contract":{"version":1,"steps":["1.1"]},"role":"GUARDIAN","features":{},"school":{"name":"S"}}"""))
        val answer = MobileApi(t, ApiHost.production, "1.0.0", delay = {}).capabilities("tok")
        assertEquals(null, assertIs<ApiResult.Ok<CapabilityAnswer>>(answer).value.minAppVersionAndroid)
        assertEquals(null, CapabilityAnswer.parse("""{"contract":{"version":1},"features":{}}""").minAppVersionAndroid)
    }

    @Test
    fun theIosAppIsHeldToTheIosMinimum() = runSuspend {
        // The Android minimum is 1.0.0 and the iOS one 9.9.9 (minAnswer): each app reads only its own.
        val ios = MobileApi(FakeTransport(minAnswer("1.0.0")), ApiHost.production, "2.0.0", delay = {}, platform = DevicePlatform.IOS)
        assertEquals(ApiResult.Failed(ApiError.UpdateRequired), ios.capabilities("tok"))
        val android = MobileApi(FakeTransport(minAnswer("1.0.0")), ApiHost.production, "2.0.0", delay = {})
        assertIs<ApiResult.Ok<CapabilityAnswer>>(android.capabilities("tok"))
        val parsed = CapabilityAnswer.parse("""{"contract":{"version":1},"minAppVersion":{"ios":"3.1.0"},"features":{}}""")
        assertEquals(AppVersion.parse("3.1.0"), parsed.minAppVersionIos)
        assertEquals(null, parsed.minAppVersionAndroid)
        assertEquals(true, parsed.requiresUpdate("3.0.9", DevicePlatform.IOS))
        assertEquals(false, parsed.requiresUpdate("3.0.9"))
        assertEquals(false, parsed.requiresUpdate("3.0.9-dev.1", DevicePlatform.IOS))
        assertEquals(null, CapabilityAnswer.parse("""{"contract":{"version":1},"minAppVersion":{"ios":"soon"},"features":{}}""").minAppVersionIos)
    }

    private fun minAnswer(min: String) = ok(
        """{"contract":{"version":1,"steps":["1.1"]},"minAppVersion":{"android":"$min","ios":"9.9.9"},""" +
            """"role":"GUARDIAN","features":{},"school":{"name":"S"}}""",
    )

    private val guardianAnswer = """{"contract":{"version":1,"steps":["1.1","1.2","1.7"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},
        "role":"GUARDIAN","features":{"notifications":{"read":true,"write":true},"fees":{"read":true,"write":false},
        "account.password":{"read":true,"write":true},"account.recovery":{"read":true,"write":false}},
        "stepUp":{"proofs":["code"],"windowSeconds":300},"uploads":{"maxBytes":1,"maxFiles":1,"types":[]},
        "school":{"name":"S","timeZone":"Asia/Qatar","locale":"en"}}"""

    @Test
    fun aListedFeatureStaysHiddenUntilTheAppWiresIt() {
        val signing = guardianAnswer.replace("\"fees\":", "\"signing\":")
        val e = CapabilityEngine(CapabilityAnswer.parse(signing, wired = PlatformFeatures.WIRED - PlatformFeatures.SIGNING))
        assertTrue(e.isVisible(Module.NOTIFICATIONS))
        assertFalse(e.isVisible(Module.SIGNATURES), "a listed key the app has not wired keeps its area hidden")
        // Signing is wired from step 8c-2.
        assertTrue(CapabilityEngine(CapabilityAnswer.parse(signing)).isVisible(Module.SIGNATURES))
        // Chat is wired from step 8a, for guardians only.
        val chat = CapabilityEngine(CapabilityAnswer.parse(guardianAnswer.replace("\"fees\":", "\"chat\":")))
        assertTrue(chat.isVisibleFor(Role.GUARDIAN, Module.CHAT))
        listOf(Role.STUDENT, Role.TEACHER, Role.STAFF, Role.PRINCIPAL).forEach { assertFalse(chat.isVisibleFor(it, Module.CHAT)) }
        // Leave and the office's family notices are wired from step 7b.
        assertTrue(PlatformFeatures.LEAVE in PlatformFeatures.WIRED && PlatformFeatures.APPROVALS in PlatformFeatures.WIRED)
        assertTrue(CapabilityEngine(CapabilityAnswer.parse(guardianAnswer.replace("\"fees\":", "\"leave\":"))).isVisible(Module.LEAVE))
        // Expenses are wired from step 7a.
        assertTrue(PlatformFeatures.EXPENSES in PlatformFeatures.WIRED)
        assertTrue(CapabilityEngine(CapabilityAnswer.parse(guardianAnswer.replace("\"fees\":", "\"expenses\":"))).isVisible(Module.EXPENSES))
        assertEquals(null, CapabilityAnswer.parse(signing).schoolCurrency)
        // Fees are wired from step 4a: listed, they show; students never see them, whatever the answer says.
        val fees = CapabilityEngine(CapabilityAnswer.parse(guardianAnswer))
        assertTrue(PlatformFeatures.FEES in PlatformFeatures.WIRED)
        assertTrue(fees.isVisible(Module.FEES))
        assertFalse(fees.isVisibleFor(Role.STUDENT, Module.FEES))
    }

    @Test
    fun accountKeysComeOnlyFromTheAnswer() {
        val a = CapabilityAnswer.parse(guardianAnswer)
        assertTrue(a.canWrite(PlatformFeatures.ACCOUNT_PASSWORD))
        assertFalse(a.canWrite(PlatformFeatures.ACCOUNT_RECOVERY), "read without write is not enough to act")
        assertFalse(CapabilityAnswer.contractV1Only().has(PlatformFeatures.ACCOUNT_PASSWORD))
        assertTrue(PlatformFeatures.STEP_ACCOUNT in a.steps)
        // Settings shows the account actions through the engine, which grants nothing the answer does not.
        assertTrue(CapabilityEngine(a).canWriteFeature(PlatformFeatures.ACCOUNT_PASSWORD))
        assertFalse(CapabilityEngine(a).canWriteFeature(PlatformFeatures.ACCOUNT_RECOVERY))
        assertFalse(CapabilityEngine(CapabilityAnswer.contractV1Only()).canWriteFeature(PlatformFeatures.ACCOUNT_PASSWORD))
    }

    @Test
    fun severalKeysOnOneAreaCombineAndUnreadableKeysOpenNothing() {
        val m = PlatformFeatures.modules(
            mapOf("pupil" to Access(true, false), "teacher.assignments" to Access(true, true), "chat" to Access(false, true)),
            wired = setOf("pupil", "teacher.assignments", "chat"),
        )
        assertEquals(Access(true, true), m[Module.HOMEWORK])
        assertEquals(Access(true, false), m[Module.GRADES])
        assertFalse(Module.CHAT in m)
    }

    @Test
    fun aMalformedAnswerFails() {
        assertFailsWith<com.starucation.core.json.JsonShapeException> {
            CapabilityAnswer.parse("""{"contract":{"steps":[]},"features":{}}""")
        }
        assertFailsWith<com.starucation.core.json.JsonShapeException> {
            CapabilityAnswer.parse("""{"contract":{"version":1},"features":{"fees":true}}""")
        }
    }

    @Test
    fun familyAndAnnouncementsAreWired() {
        assertTrue(PlatformFeatures.FAMILY in PlatformFeatures.WIRED)
        assertTrue(PlatformFeatures.ANNOUNCEMENTS in PlatformFeatures.WIRED)
        val a = CapabilityAnswer.parse(guardianAnswer.replace("\"fees\":", "\"family\":{\"read\":true,\"write\":false},\"announcements\":{\"read\":true,\"write\":false},\"fees\":"))
        assertTrue(a.has(PlatformFeatures.FAMILY))
        assertTrue(CapabilityEngine(a).isVisible(Module.ANNOUNCEMENTS))
        assertFalse(CapabilityEngine(CapabilityAnswer.parse(guardianAnswer)).isVisible(Module.ANNOUNCEMENTS), "not listed, not shown")
    }
}
