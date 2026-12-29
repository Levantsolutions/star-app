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
import com.starucation.core.state.Screen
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
        assertEquals(accountOf(r), g.accountRefusals.marks().firstOrNull()?.first())

        val (next, m) = nextStart()
        assertEquals(Screen.SignIn(again = true), m.screen.value, "nothing of the refused account shows")
        assertNull(next.savedSession())
        assertTrue(secure().none { it.startsWith("session-") || it.startsWith("offline-") || it.startsWith("checkout-") }, "wiped: ${secure()}")
        assertNull(ui.getString(accountOf(r) + ".child", null), "its last child goes")
        assertNull(next.accountRefusals.marks().firstOrNull()?.first(), "the mark goes with its wipe")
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
        assertNull(next.accountRefusals.marks().firstOrNull()?.first())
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
        g.clearSession("token-r")
        assertTrue(secure().any { it.startsWith("offline-") }, "the offline copy stayed after the 401")

        val (next, m) = nextStart()
        assertEquals(Screen.Welcome, m.screen.value)
        assertTrue(secure().none { it.startsWith("offline-") || it.startsWith("checkout-") }, "wiped: ${secure()}")
        assertNull(next.accountRefusals.marks().firstOrNull()?.first())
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
        assertNull(next.accountRefusals.marks().firstOrNull()?.first())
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
        assertEquals(listOf(accountOf(scoped), accountOf(earlier)), g.accountRefusals.marks().single(), "the primary key first")
        g.saveSession(earlier.copy(token = "token-r2")) // the password change's new session, saved without its school

        val (next, m) = nextStart()
        assertEquals(Screen.SignIn(again = true), m.screen.value, "the refused account's replacement never opens")
        assertNull(next.savedSession())
        assertNull(next.accountRefusals.marks().firstOrNull()?.first())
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
        assertNull(next.accountRefusals.marks().firstOrNull()?.first())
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
        assertNull(g.accountRefusals.marks().firstOrNull()?.first())
    }

    @Test
    fun twoRefusalsBeforeEitherWipeAreBothSettledAtTheNextStart() {
        // D-221 (the liaison's low on D-219): X is refused and marked, then Y, and the process ends before either wipe.
        val g = graph()
        val x = session(g, "person-x", "token-x")
        val y = session(g, "person-y", "token-y")
        g.saveSession(x)
        g.offlineStore(x).write("inbox", "made-up")
        ui.edit().putString(accountOf(x) + ".child", "hash").putString(accountOf(y) + ".child", "hash").commit()
        g.accountRefusals.mark(accountOf(x))
        g.accountRefusals.mark(accountOf(y))
        assertEquals(listOf(listOf(accountOf(x)), listOf(accountOf(y))), g.accountRefusals.marks(), "the second keeps the first")

        val (next, m) = nextStart()
        assertEquals(Screen.SignIn(again = true), m.screen.value, "X's session never opens")
        assertNull(next.savedSession())
        assertTrue(secure().none { it.startsWith("offline-") }, "wiped: ${secure()}")
        assertNull(ui.getString(accountOf(x) + ".child", null))
        assertNull(ui.getString(accountOf(y) + ".child", null), "Y's last child goes too")
        assertEquals(emptyList(), next.accountRefusals.marks())
    }

    @Test
    fun twoRefusalsWithAThirdAccountSavedTakeOnlyTheirLastChildren() {
        val g = graph()
        val x = session(g, "person-x", "token-x")
        val y = session(g, "person-y", "token-y")
        val z = session(g, "person-z", "token-z")
        g.saveSession(z)
        ui.edit().putString(accountOf(x) + ".child", "hash").putString(accountOf(y) + ".child", "hash")
            .putString(accountOf(z) + ".child", "hash").commit()
        g.accountRefusals.mark(accountOf(x))
        g.accountRefusals.mark(accountOf(y))

        val (next, m) = nextStart()
        assertIs<Screen.Signed>(m.screen.value)
        assertEquals("token-z", next.savedSession()?.token)
        assertNull(ui.getString(accountOf(x) + ".child", null))
        assertNull(ui.getString(accountOf(y) + ".child", null))
        assertEquals("hash", ui.getString(accountOf(z) + ".child", null))
        assertEquals(emptyList(), next.accountRefusals.marks())
    }

    @Test
    fun marksPastTheKeptOnesWipeEveryAccountAtTheNextStart() {
        // D-221 review (low 3): a refused account whose mark gave way must not open: the next start wipes whole.
        val g = graph()
        val x = session(g, "person-x", "token-x")
        g.saveSession(x)
        g.accountRefusals.mark(accountOf(x))
        for (n in 1..16) g.accountRefusals.mark(AccountKeys.account("person-$n"))
        assertTrue(g.accountRefusals.marks().none { it.first() == accountOf(x) }, "X's own mark gave way")

        val (next, m) = nextStart()
        assertEquals(Screen.SignIn(again = true), m.screen.value, "X's session never opens")
        assertNull(next.savedSession())
        assertEquals(emptyList(), next.accountRefusals.marks())
    }

    @Test
    fun withAnotherAccountSavedEachRefusedAccountsChildGoesUnderEveryKey() {
        // D-221 review (low 2): a mark of two keys, another account's session saved: both keys' last children go.
        val g = graph()
        val z = session(g, "person-z", "token-z")
        g.saveSession(z)
        ui.edit().putString("displaySize.aaaaaaaaaaaaaaaaaaaaaaaa.child", "h").putString("displaySize.bbbbbbbbbbbbbbbbbbbbbbbb.child", "h").commit()
        g.accountRefusals.mark("displaySize.aaaaaaaaaaaaaaaaaaaaaaaa", "displaySize.bbbbbbbbbbbbbbbbbbbbbbbb")

        val (next, m) = nextStart()
        assertIs<Screen.Signed>(m.screen.value)
        assertEquals(listOf<String>(), ui.all.keys.filter { it.endsWith(".child") })
        assertEquals(emptyList(), next.accountRefusals.marks())
    }

    @Test
    fun eachRefusedAccountHasItsOwnMarkTheNewestSixteenKept() {
        RefusedMark.mark(ui, "a", "a-earlier")
        RefusedMark.mark(ui, "b")
        RefusedMark.mark(ui, "a") // marked again, by its own key alone: one entry, now the newest, its keys kept
        assertEquals(listOf(listOf("b"), listOf("a", "a-earlier")), RefusedMark.marks(ui))
        RefusedMark.settle(ui, "a-earlier")
        assertEquals(2, RefusedMark.marks(ui).size, "only an account's own key settles its mark")
        ui.edit().putString("a.child", "h").putString("a-earlier.child", "h").putString("b.child", "h").commit()
        RefusedMark.settle(ui, "a")
        assertEquals(listOf(listOf("b")), RefusedMark.marks(ui))
        // D-226 review (low 2): the settled entry's every key loses its last child; another entry's keys keep theirs.
        assertEquals(listOf("b.child"), ui.all.keys.filter { it.endsWith(".child") })
        ui.edit().putString("a.child", "h").putString("a-earlier.child", "h").putString("b.child", "h").commit()
        RefusedMark.mark(ui, "a", "a-earlier")
        RefusedMark.settle(ui)
        assertEquals(emptyList(), RefusedMark.marks(ui))
        assertEquals(listOf<String>(), ui.all.keys.filter { it.endsWith(".child") }, "every marked key's last child goes")
        RefusedMark.settle(ui)
        RefusedMark.mark(ui, "a", null, "c", "a") // D-226: every other key in one write, nulls and repeats left out
        assertEquals(listOf(listOf("a", "c")), RefusedMark.marks(ui))
        RefusedMark.settle(ui)
        for (n in 1..17) RefusedMark.mark(ui, "k$n")
        assertEquals(listOf(listOf(RefusedMark.ALL)) + (3..17).map { listOf("k$it") }, RefusedMark.marks(ui),
            "past sixteen the oldest give way to one asking for every account to go")
        RefusedMark.mark(ui, "k18")
        assertEquals(16, RefusedMark.marks(ui).size)
        assertEquals(RefusedMark.ALL, RefusedMark.marks(ui).first().first(), "one such entry")
    }

    /** Preferences that pause one read, after it read, so a write can be tried between a read and its write. */
    private class PausingPrefs(private val real: android.content.SharedPreferences) : android.content.SharedPreferences by real {
        @Volatile var pause: (() -> Unit)? = null
        override fun getString(key: String?, defValue: String?): String? =
            real.getString(key, defValue).also { pause?.let { p -> pause = null; p() } }
    }

    @Test
    fun aMarkWrittenWhileASettleRunsIsNeverRemovedWithIt() {
        // D-219's lock, which the liaison asked to see tested: the settle of A has read the marks and not written yet.
        val prefs = PausingPrefs(ui)
        RefusedMark.mark(prefs, "a")
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        prefs.pause = { entered.countDown(); release.await(5, java.util.concurrent.TimeUnit.SECONDS) }
        val settler = kotlin.concurrent.thread { RefusedMark.settle(prefs, "a") }
        assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
        val marker = kotlin.concurrent.thread { RefusedMark.mark(prefs, "b") }
        marker.join(300)
        assertTrue(marker.isAlive, "B's mark waits for A's settle")
        release.countDown()
        settler.join(5_000); marker.join(5_000)
        assertTrue(!settler.isAlive && !marker.isAlive, "both ended")
        assertEquals(listOf(listOf("b")), RefusedMark.marks(ui), "B's mark stays")
    }

    @Test
    fun theMarkGoesOnlyWithAWipeThatCoversItsAccount() {
        val g = graph()
        g.accountRefusals.mark("a")
        g.accountRefusals.forgetChild("b")
        assertEquals("a", g.accountRefusals.marks().firstOrNull()?.first(), "another account's last child is not this mark's wipe")
        g.accountRefusals.forgetChild("a")
        assertNull(g.accountRefusals.marks().firstOrNull()?.first(), "the wipe's check in turn found another account in: settled")
        g.accountRefusals.mark("a")
        g.accountRefusals.drop("a")
        assertNull(g.accountRefusals.marks().firstOrNull()?.first(), "the refused account's wipe")
        g.accountRefusals.mark("a")
        g.sessionLock.forgetLockedAccount()
        assertNull(g.accountRefusals.marks().firstOrNull()?.first(), "\"Sign in again instead\": every account's data goes")
        g.accountRefusals.mark("a")
        g.signOut(session(g, "person-s", "token-s"))
        assertNull(g.accountRefusals.marks().firstOrNull()?.first(), "a sign-out wipes every account's data too")
    }

    private companion object {
        const val FAR_FUTURE = 4_102_444_800_000L
    }
}
