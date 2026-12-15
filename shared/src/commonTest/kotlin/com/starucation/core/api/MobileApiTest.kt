package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.host.ApiHost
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
    private val host = ApiHost.production
    private val delays = mutableListOf<Long>()
    private fun api(t: FakeTransport) = MobileApi(t, host, "0.1.0", delay = { delays += it })

    private val meJson = """{"user":{"id":"u1","name":"Alex Example","role":"GUARDIAN","schoolName":"Sample"},"expiresAt":"2026-12-03T20:00:00Z","extra":1}"""

    @Test
    fun meSendsBearerOnlyAndParsesUser() = runSuspend {
        val t = FakeTransport(ok(meJson))
        val result = api(t).me("tok")
        val me = assertIs<ApiResult.Ok<*>>(result).value as com.starucation.core.model.Me
        assertEquals(Role.GUARDIAN, me.role)
        val req = t.sent.single()
        assertEquals("https://app.starucation.com/api/v1/mobile/me", req.url)
        assertEquals("0.1.0", req.headers["X-App-Version"])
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
    fun hostMovedAsksForAnUpdate() = runSuspend {
        // The contract's 410 `host_moved` ("This server has moved. Update the app.") reads as the update screen,
        // on sign-in and on any other call; another 410, or one without the platform's marker, does not.
        val moved = """{"error":"x","code":"host_moved"}"""
        assertEquals(SignInAnswer.Failed(ApiError.UpdateRequired), api(FakeTransport(status(410, moved))).signIn("a@b.org", "pw"))
        assertEquals(ApiResult.Failed(ApiError.UpdateRequired), api(FakeTransport(status(410, moved))).me("tok"))
        assertEquals(ApiResult.Failed(ApiError.Unexpected), api(FakeTransport(status(410, """{"error":"x","code":"gone"}"""))).me("tok"))
        val foreign = com.starucation.core.net.HttpResponse(410, mapOf("Content-Type" to "application/json"), moved)
        assertEquals(ApiResult.Failed(ApiError.ServiceUnreachable), api(FakeTransport(foreign)).me("tok"))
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
        val t = FakeTransport(ok("""{"items":[{"id":"n1","type":"fee.due","body":"T","link":null,"readAt":null,"createdAt":"2026-12-03T10:00:00Z"}],"unread":4,"next":"n1"}"""))
        val page = (api(t).notifications("tok", before = "a b", limit = 10, unreadOnly = true) as ApiResult.Ok).value
        assertEquals(4, page.unread)
        assertEquals("https://app.starucation.com/api/v1/mobile/notifications?before=a%20b&limit=10&unread=1", t.sent.single().url)
        assertFailsWith<IllegalArgumentException> { runSuspend { api(FakeTransport()).notifications("tok", limit = 51) } }
        assertFailsWith<IllegalArgumentException> { runSuspend { api(FakeTransport()).markRead("tok", emptyList()) } }
    }

    @Test
    fun deviceRegistrationBody() = runSuspend {
        val t = FakeTransport(ok("""{"ok":true,"expiresAt":"2027-01-02T00:00:00Z"}"""))
        assertEquals(ApiResult.Ok(Unit), api(t).registerDevice("tok", DevicePlatform.ANDROID, "fcm", "1.0.0"))
        assertEquals(HttpMethod.PUT, t.sent.single().method)
        assertEquals("""{"platform":"android","token":"fcm","appVersion":"1.0.0"}""", t.sent.single().body)
    }

    @Test
    fun secondStepRestartEndsTheChallenge() = runSuspend {
        assertEquals(SecondStepAnswer.ChallengeEnded, api(FakeTransport(status(401, """{"error":"x","restart":true}"""))).secondStep("c", "1"))
        assertEquals(SecondStepAnswer.WrongCode, api(FakeTransport(status(401, """{"error":"bad"}"""))).secondStep("c", "1"))
    }

    @Test
    fun meAcceptsNullExpiryAndAPupilButRefusesAnUnknownRole() = runSuspend {
        val me = (api(FakeTransport(ok(meJson.replace("\"2026-12-03T20:00:00Z\"", "null")))).me("tok") as ApiResult.Ok).value
        assertEquals(null, me.expiresAt)
        // A pupil signs in only where the platform's pupil test switch is on (step pupil); the platform decides that.
        assertEquals(Role.STUDENT, (api(FakeTransport(ok(meJson.replace("GUARDIAN", "STUDENT")))).me("tok") as ApiResult.Ok).value.role)
        assertEquals(ApiResult.Failed(ApiError.Unexpected), api(FakeTransport(ok(meJson.replace("GUARDIAN", "PLATFORM_ADMIN")))).me("tok"))
    }

    @Test
    fun markReadReturnsUnreadCount() = runSuspend {
        val t = FakeTransport(ok("""{"ok":true,"marked":2,"unread":3}"""))
        assertEquals(ApiResult.Ok(3), api(t).markRead("tok", listOf("a", "b")))
    }

    @Test
    fun tooOldAppIsTold() = runSuspend {
        assertEquals(ApiResult.Failed(ApiError.UpdateRequired), api(FakeTransport(status(426, """{"error":"x","code":"app_update_required"}"""))).me("tok"))
    }

    @Test
    fun contractListsExactlyTheV1Routes() {
        // Grows only as a wiring PR adds contract routes (docs/PLATFORM_CHANGES.md).
        assertEquals(68, ContractV1.routes.size)
        assertEquals(ContractV1.routes.size, ContractV1.routes.map { it.method to it.path }.toSet().size)
        assertTrue(ContractV1.routes.all { it.path.startsWith("/api/auth/native/") || it.path.startsWith("/api/v1/mobile/") })
    }

    @Test
    fun requestToStringHidesQuery() {
        val r = com.starucation.core.net.HttpRequest(HttpMethod.GET, "https://x.example.org/p?secret=1")
        assertFalse("secret" in r.toString())
    }
}
