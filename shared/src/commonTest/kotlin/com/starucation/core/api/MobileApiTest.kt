package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.discovery.SchoolAddress
import com.starucation.core.model.Role
import com.starucation.core.net.HttpMethod
import com.starucation.core.net.NetworkUnavailable
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MobileApiTest {
    private val school = SchoolAddress.parse("https://river.example.org")!!
    private val delays = mutableListOf<Long>()
    private fun api(t: FakeTransport) = MobileApi(t, school, delay = { delays += it })

    private val meJson = """{"user":{"id":"u1","name":"Alex Example","role":"GUARDIAN","schoolName":"Sample"},"expiresAt":"2026-12-03T20:00:00Z","extra":1}"""

    @Test
    fun meSendsBearerOnlyAndParsesUser() = runSuspend {
        val t = FakeTransport(ok(meJson))
        val result = api(t).me("tok")
        val me = assertIs<ApiResult.Ok<*>>(result).value as com.starucation.core.model.Me
        assertEquals(Role.GUARDIAN, me.role)
        val req = t.sent.single()
        assertEquals("https://river.example.org/api/v1/mobile/me", req.url)
        assertEquals("Bearer tok", req.headers["Authorization"])
        assertFalse(req.headers.keys.any { it.equals("Cookie", ignoreCase = true) })
        assertEquals("no-store", req.headers["Cache-Control"])
    }

    @Test
    fun unknownRoleIsUnexpected() = runSuspend {
        val t = FakeTransport(ok(meJson.replace("GUARDIAN", "PLATFORM_ADMIN")))
        assertEquals(ApiResult.Failed(ApiError.Unexpected), api(t).me("tok"))
    }

    @Test
    fun anyUnauthorisedMeansSignInAgain() = runSuspend {
        val t = FakeTransport(status(401))
        assertEquals(ApiResult.Failed(ApiError.SignInAgain), api(t).me("tok"))
    }

    @Test
    fun signInWithMfaReturnsChallenge() = runSuspend {
        val t = FakeTransport(status(401, """{"error":"x","mfaRequired":true,"challenge":"c1"}"""))
        assertEquals(SignInAnswer.NeedsSecondStep("c1"), api(t).signIn("a@b.org", "pw"))
        assertEquals(HttpMethod.POST, t.sent.single().method)
        assertFalse("Authorization" in t.sent.single().headers)
    }

    @Test
    fun signInRefusalCodesMapToScreens() = runSuspend {
        for (r in Refusal.entries.filter { it != Refusal.UNKNOWN }) {
            val t = FakeTransport(status(403, """{"error":"x","code":"${r.code}"}"""))
            assertEquals(SignInAnswer.Refused(r), api(t).signIn("a", "b"))
        }
        val t = FakeTransport(status(403, """{"error":"x","code":"something_new"}"""))
        assertEquals(SignInAnswer.Refused(Refusal.UNKNOWN), api(t).signIn("a", "b"))
    }

    @Test
    fun signInIsNeverRetried() = runSuspend {
        val t = FakeTransport(status(503))
        assertIs<SignInAnswer.Failed>(api(t).signIn("a", "b"))
        assertEquals(1, t.sent.size)
    }

    @Test
    fun secondStepReturnsSessionAndRecoveryCount() = runSuspend {
        val t = FakeTransport(ok("""{"token":"T","expiresAt":"2026-12-03T20:00:00Z","user":{"id":"u","name":"N","role":"TEACHER","schoolName":"S"},"recoveryCodesLeft":2}"""))
        val answer = assertIs<SecondStepAnswer.SignedIn>(api(t).secondStep("c", " 123456 "))
        assertEquals(2, answer.session.recoveryCodesLeft)
        assertTrue("123456" in t.sent.single().body!!)
        assertFalse("T" in answer.session.toString().substringAfter("token="). substringBefore(","), "token is redacted in toString")
    }

    @Test
    fun getRetriesHonourRetryAfter() = runSuspend {
        val t = FakeTransport(status(429, headers = mapOf("Retry-After" to "3")), ok(meJson))
        assertIs<ApiResult.Ok<*>>(api(t).me("tok"))
        assertEquals(listOf(3000L), delays)
    }

    @Test
    fun longRetryAfterIsReturnedNotWaited() = runSuspend {
        val t = FakeTransport(status(429, headers = mapOf("retry-after" to "120")))
        assertEquals(ApiResult.Failed(ApiError.TooManyRequests(120)), api(t).me("tok"))
        assertTrue(delays.isEmpty())
    }

    @Test
    fun postIsNotRetriedOnServerError() = runSuspend {
        val t = FakeTransport(status(502))
        assertEquals(ApiResult.Failed(ApiError.Server(502)), api(t).markAllRead("tok"))
        assertEquals(1, t.sent.size)
    }

    @Test
    fun offlineAfterRetries() = runSuspend {
        val t = FakeTransport(NetworkUnavailable(), NetworkUnavailable(), NetworkUnavailable())
        assertEquals(ApiResult.Failed(ApiError.Offline), api(t).me("tok"))
        assertEquals(3, t.sent.size)
    }

    @Test
    fun notificationsQueryAndBounds() = runSuspend {
        val t = FakeTransport(ok("""{"items":[{"id":"n1","title":"T","createdAt":"2026-12-03T10:00:00Z","read":false}],"unread":4,"next":"n1"}"""))
        val page = (api(t).notifications("tok", before = "a b", limit = 10, unreadOnly = true) as ApiResult.Ok).value
        assertEquals(4, page.unread)
        assertEquals("https://river.example.org/api/v1/mobile/notifications?before=a%20b&limit=10&unread=1", t.sent.single().url)
        assertFailsWith<IllegalArgumentException> { runSuspend { api(FakeTransport()).notifications("tok", limit = 51) } }
        assertFailsWith<IllegalArgumentException> { runSuspend { api(FakeTransport()).markRead("tok", emptyList()) } }
    }

    @Test
    fun deviceRegistrationBody() = runSuspend {
        val t = FakeTransport(status(204, ""))
        assertEquals(ApiResult.Ok(Unit), api(t).registerDevice("tok", DevicePlatform.ANDROID, "fcm", "1.0.0"))
        assertEquals(HttpMethod.PUT, t.sent.single().method)
        assertEquals("""{"platform":"android","token":"fcm","appVersion":"1.0.0"}""", t.sent.single().body)
    }

    @Test
    fun confirmSchoolNeedsJson401WithoutCredentials() = runSuspend {
        val t = FakeTransport(status(401, """{"error":"unauthorized"}"""))
        assertEquals(MobileApi.SchoolCheck.CONFIRMED, api(t).confirmSchool())
        assertFalse("Authorization" in t.sent.single().headers)
        assertEquals(MobileApi.SchoolCheck.NOT_A_SCHOOL, api(FakeTransport(status(404))).confirmSchool())
        assertEquals(MobileApi.SchoolCheck.NOT_A_SCHOOL, api(FakeTransport(status(401, "<html>"))).confirmSchool())
        assertEquals(MobileApi.SchoolCheck.NOT_A_SCHOOL, api(FakeTransport(ok("{}"))).confirmSchool())
    }

    @Test
    fun contractListsExactlyTheV1Routes() {
        assertEquals(8, ContractV1.routes.size)
        assertTrue(ContractV1.routes.all { it.path.startsWith("/api/auth/native/") || it.path.startsWith("/api/v1/mobile/") })
    }

    @Test
    fun requestToStringHidesQuery() {
        val r = com.starucation.core.net.HttpRequest(HttpMethod.GET, "https://x.example.org/p?secret=1")
        assertFalse("secret" in r.toString())
    }
}
