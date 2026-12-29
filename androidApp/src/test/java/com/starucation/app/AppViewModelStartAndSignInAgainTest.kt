package com.starucation.app

import com.starucation.core.session.AccountRefusals
import com.starucation.core.session.AppServices
import com.starucation.core.session.SchoolLearning
import android.app.Application
import android.os.Looper
import com.starucation.app.ui.AppViewModel
import com.starucation.core.state.Screen
import com.starucation.app.ui.screens.ConcernDraft
import com.starucation.core.state.KeptWork
import com.starucation.core.api.MobileApi
import com.starucation.core.api.Refusal
import com.starucation.core.capability.Module
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.fees.CheckoutMemory
import com.starucation.core.host.ApiHost
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.net.HttpRequest
import com.starucation.core.net.HttpResponse
import com.starucation.core.net.HttpTransport
import com.starucation.core.offline.OfflineStore
import com.starucation.core.session.SchoolSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The ViewModel's start and sign-in-again paths over a fake app graph (D-133): what a start opens on (D-129), and
 * what a 401 keeps, for whom, and what drops it (D-131). The real sign-in flow runs over a fake transport.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AppViewModelStartAndSignInAgainTest {
    private val future = 4_102_444_800_000L // 2100-01-01

    private companion object {
        /** The header every platform answer carries (contract step 1.1). */
        val PLATFORM = mapOf(MobileApi.PLATFORM_MARKER to MobileApi.PLATFORM_MARKER_VALUE)
        /** A refusal from the platform itself is JSON (contract v1). */
        val JSON = mapOf("Content-Type" to "application/json; charset=utf-8")
    }

    private fun me(id: String = "u1", school: String = "River School") = Me(id, "Person", Role.GUARDIAN, school, null)

    private class Answers : HttpTransport {
        val queue = ArrayDeque<HttpResponse>()
        override suspend fun execute(request: HttpRequest): HttpResponse =
            queue.removeFirstOrNull() ?: HttpResponse(503, PLATFORM)
    }

    private class Fake(var saved: SchoolSession? = null, var updateRequired: Boolean = false) : AppServices {
        val transport = Answers()
        var cleared = 0
        val dropped = mutableListOf<String?>()
        var throwOnOpen = false
        override val host = ApiHost.production
        override val demoProgress = DemoProgress(object : DemoProgressStore {
            override fun load(): String? = null
            override fun save(json: String) = Unit
            override fun clear() = Unit
        })
        override fun api() = MobileApi(transport, host, "0.1.0", delay = {})
        override fun updateRequiredByConfig() = updateRequired
        override fun demoDataset() =
            DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())
        override fun savedSession(): SchoolSession? {
            check(!throwOnOpen) { "store unreadable" }
            return saved
        }
        override fun saveSession(s: SchoolSession) { saved = s }
        override fun clearSession(token: String) { cleared++; saved = null }
        override fun signOut(s: SchoolSession) { saved = null }
        override fun dropRefusedSession(personId: String?) { dropped += personId; saved = null }
        override val accountRefusals = object : AccountRefusals {
            override fun drop(account: String?) = dropRefusedSession(listOf("u1", "u2").firstOrNull { AccountKeys.account(it) == account } ?: account)
            override fun forgetChild(account: String) = Unit
        }
        val learnt = mutableListOf<Pair<String, String>>()
        override val schoolLearning = SchoolLearning { s, schoolId -> learnt += s.token to schoolId }
        override fun offlineStore(s: SchoolSession) = object : OfflineStore {
            override fun read(name: String): String? = null
            override fun write(name: String, value: String) = Unit
            override fun clear() = Unit
        }
        override fun checkoutMemory(s: SchoolSession): CheckoutMemory = CheckoutMemory.None
        /** A sign-out call on its way until completed (D-139); none by default. */
        var signOutsOnTheirWay = CompletableDeferred(Unit)
        override suspend fun awaitSignOutsSettled() = signOutsOnTheirWay.await()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun vm(fake: Fake) = AppViewModel(RuntimeEnvironment.getApplication(), fake, Dispatchers.Unconfined).also { idle() }

    private fun signedInAnswer(id: String, school: String = "River School") = HttpResponse(
        200, PLATFORM,
        """{"token":"T-$id","expiresAt":"2100-01-01T00:00:00Z","user":{"id":"$id","name":"Person","role":"GUARDIAN","schoolName":"$school"},"recoveryCodesLeft":5}""",
    )

    /** Sign-in in two steps, as the platform asks: the password, then the code. */
    private fun AppViewModel.signInAs(fake: Fake, id: String, school: String = "River School") {
        fake.transport.queue += HttpResponse(401, PLATFORM + JSON, """{"error":"x","mfaRequired":true,"challenge":"c"}""")
        fake.transport.queue += signedInAnswer(id, school)
        signIn("someone", "secret")
        idle()
        submitCode("123456")
        idle()
    }

    @Before fun fresh() = ConcernDraft.clear()
    @After fun clean() = ConcernDraft.clear()

    // ---- start (D-129) ------------------------------------------------------------------------------

    @Test
    fun aSavedSessionOpensSigned() {
        val m = vm(Fake(saved = SchoolSession(ApiHost.production, "T", future, me())))
        assertIs<Screen.Signed>(m.screen.value)
    }

    @Test
    fun aMeAnswerWithTheSchoolIsLearntOnlyForTheSamePersonsSessionStillShown() {
        // D-199: a session saved without its school learns it from GET /me; keys move at the next start.
        val fake = Fake(saved = SchoolSession(ApiHost.production, "T", future, me()))
        val m = vm(fake)
        val shown = (m.screen.value as Screen.Signed).session
        m.learnSchool(shown, me().copy(schoolId = "school-a")); idle()
        assertEquals(listOf("T" to "school-a"), fake.learnt)
        m.learnSchool(shown, me(id = "u2").copy(schoolId = "school-b")); idle()
        m.learnSchool(shown, me()); idle() // no school in the answer
        m.learnSchool(shown.copy(token = "other"), me().copy(schoolId = "school-c")); idle() // not the session shown
        m.learnSchool(shown.copy(me = shown.me.copy(schoolId = "school-a")), me().copy(schoolId = "school-d")); idle() // knows it
        assertEquals(listOf("T" to "school-a"), fake.learnt, "nothing else is learnt")
    }

    @Test
    fun anExpiredSessionAsksToSignInAgain() {
        val m = vm(Fake(saved = SchoolSession(ApiHost.production, "T", 1_000L, me())))
        assertEquals(Screen.SignIn(again = true), m.screen.value)
    }

    @Test
    fun noSessionIsWelcomeAndAnOldAppIsTheUpdateScreen() {
        assertEquals(Screen.Welcome, vm(Fake()).screen.value)
        assertEquals(Screen.UpdateRequired, vm(Fake(updateRequired = true)).screen.value)
    }

    @Test
    fun aSessionThatCannotBeOpenedAsksToSignInAgainInsteadOfCrashing() {
        val m = vm(Fake().apply { throwOnOpen = true })
        assertEquals(Screen.SignIn(again = true), m.screen.value)
    }

    // ---- sign in again (D-131) ------------------------------------------------------------------------

    private val work = KeptWork(module = Module.CHAT, chatThreadId = "t1", chatDraft = "See you at 3")

    private fun signedThen401(fake: Fake): AppViewModel {
        val m = vm(fake.apply { saved = SchoolSession(ApiHost.production, "T", future, me()) })
        ConcernDraft.update("a concern being written")
        m.sessionEnded(work)
        idle()
        return m
    }

    @Test
    fun a401EndsTheSessionOnceAndClearsTheConcern() {
        val fake = Fake()
        val m = signedThen401(fake)
        assertEquals(Screen.SignIn(again = true), m.screen.value)
        assertEquals("", ConcernDraft.text)
        assertEquals(1, fake.cleared)
        // A second read's 401 arriving after the session ended changes nothing.
        m.sessionEnded(null)
        assertEquals(1, fake.cleared)
        assertEquals(Screen.SignIn(again = true), m.screen.value)
    }

    @Test
    fun aRefusalAfterThe401DropsThatPersonsKeptWork() {
        val fake = Fake()
        val m = signedThen401(fake)
        m.sessionEnded(null, Refusal.STUDENT_WEB_ONLY, token = "T"); idle() // that session, refused for good (D-208)
        assertEquals(listOf<String?>("u1"), fake.dropped)
        m.signInAs(fake, "u1")
        assertNull(m.kept.take(assertIs<Screen.Signed>(m.screen.value).session.token), "the words went with the account")
    }

    @Test
    fun theSamePersonSigningInAgainGetsTheirWorkBackOnce() {
        val fake = Fake()
        val m = signedThen401(fake)
        m.signInAs(fake, "u1")
        val signed = assertIs<Screen.Signed>(m.screen.value)
        assertEquals(work, m.kept.take(signed.session.token))
        assertNull(m.kept.take(signed.session.token))
    }

    @Test
    fun anotherPersonSigningInGetsNothingAndTheWordsAreGone() {
        val fake = Fake()
        val m = signedThen401(fake)
        m.signInAs(fake, "u2")
        val signed = assertIs<Screen.Signed>(m.screen.value)
        assertNull(m.kept.take(signed.session.token))
        // Dropped, not just withheld: the first person signing in after that gets nothing either.
        m.sessionEnded(null)
        m.signInAs(fake, "u1")
        assertNull(m.kept.take(assertIs<Screen.Signed>(m.screen.value).session.token))
    }

    @Test
    fun aRefusalEndsTheSessionForGoodAndKeepsNothing() {
        val fake = Fake(saved = SchoolSession(ApiHost.production, "T", future, me()))
        val m = vm(fake)
        m.sessionEnded(work, Refusal.STUDENT_WEB_ONLY, token = "T")
        idle()
        assertEquals(Screen.Refused(Refusal.STUDENT_WEB_ONLY), m.screen.value)
        assertEquals(listOf<String?>("u1"), fake.dropped)
        m.backToWelcome()
        m.chooseSignIn()
        m.signInAs(fake, "u1")
        assertNull(m.kept.take((m.screen.value as Screen.Signed).session.token))
    }

    @Test
    fun goingBackToWelcomeOrIntoTheDemoDropsTheKeptWork() {
        for (leave in listOf<(AppViewModel) -> Unit>({ it.backToWelcome() }, { it.startDemo("river-guardian") })) {
            val fake = Fake()
            val m = signedThen401(fake)
            // A concern started on the sign-in screen's way out (the demo or Welcome) goes too.
            ConcernDraft.update("written after the 401")
            leave(m)
            idle()
            assertEquals("", ConcernDraft.text)
            m.backToWelcome()
            m.chooseSignIn()
            m.signInAs(fake, "u1")
            val signed = assertIs<Screen.Signed>(m.screen.value)
            assertNull(m.kept.take(signed.session.token))
        }
    }

    // ---- a sign-in waits for a sign-out call on its way (D-139) -------------------------------------------

    @Test
    fun aSignInWaitsBusyForASignOutOnItsWayThenGoesAhead() {
        val fake = Fake()
        val m = vm(fake)
        fake.signOutsOnTheirWay = CompletableDeferred()
        fake.transport.queue += HttpResponse(401, PLATFORM + JSON, """{"error":"x","mfaRequired":true,"challenge":"c"}""")
        fake.transport.queue += signedInAnswer("u1")
        m.chooseSignIn()
        m.signIn("someone", "secret")
        idle()
        assertEquals(Screen.SignIn(busy = true), m.screen.value, "busy, as for any sign-in")
        assertEquals(2, fake.transport.queue.size, "nothing sent while the end is on its way")
        fake.signOutsOnTheirWay.complete(Unit)
        idle()
        assertIs<Screen.TwoStep>(m.screen.value)
        assertEquals(1, fake.transport.queue.size)

        // The code waits too: the sign-in it completes is the one the end would cut.
        fake.signOutsOnTheirWay = CompletableDeferred()
        m.submitCode("123456")
        idle()
        assertEquals(true, (m.screen.value as Screen.TwoStep).busy)
        assertEquals(1, fake.transport.queue.size)
        fake.signOutsOnTheirWay.complete(Unit)
        idle()
        assertIs<Screen.Signed>(m.screen.value)
    }

    @Test
    fun aSignInGoesAheadAfterTheBoundWhenTheEndIsSlow() {
        val fake = Fake()
        val m = vm(fake)
        fake.signOutsOnTheirWay = CompletableDeferred() // never completes
        fake.transport.queue += HttpResponse(401, PLATFORM + JSON, """{"error":"x","mfaRequired":true,"challenge":"c"}""")
        fake.transport.queue += signedInAnswer("u1")
        m.chooseSignIn()
        m.signIn("someone", "secret")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(AppViewModel.SIGN_OUT_WAIT_MILLIS - 1))
        assertEquals(Screen.SignIn(busy = true), m.screen.value, "still waiting just before the bound")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1))
        idle()
        assertIs<Screen.TwoStep>(m.screen.value, "then it goes ahead")
        m.submitCode("123456")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(AppViewModel.SIGN_OUT_WAIT_MILLIS))
        idle()
        assertIs<Screen.Signed>(m.screen.value)
    }

    @Test
    fun aSignedScreenNeverPrintsTheToken() {
        val m = vm(Fake(saved = SchoolSession(ApiHost.production, "SECRET-TOKEN", future, me())))
        assertTrue("SECRET-TOKEN" !in m.screen.value.toString())
    }
}
