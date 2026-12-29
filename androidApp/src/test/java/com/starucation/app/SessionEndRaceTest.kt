package com.starucation.app

import com.starucation.core.session.LockedSession
import com.starucation.core.session.SessionEnd
import android.app.Application
import android.os.Looper
import androidx.lifecycle.viewModelScope
import com.starucation.app.ui.AppViewModel
import com.starucation.core.session.Refusals
import com.starucation.core.state.Screen
import com.starucation.core.api.MobileApi
import com.starucation.core.api.Refusal
import com.starucation.core.host.ApiHost
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.net.HttpResponse
import com.starucation.core.session.SchoolSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * D-230, the liaison's full review of #205 (H1 to H3, M1, CC-6): the wipes that end a newer session, a session with no
 * key beside it, a refusal on the account screens, a window closing during a sign-out or a 401's clear, and the end
 * signal's own rules. Two ViewModels on the fake graph `LockFake`; the end signal is the real `ProcessWindowTells`.
 * Three exceptions: `theRealLocksWipeLeavesANewerTokensSession` runs on the real graph, the ends test is a unit test of
 * `ProcessWindowTells`, and `theLockedSessionsTextHoldsNoKey` checks a text. The same-token save's test moved to the real
 * graph (SessionEndRecheckTest, re-check M6).
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SessionEndRaceTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val session = SchoolSession(ApiHost.production, "T", 4_102_444_800_000L, Me("u1", "Person", Role.GUARDIAN, "River School", null))
    private val platform = mapOf(MobileApi.PLATFORM_MARKER to MobileApi.PLATFORM_MARKER_VALUE)

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun vm(fake: LockFake) = AppViewModel(app, fake, Dispatchers.Unconfined).also { idle() }

    @After fun clean() = com.starucation.app.ui.screens.ConcernDraft.clear()

    private fun signInAgain(m: AppViewModel, fake: LockFake, token: String) {
        fake.queue += HttpResponse(401, platform + mapOf("Content-Type" to "application/json"), """{"error":"x","mfaRequired":true,"challenge":"c"}""")
        fake.queue += HttpResponse(
            200, platform,
            """{"token":"$token","expiresAt":"2100-01-01T00:00:00Z","user":{"id":"u1","name":"Person","role":"GUARDIAN","schoolName":"River School"},"recoveryCodesLeft":5}""",
        )
        m.chooseSignIn()
        m.signIn("someone", "secret"); idle()
        m.submitCode("123456"); idle()
    }

    /** A on its lock, B unlocked and showing the session (D-227). */
    private fun lockedAndShown(fake: LockFake): Pair<AppViewModel, AppViewModel> {
        val a = vm(fake)
        val b = vm(fake)
        assertTrue(b.locking.lockNow()); idle()
        fake.open = true
        b.locking.unlocked(); idle()
        assertIs<Screen.Signed>(b.screen.value)
        assertIs<Screen.Locked>(a.screen.value)
        return a to b
    }

    @Test
    fun signInAgainInsteadAfterTheSessionEndedElsewhereWipesNothing() {
        // H1 (a): B's 401 cleared the session; A, on its lock, taps "Sign in again instead": nothing is wiped (the
        // same person's kept checkouts and choice stay, as after any 401), and A signs in again.
        val fake = LockFake(session, sealed = true, open = true)
        val (a, b) = lockedAndShown(fake)
        b.sessionEnded(null, token = "T"); idle()
        assertTrue(a.locking.keyGone()); idle()
        assertEquals(Screen.SignIn(again = true), a.screen.value)
        assertEquals(0, fake.accountFilesWiped, "no sign-out wipe")
    }

    @Test
    fun signInAgainInsteadNeverWipesANewerSessionSavedInAnotherWindow() {
        // H1 (b): the store holds another token's session (saved in B with no word reaching A): A's "Sign in again
        // instead" leaves it, saved, and B keeps showing it.
        val fake = LockFake(session, sealed = true, open = true)
        val (a, _) = lockedAndShown(fake)
        fake.saved = session.copy(token = "T2") // a sign-in in another window, saved; told nothing to A
        val c = vm(fake) // a window showing T2
        assertEquals("T2", (c.screen.value as Screen.Signed).session.token)
        assertTrue(a.locking.keyGone()); idle()
        assertEquals(0, fake.accountFilesWiped, "the newer session is not wiped")
        assertEquals("T2", fake.saved?.token)
        assertEquals("T2", (c.screen.value as? Screen.Signed)?.session?.token, "and its window keeps it")
    }

    @Test
    fun theOrderOfA401ASignInAgainAndSignInAgainInsteadKeepsTheNewSession() {
        // H1, the review's order: 401 in B, sign in again in B, then "Sign in again instead" in A. B's new session T2
        // stays saved and shown, never shown with its store gone.
        val fake = LockFake(session, sealed = true, open = true)
        val (a, b) = lockedAndShown(fake)
        b.sessionEnded(null, token = "T"); idle()
        signInAgain(b, fake, "T2")
        assertEquals("T2", (b.screen.value as Screen.Signed).session.token)
        assertTrue(a.locking.keyGone()); idle()
        assertEquals("T2", fake.saved?.token, "T2 stays saved")
        assertEquals("T2", (b.screen.value as? Screen.Signed)?.session?.token, "and shown")
        // Kept by A's told end (the 401's), not by the store's key check: nothing was forgotten or ended by key (T-N5).
        assertEquals(0, fake.accountFilesWiped)
        assertTrue(fake.deadKeys.isEmpty(), "no token ended by key")
    }

    @Test
    fun aSignOutThenAnotherPersonsSignInThenTheKeyGoneAtTheLockWipesNothingOfThem() {
        // H1 widened (no tap): A on X's lock; in B, X signs out and Y signs in with the lock off; A is brought to the
        // front and finds its key gone: A goes where the sign-out went, and Y's session stays.
        val fake = LockFake(session, sealed = true, open = true)
        val (a, b) = lockedAndShown(fake)
        b.signOut(session); idle()
        assertEquals(Screen.Welcome, b.screen.value)
        fake.sealed = false
        signInAgain(b, fake, "TY")
        assertTrue(a.locking.keyGone()); idle() // the prompt found the key gone
        assertEquals(Screen.Welcome, a.screen.value, "where the sign-out went")
        assertEquals("TY", fake.saved?.token, "Y's session stays")
        assertEquals("TY", (b.screen.value as? Screen.Signed)?.session?.token)
    }

    @Test
    fun aKeyLessLockedStartsWipeTellsTheWindowShowingTheSession() {
        // H2 and H1 (c): A started on the lock of a session saved before #205 (no key beside it: A knows no key of it);
        // B unlocked and shows it. A's "Sign in again instead" wipes the store, and the store-wide end makes B leave.
        val fake = LockFake(session, sealed = true, open = false)
        fake.noKey = true
        val a = vm(fake)
        assertIs<Screen.Locked>(a.screen.value)
        fake.open = true
        val b = vm(fake)
        assertIs<Screen.Signed>(b.screen.value)
        assertTrue(a.locking.keyGone()); idle()
        assertEquals(1, fake.accountFilesWiped)
        assertEquals(Screen.SignIn(again = true), b.screen.value, "the wiped session leaves the other window")
    }

    @Test
    fun aRefusalOnTheAccountScreensSendsTheOtherWindowToTheRefusal() {
        // H3: A's password change is answered 403 student_web_only: the account is wiped, and B goes to the refusal.
        val fake = LockFake(session, sealed = false, open = true)
        val a = vm(fake)
        val b = vm(fake)
        fake.queue += HttpResponse(403, platform + mapOf("Content-Type" to "application/json"), """{"error":"x","code":"student_web_only"}""")
        a.account.open(com.starucation.core.auth.AccountFlow.Task.PASSWORD)
        a.account.changePassword("old-secret", "new-secret-long-enough"); idle()
        assertEquals(Screen.Refused(Refusal.STUDENT_WEB_ONLY), a.screen.value)
        assertEquals(Screen.Refused(Refusal.STUDENT_WEB_ONLY), b.screen.value, "the other window leaves the refused account")
    }

    @Test
    fun aSignOutWhoseWindowClosesStillTellsTheOthers() {
        // M1: the window that signed out is closed while its wipe runs: the wipe and its tells still run.
        val fake = LockFake(session, sealed = false, open = true)
        val io = HeldIo()
        val a = AppViewModel(app, fake, io)
        io.release(); idle()
        val b = vm(fake)
        a.signOut(session); idle()
        a.viewModelScope.cancel() // the window is closed
        repeat(3) { io.release(); idle() }
        assertEquals(Screen.Welcome, b.screen.value)
    }

    @Test
    fun a401WhoseWindowClosesStillClearsAndTellsTheOthers() {
        // M1, for a 401's clear.
        val fake = LockFake(session, sealed = false, open = true)
        val io = HeldIo()
        val a = AppViewModel(app, fake, io)
        io.release(); idle()
        val b = vm(fake)
        a.sessionEnded(null, token = "T"); idle()
        a.viewModelScope.cancel()
        repeat(3) { io.release(); idle() }
        assertEquals(listOf("T"), fake.clearedFor, "cleared")
        assertEquals(Screen.SignIn(again = true), b.screen.value, "and told")
    }

    @Test
    fun theRealLocksWipeLeavesANewerTokensSession() {
        // H1 (b) through the real store: the lock's token is no longer the saved one, so its wipe leaves the session.
        java.io.File(app.noBackupFilesDir, "secure").deleteRecursively()
        app.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        com.google.crypto.tink.aead.AeadConfig.register()
        val key = com.google.crypto.tink.KeysetHandle.generateNew(com.google.crypto.tink.KeyTemplates.get("AES256_GCM"))
            .getPrimitive(com.google.crypto.tink.Aead::class.java)
        val g = AppGraph(app, com.starucation.app.platform.SoftKeys()) { name, exposed ->
            com.starucation.app.platform.SecureStore(app, name, exposed) { com.starucation.app.platform.SecureStore.OpenedKeyset(key, usingKeystore = true) }
        }
        g.saveSession(SchoolSession(g.host, "token-1", 4_102_444_800_000L, session.me))
        g.saveSession(SchoolSession(g.host, "token-2", 4_102_444_800_000L, session.me))
        g.sessionLock.forgetLockedAccount(Refusals.tokenKey("token-1"))
        assertEquals("token-2", g.savedSession()?.token, "the newer session stays")
        assertTrue(!g.sessionLock.sessionLive("token-1"), "only the lock's own token ends")
        g.sessionLock.forgetLockedAccount(Refusals.tokenKey("token-2"))
        assertEquals(null, g.savedSession(), "its own token's session is wiped")
    }

    @Test
    fun anUnlockThatGoesWhereAToldEndWentClosesTheKeyAndTellsIt() {
        // L10: the key its prompt opened leaves memory, and the close counts as a told lock.
        val fake = LockFake(session, sealed = true, open = true)
        val (a, b) = lockedAndShown(fake)
        b.sessionEnded(null, token = "T"); idle()
        val closes = fake.closeCount
        val told = fake.sessionLock.windowLocks.value
        fake.open = true
        a.locking.unlocked(); idle()
        assertEquals(Screen.SignIn(again = true), a.screen.value)
        assertEquals(closes + 1, fake.closeCount, "the key closed")
        assertEquals(told + 1, fake.sessionLock.windowLocks.value, "and the close told")
    }

    // ---- the end signal (ProcessWindowTells) -------------------------------------------------------------------

    @Test
    fun theEndsAreFewByTokenWithSeqsRisingAndALaterEndNeverWeakensASignOut() {
        val tells = ProcessWindowTells()
        (1..10).forEach { tells.noteSessionEnd("k$it", SessionEnd.Cause.ENDED) }
        assertEquals(8, tells.sessionEnds.value.size, "a few only")
        val seqs = tells.sessionEnds.value.map { it.seq }
        assertEquals(seqs.sorted(), seqs)
        assertEquals(seqs.size, seqs.toSet().size, "strictly rising")
        tells.noteSessionEnd("k10", SessionEnd.Cause.SIGNED_OUT, account = "acct")
        assertEquals(1, tells.sessionEnds.value.count { it.tokenKey == "k10" }, "a token's newest end replaces its earlier one")
        tells.noteSessionEnd("k10", SessionEnd.Cause.ENDED) // a late 401 for the same token
        val k10 = tells.sessionEnds.value.single { it.tokenKey == "k10" }
        assertEquals(SessionEnd.Cause.SIGNED_OUT, k10.cause, "the sign-out is kept (CC-6)")
        assertEquals("acct", k10.account)
        assertEquals(seqs.max() + 2, k10.seq, "with the newest seq")
        // A refusal after a sign-out of one token: the refusal is kept (re-check L10).
        tells.noteSessionEnd("k9", SessionEnd.Cause.SIGNED_OUT, account = "acct")
        tells.noteSessionEnd("k9", SessionEnd.Cause.REFUSED, account = "acct")
        assertEquals(SessionEnd.Cause.REFUSED, tells.sessionEnds.value.single { it.tokenKey == "k9" }.cause)
        // Each store-wide end is its own entry, with its own cause and account (re-check L4).
        tells.noteSessionEnd(SessionEnd.WIPED, SessionEnd.Cause.SIGNED_OUT, account = "acct")
        tells.noteSessionEnd(SessionEnd.WIPED, SessionEnd.Cause.ENDED)
        val wiped = tells.sessionEnds.value.filter { it.tokenKey == SessionEnd.WIPED }
        assertEquals(listOf(SessionEnd.Cause.SIGNED_OUT, SessionEnd.Cause.ENDED), wiped.map { it.cause })
        assertEquals(listOf("acct", null), wiped.map { it.account })
    }

    @Test
    fun theLockedSessionsTextHoldsNoKey() {
        assertTrue("abc" !in LockedSession(Role.GUARDIAN, 1L, "abc").toString(), "N1")
    }
}
