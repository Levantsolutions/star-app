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
 * checkouts, lock choice or last child. An answer without schoolId keeps the earlier key. When the school first comes
 * (at a sign-in, or from GET /me and then at the next start), what was kept under the earlier key moves or goes: the
 * display size moves, a lock choice moves only when it is "on", and the data goes, also from disk. The real graph, with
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
    fun signOutForgetsOnlyItsOwnSchoolsAccountsLastChild() {
        val a = session("token-a", "school-a")
        val b = session("token-b", "school-b")
        val childA = displaySizeKey("user:" + AccountScope.person(a)) + ".child"
        val childB = displaySizeKey("user:" + AccountScope.person(b)) + ".child"
        prefs.edit().putString(childA, "hash-a").putString(childB, "hash-b").commit()
        graph.saveSession(a)
        graph.dropRefusedSession(AccountScope.person(a)) // the wipe sign-out shares, given what SignOut gives it
        assertFalse(prefs.contains(childA), "A's last child goes with A")
        assertEquals("hash-b", prefs.getString(childB, null), "B's, under B's own key, is not A's to take")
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
    fun whenTheSchoolComesTheEarlierDataAndSettingsGo() {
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
        assertFalse(prefs.contains(sizeNow), "the display size is not carried: the earlier key may be another school's")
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
    fun withoutTheSchoolAStaffLockChoiceStaysAndWhenItComesAnOffIsNotCarried() {
        graph.saveSession(session("token-a", null, role = Role.TEACHER))
        graph.sessionLock.setLockChoice(false)
        graph.clearSession()
        graph.saveSession(session("token-b", null, role = Role.TEACHER))
        assertFalse(graph.sessionLock.lockOn(Role.TEACHER), "the earlier key: kept")
        graph.clearSession()
        // The earlier key may have been another school's account with this id and school name: its "off" never passes.
        graph.saveSession(session("token-c", "school-a", role = Role.TEACHER))
        assertTrue(graph.sessionLock.lockOn(Role.TEACHER), "the staff default: on")
    }

    @Test
    fun anotherSchoolsAccountArrivingFirstNeverInheritsTheEarlierOff() {
        graph.saveSession(session("token-a", null, role = Role.TEACHER)) // teacher A, before the server sent the school
        graph.sessionLock.setLockChoice(false)
        graph.clearSession()
        graph.saveSession(session("token-b", "school-b", role = Role.TEACHER)) // teacher B, same id and school name
        assertTrue(graph.sessionLock.lockOn(Role.TEACHER), "B gets the staff default, not A's off")
    }

    @Test
    fun anEarlierOnIsCarriedAsTheStricterChoice() {
        graph.saveSession(session("token-a", null))
        graph.sessionLock.setLockChoice(true) // a guardian who turned the lock on (default off)
        graph.clearSession()
        graph.saveSession(session("token-b", "school-a"))
        assertTrue(graph.sessionLock.lockOn(Role.GUARDIAN), "on stays on")
    }

    @Test
    fun aRunningSessionLearnsItsSchoolAndMovesAtTheNextStart() {
        val earlier = session("token-a", null)
        graph.saveSession(earlier)
        val copy = graph.offlineStore(earlier)
        copy.write("today", "earlier copy")
        graph.checkoutMemory(earlier).save("""{"held":"a"}""")
        val sizeEarlier = displaySizeKey("user:person-1")
        prefs.edit().putString(sizeEarlier, "LARGE").putString("$sizeEarlier.child", "hash").commit()

        graph.schoolLearning.learn(earlier, "school-a") // GET /me named the school
        assertEquals("earlier copy", copy.read("today"), "this run keeps the keys its screens opened with")
        graph.saveSession(earlier) // a later save of the same session (the lock switch) keeps what was learnt

        val next = AppGraph(app, SoftKeys()) { name, exposed -> SecureStore(app, name, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) } }
        val started = next.savedSession()
        assertEquals("school-a", started?.me?.schoolId, "saved with its school")
        val sizeNow = displaySizeKey("user:" + AccountScope.person(started!!))
        assertFalse(prefs.contains(sizeNow), "the earlier display size is not carried")
        assertFalse(prefs.contains(sizeEarlier))
        assertFalse(prefs.contains("$sizeEarlier.child"))
        assertNull(onDisk("offline", "copy:today"), "the earlier copy went at the start, before anything opened it")
        assertNull(onDisk("checkout", "held"), "and the earlier checkouts")
    }

    @Test
    fun aLearntSchoolIsNeverSavedOverANewerSession() {
        val first = session("token-a", null)
        graph.saveSession(first)
        graph.saveSession(session("token-b", null)) // a password change saved its new session meanwhile
        graph.schoolLearning.learn(first, "school-a") // the late answer for the replaced session
        val read = AppGraph(app, SoftKeys()) { name, exposed -> SecureStore(app, name, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) } }
            .savedSession()
        assertEquals("token-b", read?.token)
        assertNull(read?.me?.schoolId)
    }

    @Test
    fun aServerRolledBackToAnswersWithoutTheSchoolGivesTheGuardiansOnBack() {
        graph.saveSession(session("token-a", "school-a"))
        graph.sessionLock.setLockChoice(true) // a guardian who turned the lock on (default off)
        graph.clearSession() // a 401; the server now answers without the school (rolled back)
        graph.saveSession(session("token-b", null))
        assertTrue(graph.sessionLock.lockOn(Role.GUARDIAN), "on comes back with the earlier key (D-209)")
        graph.clearSession() // and forward again: still on
        graph.saveSession(session("token-c", "school-a"))
        assertTrue(graph.sessionLock.lockOn(Role.GUARDIAN))
    }

    @Test
    fun aRollbackNeverCarriesAStaffOffBack() {
        graph.saveSession(session("token-a", "school-a", role = Role.TEACHER))
        graph.sessionLock.setLockChoice(false)
        graph.clearSession()
        graph.saveSession(session("token-b", null, role = Role.TEACHER))
        assertTrue(graph.sessionLock.lockOn(Role.TEACHER), "off is never carried: the staff default, on")
    }

    @Test
    fun aRollbackForAnotherAccountNeverInheritsTheOn() {
        graph.saveSession(session("token-a", "school-a"))
        graph.sessionLock.setLockChoice(true)
        graph.clearSession()
        graph.saveSession(session("token-b", null, id = "person-2")) // someone else, without the school
        assertFalse(graph.sessionLock.lockOn(Role.GUARDIAN), "another account gets its role's default")
    }

    @Test
    fun aChoiceClaimedBeforeTheEarlierKeyWasKeptStillGoesBack() {
        val scoped = session("token-a", "school-a")
        graph.saveSession(scoped)
        graph.sessionLock.setLockChoice(true)
        prefs.edit().remove("appLock.earlierOwner").commit() // as a build before D-209 left it
        graph.saveSession(scoped) // the same account saved again writes the earlier key's hash
        graph.clearSession()
        graph.saveSession(session("token-b", null))
        assertTrue(graph.sessionLock.lockOn(Role.GUARDIAN))
    }

    @Test
    fun aChoiceClaimedBeforeTheEarlierKeyWasKeptGoesBackFromTheNextStart() {
        val scoped = session("token-a", "school-a")
        graph.sessionLock.prepareLock()
        graph.saveSession(scoped)
        graph.sessionLock.setLockChoice(true)
        graph.saveSession(scoped) // sealed now, so the start's reseal has nothing to save
        assertTrue(graph.sessionLock.sealsSession())
        prefs.edit().remove("appLock.earlierOwner").commit() // as a build before D-209 left it
        graph.savedSession() // the session read again at a start (or an unlock), with no save of it
        graph.clearSession() // a 401, then the server answers without the school
        graph.saveSession(session("token-b", null))
        assertTrue(graph.sessionLock.lockOn(Role.GUARDIAN))
    }

    @Test
    fun anotherPersonBetweenTheRollbackLeavesTheDefault() {
        graph.saveSession(session("token-a", "school-a"))
        graph.sessionLock.setLockChoice(true)
        graph.clearSession()
        graph.saveSession(session("token-b", null, id = "person-2")) // someone else takes the phone
        graph.clearSession()
        graph.saveSession(session("token-c", null)) // the first person, rolled back
        assertFalse(graph.sessionLock.lockOn(Role.GUARDIAN), "the choice went with the other person's claim (D-157)")
    }

    @Test
    fun anotherSchoolsAccountWithTheSameIdAndSchoolNameCanOnlyInheritOn() {
        graph.saveSession(session("token-a", "school-a"))
        graph.sessionLock.setLockChoice(true)
        graph.clearSession()
        // A school-b account with the same host, id and school name, answered without the school: the earlier key cannot
        // tell it apart, so it gets the "on" (the stricter lock), never an "off".
        graph.saveSession(session("token-b", null))
        assertTrue(graph.sessionLock.lockOn(Role.GUARDIAN))
    }

    @Test
    fun aRefusalByAccountKeyForgetsOnlyThatAccountsLastChild() {
        val a = session("token-a", "school-a")
        val b = session("token-b", "school-b")
        val childA = displaySizeKey("user:" + AccountScope.person(a)) + ".child"
        val childB = displaySizeKey("user:" + AccountScope.person(b)) + ".child"
        prefs.edit().putString(childA, "hash-a").putString(childB, "hash-b").commit()
        graph.accountRefusals.forgetChild(AccountKeys.account(AccountScope.person(a))) // A refused while B is in (D-208)
        assertFalse(prefs.contains(childA))
        assertTrue(prefs.contains(childB), "the account in keeps its own")
        graph.saveSession(b)
        graph.accountRefusals.drop(AccountKeys.account(AccountScope.person(b))) // B refused: everything of B goes
        assertFalse(prefs.contains(childB))
        assertNull(graph.savedSession())
    }

    @Test
    fun signInAgainInsteadForgetsEveryLastChildAsWhoseIsUnknown() {
        val scoped = session("token-a", "school-a")
        graph.saveSession(scoped)
        val mine = displaySizeKey("user:" + AccountScope.person(scoped)) + ".child"
        val earlier = displaySizeKey("user:person-1") + ".child"
        prefs.edit().putString(mine, "hash").putString(earlier, "hash").putString(displaySizeKey("user:person-1"), "LARGE").commit()
        graph.sessionLock.forgetLockedAccount()
        assertFalse(prefs.contains(mine))
        assertFalse(prefs.contains(earlier))
        assertEquals("LARGE", prefs.getString(displaySizeKey("user:person-1"), null), "display sizes are settings and stay")
    }

    @Test
    fun anotherSchoolsAccountArrivingAfterA401NeverInheritsTheEarlierDisplaySize() {
        graph.saveSession(session("token-a", null)) // account A, before the server sent the school
        prefs.edit().putString(displaySizeKey("user:person-1"), "LARGE").commit()
        graph.clearSession() // a 401: the phone keeps A's settings for A signing in again
        val b = session("token-b", "school-b") // B: same id and school name, another school
        graph.saveSession(b)
        assertFalse(prefs.contains(displaySizeKey("user:" + AccountScope.person(b))), "B starts at the default size")
        assertFalse(prefs.contains(displaySizeKey("user:person-1")), "and the earlier entry is gone")
    }

    @Test
    fun aScopedSaveKeepsASizeAlreadyKeptUnderTheNewKey() {
        val scoped = session("token-a", "school-a")
        val sizeNow = displaySizeKey("user:" + AccountScope.person(scoped))
        prefs.edit().putString(displaySizeKey("user:person-1"), "LARGE").putString(sizeNow, "SMALL").commit()
        graph.saveSession(scoped)
        assertEquals("SMALL", prefs.getString(sizeNow, null))
        assertFalse(prefs.contains(displaySizeKey("user:person-1")))
    }

    @Test
    fun anotherPersonsLockChoiceUnderTheEarlierKeyIsNotMoved() {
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
