package com.starucation.core.auth

import com.starucation.core.FakeTransport
import com.starucation.core.api.ApiError
import com.starucation.core.api.MobileApi
import com.starucation.core.api.Refusal
import com.starucation.core.host.ApiHost
import com.starucation.core.net.NetworkUnavailable
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SignInFlowTest {
    private var now = 0L
    private val mfa = status(401, """{"error":"x","mfaRequired":true,"challenge":"c"}""")
    private val wrong = status(401, """{"error":"bad code"}""")
    private val signedIn = ok("""{"token":"T","expiresAt":"2026-12-03T20:00:00Z","user":{"id":"u","name":"N","role":"GUARDIAN","schoolName":"S"},"recoveryCodesLeft":1}""")

    private fun flow(t: FakeTransport) = SignInFlow(MobileApi(t, ApiHost.production, "0.1.0", delay = {}), nowMillis = { now })

    @Test
    fun happyPath() = runSuspend {
        val f = flow(FakeTransport(mfa, signedIn))
        assertEquals(SignInFlow.State.EnterCode(5, wrongCode = false), f.submitCredentials(" a@b.org ", "pw"))
        val done = assertIs<SignInFlow.State.SignedIn>(f.submitCode("123456"))
        assertEquals(RecoveryHint.Reason.FEW_LEFT, done.recoveryHint, "a recovery code was used and only 1 is left")
    }

    @Test
    fun fiveWrongCodesEndTheChallenge() = runSuspend {
        val f = flow(FakeTransport(mfa, wrong, wrong, wrong, wrong, wrong))
        f.submitCredentials("a", "b")
        repeat(4) { i -> assertEquals(SignInFlow.State.EnterCode(4 - i, wrongCode = true), f.submitCode("000000")) }
        assertEquals(SignInFlow.State.ChallengeEnded, f.submitCode("000000"))
    }

    @Test
    fun challengeExpiresAfterFiveMinutes() = runSuspend {
        val t = FakeTransport(mfa)
        val f = flow(t)
        f.submitCredentials("a", "b")
        now += SignInFlow.CHALLENGE_LIFETIME_MILLIS
        assertEquals(SignInFlow.State.ChallengeEnded, f.submitCode("123456"))
        assertEquals(1, t.sent.size, "no code is sent for an expired challenge")
    }

    @Test
    fun offlineDoesNotUseAnAttempt() = runSuspend {
        val f = flow(FakeTransport(mfa, NetworkUnavailable(), signedIn))
        f.submitCredentials("a", "b")
        assertIs<SignInFlow.State.Problem>(f.submitCode("1"))
        assertIs<SignInFlow.State.SignedIn>(f.submitCode("1"))
    }

    @Test
    fun refusalScreens() = runSuspend {
        val f = flow(FakeTransport(status(403, """{"error":"x","code":"school_closed"}""")))
        assertEquals(SignInFlow.State.Refused(Refusal.SCHOOL_CLOSED), f.submitCredentials("a", "b"))
    }

    // ---- step 1.7 ---------------------------------------------------------------------------------

    private val setup = status(401, """{"error":"x","code":"two_step_setup","setupRequired":"two_step","challenge":"setup-challenge","expiresAt":"z"}""")
    private val key = ok("""{"otpauthUri":"otpauth://totp/x?secret=K","manualKey":"KEYKEY","expiresAt":"z"}""")
    private fun flow17(t: FakeTransport) =
        SignInFlow(MobileApi(t, ApiHost.production, "0.1.0", delay = {}), nowMillis = { now })

    @Test
    fun setUpTwoStepThenKeepCodesThenSignedIn() = runSuspend {
        val t = FakeTransport(setup, key, status(401, """{"error":"x","code":"code_invalid"}"""),
            ok("""{"recoveryCodes":["r1","r2"],"token":"T","expiresAt":"z","user":{"id":"u","name":"N","role":"GUARDIAN","schoolName":"S"}}"""))
        val f = flow17(t)
        assertEquals(SignInFlow.State.SetUpTwoStep(null, wrongCode = false, attemptsLeft = 5), f.submitCredentials("a", "b"))
        val withKey = assertIs<SignInFlow.State.SetUpTwoStep>(f.fetchSetupKey())
        assertEquals("KEYKEY", withKey.key?.manualKey)
        val wrongOnce = assertIs<SignInFlow.State.SetUpTwoStep>(f.confirmSetup("000000"))
        assertTrue(wrongOnce.wrongCode)
        assertEquals(4, wrongOnce.attemptsLeft)
        val codes = assertIs<SignInFlow.State.KeepRecoveryCodes>(f.confirmSetup("123456"))
        assertEquals(listOf("r1", "r2"), codes.codes)
        assertTrue("r1" !in codes.toString())
        assertIs<SignInFlow.State.SignedIn>(f.codesKept())
    }

    @Test
    fun setupChallengeEndsAfterFifteenMinutes() = runSuspend {
        val t = FakeTransport(setup)
        val f = flow17(t)
        f.submitCredentials("a", "b")
        now += SignInFlow.SETUP_LIFETIME_MILLIS
        assertEquals(SignInFlow.State.ChallengeEnded, f.fetchSetupKey())
        assertEquals(1, t.sent.size)
    }

    @Test
    fun setupThatEndsWithCodesShowsThemThenSignsInAgain() = runSuspend {
        val f = flow17(FakeTransport(setup, key, status(401, """{"error":"x","code":"challenge_gone","recoveryCodes":["r1"]}""")))
        f.submitCredentials("a", "b"); f.fetchSetupKey()
        val codes = assertIs<SignInFlow.State.KeepRecoveryCodes>(f.confirmSetup("123456"))
        assertEquals(SignInFlow.AfterCodes.SIGN_IN_AGAIN, codes.then)
        assertEquals(SignInFlow.State.ChallengeEnded, f.codesKept())
    }

    @Test
    fun temporaryPasswordAfterTheCode() = runSuspend {
        val f = flow17(FakeTransport(mfa, ok("""{"passwordChangeRequired":true,"changeTicket":"tk","expiresAt":"z"}"""),
            status(400), ok("""{"token":"T","expiresAt":"z","user":{"id":"u","name":"N","role":"GUARDIAN","schoolName":"S"}}""")))
        f.submitCredentials("a", "b")
        assertEquals(SignInFlow.State.ChangeTemporaryPassword(null), f.submitCode("123456"))
        assertEquals(SignInFlow.State.ChangeTemporaryPassword(com.starucation.core.api.PasswordRule.WEAK), f.submitNewPassword("short"))
        assertIs<SignInFlow.State.SignedIn>(f.submitNewPassword("long-enough-1"))
    }

    @Test
    fun ticketEndsAfterTenMinutes() = runSuspend {
        val t = FakeTransport(mfa, ok("""{"passwordChangeRequired":true,"changeTicket":"tk","expiresAt":"z"}"""))
        val f = flow17(t)
        f.submitCredentials("a", "b"); f.submitCode("123456")
        now += SignInFlow.TICKET_LIFETIME_MILLIS
        assertEquals(SignInFlow.State.ChallengeEnded, f.submitNewPassword("long-enough-1"))
        assertEquals(2, t.sent.size)
    }

    @Test
    fun aServerWithoutStep17IsAskedOnceMoreWithoutTheOptIn() = runSuspend {
        val t = FakeTransport(status(400, """{"error":"x"}"""), mfa)
        assertEquals(SignInFlow.State.EnterCode(SignInFlow.CHALLENGE_ATTEMPTS, wrongCode = false), flow(t).submitCredentials("a", "b"))
        assertEquals(2, t.sent.size)
        assertTrue("accept" in t.sent[0].body.orEmpty())
        assertTrue("accept" !in t.sent[1].body.orEmpty())
    }

    @Test
    fun aSecondRefusalIsNotRepeatedAgain() = runSuspend {
        val t = FakeTransport(status(400, """{"error":"x"}"""), status(400, """{"error":"x"}"""))
        assertEquals(SignInFlow.State.CheckDetails, flow(t).submitCredentials("a", "b"))
        assertEquals(2, t.sent.size)
    }

    /** A sign-in request the platform refuses as such asks the person to check what they typed, never a generic error. */
    @Test
    fun aRefusedRequestAsksToCheckTheDetails() = runSuspend {
        assertEquals(SignInFlow.State.CheckDetails, flow(FakeTransport(status(422, """{"error":"x"}"""))).submitCredentials("a", "b"))
        assertEquals(
            SignInFlow.State.CheckDetails,
            flow(FakeTransport(status(400, """{"error":"x"}"""), status(422, """{"error":"x"}"""))).submitCredentials("id-1", "b"),
        )
    }

    /** Other failures keep their own messages: not available (404), the service (5xx), a conflict stays generic. */
    @Test
    fun otherFailuresAreNotAskedToCheckTheDetails() = runSuspend {
        assertEquals(SignInFlow.State.Problem(ApiError.NotFound), flow(FakeTransport(status(404, """{"error":"Not found"}"""))).submitCredentials("a", "b"))
        assertEquals(SignInFlow.State.Problem(ApiError.Server(503)), flow(FakeTransport(status(503, """{"error":"x"}"""))).submitCredentials("a", "b"))
        assertIs<SignInFlow.State.Problem>(flow(FakeTransport(status(409, """{"error":"x"}"""))).submitCredentials("a", "b"))
    }

    @Test
    fun onlyARefusedCodeUsesUpASetUpAttempt() = runSuspend {
        val wrong = status(401, """{"error":"x","code":"code_invalid"}""")
        val busy = status(429, """{"error":"x","code":"rate_limited"}""")
        val t = FakeTransport(setup, key, busy, busy, wrong, wrong, wrong, wrong, wrong)
        val f = flow17(t)
        f.submitCredentials("a", "b"); f.fetchSetupKey()
        assertIs<SignInFlow.State.Problem>(f.confirmSetup("111111"))
        assertIs<SignInFlow.State.Problem>(f.confirmSetup("111111"))
        repeat(4) { i ->
            val s = assertIs<SignInFlow.State.SetUpTwoStep>(f.confirmSetup("222222"))
            assertEquals(SignInFlow.CHALLENGE_ATTEMPTS - 1 - i, s.attemptsLeft)
        }
        assertEquals(SignInFlow.State.ChallengeEnded, f.confirmSetup("333333"))
    }

    private fun session(left: String) =
        ok("""{"token":"T","expiresAt":"z","user":{"id":"u","name":"N","role":"GUARDIAN","schoolName":"S"}$left}""")

    @Test
    fun aRecoveryCodeAtTheChallengeEarnsTheHint() = runSuspend {
        // The platform sends recoveryCodesLeft only when a recovery code answered the challenge.
        val used = flow(FakeTransport(mfa, session(""","recoveryCodesLeft":7""")))
        used.submitCredentials("a", "b")
        assertEquals(RecoveryHint.Reason.USED_ONE, assertIs<SignInFlow.State.SignedIn>(used.submitCode("abcd-efgh")).recoveryHint)

        val four = flow(FakeTransport(mfa, session(""","recoveryCodesLeft":4""")))
        four.submitCredentials("a", "b")
        assertEquals(RecoveryHint.Reason.USED_ONE, assertIs<SignInFlow.State.SignedIn>(four.submitCode("abcd-efgh")).recoveryHint)

        val few = flow(FakeTransport(mfa, session(""","recoveryCodesLeft":3""")))
        few.submitCredentials("a", "b")
        assertEquals(RecoveryHint.Reason.FEW_LEFT, assertIs<SignInFlow.State.SignedIn>(few.submitCode("abcd-efgh")).recoveryHint)

        val app = flow(FakeTransport(mfa, session("")))
        app.submitCredentials("a", "b")
        assertNull(assertIs<SignInFlow.State.SignedIn>(app.submitCode("123456")).recoveryHint, "no count in the answer (an authenticator code): no hint")
    }

    @Test
    fun theHintOutlivesATemporaryPasswordChange() = runSuspend {
        val ticket = ok("""{"passwordChangeRequired":true,"changeTicket":"tk","expiresAt":"z","recoveryCodesLeft":2}""")
        val f = flow17(FakeTransport(mfa, ticket, status(400), NetworkUnavailable(), session("")))
        f.submitCredentials("a", "b")
        assertEquals(SignInFlow.State.ChangeTemporaryPassword(null), f.submitCode("abcd-efgh"))
        // A rejected password and an offline attempt keep the ticket, and the hint with it.
        assertIs<SignInFlow.State.ChangeTemporaryPassword>(f.submitNewPassword("short"))
        assertIs<SignInFlow.State.Problem>(f.submitNewPassword("long-enough-1"))
        assertEquals(RecoveryHint.Reason.FEW_LEFT, assertIs<SignInFlow.State.SignedIn>(f.submitNewPassword("long-enough-1")).recoveryHint)
    }

    @Test
    fun theHintDoesNotOutliveTheTicket() = runSuspend {
        val used = ok("""{"passwordChangeRequired":true,"changeTicket":"tk","expiresAt":"z","recoveryCodesLeft":6}""")
        val setUpThenPassword = ok("""{"recoveryCodes":["r1"],"passwordChangeRequired":true,"changeTicket":"tk2","expiresAt":"z"}""")
        val f = flow17(FakeTransport(mfa, used, setup, key, setUpThenPassword, session("")))
        f.submitCredentials("a", "b"); f.submitCode("abcd-efgh")
        now += SignInFlow.TICKET_LIFETIME_MILLIS
        assertEquals(SignInFlow.State.ChallengeEnded, f.submitNewPassword("long-enough-1"))
        // Again, through two-step set-up and a temporary password: no recovery code was used, so no hint.
        f.startAgain(); f.submitCredentials("a", "b"); f.fetchSetupKey(); f.confirmSetup("123456")
        assertEquals(SignInFlow.State.ChangeTemporaryPassword(null), f.codesKept())
        assertNull(assertIs<SignInFlow.State.SignedIn>(f.submitNewPassword("long-enough-1")).recoveryHint)
    }
}
