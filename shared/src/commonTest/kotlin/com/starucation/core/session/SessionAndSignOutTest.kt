package com.starucation.core.session

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.host.ApiHost
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.runSuspend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** TEST-1: the session's rules, and sign-out's order (SEC-2). */
class SessionAndSignOutTest {
    private fun session(role: Role = Role.GUARDIAN, id: String = "u1") =
        SchoolSession(ApiHost.production, "secret-token", expiresAtMillis = 1_000, me = Me(id, "Sam Guardian", role, "River School", null))

    @Test
    fun aSessionExpiresAtItsTimeAndNeverPrintsTheToken() {
        val s = session()
        assertFalse(s.isExpired(999))
        assertTrue(s.isExpired(1_000))
        assertFalse("secret" in s.toString())
        assertFalse("Sam" in s.toString())
    }

    @Test
    fun theStorageKeyIsStablePerPersonAndNamesNoOne() {
        assertEquals(session().storageKey, session().storageKey)
        assertTrue(session(id = "u1").storageKey != session(id = "u2").storageKey)
        assertFalse("u1" in session().storageKey)
        assertTrue(session().storageKey.startsWith("school-"))
    }

    private class Recorder {
        val log = mutableListOf<String>()
        var device: ApiResult<Unit> = ApiResult.Ok(Unit)
        var end: ApiResult<Unit> = ApiResult.Ok(Unit)
        val steps = SignOut(
            keepPending = { log += "keep:$it" },
            dropPending = { log += "drop" },
            wipe = { log += "wipe:$it" },
            unregisterDevice = { log += "device"; device },
            endSessions = { log += "end"; end },
        )
    }

    @Test
    fun thePhoneIsWipedBeforeAnyNetworkCallAndThePendingSignOutIsKeptFirst() {
        val r = Recorder()
        r.steps.onPhone(session())
        assertEquals(listOf("keep:secret-token", "wipe:u1"), r.log, "no network on the phone part")
    }

    @Test
    fun thePlatformPartUnregistersThenEndsAndDropsThePending() = runSuspend {
        val r = Recorder()
        r.steps.onPlatform("t", Role.GUARDIAN)
        assertEquals(listOf("device", "end", "drop"), r.log)
    }

    @Test
    fun aPupilIsNeverUnregistered() = runSuspend {
        val r = Recorder()
        r.steps.onPlatform("t", Role.STUDENT)
        assertEquals(listOf("end", "drop"), r.log)
    }

    @Test
    fun anUnreachablePlatformKeepsThePendingSignOutForTheNextStart() = runSuspend {
        for (error in listOf(ApiError.Offline, ApiError.ServiceUnreachable, ApiError.Server(503))) {
            val r = Recorder().apply { end = ApiResult.Failed(error) }
            r.steps.onPlatform("t", Role.TEACHER)
            assertFalse("drop" in r.log, "$error keeps it")
        }
        val gone = Recorder().apply { end = ApiResult.Failed(ApiError.SignInAgain) }
        gone.steps.retry("t")
        assertEquals(listOf("end", "drop"), gone.log, "a token already invalid needs no retry")
    }

    @Test
    fun aFailedDeviceStepStillEndsTheSessions() = runSuspend {
        val r = Recorder().apply { device = ApiResult.Failed(ApiError.Offline) }
        r.steps.onPlatform("t", Role.GUARDIAN)
        assertEquals(listOf("device", "end", "drop"), r.log)
    }
}
