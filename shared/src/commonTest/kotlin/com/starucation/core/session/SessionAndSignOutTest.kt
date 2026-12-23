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
            dropPending = { log += "drop:$it" },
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
    fun theWipeIsGivenTheAccountBySchoolAndIdOnceTheAnswerCarriesTheSchool() {
        val r = Recorder()
        val scoped = session().let { it.copy(me = it.me.copy(schoolId = "school-a")) }
        r.steps.onPhone(scoped)
        assertEquals("wipe:" + AccountScope.person(scoped), r.log[1], "D-199: not the bare id")
        assertTrue(r.log[1] != "wipe:u1")
    }

    @Test
    fun thePlatformPartUnregistersThenEndsAndDropsThePending() = runSuspend {
        val r = Recorder()
        r.steps.onPlatform("t", Role.GUARDIAN)
        assertEquals(listOf("device", "end", "drop:t"), r.log)
    }

    @Test
    fun aPupilIsNeverUnregistered() = runSuspend {
        val r = Recorder()
        r.steps.onPlatform("t", Role.STUDENT)
        assertEquals(listOf("end", "drop:t"), r.log)
    }

    @Test
    fun anUnreachablePlatformKeepsThePendingSignOutForTheNextStart() = runSuspend {
        for (error in listOf(ApiError.Offline, ApiError.ServiceUnreachable, ApiError.Server(503))) {
            val r = Recorder().apply { end = ApiResult.Failed(error) }
            r.steps.onPlatform("t", Role.TEACHER)
            assertFalse(r.log.any { it.startsWith("drop") }, "$error keeps it")
        }
        val gone = Recorder().apply { end = ApiResult.Failed(ApiError.SignInAgain) }
        gone.steps.retry("t")
        assertEquals(listOf("end", "drop:t"), gone.log, "a token already invalid needs no retry")
    }

    @Test
    fun aFailedDeviceStepStillEndsTheSessions() = runSuspend {
        val r = Recorder().apply { device = ApiResult.Failed(ApiError.Offline) }
        r.steps.onPlatform("t", Role.GUARDIAN)
        assertEquals(listOf("device", "end", "drop:t"), r.log)
    }

    @Test
    fun aSecondSignOutNeverOverwritesTheFirst() {
        val one = PendingSignOuts.add(null, "a")
        val two = PendingSignOuts.add(one, "b")
        assertEquals(listOf("a", "b"), PendingSignOuts.decode(two))
        assertEquals(listOf("b"), PendingSignOuts.decode(PendingSignOuts.remove(two, "a")))
        assertEquals(null, PendingSignOuts.remove(PendingSignOuts.add(null, "a"), "a"), "none left: the entry goes")
        assertEquals(listOf("a", "b"), PendingSignOuts.decode(PendingSignOuts.add(two, "a").let { PendingSignOuts.add(it, "b") }).sorted())
    }

    @Test
    fun theOlderOneTokenFormIsStillRead() {
        assertEquals(listOf("old"), PendingSignOuts.decode("""{"token":"old"}"""))
        assertEquals(emptyList(), PendingSignOuts.decode("not json"))
        assertEquals(emptyList(), PendingSignOuts.decode(null))
    }

    @Test
    fun atMostTenAreKeptOldestFirstOut() {
        var text: String? = null
        for (i in 1..12) text = PendingSignOuts.add(text, "t$i")
        assertEquals((3..12).map { "t$it" }, PendingSignOuts.decode(text))
    }

    @Test
    fun aFailedSaveOfThePendingSignOutStillWipesThePhone() {
        val log = mutableListOf<String>()
        val steps = SignOut(
            keepPending = { error("could not save") }, dropPending = {}, wipe = { log += "wipe:$it" },
            unregisterDevice = { ApiResult.Ok(Unit) }, endSessions = { ApiResult.Ok(Unit) },
        )
        steps.onPhone(session())
        assertEquals(listOf("wipe:u1"), log)
    }
}
