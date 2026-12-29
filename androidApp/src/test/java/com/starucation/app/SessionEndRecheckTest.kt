package com.starucation.app

import com.starucation.core.session.AppServices
import com.starucation.core.session.SessionEnd
import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.lifecycle.viewModelScope
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import com.starucation.app.platform.SecureStore
import com.starucation.app.platform.SoftKeys
import com.starucation.app.ui.AppViewModel
import com.starucation.core.session.Refusals
import com.starucation.core.state.Screen
import com.starucation.core.api.MobileApi
import com.starucation.core.api.Refusal
import com.starucation.core.host.ApiHost
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.net.HttpResponse
import com.starucation.core.session.AccountScope
import com.starucation.core.session.SchoolSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D-230, the liaison's re-check of the review round (HIGH 1 and 2, M2, M3, L1): a key-less lock learns its key and never
 * wipes a newer session, an unlock shows only its lock's own session, a read across a whole-store wipe is not live, an
 * account's end clears the shown token's own save, and every whole-store wipe tells. The fake `LockFake` for windows,
 * the real [AppGraph] (software keys) for the store.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SessionEndRecheckTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val session = SchoolSession(ApiHost.production, "T", 4_102_444_800_000L, Me("u1", "Person", Role.GUARDIAN, "River School", null))
    private val platform = mapOf(MobileApi.PLATFORM_MARKER to MobileApi.PLATFORM_MARKER_VALUE)

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun vm(fake: AppServices) = AppViewModel(app, fake, Dispatchers.Unconfined).also { idle() }

    @Before fun fresh() {
        File(app.noBackupFilesDir, "secure").deleteRecursively()
        app.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After fun clean() = com.starucation.app.ui.screens.ConcernDraft.clear()

    private fun signInAgain(m: AppViewModel, fake: LockFake, token: String, person: String) {
        fake.queue += HttpResponse(401, platform + mapOf("Content-Type" to "application/json"), """{"error":"x","mfaRequired":true,"challenge":"c"}""")
        fake.queue += HttpResponse(
            200, platform,
            """{"token":"$token","expiresAt":"2100-01-01T00:00:00Z","user":{"id":"$person","name":"Person","role":"GUARDIAN","schoolName":"River School"},"recoveryCodesLeft":5}""",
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

    private val account = AccountKeys.account(AccountScope.person(session))

    private val key: Aead by lazy {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }

    private fun graph() = AppGraph(app, SoftKeys()) { name, exposed ->
        SecureStore(app, name, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) }
    }

    private fun real(g: AppGraph, token: String) = SchoolSession(g.host, token, 4_102_444_800_000L, session.me)

    @Test
    fun aKeyLessLockLearnsItsKeyAndItsTapNeverWipesAnotherPersonsSession() {
        // HIGH 1, the key-less order: A starts on the lock of a session saved before #205; B unlocks (its read keys the
        // session, and the key is learnt), gets a 401 and another person signs in there (T2). A's "Sign in again
        // instead": T2 stays saved and shown, nothing is wiped, and A signs in again, unread.
        val fake = LockFake(session, sealed = true, open = false)
        fake.noKey = true
        val a = vm(fake)
        assertIs<Screen.Locked>(a.screen.value)
        fake.open = true
        val b = vm(fake)
        assertIs<Screen.Signed>(b.screen.value)
        b.sessionEnded(null, token = "T"); idle()
        signInAgain(b, fake, "T2", "u2")
        assertEquals("T2", (b.screen.value as Screen.Signed).session.token)
        val reads = fake.reads
        assertTrue(a.locking.keyGone()); idle()
        assertEquals(Screen.SignIn(again = true), a.screen.value)
        assertEquals("T2", fake.saved?.token, "T2 stays saved")
        assertEquals(0, fake.accountFilesWiped, "nothing wiped")
        assertEquals("T2", (b.screen.value as? Screen.Signed)?.session?.token, "B keeps T2")
        assertEquals(reads, fake.reads, "A read nothing: it knew its session ended (i)")
    }

    @Test
    fun aKeyLessLocksUnlockNeverShowsAnotherWindowsNewerSession() {
        // HIGH 1 (iv): A on the lock of T; T is replaced by T2 with no word reaching A; A's unlock reads T2, which is not
        // its lock's session: A signs in again and T2 is not shown in A.
        val fake = LockFake(session, sealed = true, open = false)
        val a = vm(fake)
        assertIs<Screen.Locked>(a.screen.value)
        fake.saved = session.copy(token = "T2")
        fake.open = true
        a.locking.unlocked(); idle()
        assertEquals(Screen.SignIn(again = true), a.screen.value)
    }

    @Test
    fun theRealLocksWipeWithNoKeyLeavesAKeyedStore() {
        // HIGH 1 (ii) through the real store: a key-less lock (no key of its own, none learnt) meets a keyed store: the
        // store is newer, so it is left; a keyed lock's own key wipes it.
        val g = graph()
        g.saveSession(real(g, "token-1"))
        g.sessionLock.forgetLockedAccount(null)
        assertEquals("token-1", g.savedSession()?.token, "left")
        g.sessionLock.forgetLockedAccount(Refusals.tokenKey("token-1"))
        assertNull(g.savedSession(), "its own key wipes it")
    }

    @Test
    fun theRealStoreLearnsAKeyLessSessionsKeyAtItsRead() {
        // HIGH 1 (i) through the real store: a session saved before its key was kept beside it; the next process's read
        // learns the key (and keeps it beside the session), so the lock's "Sign in again instead" with no key of its own
        // wipes its own session.
        graph().let { it.saveSession(real(it, "token-1")) }
        SecureStore(app, "session", null) { SecureStore.OpenedKeyset(key, usingKeystore = true) }.delete(AppLockStores.SESSION_KEY)
        val g = graph()
        assertNull(g.sessionLock.learntKey)
        assertEquals("token-1", g.savedSession()?.token)
        assertEquals(Refusals.tokenKey("token-1"), g.sessionLock.learntKey, "learnt")
        // And kept beside the session (D-249): the next process knows it without a read.
        assertEquals(
            Refusals.tokenKey("token-1"),
            SecureStore(app, "session", null) { SecureStore.OpenedKeyset(key, usingKeystore = true) }.read(AppLockStores.SESSION_KEY),
            "written beside it",
        )
        g.sessionLock.forgetLockedAccount(null)
        assertNull(g.savedSession(), "its own session, wiped")
    }

    @Test
    fun aReadAcrossAWholeStoreWipeIsNotLive() {
        // HIGH 2: the next process reads the session; a whole-store wipe lands between the read's open and its count:
        // the token read is not live. Control: a session saved after the wipe is.
        graph().let { it.saveSession(real(it, "token-1")) }
        val g = graph()
        g.afterOpenForTest = { g.afterOpenForTest = null; g.dropRefusedSession(null) }
        val read = g.savedSession()
        assertEquals("token-1", read?.token, "opened before the wipe")
        assertFalse(g.sessionLock.sessionLive("token-1"), "not live")
        g.saveSession(real(g, "token-2"))
        assertTrue(g.sessionLock.sessionLive("token-2"), "a save after the wipe is")
    }

    @Test
    fun aWindowStartingAcrossAWholeStoreWipeSignsInAgain() {
        // HIGH 2 through a window.
        graph().let { it.saveSession(real(it, "token-1")) }
        val g = graph()
        g.afterOpenForTest = { g.afterOpenForTest = null; g.dropRefusedSession(null) }
        val m = vm(g)
        assertEquals(Screen.SignIn(again = true), m.screen.value)
    }

    @Test
    fun everyWholeStoreWipeTellsTheStoreWideEnd() {
        // M3: each store's wipe tells a new WIPED with its cause; and a window on a token it ended leaves.
        val g = graph()
        val ends = g.sessionLock.sessionEnds
        fun wipedSince(seq: Int) = ends.value.last().takeIf { it.tokenKey == SessionEnd.WIPED && it.seq > seq }
        g.saveSession(real(g, "token-1"))
        val b = vm(g)
        assertIs<Screen.Signed>(b.screen.value)
        var seq = ends.value.lastOrNull()?.seq ?: 0
        g.sessionLock.forgetLockedAccount(Refusals.tokenKey("token-1")); idle()
        assertEquals(SessionEnd.Cause.ENDED, wipedSince(seq)?.cause, "forgetLockedAccount")
        // One store-wide end, its nested forgetLockedSession's: a second took one of the few kept slots (D-249).
        assertEquals(1, ends.value.count { it.tokenKey == SessionEnd.WIPED && it.seq > seq }, "forgetLockedAccount tells once")
        assertFalse(b.screen.value is Screen.Signed, "the window on the wiped token leaves")
        g.saveSession(real(g, "token-2"))
        seq = ends.value.last().seq
        g.sessionLock.forgetLockedSession(Refusals.tokenKey("token-2"))
        assertEquals(SessionEnd.Cause.ENDED, wipedSince(seq)?.cause, "forgetLockedSession")
        g.saveSession(real(g, "token-3"))
        seq = ends.value.last().seq
        g.dropRefusedSession("u1")
        val last = wipedSince(seq)
        assertEquals(SessionEnd.Cause.REFUSED, last?.cause, "dropRefusedSession")
        assertEquals(AccountKeys.account("u1"), last?.account)
    }

    @Test
    fun twoKeyLessLocksBothUnlockToTheirSession() {
        // HIGH 1 (i), the learnt key's other side: a session saved before #205, two windows on its lock; the first
        // unlock's read learns its key, and both windows show the session (neither takes it for another one).
        val fake = LockFake(session, sealed = true, open = false)
        fake.noKey = true
        val a = vm(fake)
        val b = vm(fake)
        assertIs<Screen.Locked>(a.screen.value)
        fake.open = true
        b.locking.unlocked(); idle()
        assertIs<Screen.Signed>(b.screen.value)
        a.locking.unlocked(); idle()
        assertEquals("T", (a.screen.value as? Screen.Signed)?.session?.token)
    }

    @Test
    fun anAccountsEndUnderAnotherTokenClearsTheShownTokensOwnSave() {
        // M2: B shows T2; a sign-out of the account under T is told: B leaves, and T2's save goes (by its own key).
        val fake = LockFake(session.copy(token = "T2"), sealed = false, open = true)
        val b = vm(fake)
        fake.sessionLock.noteSessionEnd(Refusals.tokenKey("T"), SessionEnd.Cause.SIGNED_OUT, account = AccountKeys.account("u1")); idle()
        assertEquals(Screen.Welcome, b.screen.value)
        assertTrue("T2" in fake.clearedFor, "T2's own save cleared")
    }

    @Test
    fun theLockedSessionIsReadUnderTheAccountLockAndASaveDeletesTheSessionFirst() {
        // HIGH 1 (iii) and L1, by source order (the store has no seam between its reads and a save's writes).
        val dir = listOf("src/main/java/com/starucation/app", "androidApp/src/main/java/com/starucation/app").map(::File).first { it.exists() }
        val stores = File(dir, "AppLockStores.kt").readText()
        assertTrue("override fun lockedSession(): LockedSession? = accountLock.withLock {" in stores, "(iii)")
        val save = File(dir, "AppGraph.kt").readText().let { it.substring(it.indexOf("override fun saveSession(")) }
        val order = listOf(
            "sessionStore.delete(SESSIONS)",
            "sessionStore.delete(AppLockStores.SESSION_KEY)",
            "sessionLock.noteSessionEnd(earlierKey, SessionEnd.Cause.ENDED)",
            "sessionStore.write(AppLockStores.SESSION_KEY, key)",
            "sessionStore.write(SESSIONS, stored)",
        ).map { save.indexOf(it) }
        assertTrue(order.all { it >= 0 } && order == order.sorted(), "the save's order (L1): $order")
        // SAFETY-L1 (L8): the activity's collector drops the UI of a window that left its session while stopped.
        val activity = File(dir, "MainActivity.kt").readText().lines().map { it.trim() }
        assertTrue("val left = was is Screen.Signed && it !is Screen.Signed" in activity, "SAFETY-L1, what left is")
        assertTrue("if ((it is Screen.Locked || left) && !started && !uiDropped) dropUi()" in activity, "SAFETY-L1, the drop")
    }
    @Test
    fun theSendersTellTheirTokensEnd() {
        // M5: a sign-out tells its token's end with the account, and the key gone at the lock tells its token's end.
        val fake = LockFake(session, sealed = false, open = true)
        val b = vm(fake)
        b.signOut(session); idle()
        val out = fake.sessionLock.sessionEnds.value.single { it.tokenKey == Refusals.tokenKey("T") }
        assertEquals(SessionEnd.Cause.SIGNED_OUT, out.cause)
        assertEquals(account, out.account)
        val f2 = LockFake(session, sealed = true, open = true)
        val (a, _) = lockedAndShown(f2)
        assertTrue(a.locking.keyGone()); idle()
        assertEquals(SessionEnd.Cause.ENDED, f2.sessionLock.sessionEnds.value.single { it.tokenKey == Refusals.tokenKey("T") }.cause)
    }

    @Test
    fun aKeyLessSignOutThenAnotherPersonsSignInThenTheKeyGoneWipesNothingOfThem() {
        // M4, the key-less form of the race test's sign-out order: Y's session stays saved and shown.
        val fake = LockFake(session, sealed = true, open = true)
        val (a, b) = lockedAndShown(fake)
        fake.noKey = true
        b.signOut(session); idle()
        fake.sealed = false
        signInAgain(b, fake, "TY", "u2")
        assertTrue(a.locking.keyGone()); idle()
        assertEquals("TY", fake.saved?.token)
        assertEquals(0, fake.accountFilesWiped)
        assertEquals("TY", (b.screen.value as? Screen.Signed)?.session?.token)
        assertEquals(Screen.Welcome, a.screen.value, "where the sign-out went")
    }

    @Test
    fun aKeyLessWipeToldAtTheLockSendsItsUnlockOnUnreadWithNothingMoreWiped() {
        // M4, the locked half of the store-wide end: two windows on a key-less lock, neither knowing its key; C's "Sign in
        // again instead" wipes the store, and A's unlock goes to sign in again, unread, wiping nothing more.
        val fake = LockFake(session, sealed = true, open = false)
        fake.noKey = true
        val a = vm(fake)
        val c = vm(fake)
        assertIs<Screen.Locked>(a.screen.value)
        assertTrue(c.locking.keyGone()); idle()
        assertEquals(1, fake.accountFilesWiped)
        val reads = fake.reads
        a.locking.unlocked(); idle()
        assertEquals(Screen.SignIn(again = true), a.screen.value)
        assertEquals(reads, fake.reads, "unread")
        assertEquals(1, fake.accountFilesWiped, "nothing more wiped")
    }

    @Test
    fun savingTheSameTokenAgainTellsNothing() {
        // M6 on the real graph: a save of the shown token tells no end, and its window keeps it.
        val g = graph()
        g.saveSession(real(g, "token-1"))
        val b = vm(g)
        assertIs<Screen.Signed>(b.screen.value)
        val before = g.sessionLock.sessionEnds.value
        g.saveSession(real(g, "token-1")); idle()
        assertEquals(before, g.sessionLock.sessionEnds.value)
        assertIs<Screen.Signed>(b.screen.value)
    }

    @Test
    fun aSignOutToldAtTheLockStandsOverALaterWipesEnd() {
        // L4: X signs out while A is on X's lock, then another lock's wipe tells the store-wide end of a 401's kind: A's
        // unlock goes where the sign-out went.
        val fake = LockFake(session, sealed = true, open = true)
        val (a, b) = lockedAndShown(fake)
        b.signOut(session); idle()
        fake.sessionLock.noteSessionEnd(SessionEnd.WIPED, SessionEnd.Cause.ENDED); idle()
        a.locking.unlocked(); idle()
        assertEquals(Screen.Welcome, a.screen.value)
    }

    @Test
    fun aWipeWithNoRefusalThenARefusalOfItsSessionStaysOnSignInAgain() {
        // L5: the wipe named no refusal, so a later refusal of the session it ended moves nothing.
        val fake = LockFake(session, sealed = false, open = true)
        val b = vm(fake)
        fake.sessionLock.forgetLockedSession(Refusals.tokenKey("T")); idle()
        assertEquals(Screen.SignIn(again = true), b.screen.value)
        fake.sessionLock.noteSessionEnd(Refusals.tokenKey("T"), SessionEnd.Cause.REFUSED, Refusal.STUDENT_WEB_ONLY, account); idle()
        assertEquals(Screen.SignIn(again = true), b.screen.value)
    }

    @Test
    fun aRefusalsWipeThenAnotherAccountsRefusalLeavesTheWindowOnSignInAgain() {
        // L11: B showed u2's T2, which a refusal's wipe ended; u1's refusal that follows is not B's.
        val u2 = session.copy(token = "T2", me = Me("u2", "Person", Role.GUARDIAN, "River School", null))
        val fake = LockFake(u2, sealed = false, open = true)
        val b = vm(fake)
        fake.dead += "T2"
        fake.sessionLock.noteSessionEnd(SessionEnd.WIPED, SessionEnd.Cause.REFUSED); idle()
        assertEquals(Screen.SignIn(again = true), b.screen.value)
        fake.sessionLock.noteSessionEnd(Refusals.tokenKey("T"), SessionEnd.Cause.REFUSED, Refusal.STUDENT_WEB_ONLY, account); idle()
        assertEquals(Screen.SignIn(again = true), b.screen.value)
    }

    @Test
    fun aStoreWideEndLeavesALiveTokenShown() {
        // L7: the store-wide end moves only a window whose token it ended.
        val fake = LockFake(session, sealed = false, open = true)
        val b = vm(fake)
        fake.sessionLock.noteSessionEnd(SessionEnd.WIPED, SessionEnd.Cause.ENDED); idle()
        assertEquals("T", (b.screen.value as? Screen.Signed)?.session?.token)
    }

    @Test
    fun aStartOnItsLockReadsAgainAfterAWholeStoreWipeUnderItsRead() {
        // L13: another window's whole-store wipe lands after this start found its lock: it reads again, and finds nothing.
        val fake = LockFake(session, sealed = true, open = false)
        fake.afterLockedRead = { fake.sessionLock.forgetLockedAccount(Refusals.tokenKey("T")) }
        val a = vm(fake)
        assertEquals(1, fake.accountFilesWiped)
        assertFalse(a.screen.value is Screen.Locked, "${a.screen.value}")
    }

    /** B signs in on held IO; [duringSave] runs in its save; C starts once the save is done and B's next IO is held. */
    private fun signInWhileCStarts(
        fake: LockFake,
        whileHeld: (AppViewModel) -> Unit = {},
        duringSave: (AppViewModel) -> Unit,
    ): Triple<AppViewModel, AppViewModel, HeldIo> {
        val io = HeldIo()
        val b = AppViewModel(app, fake, io)
        repeat(3) { io.release(); idle() }
        var saved = false
        fake.duringSave = { duringSave(b); saved = true }
        fake.queue += HttpResponse(401, platform + mapOf("Content-Type" to "application/json"), """{"error":"x","mfaRequired":true,"challenge":"c"}""")
        fake.queue += HttpResponse(
            200, platform,
            """{"token":"T2","expiresAt":"2100-01-01T00:00:00Z","user":{"id":"u1","name":"Person","role":"GUARDIAN","schoolName":"River School"},"recoveryCodesLeft":5}""",
        )
        b.chooseSignIn()
        b.signIn("someone", "secret")
        repeat(3) { io.release(); idle() }
        b.submitCode("123456")
        var rounds = 0
        while (!saved && rounds++ < 20) { io.releaseOne(); idle() }
        assertTrue(saved, "saved")
        val c = vm(fake) // B's clear is held now
        assertEquals("T2", (c.screen.value as? Screen.Signed)?.session?.token, "C shows T2 while B's clear is held")
        whileHeld(b)
        repeat(3) { io.release(); idle() }
        return Triple(b, c, io)
    }

    @Test
    fun aSignInEndedUnderItsSaveTellsAWindowThatStartedOnIt() {
        // M1 (T-M7): the account's sign-out is told during B's save; C starts on the saved T2 while B's clear is held:
        // the clear tells, so C leaves T2; B asks to sign in again.
        val fake = LockFake(null, sealed = false, open = true)
        val (b, c) = signInWhileCStarts(fake) {
            fake.sessionLock.noteSessionEnd(Refusals.tokenKey("T"), SessionEnd.Cause.SIGNED_OUT, account = account)
        }
        assertEquals("T2", fake.clearedFor.lastOrNull())
        assertFalse(c.screen.value is Screen.Signed, "${c.screen.value}")
        assertEquals(Screen.SignIn(again = true), b.screen.value)
    }

    @Test
    fun aSignInLeftUnderItsSaveTellsAWindowThatStartedOnIt() {
        // M1 (T-M6): B leaves its sign-in while the save runs; C starts on the saved T2 while B's clear is held: the
        // clear of the left save tells, so C leaves T2.
        val fake = LockFake(null, sealed = false, open = true)
        val (b, c) = signInWhileCStarts(fake) { it.backToWelcome() }
        assertEquals("T2", fake.clearedFor.lastOrNull())
        assertFalse(c.screen.value is Screen.Signed, "${c.screen.value}")
        assertEquals(Screen.Welcome, b.screen.value)
    }

    @Test
    fun aSignInLeftUnderItsSaveStillClearsAndTellsWhenItsWindowCloses() {
        // D-249: as above, and B's window closes while its clear of the left save is held: the clear and its tell still run
        // (NonCancellable), so C leaves T2 and nothing of it stays saved.
        val fake = LockFake(null, sealed = false, open = true)
        val (_, c) = signInWhileCStarts(fake, whileHeld = { it.viewModelScope.cancel() }) { it.backToWelcome() }
        assertEquals("T2", fake.clearedFor.lastOrNull(), "cleared")
        assertNull(fake.saved, "nothing saved")
        assertFalse(c.screen.value is Screen.Signed, "${c.screen.value}")
    }

    @Test
    fun aSignOutFromAClosedWindowStillWipesAndTells() {
        // L6: the window's scope is gone before the sign-out (ATOMIC, NonCancellable): the wipe and the tells still run.
        val fake = LockFake(session, sealed = false, open = true)
        val a = vm(fake)
        val b = vm(fake)
        a.viewModelScope.cancel()
        a.signOut(session); idle()
        assertNull(fake.saved, "wiped")
        assertEquals(Screen.Welcome, b.screen.value)
    }

    @Test
    fun a401InAClosedWindowStillClearsAndTells() {
        // L6, for clearAfterSaves.
        val fake = LockFake(session, sealed = false, open = true)
        val a = vm(fake)
        val b = vm(fake)
        a.viewModelScope.cancel()
        a.sessionEnded(null, token = "T"); idle()
        assertEquals(listOf("T"), fake.clearedFor)
        assertEquals(Screen.SignIn(again = true), b.screen.value)
    }

    @Test
    fun theKeyGoneInAClosedWindowStillWipesAndTells() {
        // L6, for keyGone's wipe.
        val fake = LockFake(session, sealed = true, open = true)
        val (a, b) = lockedAndShown(fake)
        a.viewModelScope.cancel()
        assertTrue(a.locking.keyGone()); idle()
        assertEquals(1, fake.accountFilesWiped)
        assertFalse(b.screen.value is Screen.Signed, "${b.screen.value}")
    }

    /** HIGH 1's key-less order with [inB] ending T in B (after B's unlock read): A's tap then wipes nothing of T2. */
    private fun keyLessTapAfter(fake: LockFake, a: AppViewModel, b: AppViewModel, inB: () -> Unit) {
        inB(); idle()
        if (b.screen.value !is Screen.Signed) signInAgain(b, fake, "T2", "u2")
        assertEquals("T2", (b.screen.value as? Screen.Signed)?.session?.token)
        assertTrue(a.locking.keyGone()); idle()
        assertEquals(Screen.SignIn(again = true), a.screen.value)
        assertEquals("T2", fake.saved?.token, "T2 stays saved")
        assertEquals("T2", (b.screen.value as? Screen.Signed)?.session?.token, "and shown in B")
    }

    private fun keyLessPair(fake: LockFake): Pair<AppViewModel, AppViewModel> {
        fake.noKey = true
        val a = vm(fake)
        assertIs<Screen.Locked>(a.screen.value)
        fake.open = true
        val b = vm(fake)
        assertIs<Screen.Signed>(b.screen.value)
        return a to b
    }

    @Test
    fun aKeyLessLocksTapAfterAPasswordChangesSaveWipesNothing() {
        // HIGH 1, the password-change variant: the same person's new session T2 is saved over T in B.
        val fake = LockFake(session, sealed = true, open = false)
        val (a, b) = keyLessPair(fake)
        keyLessTapAfter(fake, a, b) { fake.saveSession(session.copy(token = "T2")); b.sessionEnded(null, token = "T") }
        assertEquals(0, fake.accountFilesWiped)
    }

    @Test
    fun aKeyLessLocksTapAfterAnExpiryAtAnotherWindowsReadWipesNothing() {
        // HIGH 1, the expiry variant: B starts on the session after it expired; its read clears T and tells.
        val fake = LockFake(session, sealed = true, open = false)
        fake.noKey = true
        val a = vm(fake)
        assertIs<Screen.Locked>(a.screen.value)
        fake.saved = session.copy(expiresAtMillis = 1L) // expired since A started
        fake.open = true
        val b = vm(fake)
        assertEquals(Screen.SignIn(again = true), b.screen.value)
        keyLessTapAfter(fake, a, b) {}
        assertEquals(0, fake.accountFilesWiped)
    }

    @Test
    fun aKeyLessLocksTapAfterTheKeyGoneInAnotherWindowWipesNothingMore() {
        // HIGH 1, the key-gone variant: B locks, finds its key gone and wipes; then another person signs in in B.
        val fake = LockFake(session, sealed = true, open = false)
        val (a, b) = keyLessPair(fake)
        keyLessTapAfter(fake, a, b) {
            assertTrue(b.locking.lockNow()); idle()
            assertTrue(b.locking.keyGone()); idle()
            fake.sealed = false
        }
        assertEquals(1, fake.accountFilesWiped, "only B's own wipe")
    }

    @Test
    fun theRealForgetFollowsRuleTwoInItsThreeCases() {
        // L3 (rule (ii) on the real store): a key-less store, no key learnt, is wiped; the lock's own key wipes; another
        // token's key leaves the store, and only onlyFor's token ends.
        graph().let { it.saveSession(real(it, "token-1")) }
        SecureStore(app, "session", null) { SecureStore.OpenedKeyset(key, usingKeystore = true) }.delete(AppLockStores.SESSION_KEY)
        graph().sessionLock.forgetLockedAccount(null)
        assertNull(graph().savedSession(), "a key-less store is wiped")
        val g = graph()
        g.saveSession(real(g, "token-2"))
        // No key passed and none learnt (D-249): a keyed store is newer (another window keyed it after the lock's read),
        // so it is left, as at the expired sealed start.
        assertNull(g.sessionLock.learntKey)
        g.sessionLock.forgetLockedSession(null)
        assertEquals("token-2", g.savedSession()?.token, "no key: a keyed store is left")
        g.sessionLock.forgetLockedSession(Refusals.tokenKey("token-0"))
        assertEquals("token-2", g.savedSession()?.token, "another key: left")
        assertFalse(g.sessionLock.sessionLive("token-0"), "onlyFor's token ended")
        assertTrue(g.sessionLock.sessionLive("token-2"))
        g.sessionLock.forgetLockedSession(Refusals.tokenKey("token-2"))
        assertNull(g.savedSession(), "the lock's own key wipes")
    }

    @Test
    fun aToldSignOutAndAToldRefusalResetTheAccountScreens() {
        // L12: a window that leaves for a told sign-out or refusal has its account screens reset (the refusal keys, private,
        // are cleared by the same leave; not observable here).
        for (cause in listOf(SessionEnd.Cause.SIGNED_OUT, SessionEnd.Cause.REFUSED)) {
            val fake = LockFake(session, sealed = false, open = true)
            val b = vm(fake)
            b.account.open(com.starucation.core.auth.AccountFlow.Task.PASSWORD); idle()
            assertTrue(b.account.state.value != null, "open")
            val refusal = Refusal.STUDENT_WEB_ONLY.takeIf { cause == SessionEnd.Cause.REFUSED }
            fake.sessionLock.noteSessionEnd(Refusals.tokenKey("T"), cause, refusal, account); idle()
            assertFalse(b.screen.value is Screen.Signed, "$cause: left")
            assertNull(b.account.state.value, "$cause: account screens reset")
        }
    }
}
