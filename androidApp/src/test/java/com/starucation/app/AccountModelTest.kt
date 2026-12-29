package com.starucation.app

import com.starucation.core.state.AccountModel
import com.starucation.core.api.AccountSecurityApi
import com.starucation.core.api.MobileApi
import com.starucation.core.auth.AccountFlow
import com.starucation.core.host.ApiHost
import com.starucation.core.net.HttpRequest
import com.starucation.core.net.HttpResponse
import com.starucation.core.net.HttpTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** D-115: new recovery codes are never lost, and only codes on screen clear the recovery-code hint. */
class AccountModelTest {
    private val marker = mapOf(MobileApi.PLATFORM_MARKER to MobileApi.PLATFORM_MARKER_VALUE)
    private val codes = HttpResponse(200, marker, """{"recoveryCodes":["r1","r2","r3"]}""")

    /** Holds the answer until the test lets it go. */
    private class Held(val answer: CompletableDeferred<HttpResponse>) : HttpTransport {
        override suspend fun execute(request: HttpRequest): HttpResponse = answer.await()
    }

    private fun model(t: HttpTransport, token: () -> String?, onNewCodes: () -> Unit) = AccountModel(
        CoroutineScope(Dispatchers.Unconfined),
        newFlow = { AccountFlow(AccountSecurityApi(MobileApi(t, ApiHost.production, "0.1.0", delay = {}))) { token().orEmpty() } },
        signedToken = token,
        onOutcome = { _, _ -> },
        onNewCodes = onNewCodes,
    )

    /** Answers in turn; an answer still open holds its request until the test completes it. */
    private class InTurn(vararg val answers: CompletableDeferred<HttpResponse>) : HttpTransport {
        val sent = mutableListOf<HttpRequest>()
        override suspend fun execute(request: HttpRequest): HttpResponse { sent += request; return answers[sent.size - 1].await() }
    }

    @Test
    fun anEndingAnswerGoesOutWithTheTokenItsRequestWasSentWith() {
        // D-161: the session changes while the step-up is answered; the repeat still goes with the token the action read,
        // and the 401 is reported for that token, so it cannot end the session now showing.
        val json = marker + mapOf("Content-Type" to "application/json")
        val stepUp = CompletableDeferred(HttpResponse(403, json, """{"error":"x","code":"step_up_required"}"""))
        val confirmed = CompletableDeferred<HttpResponse>()
        val ended = CompletableDeferred(HttpResponse(401, json, """{"error":"x"}"""))
        val t = InTurn(stepUp, confirmed, ended)
        var token: String? = "A"
        val outcomes = mutableListOf<Pair<AccountFlow.State, String?>>()
        val m = AccountModel(
            CoroutineScope(Dispatchers.Unconfined),
            newFlow = { AccountFlow(AccountSecurityApi(MobileApi(t, ApiHost.production, "0.1.0", delay = {}))) { token.orEmpty() } },
            signedToken = { token },
            onOutcome = { state, sentWith -> outcomes += state to sentWith },
        )
        m.open(AccountFlow.Task.PASSWORD)
        m.changePassword("old-secret", "new-secret-long-enough")
        assertEquals(AccountFlow.State.StepUp(AccountFlow.Task.PASSWORD), m.state.value)
        m.confirmStepUp("123456")
        token = "B" // another session shows before the step-up is answered
        confirmed.complete(HttpResponse(200, marker, """{"ok":true,"method":"totp","until":"2026-12-03T20:05:00Z"}"""))
        assertEquals("Bearer A", t.sent[2].headers["Authorization"])
        assertEquals(listOf<Pair<AccountFlow.State, String?>>(AccountFlow.State.SignInAgain(null) to "A"), outcomes)
    }

    @Test
    fun codesShownOnTheOpenScreenClearTheHint() {
        val answer = CompletableDeferred(codes)
        var shown = 0
        val m = model(Held(answer), { "tok" }) { shown++ }
        m.open(AccountFlow.Task.RECOVERY_CODES)
        m.newRecoveryCodes("123456")
        assertTrue(m.state.value is AccountFlow.State.Codes)
        assertEquals(1, shown)
    }

    @Test
    fun codesThatArriveAfterTheScreenWasClosedComeBack() {
        val answer = CompletableDeferred<HttpResponse>()
        var shown = 0
        val m = model(Held(answer), { "tok" }) { shown++ }
        m.open(AccountFlow.Task.RECOVERY_CODES)
        m.newRecoveryCodes("123456")
        m.close()
        assertNull(m.state.value)
        assertEquals(0, shown)
        answer.complete(codes)
        assertTrue("the old codes no longer work, so the new ones must be seen", m.state.value is AccountFlow.State.Codes)
        assertEquals(1, shown)
    }

    @Test
    fun codesThatArriveAfterSignOutAreNotShownAndClearNothing() {
        val answer = CompletableDeferred<HttpResponse>()
        var token: String? = "tok"
        var shown = 0
        val m = model(Held(answer), { token }) { shown++ }
        m.open(AccountFlow.Task.RECOVERY_CODES)
        m.newRecoveryCodes("123456")
        m.reset()
        token = null
        answer.complete(codes)
        assertNull(m.state.value)
        assertEquals(0, shown)
    }
}
