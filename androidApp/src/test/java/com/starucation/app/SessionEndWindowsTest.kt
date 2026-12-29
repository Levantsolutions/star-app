package com.starucation.app

import com.starucation.core.session.AppServices
import com.starucation.core.session.SessionEnd
import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.os.Looper
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import com.starucation.app.platform.SecureStore
import com.starucation.app.platform.SoftKeys
import com.starucation.app.ui.AppViewModel
import com.starucation.core.session.Refusals
import com.starucation.core.state.Screen
import com.starucation.app.ui.screens.ConcernDraft
import com.starucation.core.state.KeptWork
import com.starucation.core.api.MobileApi
import com.starucation.core.api.Refusal
import com.starucation.core.host.ApiHost
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.net.HttpResponse
import com.starucation.core.session.SchoolSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D-230: a session that ends in one window (a 401, an expiry, a sign-out, a refusal, the key gone at the lock) leaves
 * every other window showing it, as that window did, and a 401 clears only its own token's saved session. Two ViewModels
 * on one graph: the fake `LockFake` for the windows, the real [AppGraph] (software keys) for the store.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SessionEndWindowsTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val session = SchoolSession(ApiHost.production, "T", FAR_FUTURE, Me("u1", "Person", Role.TEACHER, "River School", null))

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun vm(fake: AppServices) = AppViewModel(app, fake, Dispatchers.Unconfined).also { idle() }

    @Before fun fresh() = ConcernDraft.clear()

    @After fun clean() = ConcernDraft.clear()

    /** What the told window held: kept work, the recovery hint and the concern; all must go (nothing kept). */
    private fun holdWork(m: AppViewModel) {
        m.kept.keepFor(session, KeptWork(chatDraft = "made-up"))
        m.recoveryHint.fewLeft()
        ConcernDraft.update("made-up")
    }

    private fun assertNothingKept(m: AppViewModel) {
        assertEquals("KeptHolder(kept=false, waiting=false)", m.kept.toString(), "nothing kept")
        assertNull(m.recoveryHintState.value, "the recovery hint cleared")
        assertEquals("", ConcernDraft.text, "the concern cleared")
    }

    // ---- the windows, over the fake graph ----------------------------------------------------------------------

    @Test
    fun a401SendsAnotherWindowShowingTheSessionToSignInAgainWithTheLockOff() {
        val fake = LockFake(session, sealed = false, open = true)
        val a = vm(fake)
        val b = vm(fake)
        holdWork(b)
        a.sessionEnded(null, token = "T"); idle()
        assertEquals(Screen.SignIn(again = true), a.screen.value)
        assertEquals(Screen.SignIn(again = true), b.screen.value, "the other window leaves the ended session")
        assertNothingKept(b)
        assertEquals(listOf("T"), fake.clearedFor, "cleared once, by the window that got the 401")
    }

    @Test
    fun a401SendsAnotherWindowShowingTheSessionToSignInAgainWithTheLockOn() {
        val fake = LockFake(session, sealed = true, open = true)
        val a = vm(fake)
        val b = vm(fake)
        a.sessionEnded(null, token = "T"); idle()
        assertEquals(Screen.SignIn(again = true), b.screen.value)
        assertEquals(listOf("T"), fake.clearedFor)
    }

    @Test
    fun aWindowOnItsLockStaysLockedAndAtItsUnlockSignsInAgainWithNothingWiped() {
        val fake = LockFake(session, sealed = true, open = true)
        val a = vm(fake)
        val b = vm(fake)
        assertTrue(b.locking.lockNow()); idle()
        assertIs<Screen.Locked>(a.screen.value, "the lock locks both (D-227)")
        fake.open = true
        a.locking.unlocked(); idle()
        assertIs<Screen.Signed>(a.screen.value)
        val reads = fake.reads
        a.sessionEnded(null, token = "T"); idle()
        assertEquals(Screen.Locked(Role.TEACHER), b.screen.value, "the window on its lock stays locked")
        fake.open = true // its prompt
        b.locking.unlocked(); idle()
        assertEquals(Screen.SignIn(again = true), b.screen.value, "its unlock goes where the 401 went")
        assertEquals(reads, fake.reads, "unread")
        assertEquals(0, fake.accountFilesWiped, "the offline copy, checkouts and lock choice are kept (no sign-out wipe)")
        assertEquals(0, fake.forgotten)
    }

    @Test
    fun aSignOutSendsAnotherWindowToWelcome() {
        val fake = LockFake(session, sealed = false, open = true)
        val a = vm(fake)
        val b = vm(fake)
        holdWork(b)
        a.signOut(session); idle()
        assertEquals(Screen.Welcome, a.screen.value)
        assertEquals(Screen.Welcome, b.screen.value, "the signed-out account leaves every window")
        assertNothingKept(b)
    }

    @Test
    fun aRefusalSendsAnotherWindowToTheRefusalsScreen() {
        val fake = LockFake(session, sealed = false, open = true)
        val a = vm(fake)
        val b = vm(fake)
        a.sessionEnded(null, Refusal.STUDENT_WEB_ONLY, token = "T"); idle()
        assertEquals(Screen.Refused(Refusal.STUDENT_WEB_ONLY), a.screen.value)
        assertEquals(Screen.Refused(Refusal.STUDENT_WEB_ONLY), b.screen.value)
        assertEquals(1, fake.refusedDrops, "wiped once, by the refused window")
    }

    @Test
    fun theKeyGoneAtOneWindowsLockSendsAnUnlockedWindowToSignInAgain() {
        val fake = LockFake(session, sealed = true, open = true)
        val a = vm(fake)
        val b = vm(fake)
        assertTrue(a.locking.lockNow()); idle()
        fake.open = true
        b.locking.unlocked(); idle()
        assertIs<Screen.Signed>(b.screen.value)
        assertTrue(a.locking.keyGone()); idle()
        assertEquals(1, fake.accountFilesWiped)
        assertEquals(Screen.SignIn(again = true), b.screen.value, "what sign-out wipes went: the shown session leaves")
    }

    @Test
    fun anotherSessionsEndLeavesTheWindowAsItIs() {
        val fake = LockFake(session, sealed = false, open = true)
        val b = vm(fake)
        fake.sessionLock.noteSessionEnd(Refusals.tokenKey("other"), SessionEnd.Cause.ENDED); idle()
        assertIs<Screen.Signed>(b.screen.value)
    }

    @Test
    fun aSessionReadAsExpiredAtAnotherWindowsStartLeavesTheWindowShowingIt() {
        val fake = LockFake(session, sealed = false, open = true)
        val b = vm(fake)
        fake.saved = session.copy(expiresAtMillis = 1L) // B shows it past its expiry: a shown session is not checked
        val a = vm(fake)
        assertEquals(Screen.SignIn(again = true), a.screen.value)
        assertNull(fake.saved)
        assertEquals(Screen.SignIn(again = true), b.screen.value)
    }

    @Test
    fun aWindowStartingWhenTheSessionEndsElsewhereNeverShowsIt() {
        val fake = LockFake(session, sealed = false, open = true)
        val io = HeldIo()
        fake.duringRead = { fake.sessionLock.noteSessionEnd(Refusals.tokenKey("T"), SessionEnd.Cause.SIGNED_OUT) }
        val m = AppViewModel(app, fake, io)
        val seen = mutableListOf<Screen>()
        val w = kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined).launch { m.screen.collect { seen += it } }
        repeat(3) { io.release(); idle() }
        w.cancel()
        assertNull(fake.duringRead)
        assertTrue(seen.none { it is Screen.Signed }, "never shown: $seen")
        assertEquals(Screen.Welcome, m.screen.value, "where the sign-out went")
    }

    @Test
    fun anUnlockReadingWhenTheSessionEndsElsewhereNeverShowsItAndWipesNothing() {
        val fake = LockFake(session, sealed = true, open = false)
        val io = HeldIo()
        val m = AppViewModel(app, fake, io)
        io.release(); idle()
        assertEquals(Screen.Locked(Role.TEACHER), m.screen.value)
        fake.open = true
        fake.duringRead = { fake.sessionLock.noteSessionEnd(Refusals.tokenKey("T"), SessionEnd.Cause.ENDED) }
        m.locking.unlocked(); idle()
        repeat(3) { io.release(); idle() }
        assertNull(fake.duringRead)
        assertEquals(Screen.SignIn(again = true), m.screen.value)
        assertEquals(0, fake.accountFilesWiped)
    }

    @Test
    fun aReplacedTokensEndLeavesTheWindowSavingItsNewSession() {
        // D-156: this window's password change ended T; its new session is being saved when another window's 401 for T
        // is told: it keeps going and shows the new session.
        val fake = LockFake(session, sealed = false, open = true)
        val io = HeldIo()
        val m = AppViewModel(app, fake, io)
        io.release(); idle()
        fake.queue += HttpResponse(
            200, mapOf(MobileApi.PLATFORM_MARKER to MobileApi.PLATFORM_MARKER_VALUE),
            """{"token":"T2","expiresAt":"2100-01-01T00:00:00Z","user":{"id":"u1","name":"Person","role":"TEACHER","schoolName":"River School"}}""",
        )
        m.account.open(com.starucation.core.auth.AccountFlow.Task.PASSWORD)
        m.account.changePassword("old-secret", "new-secret-long-enough"); idle()
        fake.sessionLock.noteSessionEnd(Refusals.tokenKey("T"), SessionEnd.Cause.ENDED); idle()
        assertIs<Screen.Signed>(m.screen.value, "the replaced token's end does not end the change")
        repeat(3) { io.release(); idle() }
        assertEquals("T2", (m.screen.value as Screen.Signed).session.token)
        assertEquals("T2", fake.saved?.token)
    }

    private fun signInAgain(m: AppViewModel, fake: LockFake, token: String) {
        val platform = mapOf(MobileApi.PLATFORM_MARKER to MobileApi.PLATFORM_MARKER_VALUE)
        fake.queue += HttpResponse(401, platform + mapOf("Content-Type" to "application/json"), """{"error":"x","mfaRequired":true,"challenge":"c"}""")
        fake.queue += HttpResponse(
            200, platform,
            """{"token":"$token","expiresAt":"2100-01-01T00:00:00Z","user":{"id":"u1","name":"Person","role":"TEACHER","schoolName":"River School"},"recoveryCodesLeft":5}""",
        )
        m.chooseSignIn()
        m.signIn("someone", "secret"); idle()
        m.submitCode("123456"); idle()
    }

    @Test
    fun anEndToldForAnEarlierLockNeverSendsALaterUnlockAway() {
        // Review H1: B, on its lock, is told T ended; it then signs in again instead, signs in as T2, locks and unlocks:
        // the earlier end is not this lock's, so the unlock reads and shows T2.
        val fake = LockFake(session, sealed = true, open = true)
        val a = vm(fake)
        val b = vm(fake)
        assertTrue(b.locking.lockNow()); idle()
        fake.open = true
        a.locking.unlocked(); idle()
        a.sessionEnded(null, token = "T"); idle()
        assertTrue(b.locking.keyGone()); idle() // "Sign in again instead"
        signInAgain(b, fake, "T2")
        assertEquals("T2", (b.screen.value as Screen.Signed).session.token)
        fake.sealed = true
        assertTrue(b.locking.lockNow()); idle()
        fake.open = true
        b.locking.unlocked(); idle()
        assertEquals("T2", (b.screen.value as? Screen.Signed)?.session?.token, "the unlock reads the session locked now")
    }

    @Test
    fun aWindowThatStartedOnItsLockIsToldTooAndWipesNothingAtItsUnlock() {
        // Review H2 (b): B starts on its lock (no keys of its own but the token key beside the sealed session); A then
        // opens and gets a 401: B's unlock signs in again, unread, with no sign-out wipe.
        val fake = LockFake(session, sealed = true, open = false)
        val b = vm(fake)
        assertEquals(Screen.Locked(Role.TEACHER), b.screen.value)
        fake.open = true
        val a = vm(fake)
        assertIs<Screen.Signed>(a.screen.value)
        a.sessionEnded(null, token = "T"); idle()
        fake.open = true
        b.locking.unlocked(); idle()
        assertEquals(Screen.SignIn(again = true), b.screen.value)
        assertEquals(0, fake.accountFilesWiped, "no sign-out wipe")
    }

    @Test
    fun theKeyGoneAtAWindowThatStartedOnItsLockTellsTheUnlockedWindow() {
        // Review H2 (a).
        val fake = LockFake(session, sealed = true, open = false)
        val b = vm(fake)
        fake.open = true
        val a = vm(fake)
        assertIs<Screen.Signed>(a.screen.value)
        assertTrue(b.locking.keyGone()); idle()
        assertEquals(1, fake.accountFilesWiped)
        assertEquals(Screen.SignIn(again = true), a.screen.value)
    }

    @Test
    fun aSignOutOfAnOlderTokenSendsAWindowOnTheAccountsNewerTokenToWelcome() {
        // Review M1: A shows T (stale), B the account's newer T2: the platform's sign-out ends every session of the account.
        val fake = LockFake(session, sealed = false, open = true)
        val a = vm(fake)
        fake.saved = session.copy(token = "T2")
        val b = vm(fake)
        assertEquals("T2", (b.screen.value as Screen.Signed).session.token)
        a.signOut(session); idle()
        assertEquals(Screen.Welcome, b.screen.value)
    }

    @Test
    fun aRefusalOfAnOlderTokenSendsAWindowOnTheAccountsNewerTokenToTheRefusal() {
        // Review M1, for a refusal: the account is refused, whatever its token.
        val fake = LockFake(session, sealed = false, open = true)
        val a = vm(fake)
        fake.saved = session.copy(token = "T2")
        val b = vm(fake)
        a.sessionEnded(null, Refusal.STUDENT_WEB_ONLY, token = "T"); idle()
        assertEquals(Screen.Refused(Refusal.STUDENT_WEB_ONLY), b.screen.value)
    }

    @Test
    fun aSignOutEndsTheWindowSavingAPasswordChange() {
        // Review M2: the replaced token's exemption is a 401's only; a sign-out of the account ends the change too.
        val fake = LockFake(session, sealed = false, open = true)
        val io = HeldIo()
        val m = AppViewModel(app, fake, io)
        io.release(); idle()
        fake.queue += HttpResponse(
            200, mapOf(MobileApi.PLATFORM_MARKER to MobileApi.PLATFORM_MARKER_VALUE),
            """{"token":"T2","expiresAt":"2100-01-01T00:00:00Z","user":{"id":"u1","name":"Person","role":"TEACHER","schoolName":"River School"}}""",
        )
        m.account.open(com.starucation.core.auth.AccountFlow.Task.PASSWORD)
        m.account.changePassword("old-secret", "new-secret-long-enough"); idle()
        fake.sessionLock.noteSessionEnd(Refusals.tokenKey("T"), SessionEnd.Cause.SIGNED_OUT); idle()
        assertEquals(Screen.Welcome, m.screen.value)
        repeat(3) { io.release(); idle() }
        assertEquals(Screen.Welcome, m.screen.value, "the new session is never entered")
    }

    @Test
    fun aSignInAgainInsteadInAnotherWindowDuringThisWindowsUnlockReadShowsNothing() {
        // (b): A on its lock taps "Sign in again instead" (or its key is found gone) while B's unlock reads.
        val fake = LockFake(session, sealed = true, open = false)
        val a = vm(fake)
        val io = HeldIo()
        val b = AppViewModel(app, fake, io)
        io.release(); idle()
        assertEquals(Screen.Locked(Role.TEACHER), b.screen.value)
        fake.open = true
        fake.duringRead = { assertTrue(a.locking.keyGone()) }
        val seen = mutableListOf<Screen>()
        val w = kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined).launch { b.screen.collect { seen += it } }
        b.locking.unlocked(); idle()
        repeat(3) { io.release(); idle() }
        w.cancel()
        assertNull(fake.duringRead)
        assertTrue(seen.none { it is Screen.Signed }, "never shown: $seen")
    }

    @Test
    fun aSignInAgainInsteadInAnotherWindowWhileThisWindowStartsShowsNothing() {
        // (c): the same while B is still starting (its read with the key open).
        val fake = LockFake(session, sealed = true, open = false)
        val a = vm(fake)
        fake.open = true
        val io = HeldIo()
        fake.duringRead = { assertTrue(a.locking.keyGone()) }
        val b = AppViewModel(app, fake, io)
        val seen = mutableListOf<Screen>()
        val w = kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined).launch { b.screen.collect { seen += it } }
        repeat(3) { io.release(); idle() }
        w.cancel()
        assertNull(fake.duringRead)
        assertTrue(seen.none { it is Screen.Signed }, "never shown: $seen")
    }

    @Test
    fun aStartThatLandsOnItsLockWithItsSessionEndedMeanwhileSignsInAgainWithNothingWiped() {
        // The re-verifier's low 2: the end is told while this window's start looks at the sealed session.
        val fake = LockFake(session, sealed = true, open = false)
        val io = HeldIo()
        fake.duringLockedRead = { fake.sessionLock.noteSessionEnd(Refusals.tokenKey("T"), SessionEnd.Cause.ENDED) }
        val m = AppViewModel(app, fake, io)
        repeat(3) { io.release(); idle() }
        assertNull(fake.duringLockedRead)
        assertEquals(Screen.SignIn(again = true), m.screen.value)
        assertEquals(0, fake.accountFilesWiped)
    }

    @Test
    fun anUnlockWhoseTokenIsNoLongerLiveShowsNothing() {
        // The liveness check at an unlock: the session read was wiped under it with no word.
        val fake = LockFake(session, sealed = true, open = false)
        val io = HeldIo()
        val m = AppViewModel(app, fake, io)
        io.release(); idle()
        fake.open = true
        fake.duringRead = { fake.dead += "T" }
        m.locking.unlocked(); idle()
        repeat(3) { io.release(); idle() }
        assertNull(fake.duringRead)
        assertEquals(Screen.SignIn(again = true), m.screen.value)
    }

    @Test
    fun theChangingWindowsUnlockRightAfterItsOwnSavesTellIsNotSentAway() {
        // D-156, D-220 with D-230: A's password change saves T2 under its lock; the save tells T's end, and the person
        // unlocks before the save returns. A is exempt: its unlock waits for the save and reads T2.
        val fake = LockFake(session, sealed = true, open = true)
        val io = HeldIo()
        val a = AppViewModel(app, fake, io)
        io.release(); idle()
        fake.queue += HttpResponse(
            200, mapOf(MobileApi.PLATFORM_MARKER to MobileApi.PLATFORM_MARKER_VALUE),
            """{"token":"T2","expiresAt":"2100-01-01T00:00:00Z","user":{"id":"u1","name":"Person","role":"TEACHER","schoolName":"River School"}}""",
        )
        a.account.open(com.starucation.core.auth.AccountFlow.Task.PASSWORD)
        a.account.changePassword("old-secret", "new-secret-long-enough"); idle()
        assertTrue(a.locking.lockNow()); idle()
        fake.duringSave = { fake.open = true; a.locking.unlocked() }
        repeat(4) { io.release(); idle() }
        assertNull(fake.duringSave)
        assertEquals("T2", (a.screen.value as? Screen.Signed)?.session?.token, "${a.screen.value}")
    }

    // ---- the store, over the real graph --------------------------------------------------------------------------

    private val key: Aead by lazy {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }

    private fun graph() = AppGraph(app, SoftKeys()) { name, exposed ->
        SecureStore(app, name, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) }
    }

    private fun real(g: AppGraph, token: String) = SchoolSession(g.host, token, FAR_FUTURE, Me("u1", "Person", Role.TEACHER, "River School", null))

    private fun freshStore() {
        File(app.noBackupFilesDir, "secure").deleteRecursively()
        app.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().clear().commit()
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
    }

    @Test
    fun aLate401ForAnOldTokenLeavesTheNewerSessionSavedSealedAndLive() {
        // A signed in again (or changed the password) since: the newer session T2 is saved, sealed, its key open. The
        // other window's late 401 for T1 clears nothing of it, and T2's later saves still write.
        freshStore()
        val g = graph()
        g.sessionLock.prepareLock()
        g.saveSession(real(g, "token-1"))
        g.saveSession(real(g, "token-2"))
        assertTrue(g.sessionLock.sealsSession(), "sealed (the lock is on for staff)")
        val closes = g.sessionLock.closes
        g.clearSession("token-1")
        assertEquals("token-2", g.savedSession()?.token, "the newer session stays saved")
        assertTrue(g.sessionLock.sealsSession(), "still sealed")
        assertEquals(closes, g.sessionLock.closes, "its key not closed")
        g.saveSession(real(g, "token-2").copy(expiresAtMillis = FAR_FUTURE - 1))
        assertEquals(FAR_FUTURE - 1, g.savedSession()?.expiresAtMillis, "still live: its later saves write")
        g.saveSession(real(g, "token-1"))
        assertEquals("token-2", g.savedSession()?.token, "the ended token's late save writes nothing")
    }

    @Test
    fun a401ForTheSavedSessionsOwnTokenClearsIt() {
        freshStore()
        val g = graph()
        g.sessionLock.prepareLock()
        g.saveSession(real(g, "token-1"))
        g.clearSession("token-1")
        assertNull(g.savedSession())
        assertTrue(!g.sessionLock.sealsSession())
    }

    @Test
    fun aPasswordChangesSaveSendsTheOldTokensWindowAwayAndItsLate401LeavesTheNewSession() {
        // Window B shows T1; window A's password change saves T2, whose save tells T1's end, so B leaves at once; B's late
        // 401 for T1 then clears nothing of T2 (the review's M3: it ends at the tell, not through B's own 401).
        freshStore()
        val g = graph()
        g.sessionLock.prepareLock()
        g.saveSession(real(g, "token-1"))
        val b = vm(g)
        assertEquals("token-1", (b.screen.value as Screen.Signed).session.token)
        g.saveSession(real(g, "token-2")) // A's password change, saved
        b.sessionEnded(null, token = "token-1"); idle()
        assertEquals(Screen.SignIn(again = true), b.screen.value)
        assertEquals("token-2", g.savedSession()?.token, "the valid new session stays")
        assertTrue(g.sessionLock.sealsSession())
    }

    /** The real graph with a hook inside a read's entering of the session, after the session was read (as LockFake's). */
    private class Hooked(val g: AppGraph) : AppServices by g {
        var duringRead: (() -> Unit)? = null
        override fun checkoutMemory(s: SchoolSession): com.starucation.core.fees.CheckoutMemory {
            duringRead?.let { duringRead = null; it() }
            return g.checkoutMemory(s)
        }
    }

    @Test
    fun aStaleUnlocksCloseThenAWipeInAnotherWindowWhileThisWindowStartsShowsNothing() {
        // D-229 re-verifier's low, through the real lock: this window reads the sealed session with the key open, and
        // another window's stale unlock closes the key (D-217) and its "Sign in again instead" wipes, leaving the session
        // unsealed. Only the real close's tell (D-230) tells this apart from a reseal turning the lock off: never shown.
        freshStore()
        val g = graph()
        g.sessionLock.prepareLock()
        g.sessionLock.setLockChoice(true)
        g.saveSession(real(g, "token-1"))
        assertTrue(g.sessionLock.sealsSession(), "sealed, the key open")
        val hooked = Hooked(g)
        hooked.duringRead = { g.sessionLock.closeLock(); g.sessionLock.forgetLockedAccount(com.starucation.core.session.Refusals.tokenKey("token-1")) }
        val io = HeldIo()
        val m = AppViewModel(app, hooked, io)
        val seen = mutableListOf<Screen>()
        val w = kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined).launch { m.screen.collect { seen += it } }
        repeat(3) { io.release(); idle() }
        w.cancel()
        assertNull(hooked.duringRead, "the close and wipe came during the read")
        assertTrue(seen.none { it is Screen.Signed }, "never shown: $seen")
        // Locked by the told close, or sent to sign in again as its token is no longer live (the wipe ended it): both
        // keep it from showing; the told close alone is pinned below.
        assertTrue(m.screen.value is Screen.Locked || m.screen.value == Screen.SignIn(again = true), "${m.screen.value}")
    }

    @Test
    fun aStaleUnlocksCloseThroughTheRealLockLocksAWindowShowingTheSession() {
        // D-230 through the real lock: another window's stale unlock closes the key (D-217) with no wipe; this window
        // shows the sealed session: the real close's tell locks it. Fails without the every-close tell.
        freshStore()
        val g = graph()
        g.sessionLock.prepareLock()
        g.sessionLock.setLockChoice(true)
        g.saveSession(real(g, "token-1"))
        val b = vm(g)
        assertIs<Screen.Signed>(b.screen.value)
        assertTrue(g.sessionLock.sealsSession())
        val before = g.sessionLock.windowLocks.value
        g.sessionLock.closeLock(); idle()
        assertEquals(before + 1, g.sessionLock.windowLocks.value)
        assertIs<Screen.Locked>(b.screen.value, "the window shown with the key closed locks")
        // A second close in a row, after the window unlocked again, locks it again (the early read's item 4).
        assertTrue(g.sessionLock.lock.open(g.sessionLock.lock.unlockCipher()))
        b.locking.unlocked(); idle()
        assertIs<Screen.Signed>(b.screen.value)
        g.sessionLock.closeLock(); idle()
        assertEquals(before + 2, g.sessionLock.windowLocks.value, "every close counts")
        assertIs<Screen.Locked>(b.screen.value, "the second close locks it again")
    }

    @Test
    fun aWipeUnderThisWindowsStartLeavesItsReadUnshownByTheLivenessCheck() {
        // The start's liveness check is under test (the early read, item 1): the lock's own wipe, called directly under
        // this window's read, ends its token (the real wipe now tells too, but this start is still Starting and hears
        // nothing): what it read never shows.
        freshStore()
        val g = graph()
        g.saveSession(real(g, "token-1"))
        val hooked = Hooked(g)
        hooked.duringRead = { g.sessionLock.forgetLockedAccount(com.starucation.core.session.Refusals.tokenKey("token-1")) }
        val io = HeldIo()
        val m = AppViewModel(app, hooked, io)
        val seen = mutableListOf<Screen>()
        val w = kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined).launch { m.screen.collect { seen += it } }
        repeat(3) { io.release(); idle() }
        w.cancel()
        assertNull(hooked.duringRead)
        assertTrue(seen.none { it is Screen.Signed }, "never shown: $seen")
        assertEquals(Screen.SignIn(again = true), m.screen.value)
    }

    @Test
    fun aFreshSignInInAnotherWindowSendsTheWindowOnTheOldSessionToSignInAgain() {
        // (g): window A signs in (another person, or the same one again) and its session is saved over the one window B
        // shows: B leaves it. Through the real graph's save.
        freshStore()
        val g = graph()
        g.saveSession(real(g, "token-1"))
        val b = vm(g)
        assertIs<Screen.Signed>(b.screen.value)
        g.saveSession(SchoolSession(g.host, "token-9", FAR_FUTURE, Me("u9", "Other", Role.GUARDIAN, "River School", null)))
        idle()
        assertEquals(Screen.SignIn(again = true), b.screen.value)
        assertEquals("token-9", g.savedSession()?.token, "the new session is not touched")
    }

    @Test
    fun aPasswordChangeSavedInAnotherWindowSendsAWindowOnItsLockToSignInAgainWithNothingWiped() {
        // The re-verifier's medium: B is on its lock with T; A's password change saves T2 over it; A's 401 for T2 later
        // would match nothing of B's T. The save itself tells T's end: B's unlock signs in again, unread, no sign-out wipe.
        val fake = LockFake(session, sealed = true, open = true)
        val a = vm(fake)
        val b = vm(fake)
        assertTrue(b.locking.lockNow()); idle()
        fake.sessionLock.noteSessionEnd(Refusals.tokenKey("T"), SessionEnd.Cause.ENDED) // what the real save tells
        fake.saved = session.copy(token = "T2")
        fake.open = true
        b.locking.unlocked(); idle()
        assertEquals(Screen.SignIn(again = true), b.screen.value)
        assertEquals(0, fake.accountFilesWiped)
        assertIs<Screen.Locked>(a.screen.value)
    }

    private fun store(name: String) = SecureStore(app, name) { SecureStore.OpenedKeyset(key, usingKeystore = true) }

    @Test
    fun aReadWhoseTokenWasEndedClaimsNothingOfTheAccount() {
        // D-229 RV-1: a read lands after its session's token was ended (here a 401 for it that found another key beside
        // the session, so the session stays on disk): the lock choice, the offline copy and the checkouts are not claimed.
        freshStore()
        val g = graph()
        g.saveSession(real(g, "token-1"))
        store("session").write("session-key", "another")
        g.clearSession("token-1")
        assertTrue(!g.sessionLock.sessionLive("token-1"), "ended")
        val ui = app.getSharedPreferences("ui", Context.MODE_PRIVATE)
        ui.edit().clear().commit()
        val read = g.savedSession()
        assertEquals("token-1", read?.token, "still on disk")
        assertNull(ui.getString("appLock.owner", null), "the lock choice is not claimed")
        g.offlineStore(read!!).write("today", "made-up")
        assertNull(store("offline").read("owner"), "the offline copy is not claimed")
        assertNull(store("offline").read("copy:today"))
        g.checkoutMemory(read).save("made-up")
        assertNull(store("checkout").read("owner"), "the checkouts are not claimed")

        // A store opened while its token was live writes nothing once the token ends (its every call checks).
        val live = real(g, "token-2")
        g.saveSession(live)
        val copy = g.offlineStore(live)
        copy.write("today", "made-up")
        assertEquals("made-up", copy.read("today"), "written while live")
        store("session").write("session-key", "another")
        g.clearSession("token-2")
        copy.write("late", "made-up")
        assertNull(store("offline").read("copy:late"), "nothing written once the token ended")
    }

    @Test
    fun aReadWhoseTokenWasNeverCountedClaimsNothingAfterAWipe() {
        // The RV-1 re-verifier's medium: a read decrypted the session before any count of its token (a window that
        // started on its lock), then another window's lock wiped (its key gone, "Sign in again instead"): the wipe ended
        // only the tokens it counted, but the session is gone from disk, so nothing is claimed for it.
        freshStore()
        graph().saveSession(real(graph(), "token-1"))
        val g = graph() // the next process: nothing counted yet
        val read = real(g, "token-1") // what the read decrypted
        g.sessionLock.forgetLockedAccount(com.starucation.core.session.Refusals.tokenKey("token-1"))
        g.offlineStore(read).write("today", "made-up")
        assertNull(store("offline").read("owner"), "the offline copy is not claimed")
        g.checkoutMemory(read).save("made-up")
        assertNull(store("checkout").read("owner"), "the checkouts are not claimed")
    }

    private companion object {
        const val FAR_FUTURE = 4_102_444_800_000L
    }
}
