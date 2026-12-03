package com.starucation.core.auth

import com.starucation.core.FakeTransport
import com.starucation.core.api.MobileApi
import com.starucation.core.api.Refusal
import com.starucation.core.discovery.SchoolAddress
import com.starucation.core.net.NetworkUnavailable
import com.starucation.core.ok
import com.starucation.core.runSuspend
import com.starucation.core.status
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SignInFlowTest {
    private val school = SchoolAddress.parse("school.example.org")!!
    private var now = 0L
    private val mfa = status(401, """{"error":"x","mfaRequired":true,"challenge":"c"}""")
    private val wrong = status(401, """{"error":"bad code"}""")
    private val signedIn = ok("""{"token":"T","expiresAt":"2026-12-03T20:00:00Z","user":{"id":"u","name":"N","role":"GUARDIAN","schoolName":"S"},"recoveryCodesLeft":1}""")

    private fun flow(t: FakeTransport) = SignInFlow(MobileApi(t, school, delay = {}), nowMillis = { now })

    @Test
    fun happyPath() = runSuspend {
        val f = flow(FakeTransport(mfa, signedIn))
        assertEquals(SignInFlow.State.EnterCode(5, wrongCode = false), f.submitCredentials(" a@b.org ", "pw"))
        val done = assertIs<SignInFlow.State.SignedIn>(f.submitCode("123456"))
        assertTrue(done.fewRecoveryCodesLeft)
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
}
