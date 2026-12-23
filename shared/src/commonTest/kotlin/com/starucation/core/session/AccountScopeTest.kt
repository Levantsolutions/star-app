package com.starucation.core.session

import com.starucation.core.FakeTransport
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.MobileApi
import com.starucation.core.host.ApiHost
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.ok
import com.starucation.core.runSuspend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D-199: an account on the phone is (schoolId, id); without a schoolId every key stays the earlier one. */
class AccountScopeTest {
    private val host = ApiHost.production
    private fun session(id: String = "u1", schoolId: String? = null, schoolName: String = "Sample") =
        SchoolSession(host, "T", Long.MAX_VALUE, Me(id, "N", Role.GUARDIAN, schoolName, null, schoolId))

    /** `GET /me` answering with [extra] inside its `User`. */
    private suspend fun me(extra: String): ApiResult<Me> {
        val body = """{"user":{"id":"u1","name":"N","role":"GUARDIAN","schoolName":"S"$extra},"expiresAt":"2026-12-03T20:00:00Z"}"""
        return MobileApi(FakeTransport(ok(body)), host, "0.1.0", delay = { }).me("tok")
    }

    private fun ApiResult<Me>.schoolId(): String? = (this as ApiResult.Ok).value.schoolId

    @Test
    fun theUserAnswerCarriesTheSchoolWhenItHasOne() = runSuspend {
        assertEquals("sch_1", me(""","schoolId":"sch_1"""").schoolId())
    }

    @Test
    fun anAnswerWithoutTheSchoolOrWithAnEmptyOneHasNone() = runSuspend {
        assertNull(me("").schoolId())
        assertNull(me(""","schoolId":""""").schoolId())
    }

    @Test
    fun aSchoolIdThatIsNotTextFailsTheAnswerAsAnyOtherField() = runSuspend {
        assertEquals(ApiResult.Failed(ApiError.Unexpected), me(""","schoolId":7"""))
    }

    @Test
    fun theSchoolIdIsNeverPrinted() {
        val me = session(schoolId = "sch_secret").me
        assertFalse("sch_secret" in me.toString())
        assertFalse("sch_secret" in session(schoolId = "sch_secret").toString())
    }

    @Test
    fun theSameIdInTwoSchoolsIsTwoAccounts() {
        val a = session(schoolId = "school-a")
        val b = session(schoolId = "school-b")
        assertNotEquals(AccountScope.owner(a), AccountScope.owner(b))
        assertNotEquals(AccountScope.person(a), AccountScope.person(b))
        assertNotEquals(a.storageKey, b.storageKey)
    }

    @Test
    fun theSameIdInTwoSchoolsWithTheSameNameIsStillTwoAccounts() {
        assertNotEquals(AccountScope.owner(session(schoolId = "a")), AccountScope.owner(session(schoolId = "b")))
    }

    @Test
    fun anAnswerWithoutTheSchoolKeepsEveryEarlierKey() {
        val s = session()
        assertFalse(AccountScope.isScoped(s))
        // Exactly the texts the app hashed before D-199, so what was kept is found again.
        assertEquals(host.origin + "|u1|Sample", AccountScope.owner(s))
        assertEquals("u1", AccountScope.person(s))
        assertEquals("school-" + stableHash(host.origin + "|u1"), s.storageKey)
    }

    @Test
    fun aScopedKeyNeverMatchesAnEarlierOne() {
        val scoped = session(schoolId = "school-a")
        assertTrue(AccountScope.isScoped(scoped))
        assertNotEquals(AccountScope.earlierOwner(scoped), AccountScope.owner(scoped))
        assertNotEquals(AccountScope.earlierPerson(scoped), AccountScope.person(scoped))
    }

    @Test
    fun theSchoolAndIdCannotRunIntoEachOther() {
        // The school's length is written, so moving text between the two never gives the same key.
        val one = session(id = "x\u0000y", schoolId = "a")
        val two = session(id = "y", schoolId = "a\u00001:x")
        assertNotEquals(AccountScope.owner(one), AccountScope.owner(two))
        assertNotEquals(AccountScope.owner(session(id = "bc", schoolId = "a")), AccountScope.owner(session(id = "c", schoolId = "ab")))
    }

    @Test
    fun theSchoolIdIsNotInAnyStoredKey() {
        val s = session(schoolId = "school-a")
        assertFalse("school-a" in s.storageKey)
    }
}
