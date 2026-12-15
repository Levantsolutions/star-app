package com.starucation.core.api

import com.starucation.core.FakeTransport
import com.starucation.core.capability.capabilities
import com.starucation.core.edge
import com.starucation.core.host.ApiHost
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AccountSecurityTest {
    private val session = """"token":"T2","expiresAt":"2026-12-03T20:00:00Z","user":{"id":"u","name":"N","role":"GUARDIAN","schoolName":"S"}"""
    private fun api(t: FakeTransport) = MobileApi(t, ApiHost.production, "0.1.0", delay = {})
    private fun security(t: FakeTransport) = AccountSecurityApi(api(t))

    // ---- step-up -------------------------------------------------------------------------------

    @Test
    fun stepUpSendsTheCodeWithTheToken() = runSuspend {
        val t = FakeTransport(ok("""{"ok":true,"method":"recovery","until":"2026-12-03T20:05:00Z"}"""))
        assertEquals(StepUpAnswer.Confirmed(byRecoveryCode = true, until = "2026-12-03T20:05:00Z"), security(t).stepUp("tok", " 123456 "))
        val req = t.sent.single()
        assertEquals("https://app.starucation.com/api/v1/mobile/step-up", req.url)
        assertEquals("Bearer tok", req.headers["Authorization"])
        assertEquals("""{"code":"123456"}""", req.body)
    }

    @Test
    fun onlyAStepUpByRecoveryCodeIsReported() = runSuspend {
        var used = 0
        val byRecovery = FakeTransport(ok("""{"ok":true,"method":"recovery","until":"2026-12-03T20:05:00Z"}"""))
        AccountSecurityApi(api(byRecovery)) { used++ }.stepUp("tok", "abcd-efgh")
        assertEquals(1, used)
        AccountSecurityApi(api(FakeTransport(ok("""{"ok":true,"method":"totp","until":"2026-12-03T20:05:00Z"}""")))) { used++ }.stepUp("tok", "123456")
        AccountSecurityApi(api(FakeTransport(status(400, """{"error":"x","code":"code_invalid"}""")))) { used++ }.stepUp("tok", "1")
        AccountSecurityApi(api(FakeTransport(ok("""{"ok":true,"method":"recovery"}""")))) { used++ }.stepUp("tok", "1")
        assertEquals(1, used, "an authenticator code, a wrong code or an unreadable answer reports nothing")
    }

    @Test
    fun stepUpRefusals() = runSuspend {
        assertEquals(StepUpAnswer.WrongCode, security(FakeTransport(status(400, """{"error":"x","code":"code_invalid"}"""))).stepUp("t", "1"))
        assertEquals(StepUpAnswer.NoAuthenticator, security(FakeTransport(status(403, """{"error":"x","code":"two_step_setup_required"}"""))).stepUp("t", "1"))
        assertEquals(StepUpAnswer.Failed(ApiError.SignInAgain), security(FakeTransport(status(401))).stepUp("t", "1"))
        assertEquals(StepUpAnswer.Failed(ApiError.Unexpected), security(FakeTransport(ok("""{"ok":true}"""))).stepUp("t", "1"))
        assertEquals(StepUpAnswer.Failed(ApiError.ServiceUnreachable), security(FakeTransport(edge(403))).stepUp("t", "1"))
    }

    @Test
    fun aRefusedRequestIsRepeatedOnceAfterStepUpNeverMore() = runSuspend {
        var calls = 0
        var prompts = 0
        val answer = withStepUp(
            request = { calls++; "step_up" },
            needsStepUp = { it == "step_up" },
            confirm = { prompts++; true },
        )
        assertEquals("step_up", answer)
        assertEquals(2, calls)
        assertEquals(1, prompts)

        calls = 0
        withStepUp(request = { calls++; "step_up" }, needsStepUp = { it == "step_up" }, confirm = { false })
        assertEquals(1, calls, "a cancelled step-up does not repeat the request")
    }

    @Test
    fun stepUpRequiredIsItsOwnError() = runSuspend {
        val r = api(FakeTransport(status(403, """{"error":"x","code":"step_up_required"}"""))).me("tok")
        assertEquals(ApiResult.Failed(ApiError.StepUpRequired), r)
    }

    // ---- two-step set-up -----------------------------------------------------------------------

    @Test
    fun enrolNeverPrintsTheKey() = runSuspend {
        val t = FakeTransport(ok("""{"otpauthUri":"otpauth://totp/x?secret=SECRETKEY","manualKey":"SECRETKEY","expiresAt":"z"}"""))
        val key = assertIs<EnrolAnswer.Key>(security(t).enrol("challenge-1234567890"))
        assertEquals("SECRETKEY", key.manualKey)
        assertFalse("SECRETKEY" in key.toString())
        assertEquals(null, t.sent.single().headers["Authorization"], "the set-up challenge is not a session")
        assertEquals(EnrolAnswer.ChallengeEnded, security(FakeTransport(status(401, """{"error":"x","code":"challenge_gone","restart":true}"""))).enrol("c"))
        assertEquals(EnrolAnswer.AlreadyOn, security(FakeTransport(status(409))).enrol("c"))
    }

    @Test
    fun confirmAnswers() = runSuspend {
        val signed = assertIs<ConfirmAnswer.SignedIn>(security(FakeTransport(ok("""{"recoveryCodes":["a1","b2"],$session}"""))).confirm("c", "123456"))
        assertEquals(listOf("a1", "b2"), signed.recoveryCodes)
        assertEquals("T2", signed.session.token)
        assertFalse("a1" in signed.toString())

        val temp = assertIs<ConfirmAnswer.PasswordChangeRequired>(
            security(FakeTransport(ok("""{"recoveryCodes":["a1"],"passwordChangeRequired":true,"changeTicket":"ticket-1","expiresAt":"z"}"""))).confirm("c", "1"),
        )
        assertEquals("ticket-1", temp.changeTicket)
        assertFalse("ticket-1" in temp.toString())

        assertEquals(ConfirmAnswer.WrongCode, security(FakeTransport(status(401, """{"error":"x","code":"code_invalid"}"""))).confirm("c", "1"))
        assertEquals(ConfirmAnswer.ChallengeEnded(listOf("k1")), security(FakeTransport(status(401, """{"error":"x","code":"challenge_gone","restart":true,"recoveryCodes":["k1"]}"""))).confirm("c", "1"))
        assertEquals(ConfirmAnswer.ChallengeEnded(emptyList()), security(FakeTransport(status(401, """{"error":"x","code":"challenge_gone"}"""))).confirm("c", "1"))
        // Statuses the contract does not name for confirm are failures, never a wrong code that uses up an attempt.
        assertIs<ConfirmAnswer.Failed>(security(FakeTransport(status(400, """{"error":"x"}"""))).confirm("c", "1"))
        assertIs<ConfirmAnswer.Failed>(security(FakeTransport(status(409))).confirm("c", "1"))
        assertEquals(ConfirmAnswer.Failed(ApiError.Unexpected), security(FakeTransport(ok("""{"token":"x"}"""))).confirm("c", "1"))
    }

    // ---- passwords ------------------------------------------------------------------------------

    @Test
    fun temporaryPasswordRoute() = runSuspend {
        val t = FakeTransport(ok("{$session}"))
        assertIs<PasswordAnswer.Changed>(security(t).changeTemporaryPassword("ticket", "n3w-pass"))
        assertEquals("https://app.starucation.com/api/auth/native/password", t.sent.single().url)
        assertEquals(null, t.sent.single().headers["Authorization"])
        assertEquals(PasswordAnswer.Rejected(PasswordRule.WEAK), security(FakeTransport(status(400))).changeTemporaryPassword("t", "x"))
        assertEquals(PasswordAnswer.Rejected(PasswordRule.PERSONAL), security(FakeTransport(status(422))).changeTemporaryPassword("t", "x"))
        assertEquals(PasswordAnswer.TicketEnded, security(FakeTransport(status(401, """{"error":"x","code":"challenge_gone"}"""))).changeTemporaryPassword("t", "x"))
        assertEquals(PasswordAnswer.Conflict, security(FakeTransport(status(409))).changeTemporaryPassword("t", "x"))
    }

    @Test
    fun accountPasswordRoute() = runSuspend {
        val t = FakeTransport(ok("{$session}"))
        val changed = assertIs<PasswordAnswer.Changed>(security(t).changePassword("tok", "old", "n3w-pass"))
        assertEquals("T2", changed.session.token, "the new token replaces the old one at once")
        assertEquals("Bearer tok", t.sent.single().headers["Authorization"])
        assertEquals(PasswordAnswer.StepUpRequired, security(FakeTransport(status(403, """{"error":"x","code":"step_up_required"}"""))).changePassword("t", "a", "b"))
        assertEquals(PasswordAnswer.CurrentPasswordWrong, security(FakeTransport(status(403, """{"error":"x","code":"password_incorrect"}"""))).changePassword("t", "a", "b"))
        assertEquals(PasswordAnswer.Refused(Refusal.SCHOOL_CLOSED), security(FakeTransport(status(403, """{"error":"x","code":"school_closed"}"""))).changePassword("t", "a", "b"))
        assertEquals(PasswordAnswer.Failed(ApiError.Forbidden("cross_site")), security(FakeTransport(status(403, """{"error":"x","code":"cross_site"}"""))).changePassword("t", "a", "b"))
        assertEquals(PasswordAnswer.Failed(ApiError.SignInAgain), security(FakeTransport(status(401))).changePassword("t", "a", "b"))
        assertEquals(PasswordAnswer.Failed(ApiError.ServiceUnreachable), security(FakeTransport(edge(401))).changePassword("t", "a", "b"))
    }

    @Test
    fun passwordChangeRepeatsOnceAfterStepUp() = runSuspend {
        val t = FakeTransport(
            status(403, """{"error":"x","code":"step_up_required"}"""),
            ok("""{"ok":true,"method":"totp","until":"z"}"""),
            ok("{$session}"),
        )
        val s = security(t)
        val answer = withStepUp(
            request = { s.changePassword("tok", "old", "new1pass") },
            needsStepUp = { it == PasswordAnswer.StepUpRequired },
            confirm = { s.stepUp("tok", "123456") is StepUpAnswer.Confirmed },
        )
        assertIs<PasswordAnswer.Changed>(answer)
        assertEquals(3, t.sent.size)
        assertEquals(t.sent[0].body, t.sent[2].body, "the same request is sent again")
    }

    // ---- recovery codes -------------------------------------------------------------------------

    @Test
    fun recoveryCodes() = runSuspend {
        val codes = assertIs<RecoveryCodesAnswer.Codes>(security(FakeTransport(ok("""{"recoveryCodes":["r1","r2"]}"""))).newRecoveryCodes("t", "123456"))
        assertEquals(2, codes.recoveryCodes.size)
        assertFalse("r1" in codes.toString())
        assertEquals(RecoveryCodesAnswer.WrongCode, security(FakeTransport(status(400, """{"error":"x","code":"code_invalid"}"""))).newRecoveryCodes("t", "1"))
        assertEquals(RecoveryCodesAnswer.StepUpRequired, security(FakeTransport(status(403, """{"error":"x","code":"step_up_required"}"""))).newRecoveryCodes("t", "1"))
        assertEquals(RecoveryCodesAnswer.TwoStepOff, security(FakeTransport(status(409))).newRecoveryCodes("t", "1"))
        assertIs<RecoveryCodesAnswer.Failed>(security(FakeTransport(status(400, """{"error":"bad body"}"""))).newRecoveryCodes("t", "1"))
    }

    // ---- capabilities and sign-in opt-in ---------------------------------------------------------

    @Test
    fun capabilitiesUsesTheContractRoute() = runSuspend {
        val t = FakeTransport(ok("""{"contract":{"version":1,"steps":["1.7"]},"minAppVersion":{"android":"0.1.0","ios":"0.1.0"},"role":"STAFF",
            "features":{"account.password":{"read":true,"write":true}},"stepUp":{"proofs":["code"],"windowSeconds":300},
            "uploads":{"maxBytes":1,"maxFiles":1,"types":[]},"school":{"name":"S","timeZone":"Asia/Qatar","locale":"en","currency":"QAR"}}"""))
        val answer = assertIs<ApiResult.Ok<com.starucation.core.capability.CapabilityAnswer>>(api(t).capabilities("tok")).value
        assertTrue(answer.canWrite("account.password"))
        assertEquals("https://app.starucation.com/api/v1/mobile/capabilities", t.sent.single().url)
    }

    @Test
    fun signInOptsInOnlyWhenAsked() = runSuspend {
        val t = FakeTransport(status(401, """{"error":"x"}"""), status(401, """{"error":"x","code":"two_step_setup","setupRequired":"two_step","challenge":"setup-c","expiresAt":"z"}"""))
        assertEquals(SignInAnswer.WrongCredentials, api(t).signIn("a", "b"))
        assertFalse("accept" in t.sent[0].body.orEmpty())
        val setup = assertIs<SignInAnswer.NeedsTwoStepSetup>(api(t).signIn("a", "b", accept = true))
        assertEquals("setup-c", setup.challenge)
        assertTrue(""""accept":["setup","password"]""" in t.sent[1].body.orEmpty())
        assertFalse("setup-c" in setup.toString())
    }

    @Test
    fun secondStepTemporaryPassword() = runSuspend {
        val t = FakeTransport(ok("""{"passwordChangeRequired":true,"changeTicket":"tk","expiresAt":"z","recoveryCodesLeft":2}"""))
        val answer = assertIs<SecondStepAnswer.PasswordChangeRequired>(api(t).secondStep("c", "1", accept = true))
        assertEquals("tk", answer.changeTicket)
        assertEquals(2, answer.recoveryCodesLeft)
        assertTrue(""""accept":["setup","password"]""" in t.sent.single().body.orEmpty())
    }
}
