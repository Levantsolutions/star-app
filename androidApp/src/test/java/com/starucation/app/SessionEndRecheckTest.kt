package com.starucation.app

import android.app.Application
import android.content.Context
import android.os.Looper
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import com.starucation.app.platform.SecureStore
import com.starucation.app.platform.SoftKeys
import com.starucation.app.ui.AppViewModel
import com.starucation.app.ui.Refusals
import com.starucation.app.ui.Screen
import com.starucation.core.api.MobileApi
import com.starucation.core.host.ApiHost
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.net.HttpResponse
import com.starucation.core.session.SchoolSession
import kotlinx.coroutines.Dispatchers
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
    }
}
