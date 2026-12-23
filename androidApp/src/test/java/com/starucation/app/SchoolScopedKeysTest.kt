package com.starucation.app

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import com.starucation.app.platform.SecureStore
import com.starucation.app.platform.SoftKeys
import com.starucation.app.ui.displaySizeKey
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.session.AccountScope
import com.starucation.core.session.SchoolSession
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D-199 (contract MOBILE-USER-ID-SCOPE): what the phone keeps for an account is keyed by (schoolId, id). Two accounts
 * with the same id in different schools, even schools with the same name, never see each other's offline copy, held
 * checkouts, lock choice, display size or last child. An answer without schoolId keeps the earlier key. When the
 * school first comes, what was kept under the earlier key moves (settings) or goes (data). The real graph, with
 * software keys, on a phone with a screen lock.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SchoolScopedKeysTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val key: Aead = run {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }
    private val graph by lazy {
        AppGraph(app, SoftKeys()) { name, exposed -> SecureStore(app, name, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) } }
    }
    private val prefs get() = app.getSharedPreferences("ui", Context.MODE_PRIVATE)

    /**
     * Same id and same school name; only the opaque school differs (or is missing). A guardian by default, whose app
     * lock is off (D-010), so nothing here reads as missing only because it is sealed; the lock tests use staff.
     */
    private fun session(token: String, schoolId: String?, id: String = "person-1", role: Role = Role.GUARDIAN) =
        SchoolSession(graph.host, token, FAR_FUTURE, Me(id, "Person", role, "River School", null, schoolId))

    @Before
    fun setUp() {
        File(app.noBackupFilesDir, "secure").deleteRecursively()
        prefs.edit().clear().commit()
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
    }

    private fun onDisk(store: String, name: String): String? =
        SecureStore(app, store) { SecureStore.OpenedKeyset(key, usingKeystore = true) }.read(name)

    // ---- two schools, one id ---------------------------------------------------------------------------------------

    @Test
    fun theOfflineCopyOfOneSchoolsAccountIsNeverReadByTheOthers() {
        val a = session("token-a", "school-a")
        graph.saveSession(a)
        val storeA = graph.offlineStore(a)
        storeA.write("today", "A's day")
        assertEquals("A's day", storeA.read("today"), "A reads its own copy")
        val b = session("token-b", "school-b")
        graph.saveSession(b)
        val storeB = graph.offlineStore(b)
        assertNull(storeB.read("today"), "B never reads A's copy")
        storeB.write("today", "B's day")
        assertNull(storeA.read("today"), "A's open store, answering late, never reads B's")
        storeA.write("today", "A late")
        assertEquals("B's day", storeB.read("today"), "nor writes over it")
    }

    @Test
    fun theHeldCheckoutsOfOneSchoolsAccountAreNeverReadByTheOthers() {
        val a = session("token-a", "school-a")
        graph.saveSession(a)
        graph.checkoutMemory(a).save("""{"held":"a"}""")
        assertEquals("""{"held":"a"}""", graph.checkoutMemory(a).load(), "A reads its own checkouts")
        val b = session("token-b", "school-b")
        graph.saveSession(b)
        assertNull(graph.checkoutMemory(b).load(), "B never sees A's checkouts")
        assertNull(onDisk("checkout", "held"), "A's checkouts went when B opened them")
    }

    @Test
    fun theLockChoiceOfOneSchoolsAccountIsNotTheOthers() {
        graph.saveSession(session("token-a", "school-a", role = Role.TEACHER))
        graph.sessionLock.setLockChoice(false)
        graph.clearSession() // a 401 keeps the choice for the same account only
        graph.saveSession(session("token-a2", "school-a", role = Role.TEACHER))
        assertFalse(graph.sessionLock.lockOn(Role.TEACHER), "kept for A signing in again")
        graph.clearSession()
        graph.saveSession(session("token-b", "school-b", role = Role.TEACHER))
        assertTrue(graph.sessionLock.lockOn(Role.TEACHER), "B gets the staff default, not A's off")
    }

    @Test
    fun theDisplaySizeAndLastChildKeysDiffer() {
        val a = session("token-a", "school-a")
        val b = session("token-b", "school-b")
        assertNotEquals(displaySizeKey("user:" + AccountScope.person(a)), displaySizeKey("user:" + AccountScope.person(b)))
    }

    @Test
    fun signOutForgetsTheLastChildUnderTheScopedKeyOnly() {
        val a = session("token-a", "school-a")
        val b = session("token-b", "school-b")
        val childA = displaySizeKey("user:" + AccountScope.person(a)) + ".child"
        val childB = displaySizeKey("user:" + AccountScope.person(b)) + ".child"
        prefs.edit().putString(childA, "hash-a").putString(childB, "hash-b").commit()
        graph.saveSession(a)
        graph.dropRefusedSession(AccountScope.person(a)) // the wipe sign-out shares, given what SignOut gives it
        assertFalse(prefs.contains(childA), "A's last child goes with A's sign-out")
        assertEquals("hash-b", prefs.getString(childB, null), "B's is not A's")
    }

    // ---- an answer without the school ------------------------------------------------------------------------------

    @Test
    fun withoutTheSchoolTheEarlierKeysStay() {
        val first = session("token-a", null)
        graph.saveSession(first)
        graph.offlineStore(first).write("today", "kept")
        graph.checkoutMemory(first).save("""{"held":"a"}""")
        prefs.edit().putString(displaySizeKey("user:person-1"), "LARGE").commit()
        graph.clearSession() // a 401: the same person signs in again, still without the school
        val again = session("token-b", null)
        graph.saveSession(again)
        assertEquals("kept", graph.offlineStore(again).read("today"))
        assertEquals("""{"held":"a"}""", graph.checkoutMemory(again).load())
        assertEquals(displaySizeKey("user:person-1"), displaySizeKey("user:" + AccountScope.person(again)))
        assertEquals("LARGE", prefs.getString(displaySizeKey("user:person-1"), null))
    }

    @Test
    fun theSavedSessionKeepsItsSchoolOrItsLackOfOne() {
        graph.saveSession(session("token-a", "school-a"))
        assertEquals("school-a", AppGraph(app, SoftKeys()) { name, exposed ->
            SecureStore(app, name, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) }
        }.savedSession()?.me?.schoolId)
        graph.clearSession()
        graph.saveSession(session("token-b", null))
        val read = AppGraph(app, SoftKeys()) { name, exposed ->
            SecureStore(app, name, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) }
        }.savedSession()
        assertEquals("token-b", read?.token)
        assertNull(read?.me?.schoolId)
    }

    // ---- the school comes: what the earlier key kept moves or goes ---------------------------------------------------

    @Test
    fun whenTheSchoolComesTheEarlierDataGoesAndTheSettingsMove() {
        val earlier = session("token-a", null)
        graph.saveSession(earlier)
        graph.offlineStore(earlier).write("today", "earlier copy")
        graph.checkoutMemory(earlier).save("""{"held":"a"}""")
        assertEquals("earlier copy", graph.offlineStore(earlier).read("today"), "readable before the school comes")
        val sizeEarlier = displaySizeKey("user:person-1")
        prefs.edit().putString(sizeEarlier, "LARGE").putString("$sizeEarlier.child", "hash").commit()
        graph.clearSession() // a 401; the same person signs in again, and now the answer carries the school

        val scoped = session("token-b", "school-a")
        graph.saveSession(scoped)
        val sizeNow = displaySizeKey("user:" + AccountScope.person(scoped))
        assertEquals("LARGE", prefs.getString(sizeNow, null), "the display size moved")
        assertFalse(prefs.contains(sizeEarlier), "and is not left under the earlier key")
        assertFalse(prefs.contains("$sizeEarlier.child"), "the last child under the earlier key went")
        assertFalse(prefs.contains("$sizeNow.child"), "and was not carried")

        assertNull(graph.offlineStore(scoped).read("today"), "the earlier copy is not read under the new key")
        assertNull(onDisk("offline", "copy:today"), "and is gone from the phone")
        assertNull(graph.checkoutMemory(scoped).load())
        assertNull(onDisk("checkout", "held"), "the earlier checkouts are gone too")

        // An answer without the school again (an older server) cannot read the earlier data back: it is gone.
        graph.clearSession()
        val back = session("token-c", null)
        graph.saveSession(back)
        assertNull(graph.offlineStore(back).read("today"))
    }

    @Test
    fun withoutTheSchoolAStaffLockChoiceStaysAndWhenItComesTheChoiceMoves() {
        graph.saveSession(session("token-a", null, role = Role.TEACHER))
        graph.sessionLock.setLockChoice(false)
        graph.clearSession()
        graph.saveSession(session("token-b", null, role = Role.TEACHER))
        assertFalse(graph.sessionLock.lockOn(Role.TEACHER), "the earlier key: kept")
        graph.clearSession()
        graph.saveSession(session("token-c", "school-a", role = Role.TEACHER))
        assertFalse(graph.sessionLock.lockOn(Role.TEACHER), "the school came: the same account's choice moved")
        graph.clearSession()
        graph.saveSession(session("token-d", "school-b", role = Role.TEACHER))
        assertTrue(graph.sessionLock.lockOn(Role.TEACHER), "another school's account with the same id: the default")
    }

    @Test
    fun aScopedSaveNeverOverwritesASizeAlreadyKeptUnderTheNewKey() {
        val scoped = session("token-a", "school-a")
        val sizeNow = displaySizeKey("user:" + AccountScope.person(scoped))
        prefs.edit().putString(displaySizeKey("user:person-1"), "LARGE").putString(sizeNow, "SMALL").commit()
        graph.saveSession(scoped)
        assertEquals("SMALL", prefs.getString(sizeNow, null))
        assertFalse(prefs.contains(displaySizeKey("user:person-1")))
    }

    @Test
    fun anotherSchoolsLockChoiceUnderTheEarlierKeyOfAnotherPersonIsNotMoved() {
        graph.saveSession(session("token-a", null, id = "person-2", role = Role.TEACHER))
        graph.sessionLock.setLockChoice(false)
        graph.clearSession()
        graph.saveSession(session("token-b", "school-a", role = Role.TEACHER))
        assertTrue(graph.sessionLock.lockOn(Role.TEACHER), "person-2's choice is not person-1's")
    }

    private companion object {
        const val FAR_FUTURE = 4_102_444_800_000L
    }
}
