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
import com.starucation.app.ui.Screen
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.session.AccountScope
import com.starucation.core.session.SchoolSession
import kotlinx.coroutines.Dispatchers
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
 * D-219: a refusal for good marks its account's one-way key on disk before its wipe is queued, and the wipe removes
 * the mark. A process that ends before the wipe runs leaves the mark; the next read of the session settles it: the
 * refused account's session (or none left) is wiped whole, another account's stays with only the refused account's
 * last child gone. Through the real [AppGraph] (software keys, as Robolectric has no Keystore); a new graph over the
 * same files is the next process.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class RefusedMarkTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val key: Aead = run {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }
    private val ui get() = app.getSharedPreferences("ui", Context.MODE_PRIVATE)

    @Before
    fun clean() { app.dataDir.listFiles()?.forEach { it.deleteRecursively() } }

    private fun graph() = AppGraph(app, SoftKeys()) { store, exposed ->
        SecureStore(app, store, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) }
    }

    private fun session(g: AppGraph, id: String, token: String) =
        SchoolSession(g.host, token, FAR_FUTURE, Me(id, "Person", Role.GUARDIAN, "River School", null))

    private fun accountOf(s: SchoolSession) = AccountKeys.account(AccountScope.person(s))

    private fun secure(): List<String> = File(app.noBackupFilesDir, "secure").list().orEmpty().sorted()

    /** The next process: a new graph over the same files, and its start. */
    private fun nextStart(): Pair<AppGraph, AppViewModel> {
        val g = graph()
        val m = AppViewModel(app, g, Dispatchers.Unconfined)
        shadowOf(Looper.getMainLooper()).idle()
        return g to m
    }

    @Test
    fun aProcessEndBeforeTheWipeStillWipesTheRefusedAccountAtTheNextStart() {
        val g = graph()
        val r = session(g, "person-r", "token-r")
        g.saveSession(r)
        g.offlineStore(r).write("inbox", "made-up")
        g.checkoutMemory(r).save("made-up")
        ui.edit().putString(accountOf(r) + ".child", "hash").commit()
        g.accountRefusals.mark(accountOf(r)) // the refusal came; the process ended before its wipe
        assertEquals(accountOf(r), g.accountRefusals.marked())

        val (next, m) = nextStart()
        assertEquals(Screen.SignIn(again = true), m.screen.value, "nothing of the refused account shows")
        assertNull(next.savedSession())
        assertTrue(secure().none { it.startsWith("session-") || it.startsWith("offline-") || it.startsWith("checkout-") }, "wiped: ${secure()}")
        assertNull(ui.getString(accountOf(r) + ".child", null), "its last child goes")
        assertNull(next.accountRefusals.marked(), "the mark goes with its wipe")
    }

    @Test
    fun anotherAccountsSessionStaysAndOnlyTheRefusedAccountsLastChildGoes() {
        // The wipe's turn found another account in (a sign-in's save ran first) and the process ended before it ran.
        val g = graph()
        val r = session(g, "person-r", "token-r")
        val s = session(g, "person-s", "token-s")
        g.saveSession(s)
        ui.edit().putString(accountOf(r) + ".child", "hash").putString(accountOf(s) + ".child", "hash").commit()
        g.accountRefusals.mark(accountOf(r))

        val (next, m) = nextStart()
        assertIs<Screen.Signed>(m.screen.value, "the other account's session opens")
        assertEquals("token-s", next.savedSession()?.token)
        assertNull(ui.getString(accountOf(r) + ".child", null), "the refused account's last child goes")
        assertEquals("hash", ui.getString(accountOf(s) + ".child", null), "the other account's stays")
        assertNull(next.accountRefusals.marked())
    }

    @Test
    fun withNoSessionLeftWhatTheRefusedAccountLeftIsWiped() {
        // A 401 cleared the session only (the account path's ended token, D-156): its offline copy and checkouts stayed.
        val g = graph()
        val r = session(g, "person-r", "token-r")
        g.saveSession(r)
        g.offlineStore(r).write("inbox", "made-up")
        g.checkoutMemory(r).save("made-up")
        g.accountRefusals.mark(accountOf(r))
        g.clearSession()
        assertTrue(secure().any { it.startsWith("offline-") }, "the offline copy stayed after the 401")

        val (next, m) = nextStart()
        assertEquals(Screen.Welcome, m.screen.value)
        assertTrue(secure().none { it.startsWith("offline-") || it.startsWith("checkout-") }, "wiped: ${secure()}")
        assertNull(next.accountRefusals.marked())
    }

    @Test
    fun aMarkFromBeforeTheSessionLearntItsSchoolStillWipesIt() {
        // Review round 1 (high): the shown session keeps the id-only key until the next start, while GET /me saved it
        // with its school (D-199); the mark holds the earlier key, the next start reads the scoped one.
        val g = graph()
        val earlier = session(g, "person-r", "token-r")
        val scoped = earlier.copy(me = earlier.me.copy(schoolId = "school-1"))
        g.saveSession(scoped)
        g.offlineStore(scoped).write("inbox", "made-up")
        g.accountRefusals.mark(accountOf(earlier))
        assertTrue(accountOf(earlier) != accountOf(scoped), "two keys for one account")

        val (next, m) = nextStart()
        assertEquals(Screen.SignIn(again = true), m.screen.value, "the refused account never opens")
        assertNull(next.savedSession())
        assertTrue(secure().none { it.startsWith("offline-") }, "wiped: ${secure()}")
        assertNull(next.accountRefusals.marked())
    }

    /** IO work held until [release]: what is never released never ran, as when the process ends. */
    private class HeldIo : kotlinx.coroutines.CoroutineDispatcher() {
        val held = mutableListOf<Runnable>()
        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) { held += block }
        fun release() { while (held.isNotEmpty()) held.removeAt(0).run() }
    }

    @Test
    fun aMarkTakenFromAScopedShownSessionStillMatchesItsReplacementWithoutASchool() {
        // Review round 2 (low 4): the shown session has its school; a password change's new session is saved without
        // one (an answer that leaves it out), and the process ends before the refusal's wipe. The mark holds both keys.
        val g = graph()
        val earlier = session(g, "person-r", "token-r")
        val scoped = earlier.copy(me = earlier.me.copy(schoolId = "school-1"))
        g.saveSession(scoped)
        val io = HeldIo()
        val shown = AppViewModel(app, g, io)
        repeat(3) { io.release(); shadowOf(Looper.getMainLooper()).idle() } // the start's open
        assertIs<Screen.Signed>(shown.screen.value)
        shown.sessionEnded(null, com.starucation.core.api.Refusal.STUDENT_WEB_ONLY, token = "token-r")
        shadowOf(Looper.getMainLooper()).idle() // the wipe waits on the IO threads, never released: the process ends
        assertEquals(listOf(accountOf(scoped), accountOf(earlier)), g.accountRefusals.markedKeys().toList(), "the primary key first")
        g.saveSession(earlier.copy(token = "token-r2")) // the password change's new session, saved without its school

        val (next, m) = nextStart()
        assertEquals(Screen.SignIn(again = true), m.screen.value, "the refused account's replacement never opens")
        assertNull(next.savedSession())
        assertNull(next.accountRefusals.marked())
    }

    @Test
    fun aScopedMarkNeverTakesAnotherSchoolsAccountWithTheSameId() {
        // Review round 3 (low 1): the mark holds a scoped account's two keys; another school's account with the same id
        // shares only the id-only key, which never matches another id-only key: it opens. (A mark of the id-only key
        // alone cannot tell that account from the same one with its school learnt, so it wipes it: safe, recorded.)
        val g = graph()
        val a = session(g, "1234", "token-a").let { it.copy(me = it.me.copy(schoolId = "school-1")) }
        val b = session(g, "1234", "token-b").let { it.copy(me = it.me.copy(schoolId = "school-2")) }
        g.saveSession(b)
        g.accountRefusals.mark(accountOf(a), AccountKeys.account(AccountScope.earlierPerson(a)))

        val (next, m) = nextStart()
        assertIs<Screen.Signed>(m.screen.value, "the other school's account opens")
        assertEquals("token-b", next.savedSession()?.token)
        assertNull(next.accountRefusals.marked())
    }

    @Test
    fun aWipeOfEveryAccountAlsoTakesTheMarkedAccountsLastChild() {
        // Review round 1 (low): a sign-out while a refusal's wipe waits settles the mark; the refused account's last
        // child goes with it, as its own wipe would have taken it.
        val g = graph()
        val r = session(g, "person-r", "token-r")
        ui.edit().putString(accountOf(r) + ".child", "hash").commit()
        g.accountRefusals.mark(accountOf(r))
        g.signOut(session(g, "person-s", "token-s"))
        assertNull(ui.getString(accountOf(r) + ".child", null))
        assertNull(g.accountRefusals.marked())
    }

    @Test
    fun theMarkGoesOnlyWithAWipeThatCoversItsAccount() {
        val g = graph()
        g.accountRefusals.mark("a")
        g.accountRefusals.forgetChild("b")
        assertEquals("a", g.accountRefusals.marked(), "another account's last child is not this mark's wipe")
        g.accountRefusals.forgetChild("a")
        assertNull(g.accountRefusals.marked(), "the wipe's check in turn found another account in: settled")
        g.accountRefusals.mark("a")
        g.accountRefusals.drop("a")
        assertNull(g.accountRefusals.marked(), "the refused account's wipe")
        g.accountRefusals.mark("a")
        g.sessionLock.forgetLockedAccount()
        assertNull(g.accountRefusals.marked(), "\"Sign in again instead\": every account's data goes")
        g.accountRefusals.mark("a")
        g.signOut(session(g, "person-s", "token-s"))
        assertNull(g.accountRefusals.marked(), "a sign-out wipes every account's data too")
    }

    private companion object {
        const val FAR_FUTURE = 4_102_444_800_000L
    }
}
