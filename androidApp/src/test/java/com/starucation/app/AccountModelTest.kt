package com.starucation.app

import com.starucation.app.ui.AccountModel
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
