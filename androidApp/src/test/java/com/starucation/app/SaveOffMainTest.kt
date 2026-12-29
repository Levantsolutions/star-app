package com.starucation.app

import com.starucation.core.session.AccountRefusals
import com.starucation.core.session.AppServices
import com.starucation.core.session.LockedSession
import com.starucation.core.session.SessionLock
import android.app.Application
import android.os.Looper
import com.starucation.app.ui.AppViewModel
import com.starucation.core.state.Screen
import com.starucation.core.api.MobileApi
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.fees.CheckoutMemory
import com.starucation.core.host.ApiHost
import com.starucation.core.net.HttpRequest
import com.starucation.core.net.HttpResponse
import com.starucation.core.net.HttpTransport
import com.starucation.core.offline.OfflineStore
import com.starucation.core.session.SchoolSession
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CoroutineDispatcher
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A new session is saved on the IO threads, not the main thread (E1): the sign-in's save runs inside the ViewModel's
 * IO dispatcher, the session is entered after it, and a session saved after the person left is not kept.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SaveOffMainTest {
    private companion object {
        val PLATFORM = mapOf(MobileApi.PLATFORM_MARKER to MobileApi.PLATFORM_MARKER_VALUE)
        val JSON = mapOf("Content-Type" to "application/json; charset=utf-8")
    }

    /** Runs its work in place, marking it as on the IO threads; [held] keeps it back until released. */
    private class MarkingIo : CoroutineDispatcher() {
        val onIo = ThreadLocal.withInitial { false }
        var held: MutableList<Runnable>? = null
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            held?.let { it += block; return }
            run(block)
        }
        fun run(block: Runnable) { onIo.set(true); try { block.run() } finally { onIo.set(false) } }
        fun release() { val h = held.orEmpty().toList(); held = null; h.forEach(::run) }
        /** Runs the held work newest first: work that is not ordered by the saves' lock would run out of order. */
        fun releaseNewestFirst() { val h = held.orEmpty().toList(); held = null; h.asReversed().forEach(::run) }
    }

    private class Fake(val io: MarkingIo) : AppServices {
        val queue = ArrayDeque<HttpResponse>()
        var saved: SchoolSession? = null
        val savedOnIo = mutableListOf<Boolean>()
        var cleared = 0
        var signedOut: SchoolSession? = null
        var entered = 0
        override val host = ApiHost.production
        override val demoProgress = DemoProgress(object : DemoProgressStore {
            override fun load(): String? = null
            override fun save(json: String) = Unit
            override fun clear() = Unit
        })
        override fun api() = MobileApi(object : HttpTransport {
            override suspend fun execute(request: HttpRequest) = queue.removeFirstOrNull() ?: HttpResponse(503, PLATFORM)
        }, host, "0.1.0", delay = {})
        override fun updateRequiredByConfig() = false
        override fun demoDataset() =
            DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())
        override fun savedSession(): SchoolSession? = saved
        /** The saves and clears in the order they ran, each marked when it ran on the IO threads. */
        val events = mutableListOf<String>()
        /** Each refusal mark (D-219), with the events seen when it was written. */
        val marks = mutableListOf<Pair<String?, List<String>>>()
        /** The last mark's earlier key (D-224). */
        var lastEarlier: String? = null
        /** Every mark written, each with all its keys (D-226). */
        val markKeys = mutableListOf<List<String>>()
        override fun saveSession(s: SchoolSession) { savedOnIo += io.onIo.get(); saved = s; events += "save:${s.token}" }
        override fun clearSession(token: String) { cleared++; saved = null; events += if (io.onIo.get()) "clear" else "clear-on-main" }
        override fun signOut(s: SchoolSession) { signedOut = s; saved = null }
        /** The wipes and the lock key's preparations, in the order they ran (D-206). */
        val lockOrder = mutableListOf<String>()
        override fun dropRefusedSession(personId: String?) = accountRefusals.drop(personId?.let(AccountKeys::account))
        override val accountRefusals = object : AccountRefusals {
            override fun drop(account: String?) {
                saved = null; lockOrder += "drop"
                events += if (io.onIo.get()) "drop:${idOf(account)}" else "drop-on-main:${idOf(account)}"
            }
            override fun forgetChild(account: String) { events += if (io.onIo.get()) "child:${idOf(account)}" else "child-on-main:${idOf(account)}" }
            override fun mark(account: String, vararg others: String?) {
                marks += idOf(account) to events.toList()
                val more = others.filterNotNull().filter { it != account }.distinct()
                lastEarlier = more.firstOrNull()
                markKeys += listOf(listOf(account) + more)
            }
        }
        /** The person an account key is for, among this test's people; the key itself otherwise. */
        private fun idOf(account: String?) = listOf("u1", "u2").firstOrNull { AccountKeys.account(it) == account } ?: account
        override fun offlineStore(s: SchoolSession): OfflineStore = also { entered++ }.let { object : OfflineStore {
            override fun read(name: String): String? = null
            override fun write(name: String, value: String) = Unit
            override fun clear() = Unit
        } }
        override fun checkoutMemory(s: SchoolSession): CheckoutMemory = CheckoutMemory.None
        override suspend fun awaitSignOutsSettled() = CompletableDeferred(Unit).await()
        var sealed = false
        var closed = 0
        override val sessionLock = object : SessionLock {
            override fun lockedSession(): LockedSession? = null
            override fun sealsSession() = sealed
            override fun closeLock() { closed++ }
            override fun forgetLockedSession(onlyFor: String?) = Unit
            override fun forgetLockedAccount(onlyFor: String?) = Unit
            override fun prepareLock() { lockOrder += "prepare" }
        }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun answers(fake: Fake, id: String = "u1") {
        fake.queue += HttpResponse(401, PLATFORM + JSON, """{"error":"x","mfaRequired":true,"challenge":"c"}""")
        fake.queue += HttpResponse(
            200, PLATFORM,
            """{"token":"T-$id","expiresAt":"2100-01-01T00:00:00Z","user":{"id":"$id","name":"Person","role":"GUARDIAN","schoolName":"River School"},"recoveryCodesLeft":5}""",
        )
    }

    @Test
    fun theSignInsSaveRunsOnTheIoThreadsThenTheSessionOpens() {
        val io = MarkingIo()
        val fake = Fake(io)
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io).also { idle() }
        answers(fake)
        m.chooseSignIn()
        m.signIn("someone", "secret"); idle()
        m.submitCode("123456"); idle()
        assertEquals(listOf(true), fake.savedOnIo)
        assertIs<Screen.Signed>(m.screen.value)
    }

    @Test
    fun theSessionShowsOnlyAfterItIsSaved() {
        val io = MarkingIo()
        val fake = Fake(io)
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io).also { idle() }
        answers(fake)
        m.chooseSignIn()
        m.signIn("someone", "secret"); idle()
        io.held = mutableListOf()
        m.submitCode("123456"); idle()
        assertNull(fake.saved)
        assertIs<Screen.TwoStep>(m.screen.value)
        io.release(); idle()
        assertTrue(fake.saved != null)
        assertIs<Screen.Signed>(m.screen.value)
    }

    @Test
    fun aSessionSavedAfterThePersonLeftIsNotKept() {
        val io = MarkingIo()
        val fake = Fake(io)
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io).also { idle() }
        answers(fake)
        m.chooseSignIn()
        m.signIn("someone", "secret"); idle()
        io.held = mutableListOf()
        m.submitCode("123456"); idle()
        m.backToWelcome()
        io.release(); idle()
        assertEquals(Screen.Welcome, m.screen.value)
        assertNull(fake.saved)
        assertEquals(1, fake.cleared)
    }

    @Test
    fun aSecondTapWhileSavingSavesOnce() {
        val io = MarkingIo()
        val fake = Fake(io)
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io).also { idle() }
        answers(fake)
        m.chooseSignIn()
        m.signIn("someone", "secret"); idle()
        io.held = mutableListOf()
        m.submitCode("123456"); idle()
        m.codesKept() // the flow answers SignedIn again from the same screen: the guard keeps it to one save
        io.release(); idle()
        assertEquals(listOf(true), fake.savedOnIo)
    }

    @Test
    fun aLaterSignInIsNeverStuckBehindAnEarlierSaveItsPersonLeft() {
        val io = MarkingIo()
        val fake = Fake(io)
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io).also { idle() }
        answers(fake, "u1")
        m.chooseSignIn()
        m.signIn("someone", "secret"); idle()
        io.held = mutableListOf()
        m.submitCode("123456"); idle() // u1's save held
        m.backToWelcome()
        answers(fake, "u2")
        m.chooseSignIn()
        m.signIn("other", "secret"); idle()
        m.submitCode("654321"); idle()
        io.release(); idle()
        // u1's save was removed before u2's was made; u2 is in.
        val shown = m.screen.value
        assertIs<Screen.Signed>(shown)
        assertEquals("u2", shown.session.me.id)
        assertEquals("u2", fake.saved?.me?.id)
    }

    @Test
    fun aSignOutDuringAPasswordChangesSaveEndsTheNewTokenAndNeverShowsIt() {
        val io = MarkingIo()
        val fake = Fake(io)
        val old = SchoolSession(ApiHost.production, "T1", 4_102_444_800_000L, com.starucation.core.model.Me("u1", "Person", com.starucation.core.model.Role.GUARDIAN, "River School", null))
        fake.saved = old
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io).also { idle() }
        assertIs<Screen.Signed>(m.screen.value)
        assertEquals(1, fake.entered)
        fake.queue += HttpResponse(
            200, PLATFORM,
            """{"token":"T2","expiresAt":"2100-01-01T00:00:00Z","user":{"id":"u1","name":"Person","role":"GUARDIAN","schoolName":"River School"}}""",
        )
        m.account.open(com.starucation.core.auth.AccountFlow.Task.PASSWORD)
        io.held = mutableListOf()
        m.account.changePassword("old-secret", "new-secret-long-enough"); idle()
        m.signOut(old); idle()
        io.release(); idle()
        assertEquals("T2", fake.signedOut?.token)
        assertEquals(1, fake.entered) // the new session was never entered
        assertEquals(Screen.Welcome, m.screen.value)
    }

    @Test
    fun aLockDuringAPasswordChangesSaveKeepsTheNewSessionSavedAndClosesTheKey() {
        val io = MarkingIo()
        val fake = Fake(io)
        val old = SchoolSession(ApiHost.production, "T1", 4_102_444_800_000L, com.starucation.core.model.Me("u1", "Person", com.starucation.core.model.Role.TEACHER, "River School", null))
        fake.saved = old
        fake.sealed = true
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io).also { idle() }
        fake.queue += HttpResponse(
            200, PLATFORM,
            """{"token":"T2","expiresAt":"2100-01-01T00:00:00Z","user":{"id":"u1","name":"Person","role":"TEACHER","schoolName":"River School"}}""",
        )
        m.account.open(com.starucation.core.auth.AccountFlow.Task.PASSWORD)
        io.held = mutableListOf()
        m.account.changePassword("old-secret", "new-secret-long-enough"); idle()
        assertTrue(m.locking.lockNow())
        val closedAtLock = fake.closed
        io.release(); idle()
        assertIs<Screen.Locked>(m.screen.value)
        assertEquals("T2", fake.saved?.token) // the valid new session stays saved for the unlock
        assertEquals(0, fake.cleared)
        assertEquals(closedAtLock + 1, fake.closed) // the key its save opened leaves memory
    }

    @Test
    fun anUnlockWaitingOnAPasswordChangesSaveKeepsItsKeyAndOpensTheNewSession() {
        val io = MarkingIo()
        val fake = Fake(io)
        val old = SchoolSession(ApiHost.production, "T1", 4_102_444_800_000L, com.starucation.core.model.Me("u1", "Person", com.starucation.core.model.Role.TEACHER, "River School", null))
        fake.saved = old
        fake.sealed = true
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io).also { idle() }
        fake.queue += HttpResponse(
            200, PLATFORM,
            """{"token":"T2","expiresAt":"2100-01-01T00:00:00Z","user":{"id":"u1","name":"Person","role":"TEACHER","schoolName":"River School"}}""",
        )
        m.account.open(com.starucation.core.auth.AccountFlow.Task.PASSWORD)
        io.held = mutableListOf()
        m.account.changePassword("old-secret", "new-secret-long-enough"); idle()
        m.locking.lockNow()
        val closedAtLock = fake.closed
        m.locking.unlocked(); idle() // the prompt opened the key; the unlock waits for the save
        io.release(); idle()
        assertEquals(closedAtLock, fake.closed) // the unlock's key was not thrown away
        val shown = m.screen.value
        assertIs<Screen.Signed>(shown)
        assertEquals("T2", shown.session.token)
    }

    @Test
    fun a401ClearsTheSessionOnTheIoThreadsNotTheMainThread() {
        val io = MarkingIo()
        val fake = Fake(io)
        fake.saved = SchoolSession(ApiHost.production, "T1", 4_102_444_800_000L, com.starucation.core.model.Me("u1", "Person", com.starucation.core.model.Role.GUARDIAN, "River School", null))
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io).also { idle() }
        assertIs<Screen.Signed>(m.screen.value)
        io.held = mutableListOf()
        m.sessionEnded(null); idle()
        assertEquals(0, fake.cleared, "the clear waits for the IO threads (D-152)")
        assertIs<Screen.SignIn>(m.screen.value)
        io.release(); idle()
        assertEquals(listOf("clear"), fake.events)
    }

    @Test
    fun a401sClearRunsBeforeTheNextSignInsSaveEvenWhenTheIoThreadsAreLate() {
        val io = MarkingIo()
        val fake = Fake(io)
        fake.saved = SchoolSession(ApiHost.production, "T1", 4_102_444_800_000L, com.starucation.core.model.Me("u1", "Person", com.starucation.core.model.Role.GUARDIAN, "River School", null))
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io).also { idle() }
        io.held = mutableListOf()
        m.sessionEnded(null); idle()
        answers(fake)
        m.signIn("someone", "secret"); idle()
        m.submitCode("123456"); idle()
        // Without the saves' lock both would be waiting here, and the clear, run last, would wipe the new session.
        io.releaseNewestFirst(); idle()
        assertEquals(listOf("clear", "save:T-u1"), fake.events)
        assertEquals("T-u1", fake.saved?.token)
        assertIs<Screen.Signed>(m.screen.value)
    }

    @Test
    fun aRefusalWipesTheAccountOnTheIoThreadsNotTheMainThread() {
        val io = MarkingIo()
        val fake = Fake(io)
        fake.saved = SchoolSession(ApiHost.production, "T1", 4_102_444_800_000L, com.starucation.core.model.Me("u1", "Person", com.starucation.core.model.Role.GUARDIAN, "River School", null))
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io).also { idle() }
        assertIs<Screen.Signed>(m.screen.value)
        io.held = mutableListOf()
        m.sessionEnded(null, com.starucation.core.api.Refusal.STUDENT_WEB_ONLY, token = "T1"); idle()
        assertIs<Screen.Refused>(m.screen.value)
        assertEquals(emptyList(), fake.events, "the wipe waits for the IO threads (D-206)")
        io.release(); idle()
        assertEquals(listOf("drop:u1"), fake.events, "the account read before the screen changed is the one wiped")
        assertEquals(listOf<Pair<String?, List<String>>>("u1" to listOf()), fake.marks, "marked on disk before any wipe (D-219)")
        assertNull(fake.saved)
    }

    @Test
    fun aRefusalsWipeRunsBeforeTheNextSignInsSaveEvenWhenTheIoThreadsAreLate() {
        val io = MarkingIo()
        val fake = Fake(io)
        fake.saved = SchoolSession(ApiHost.production, "T1", 4_102_444_800_000L, com.starucation.core.model.Me("u1", "Person", com.starucation.core.model.Role.GUARDIAN, "River School", null))
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io).also { idle() }
        io.held = mutableListOf()
        m.sessionEnded(null, com.starucation.core.api.Refusal.STUDENT_WEB_ONLY, token = "T1"); idle()
        m.startAgain()
        answers(fake, id = "u2")
        m.signIn("someone else", "secret"); idle()
        m.submitCode("123456"); idle()
        // Without the saves' lock both would be waiting here, and the wipe, run last, would remove the new session.
        io.releaseNewestFirst(); idle()
        assertEquals(listOf("drop:u1", "save:T-u2"), fake.events)
        assertEquals("T-u2", fake.saved?.token)
        assertIs<Screen.Signed>(m.screen.value)
        assertEquals(listOf("drop", "prepare"), fake.lockOrder, "the new sign-in's lock key is made after the wipe, never deleted by it")
    }

    @Test
    fun aRefusalsWipeStillRunsWhenTheScreenGoesWhileItWaits() {
        val io = MarkingIo()
        val fake = Fake(io)
        fake.saved = SchoolSession(ApiHost.production, "T1", 4_102_444_800_000L, com.starucation.core.model.Me("u1", "Person", com.starucation.core.model.Role.GUARDIAN, "River School", null))
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io).also { idle() }
        io.held = mutableListOf()
        m.sessionEnded(null, com.starucation.core.api.Refusal.STUDENT_WEB_ONLY, token = "T1"); idle()
        m.viewModelScope.cancel() // the activity finished while the wipe waited
        io.release(); idle()
        assertEquals(listOf("drop:u1"), fake.events)
    }

    @Test
    fun aRefusalAfterTheScreenWentStillWipes() {
        val io = MarkingIo()
        val fake = Fake(io)
        fake.saved = SchoolSession(ApiHost.production, "T1", 4_102_444_800_000L, com.starucation.core.model.Me("u1", "Person", com.starucation.core.model.Role.GUARDIAN, "River School", null))
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io).also { idle() }
        m.viewModelScope.cancel()
        m.sessionEnded(null, com.starucation.core.api.Refusal.STUDENT_WEB_ONLY, token = "T1"); idle()
        assertEquals(listOf("drop:u1"), fake.events)
    }

    @Test
    fun anAccountRefusalWipesOnTheIoThreadsToo() {
        val io = MarkingIo()
        val fake = Fake(io)
        fake.saved = SchoolSession(ApiHost.production, "T1", 4_102_444_800_000L, com.starucation.core.model.Me("u1", "Person", com.starucation.core.model.Role.GUARDIAN, "River School", null))
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io).also { idle() }
        fake.queue += HttpResponse(403, PLATFORM + JSON, """{"error":"forbidden","code":"student_web_only"}""")
        m.account.open(com.starucation.core.auth.AccountFlow.Task.PASSWORD)
        m.account.changePassword("old-secret", "new-secret-long-enough"); idle() // the new password stands, the app may not
        assertIs<Screen.Refused>(m.screen.value)
        assertEquals(listOf("drop:u1"), fake.events, "wiped once, on the IO threads, not \"drop-on-main\" (D-206)")
        assertEquals(listOf<Pair<String?, List<String>>>("u1" to listOf()), fake.marks, "the account path marks too, before its wipe (D-219)")
    }

    private fun signedAs(fake: Fake, io: MarkingIo, token: String = "T1", id: String = "u1"): AppViewModel {
        fake.saved = SchoolSession(ApiHost.production, token, 4_102_444_800_000L, com.starucation.core.model.Me(id, "Person", com.starucation.core.model.Role.GUARDIAN, "River School", null))
        return AppViewModel(RuntimeEnvironment.getApplication(), fake, io).also { idle(); assertIs<Screen.Signed>(it.screen.value) }
    }

    private val refused = com.starucation.core.api.Refusal.STUDENT_WEB_ONLY

    @Test
    fun aRefusalWhileLockedEndsThatAccountWithItsLastChild() {
        val io = MarkingIo()
        val fake = Fake(io).apply { sealed = true }
        val m = signedAs(fake, io)
        assertTrue(m.locking.lockNow())
        m.sessionEnded(null, refused, token = "T1"); idle() // a read of the locked session answered late
        assertIs<Screen.Refused>(m.screen.value)
        assertEquals(listOf("drop:u1"), fake.events, "the locked account is known: its last child goes too (D-208)")
    }

    /** A password change whose new session, T2, carries its school while T1 was saved before D-199 (D-220). */
    private fun passwordChangeWithSchool(fake: Fake, m: AppViewModel, io: MarkingIo, hold: Boolean, id: String = "u1", school: String? = "school-1") {
        val schoolPart = school?.let { ""","schoolId":"$it"""" }.orEmpty()
        fake.queue += HttpResponse(
            200, PLATFORM,
            """{"token":"T2","expiresAt":"2100-01-01T00:00:00Z","user":{"id":"$id","name":"Person","role":"GUARDIAN","schoolName":"River School"$schoolPart}}""",
        )
        m.account.open(com.starucation.core.auth.AccountFlow.Task.PASSWORD)
        if (hold) io.held = mutableListOf()
        m.account.changePassword("old-secret", "new-secret-long-enough"); idle()
    }

    private val scopedU1 get() = AccountKeys.account(
        com.starucation.core.session.AccountScope.person(
            SchoolSession(ApiHost.production, "T2", 4_102_444_800_000L, com.starucation.core.model.Me("u1", "Person", com.starucation.core.model.Role.GUARDIAN, "River School", null, schoolId = "school-1")),
        ),
    )

    @Test
    fun aLateRefusalForTheTokenAPasswordChangeReplacedEndsThatAccount() {
        // D-220 (D-208's low): T1 was saved before D-199, T2 has its school, so their keys differ; T1's late refusal is
        // still the shown account's: it ends, wiped under T2's key.
        val io = MarkingIo()
        val fake = Fake(io)
        val m = signedAs(fake, io)
        passwordChangeWithSchool(fake, m, io, hold = false)
        assertEquals("T2", (m.screen.value as Screen.Signed).session.token)
        fake.events.clear()
        m.sessionEnded(null, refused, token = "T1"); idle() // a read made before the change, refused after it
        assertIs<Screen.Refused>(m.screen.value, "the account ends")
        assertEquals(listOf("drop:$scopedU1"), fake.events, "wiped as the shown account")
    }

    @Test
    fun aLateRefusalForTheReplacedTokenWhileTheNewSessionIsSavedUnderTheLockEndsThatAccount() {
        // D-220: the lock falls while T2 is saved; the sealed session is T2's, so the lock's account moves to T2's key.
        val io = MarkingIo()
        val fake = Fake(io).apply { sealed = true }
        val m = signedAs(fake, io)
        passwordChangeWithSchool(fake, m, io, hold = true)
        assertTrue(m.locking.lockNow())
        io.release(); idle()
        assertIs<Screen.Locked>(m.screen.value)
        fake.events.clear()
        m.sessionEnded(null, refused, token = "T1"); idle()
        assertIs<Screen.Refused>(m.screen.value, "the locked account ends")
        assertEquals(listOf("drop:$scopedU1"), fake.events)
        assertEquals(AccountKeys.account("u1"), fake.lastEarlier, "D-224: the lock moved to T2 with both its keys")
    }

    @Test
    fun aLateRefusalForAReplacedTokenWithItsSchoolEndsTheNewSessionWithoutOne() {
        // D-220 review: the other way round, T1 with its school, T2's answer without one.
        val io = MarkingIo()
        val fake = Fake(io)
        fake.saved = SchoolSession(ApiHost.production, "T1", 4_102_444_800_000L, com.starucation.core.model.Me("u1", "Person", com.starucation.core.model.Role.GUARDIAN, "River School", null, schoolId = "school-1"))
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io).also { idle() }
        passwordChangeWithSchool(fake, m, io, hold = false, school = null)
        assertEquals("T2", (m.screen.value as Screen.Signed).session.token)
        fake.events.clear()
        m.sessionEnded(null, refused, token = "T1"); idle()
        assertIs<Screen.Refused>(m.screen.value)
        assertEquals(listOf("drop:u1"), fake.events, "wiped under T2's key, the id alone")
    }

    @Test
    fun aLateRefusalForAReplacedTokenOfAnotherIdEndsNothingOfTheNewSession() {
        // D-220 review: an answer naming another account is never taken for the same person: T1's refusal is T1's.
        val io = MarkingIo()
        val fake = Fake(io)
        val m = signedAs(fake, io)
        passwordChangeWithSchool(fake, m, io, hold = false, id = "u2", school = null)
        assertEquals("T2", (m.screen.value as Screen.Signed).session.token)
        fake.events.clear()
        m.sessionEnded(null, refused, token = "T1"); idle()
        assertEquals("T2", (m.screen.value as? Screen.Signed)?.session?.token, "u2's session stays")
        assertEquals(listOf("child:u1"), fake.events, "only u1's last child goes")
    }

    @Test
    fun aLateRefusalForAReplacedTokenOfAnotherSchoolWithTheSameIdEndsNothingOfTheNewSession() {
        // D-220 review (low 2): both carry their school, the schools differ: two accounts, though the id is the same.
        val io = MarkingIo()
        val fake = Fake(io)
        fake.saved = SchoolSession(ApiHost.production, "T1", 4_102_444_800_000L, com.starucation.core.model.Me("u1", "Person", com.starucation.core.model.Role.GUARDIAN, "River School", null, schoolId = "school-1"))
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io).also { idle() }
        passwordChangeWithSchool(fake, m, io, hold = false, school = "school-2")
        assertEquals("T2", (m.screen.value as Screen.Signed).session.token)
        fake.events.clear()
        m.sessionEnded(null, refused, token = "T1"); idle()
        assertEquals("T2", (m.screen.value as? Screen.Signed)?.session?.token, "the other school's account stays")
        assertTrue(fake.events.none { it.startsWith("drop") }, "nothing wiped: ${fake.events}")
    }

    @Test
    fun aLateRefusalForAReplacedTokenOfAnotherIdWhileLockedEndsNothingOfTheSealedSession() {
        // D-220 review (low 1): the sealed session is T2's whoever's, so the lock's account is T2's.
        val io = MarkingIo()
        val fake = Fake(io).apply { sealed = true }
        val m = signedAs(fake, io)
        passwordChangeWithSchool(fake, m, io, hold = true, id = "u2", school = null)
        assertTrue(m.locking.lockNow())
        io.release(); idle()
        assertIs<Screen.Locked>(m.screen.value)
        fake.events.clear()
        m.sessionEnded(null, refused, token = "T1"); idle()
        assertIs<Screen.Locked>(m.screen.value, "the sealed session of u2 stays")
        assertEquals(listOf("child:u1"), fake.events)
    }

    @Test
    fun aRefusalAfterA401WipesThatPersonAndLeavesTheScreen() {
        val io = MarkingIo()
        val fake = Fake(io)
        val m = signedAs(fake, io)
        m.sessionEnded(null, token = "T1"); idle() // a 401: sign in again
        m.sessionEnded(null, refused, token = "T1"); idle() // another read of that session, refused for good
        assertEquals(listOf("clear", "drop:u1"), fake.events, "everything of that person goes, with their last child")
        assertEquals(listOf<Pair<String?, List<String>>>("u1" to listOf("clear")), fake.marks, "marked before its wipe (D-219)")
        assertIs<Screen.SignIn>(m.screen.value, "a sign-in may be under way: the screen stays")
    }

    @Test
    fun aRefusalAfterA401MarksBothKeysOfAnAccountWithItsSchool() {
        // D-226: no account in (a 401 came first), the newest account refused: its mark holds its key from before it
        // learnt its school too, so a password change's session saved without one is still matched at the next start.
        val io = MarkingIo()
        val fake = Fake(io)
        val scoped = SchoolSession(ApiHost.production, "T1", 4_102_444_800_000L, com.starucation.core.model.Me("u1", "Person", com.starucation.core.model.Role.GUARDIAN, "River School", null, schoolId = "school-1"))
        fake.saved = scoped
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io).also { idle(); assertIs<Screen.Signed>(it.screen.value) }
        m.sessionEnded(null, token = "T1"); idle()
        m.sessionEnded(null, refused, token = "T1"); idle()
        assertEquals(
            listOf(listOf(AccountKeys.account(com.starucation.core.session.AccountScope.person(scoped)), AccountKeys.account("u1"))),
            fake.markKeys,
            "one write, both keys",
        )
    }

    @Test
    fun aLateRefusalForAnEarlierAccountNeverWipesTheNext() {
        val io = MarkingIo()
        val fake = Fake(io)
        val m = signedAs(fake, io)
        m.sessionEnded(null, token = "T1"); idle()
        answers(fake, id = "u2")
        m.signIn("someone else", "secret"); idle()
        m.submitCode("123456"); idle()
        assertEquals("T-u2", (m.screen.value as? Screen.Signed)?.session?.token)
        m.sessionEnded(null, refused, token = "T1"); idle() // the earlier account's read, answered now
        assertEquals("T-u2", (m.screen.value as? Screen.Signed)?.session?.token, "the next account stays in")
        assertEquals("T-u2", fake.saved?.token, "and saved")
        assertEquals(listOf("clear", "save:T-u2", "child:u1"), fake.events, "only the earlier person's last child goes")
    }

    @Test
    fun aRefusedTokenNotSeenThisRunEndsNothingWhileAnAccountIsIn() {
        val io = MarkingIo()
        val fake = Fake(io)
        val m = signedAs(fake, io)
        m.sessionEnded(null, refused, token = "T-other"); idle()
        assertEquals("T1", (m.screen.value as? Screen.Signed)?.session?.token)
        assertEquals(emptyList(), fake.events)
    }

    @Test
    fun aWipeWaitingBehindTheNextSignInsSaveNeverWipesIt() {
        val io = MarkingIo()
        val fake = Fake(io)
        val m = signedAs(fake, io)
        m.sessionEnded(null, token = "T1"); idle() // a 401; nobody is in now
        answers(fake, id = "u2")
        m.signIn("someone else", "secret"); idle()
        io.held = mutableListOf()
        m.submitCode("123456"); idle() // the next person's save is waiting for the IO threads
        m.sessionEnded(null, refused, token = "T1"); idle() // the earlier account refused: its wipe waits behind the save
        io.release(); idle()
        assertEquals("T-u2", (m.screen.value as? Screen.Signed)?.session?.token)
        assertEquals("T-u2", fake.saved?.token, "the save that ran first is never wiped for another's refusal")
        assertEquals(listOf("clear", "save:T-u2", "child:u1"), fake.events)
    }

    @Test
    fun aRefusalBeforeTheNextSignInsSaveWipesFirstAndTheSaveStands() {
        val io = MarkingIo()
        val fake = Fake(io)
        val m = signedAs(fake, io)
        m.sessionEnded(null, token = "T1"); idle() // a 401; nobody is in now
        io.held = mutableListOf()
        m.sessionEnded(null, refused, token = "T1"); idle() // the earlier account refused first: its wipe waits
        answers(fake, id = "u2")
        m.signIn("someone else", "secret"); idle()
        m.submitCode("123456"); idle() // the next person's save queues behind the wipe
        io.releaseNewestFirst(); idle()
        assertEquals(listOf("clear", "drop:u1", "save:T-u2"), fake.events, "the wipe, then the save, whatever the IO order")
        assertEquals("T-u2", fake.saved?.token)
        assertEquals("T-u2", (m.screen.value as? Screen.Signed)?.session?.token)
    }

    @Test
    fun aRefusalForAnEarlierAccountAfterTheNextOnes401KeepsWhatWaitsForTheNextOne() {
        val io = MarkingIo()
        val fake = Fake(io)
        val m = signedAs(fake, io)
        m.sessionEnded(null, token = "T1"); idle() // u1's 401
        answers(fake, id = "u2")
        m.signIn("someone else", "secret"); idle()
        m.submitCode("123456"); idle()
        m.sessionEnded(null, token = "T-u2"); idle() // u2's 401: u2's offline copy and checkouts wait for u2 (D-139)
        m.sessionEnded(null, refused, token = "T1"); idle() // u1's late refusal, nobody in
        assertEquals(listOf("clear", "save:T-u2", "clear", "child:u1"), fake.events, "nothing of u2's is wiped")
    }

    @Test
    fun aWipeWaitingBehindTheSamePersonsNewSaveNeverHalfEndsIt() {
        val io = MarkingIo()
        val fake = Fake(io)
        val m = signedAs(fake, io) // u1 with T1
        m.sessionEnded(null, token = "T1"); idle() // a 401
        answers(fake) // the same person signs in again, with a new token, T-u1
        m.signIn("someone", "secret"); idle()
        io.held = mutableListOf()
        m.submitCode("123456"); idle() // the new session's save waits
        m.sessionEnded(null, refused, token = "T1"); idle() // the old session's late refusal: its wipe waits behind
        io.release(); idle()
        assertIs<Screen.Signed>(m.screen.value)
        assertEquals("T-u1", fake.saved?.token, "the session shown is never wiped from under it")
        assertEquals(listOf("clear", "save:T-u1", "child:u1"), fake.events)
    }

    @Test
    fun aRefusalMatchingNoAccountWipesNothingAndEndsNothing() {
        val io = MarkingIo()
        val fake = Fake(io)
        val m = signedAs(fake, io)
        m.sessionEnded(null, refused); idle() // no token: unsure, so the account in is kept
        m.sessionEnded(null, token = "T1"); idle() // a 401; nobody is in now
        m.sessionEnded(null, refused, token = "T-never-shown"); idle()
        assertEquals(listOf("clear"), fake.events, "only the 401's clear: the refusals wiped nothing")
        assertIs<Screen.SignIn>(m.screen.value)
        assertEquals(2, m.unmatchedRefusals, "they are only counted")
    }

    @Test
    fun signOutForgetsTheKeysARefusalIsMatchedBy() {
        val io = MarkingIo()
        val fake = Fake(io)
        val m = signedAs(fake, io)
        m.signOut((m.screen.value as Screen.Signed).session); idle() // sign-out wipes everything of the account itself
        m.sessionEnded(null, refused, token = "T1"); idle() // a read of the signed-out session, refused late
        assertEquals(emptyList(), fake.events.filter { it.startsWith("drop") || it.startsWith("child") })
        assertEquals(1, m.unmatchedRefusals)
    }

    @Test
    fun a401DuringAPasswordChangesSaveClearsAfterThatSave() {
        val io = MarkingIo()
        val fake = Fake(io)
        fake.saved = SchoolSession(ApiHost.production, "T1", 4_102_444_800_000L, com.starucation.core.model.Me("u1", "Person", com.starucation.core.model.Role.GUARDIAN, "River School", null))
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io).also { idle() }
        fake.queue += HttpResponse(
            200, PLATFORM,
            """{"token":"T2","expiresAt":"2100-01-01T00:00:00Z","user":{"id":"u1","name":"Person","role":"GUARDIAN","schoolName":"River School"}}""",
        )
        m.account.open(com.starucation.core.auth.AccountFlow.Task.PASSWORD)
        io.held = mutableListOf()
        m.account.changePassword("old-secret", "new-secret-long-enough"); idle()
        m.sessionEnded(null); idle() // a 401 for T1 while T2 is being saved
        io.releaseNewestFirst(); idle()
        // The save first; then the save's own removal (the person left) and the 401's clear, both on the IO threads.
        assertEquals(listOf("save:T2", "clear", "clear"), fake.events)
        assertNull(fake.saved)
    }

    private fun signedThenPasswordChange(fake: Fake, io: MarkingIo, hold: Boolean): AppViewModel {
        fake.saved = SchoolSession(ApiHost.production, "T1", 4_102_444_800_000L, com.starucation.core.model.Me("u1", "Person", com.starucation.core.model.Role.GUARDIAN, "River School", null))
        val m = AppViewModel(RuntimeEnvironment.getApplication(), fake, io).also { idle() }
        fake.queue += HttpResponse(
            200, PLATFORM,
            """{"token":"T2","expiresAt":"2100-01-01T00:00:00Z","user":{"id":"u1","name":"Person","role":"GUARDIAN","schoolName":"River School"}}""",
        )
        m.account.open(com.starucation.core.auth.AccountFlow.Task.PASSWORD)
        if (hold) io.held = mutableListOf()
        m.account.changePassword("old-secret", "new-secret-long-enough"); idle()
        return m
    }

    @Test
    fun a401ForTheTokenAPasswordChangeReplacedEndsNothing() {
        val io = MarkingIo()
        val fake = Fake(io)
        val m = signedThenPasswordChange(fake, io, hold = false)
        assertEquals("T2", (m.screen.value as Screen.Signed).session.token)
        m.sessionEnded(null, token = "T1"); idle() // a read made before the change, answered after it
        assertEquals("T2", (m.screen.value as? Screen.Signed)?.session?.token, "the new session stays (D-156)")
        assertEquals(0, fake.cleared)
        m.sessionEnded(null, token = "T2"); idle() // the new session's own 401 still ends it
        assertIs<Screen.SignIn>(m.screen.value)
    }

    @Test
    fun a401ForTheReplacedTokenWhileTheNewSessionIsSavedEndsNothing() {
        val io = MarkingIo()
        val fake = Fake(io)
        val m = signedThenPasswordChange(fake, io, hold = true)
        assertEquals("T1", (m.screen.value as Screen.Signed).session.token, "still the old one while the new is saved")
        m.sessionEnded(null, token = "T1"); idle()
        io.release(); idle()
        assertEquals("T2", (m.screen.value as? Screen.Signed)?.session?.token, "the new session is entered (D-156)")
        assertEquals(listOf("save:T2"), fake.events)
    }

    @Test
    fun aRefusalWithTheReplacedTokenStillEndsTheAccount() {
        val io = MarkingIo()
        val fake = Fake(io)
        val m = signedThenPasswordChange(fake, io, hold = false)
        m.sessionEnded(null, com.starucation.core.api.Refusal.STUDENT_WEB_ONLY, token = "T1"); idle()
        assertIs<Screen.Refused>(m.screen.value)
    }

    @Test
    fun anAccount401ForTheReplacedTokenEndsNothing() {
        val io = MarkingIo()
        val fake = Fake(io)
        val m = signedThenPasswordChange(fake, io, hold = true) // T2 is being saved; T1 still shows
        fake.queue += HttpResponse(401, PLATFORM + JSON, """{"error":"unauthorized"}""")
        m.account.open(com.starucation.core.auth.AccountFlow.Task.RECOVERY_CODES)
        m.account.newRecoveryCodes("123456"); idle() // sent with T1, which the change ended: a 401
        io.release(); idle()
        assertEquals("T2", (m.screen.value as? Screen.Signed)?.session?.token, "the new session is entered (D-156)")
        assertEquals(listOf("save:T2"), fake.events)
    }

    @Test
    fun theSignedShellPassesItsOwnTokenWithA401() {
        // The wiring is in MainActivity's composable shell, which these tests do not draw (D-156).
        val shell = listOf("src/main/java/com/starucation/app/MainActivity.kt", "androidApp/src/main/java/com/starucation/app/MainActivity.kt")
            .map(::File).first { it.exists() }.readText()
        assertTrue("refusal, token = s.session.token)" in shell)
    }
}
