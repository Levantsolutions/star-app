package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.PLATFORM
import com.starucation.core.auth.SignInFlow
import com.starucation.core.edge
import com.starucation.core.host.ApiHost
import com.starucation.core.net.HttpResponse
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * A refusal from in front of the platform (a login wall, a proxy, a captive portal) must read
 * "Can't reach the school service", never "wrong email or password", and must not end the session.
 */
class EdgeRefusalTest {
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})

    private val edgeAnswers = listOf(
        edge(401),
        edge(403),
        edge(407, body = "Proxy authentication required", contentType = "text/plain"),
        edge(302, body = "", contentType = null),
        edge(401, body = """{"message":"Unauthorized"}""", contentType = "application/json"),
        edge(401, body = """{"error":"x"}""", contentType = "text/html"),
        edge(401, body = "", contentType = null),
        edge(401, body = """{"error":{"message":"denied"}}""", contentType = "application/json"),
    )

    @Test
    fun signInEdgeRefusalIsServiceUnreachableNotWrongPassword() = runSuspend {
        for (answer in edgeAnswers) {
            val result = api(FakeTransport(answer)).signIn("a@b.org", "pw")
            assertEquals(SignInAnswer.Failed(ApiError.ServiceUnreachable), result, "status ${answer.status}")
            assertNotEquals<SignInAnswer>(SignInAnswer.WrongCredentials, result)
        }
    }

    @Test
    fun platformWrongPasswordStillReadsAsWrongPassword() = runSuspend {
        assertEquals(SignInAnswer.WrongCredentials, api(FakeTransport(status(401, """{"error":"Wrong email or password"}"""))).signIn("a", "b"))
    }

    @Test
    fun secondStepEdgeRefusalIsServiceUnreachable() = runSuspend {
        assertEquals(SecondStepAnswer.Failed(ApiError.ServiceUnreachable), api(FakeTransport(edge(401))).secondStep("c", "123456"))
    }

    @Test
    fun dataRouteEdgeRefusalKeepsTheSession() = runSuspend {
        assertEquals(ApiResult.Failed(ApiError.ServiceUnreachable), api(FakeTransport(edge(401))).me("tok"))
        assertEquals(ApiResult.Failed(ApiError.SignInAgain), api(FakeTransport(status(401))).me("tok"))
    }

    @Test
    fun signInFlowShowsTheServiceProblemAndKeepsAttempts() = runSuspend {
        val mfa = status(401, """{"error":"x","mfaRequired":true,"challenge":"c"}""")
        val wrong = status(401, """{"error":"bad code"}""")
        val flow = SignInFlow(api(FakeTransport(edge(401), mfa, edge(401), wrong, wrong, wrong, wrong)), nowMillis = { 0L })
        val first = flow.submitCredentials("a@b.org", "pw")
        assertEquals(SignInFlow.State.Problem(ApiError.ServiceUnreachable), first)
        assertNotEquals<SignInFlow.State>(SignInFlow.State.WrongCredentials, first)
        assertEquals(SignInFlow.State.EnterCode(5, wrongCode = false), flow.submitCredentials("a@b.org", "pw"))
        assertEquals(SignInFlow.State.Problem(ApiError.ServiceUnreachable), flow.submitCode("123456"))
        // The refused code never reached the platform, so all five attempts are still there.
        repeat(4) { i -> assertEquals(SignInFlow.State.EnterCode(4 - i, wrongCode = true), flow.submitCode("000000")) }
    }

    @Test
    fun serviceUnreachableHasItsOwnMessage() {
        assertEquals(ProblemKind.SERVICE_UNREACHABLE, ApiError.ServiceUnreachable.problemKind())
    }

    @Test
    fun platformJsonIsRecognisedWhateverTheHeaderSpelling() = runSuspend {
        val bodies = listOf(
            mapOf("content-type" to "application/json"),
            mapOf("CONTENT-TYPE" to "Application/JSON; Charset=UTF-8"),
            mapOf("Content-Type" to "application/problem+json"),
        )
        for (headers in bodies) {
            val answer = HttpResponse(401, PLATFORM + headers, """{"error":"Wrong email or password"}""")
            assertEquals(SignInAnswer.WrongCredentials, api(FakeTransport(answer)).signIn("a", "b"), headers.toString())
        }
    }

    @Test
    fun a404WithoutTheMarkerIsNotThePlatforms() = runSuspend {
        // A host's own 404 page (a login wall's, a proxy's): the request never reached the platform (D-116).
        assertEquals(ApiResult.Failed(ApiError.ServiceUnreachable), api(FakeTransport(edge(404))).me("tok"))
        assertEquals(SignInAnswer.Failed(ApiError.ServiceUnreachable), api(FakeTransport(edge(404))).signIn("a", "b"))
        val json = edge(404, """{"error":"Not found","code":"not_found"}""", "application/json")
        assertEquals(ApiResult.Failed(ApiError.ServiceUnreachable), api(FakeTransport(json)).me("tok"))
    }

    @Test
    fun otherStatusesKeepTheirMeaning() = runSuspend {
        // D-116: the platform's own 404 carries the marker and means "not available here", JSON or not.
        assertEquals(ApiResult.Failed(ApiError.NotFound), api(FakeTransport(status(404, """{"error":"Not found","code":"not_found"}"""))).me("tok"))
        assertEquals(ApiResult.Failed(ApiError.NotFound), api(FakeTransport(HttpResponse(404, PLATFORM, "Not found"))).me("tok"))
        assertEquals(SignInAnswer.Failed(ApiError.NotFound), api(FakeTransport(status(404))).signIn("a", "b"))
        assertEquals(SignInAnswer.Refused(Refusal.SCHOOL_CLOSED), api(FakeTransport(status(403, """{"error":"x","code":"school_closed"}"""))).signIn("a", "b"))
        assertEquals(ApiResult.Failed(ApiError.StepUpRequired), api(FakeTransport(status(403, """{"error":"x","code":"step_up_required"}"""))).me("tok"))
        assertEquals(ApiResult.Failed(ApiError.Forbidden("not_yours")), api(FakeTransport(status(403, """{"error":"x","code":"not_yours"}"""))).me("tok"))
        assertEquals(ApiResult.Failed(ApiError.Conflict("busy")), api(FakeTransport(status(409, """{"error":"x","code":"busy"}"""))).me("tok"))
        assertEquals(ApiResult.Failed(ApiError.Invalid("bad")), api(FakeTransport(status(422, """{"error":"x","code":"bad"}"""))).me("tok"))
        assertEquals(SecondStepAnswer.WrongCode, api(FakeTransport(status(400))).secondStep("c", "1"))
    }

    @Test
    fun anAnswerWithoutTheMarkerIsNotThePlatforms() = runSuspend {
        val json = mapOf("Content-Type" to "application/json")
        // A proxy's JSON 401 is never a sign-out, and a portal's 200 is never read as data.
        val signedOut = HttpResponse(401, json, """{"error":"Signed out","code":"signed_out"}""")
        assertEquals(ApiResult.Failed(ApiError.ServiceUnreachable), api(FakeTransport(signedOut)).me("tok"))
        val wrong = HttpResponse(401, json, """{"error":"Wrong email or password"}""")
        assertEquals(SignInAnswer.Failed(ApiError.ServiceUnreachable), api(FakeTransport(wrong)).signIn("a", "b"))
        assertEquals(ApiResult.Failed(ApiError.ServiceUnreachable), api(FakeTransport(HttpResponse(200, json, "{}"))).me("tok"))
        assertEquals(ApiResult.Failed(ApiError.ServiceUnreachable), api(FakeTransport(HttpResponse(426, json, """{"error":"x"}"""))).me("tok"))
        // A wrong value is not the marker either, nor an empty one or one repeated with a different value.
        for (value in listOf("", "1,2")) {
            val bad = HttpResponse(401, json + (MobileApi.PLATFORM_MARKER to value), """{"error":"x","code":"signed_out"}""")
            assertEquals(ApiResult.Failed(ApiError.ServiceUnreachable), api(FakeTransport(bad)).me("tok"), value)
        }
        val wrongValue = HttpResponse(401, json + (MobileApi.PLATFORM_MARKER to "2"), """{"error":"x","code":"signed_out"}""")
        assertEquals(ApiResult.Failed(ApiError.ServiceUnreachable), api(FakeTransport(wrongValue)).me("tok"))
    }

    @Test
    fun theMarkerIsFoundWhateverTheHeaderSpelling() = runSuspend {
        // A proxy that repeats the header joins the values with commas.
        for ((name, value) in listOf("x-starucation-platform" to " 1 ", "X-STARUCATION-PLATFORM" to "1", "X-Starucation-Platform" to "1, 1")) {
            val answer = HttpResponse(401, mapOf(name to value, "Content-Type" to "application/json"), """{"error":"Wrong email or password"}""")
            assertEquals(SignInAnswer.WrongCredentials, api(FakeTransport(answer)).signIn("a", "b"), name)
        }
    }

    @Test
    fun aGatewayErrorWithoutTheMarkerIsRetriedThenUnreachable() = runSuspend {
        val gateway = HttpResponse(502, emptyMap(), "Bad gateway")
        val transport = FakeTransport(gateway, gateway, gateway)
        assertEquals(ApiResult.Failed(ApiError.ServiceUnreachable), api(transport).me("tok"))
        assertEquals(3, transport.sent.size)
    }
}
