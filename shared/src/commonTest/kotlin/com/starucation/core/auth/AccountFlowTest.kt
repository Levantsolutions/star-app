package com.starucation.core.auth

import com.starucation.core.FakeTransport
import com.starucation.core.api.AccountSecurityApi
import com.starucation.core.api.ApiError
import com.starucation.core.api.MobileApi
import com.starucation.core.api.PasswordRule
import com.starucation.core.api.Refusal
import com.starucation.core.auth.AccountFlow.Problem
import com.starucation.core.auth.AccountFlow.State
import com.starucation.core.auth.AccountFlow.Task
import com.starucation.core.host.ApiHost
import com.starucation.core.net.NetworkUnavailable
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AccountFlowTest {
    private val session = """{"token":"T2","expiresAt":"2026-12-03T20:00:00Z","user":{"id":"u","name":"N","role":"GUARDIAN","schoolName":"S"}}"""
    private val stepUpRequired = status(403, """{"error":"x","code":"step_up_required"}""")
    private val confirmed = ok("""{"ok":true,"method":"totp","until":"2026-12-03T20:05:00Z"}""")
    private val codeInvalid = status(400, """{"error":"x","code":"code_invalid"}""")

    private fun flow(t: FakeTransport) = AccountFlow(AccountSecurityApi(MobileApi(t, ApiHost.production, "0.1.0", delay = {})), token = { "tok" })

    @Test
    fun passwordChangesWithoutAStepUpWhenTheSessionIsFresh() = runSuspend {
        val t = FakeTransport(ok(session))
        val f = flow(t)
        val changed = assertIs<State.PasswordChanged>(f.changePassword("old1pass", "new1pass"))
        assertEquals("T2", changed.session.token)
        assertEquals("https://app.starucation.com/api/v1/mobile/account/password", t.sent.single().url)
        assertEquals("Bearer tok", t.sent.single().headers["Authorization"])
        assertFalse(f.holdsSecret)
    }

    @Test
    fun aStepUpAsksForACodeThenRepeatsTheSameRequestOnce() = runSuspend {
        val t = FakeTransport(stepUpRequired, confirmed, ok(session))
        val f = flow(t)
        assertEquals(State.StepUp(Task.PASSWORD), f.changePassword("old1pass", "new1pass"))
        assertTrue(f.holdsSecret, "the passwords wait in memory for the repeat")
        assertIs<State.PasswordChanged>(f.confirmStepUp(" 123456 "))
        assertEquals(3, t.sent.size)
        assertEquals("https://app.starucation.com/api/v1/mobile/step-up", t.sent[1].url)
        assertEquals("""{"code":"123456"}""", t.sent[1].body)
        assertEquals(t.sent[0].body, t.sent[2].body, "the same request is sent again")
        assertFalse(f.holdsSecret, "dropped once answered")
    }

    @Test
    fun eachActionReadsTheTokenOnceAndReportsIt() = runSuspend {
        // D-161: the token changes on every read; a step-up and the request it repeats must still go with one token.
        var reads = 0
        val t = FakeTransport(stepUpRequired, confirmed, status(401))
        val f = AccountFlow(AccountSecurityApi(MobileApi(t, ApiHost.production, "0.1.0", delay = {})), token = { "tok${++reads}" })
        assertEquals(null, f.sentWith, "nothing sent yet")
        f.changePassword("old1pass", "new1pass")
        assertEquals("tok1", f.sentWith)
        assertEquals(State.SignInAgain(null), f.confirmStepUp("123456"))
        assertEquals("Bearer tok2", t.sent[1].headers["Authorization"], "the step-up")
        assertEquals("Bearer tok2", t.sent[2].headers["Authorization"], "the request it repeats, with the same token")
        assertEquals("tok2", f.sentWith, "the 401 is for the token the action used")
    }

    @Test
    fun noTokenIsReportedAsNone() = runSuspend {
        val f = AccountFlow(AccountSecurityApi(MobileApi(FakeTransport(status(401)), ApiHost.production, "0.1.0", delay = {})), token = { "" })
        f.changePassword("a", "b")
        assertEquals(null, f.sentWith)
    }

    @Test
    fun aSecondStepUpRefusalIsNotAskedAgain() = runSuspend {
        val t = FakeTransport(stepUpRequired, confirmed, stepUpRequired)
        val f = flow(t)
        f.changePassword("a", "b")
        assertEquals(State.Form(Task.PASSWORD, problem = Problem.StepUpNotAccepted), f.confirmStepUp("123456"))
        assertEquals(3, t.sent.size, "no loop")
        assertFalse(f.holdsSecret)
    }

    @Test
    fun aWrongStepUpCodeKeepsThePromptOpen() = runSuspend {
        val t = FakeTransport(stepUpRequired, codeInvalid, confirmed, ok(session))
        val f = flow(t)
        f.changePassword("a", "b")
        assertEquals(State.StepUp(Task.PASSWORD, problem = Problem.WrongCode), f.confirmStepUp("000000"))
        assertTrue(f.holdsSecret)
        assertIs<State.PasswordChanged>(f.confirmStepUp("123456"))
    }

    @Test
    fun stepUpWithoutAnAuthenticatorOrAnEndedSession() = runSuspend {
        val none = flow(FakeTransport(stepUpRequired, status(403, """{"error":"x","code":"two_step_setup_required"}""")))
        none.changePassword("a", "b")
        assertEquals(State.Form(Task.PASSWORD, problem = Problem.TwoStepOff), none.confirmStepUp("1"))
        assertFalse(none.holdsSecret)

        val ended = flow(FakeTransport(stepUpRequired, status(401)))
        ended.changePassword("a", "b")
        assertEquals(State.SignInAgain(null), ended.confirmStepUp("1"))
        assertFalse(ended.holdsSecret)

        val offline = flow(FakeTransport(stepUpRequired, NetworkUnavailable()))
        offline.changePassword("a", "b")
        assertEquals(State.StepUp(Task.PASSWORD, problem = Problem.Error(ApiError.Offline)), offline.confirmStepUp("1"))
        assertTrue(offline.holdsSecret, "offline keeps the prompt, so the person can try again")
    }

    @Test
    fun passwordRefusals() = runSuspend {
        suspend fun answer(vararg a: Any) = flow(FakeTransport(*a)).changePassword("a", "b")
        assertEquals(State.Form(Task.PASSWORD, problem = Problem.Rejected(PasswordRule.WEAK)), answer(status(400)))
        assertEquals(State.Form(Task.PASSWORD, problem = Problem.Rejected(PasswordRule.PERSONAL)), answer(status(422)))
        assertEquals(State.Form(Task.PASSWORD, problem = Problem.CurrentPasswordWrong), answer(status(403, """{"error":"x","code":"password_incorrect"}""")))
        assertEquals(State.Form(Task.PASSWORD, problem = Problem.PasswordChangedElsewhere), answer(status(409, """{"error":"x","code":"conflict"}""")))
        assertEquals(State.SignInAgain(Refusal.SCHOOL_CLOSED), answer(status(403, """{"error":"x","code":"school_closed"}""")))
        assertEquals(State.SignInAgain(null), answer(status(401)))
        assertIs<Problem.Error>(assertIs<State.Form>(answer(status(429, """{"error":"x","code":"rate_limited"}"""))).problem)
    }

    @Test
    fun newRecoveryCodesAfterAStepUp() = runSuspend {
        val t = FakeTransport(stepUpRequired, confirmed, ok("""{"recoveryCodes":["r1","r2","r3"]}"""))
        val f = flow(t)
        assertEquals(State.StepUp(Task.RECOVERY_CODES), f.newRecoveryCodes(" 654321 "))
        val codes = assertIs<State.Codes>(f.confirmStepUp("123456"))
        assertEquals(listOf("r1", "r2", "r3"), codes.codes)
        assertEquals("https://app.starucation.com/api/v1/mobile/account/recovery-codes", t.sent[2].url)
        assertEquals("""{"code":"654321"}""", t.sent[2].body)
        assertEquals("Codes(3)", codes.toString(), "codes never print")
        assertFalse(f.holdsSecret)
    }

    @Test
    fun recoveryCodeRefusals() = runSuspend {
        suspend fun answer(vararg a: Any) = flow(FakeTransport(*a)).newRecoveryCodes("1")
        assertEquals(State.Form(Task.RECOVERY_CODES, problem = Problem.WrongCode), answer(codeInvalid))
        assertEquals(State.Form(Task.RECOVERY_CODES, problem = Problem.TwoStepOff), answer(status(409)))
        assertEquals(State.SignInAgain(null), answer(status(401)))
        assertEquals(State.Form(Task.RECOVERY_CODES, problem = Problem.Error(ApiError.Offline)), answer(NetworkUnavailable()))
    }

    @Test
    fun closingDropsTheHeldSecret() = runSuspend {
        val f = flow(FakeTransport(stepUpRequired))
        f.changePassword("a", "b")
        assertTrue(f.holdsSecret)
        f.close()
        assertFalse(f.holdsSecret)
        assertEquals(State.Form(Task.RECOVERY_CODES), f.open(Task.RECOVERY_CODES))
    }

    @Test
    fun anAnswerAfterCloseHoldsNoSecret() = runSuspend {
        // The person left while the request was on its way; its step-up answer must not keep the passwords.
        val f = flow(FakeTransport(stepUpRequired))
        f.close()
        assertEquals(State.StepUp(Task.PASSWORD), f.changePassword("a", "b"))
        assertFalse(f.holdsSecret)
    }
}
