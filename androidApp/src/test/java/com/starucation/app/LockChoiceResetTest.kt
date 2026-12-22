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
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.session.SchoolSession
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * D-157: the app lock choice goes with the account. After sign-out, a refused session, the lock's key gone or "Sign in
 * again instead", whoever signs in next gets their role's default (D-010: on for staff, off for guardians and pupils).
 * A 401 and an expired session keep it, for the same person signing in again. On a phone with a screen lock.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LockChoiceResetTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        File(app.noBackupFilesDir, "secure").deleteRecursively()
        app.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().clear().commit()
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
    }

    private fun afterChoice(on: Boolean, wipe: AppGraph.() -> Unit): AppGraph = AppGraph(app).apply {
        sessionLock.setLockChoice(on)
        wipe()
    }

    @Test
    fun aStaffMembersLockTurnedOffIsOnAgainForTheNextPersonAfterSignOut() {
        val g = afterChoice(on = false) { dropRefusedSession("person-1") } // sign-out's own wipe
        assertTrue(g.sessionLock.lockOn(Role.TEACHER), "the next staff member gets the default: on")
    }

    @Test
    fun aGuardiansLockTurnedOnIsOffAgainAfterSignInAgainInstead() {
        val g = afterChoice(on = true) { sessionLock.forgetLockedAccount() }
        assertFalse(g.sessionLock.lockOn(Role.GUARDIAN), "the next guardian gets the default: off")
    }

    @Test
    fun a401DoesNotRemoveTheChoice() {
        val g = afterChoice(on = false) { clearSession() }
        assertFalse(g.sessionLock.lockOn(Role.TEACHER))
    }

    @Test
    fun anExpiredSessionsForgetDoesNotRemoveTheChoice() {
        val g = afterChoice(on = false) { sessionLock.forgetLockedSession() }
        assertFalse(g.sessionLock.lockOn(Role.TEACHER))
    }

    @Test
    fun anotherGraphInTheSameRunReadsTheReset() {
        afterChoice(on = false) { dropRefusedSession("person-1") }
        assertTrue(AppGraph(app).sessionLock.lockOn(Role.STAFF))
    }

    private val key: Aead by lazy {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }
    private val graph by lazy {
        AppGraph(app, SoftKeys()) { name, exposed -> SecureStore(app, name, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) } }
    }
    private fun session(id: String, role: Role, token: String) =
        SchoolSession(graph.host, token, FAR_FUTURE, Me(id, "Person", role, "River School", null))

    @Test
    fun staffOffThenSignOutThenAGuardianGetsOffThenStaffGetsOnAgain() {
        val staff = session("staff-1", Role.TEACHER, "token-a")
        graph.saveSession(staff)
        graph.sessionLock.setLockChoice(false)
        assertFalse(graph.sessionLock.lockOn(Role.TEACHER))
        graph.dropRefusedSession(staff.me.id) // sign-out's wipe
        graph.saveSession(session("guardian-1", Role.GUARDIAN, "token-b"))
        assertFalse(graph.sessionLock.lockOn(Role.GUARDIAN), "the guardian's default: off")
        graph.dropRefusedSession("guardian-1")
        graph.saveSession(session("staff-2", Role.TEACHER, "token-c"))
        assertTrue(graph.sessionLock.lockOn(Role.TEACHER), "a staff sign-in after that: on again")
    }

    @Test
    fun after401AnotherPersonsSignInStillGetsTheirDefault() {
        graph.saveSession(session("staff-1", Role.TEACHER, "token-a"))
        graph.sessionLock.setLockChoice(false)
        graph.clearSession() // a 401 or an expiry: kept for the same person
        assertFalse(graph.sessionLock.lockOn(Role.TEACHER))
        graph.saveSession(session("staff-2", Role.TEACHER, "token-b")) // someone else signs in
        assertTrue(graph.sessionLock.lockOn(Role.TEACHER), "staff-1's choice is not theirs")
    }

    @Test
    fun after401TheSamePersonKeepsTheirChoice() {
        graph.saveSession(session("staff-1", Role.TEACHER, "token-a"))
        graph.sessionLock.setLockChoice(false)
        graph.clearSession()
        graph.saveSession(session("staff-1", Role.TEACHER, "token-b"))
        assertFalse(graph.sessionLock.lockOn(Role.TEACHER))
    }

    @Test
    fun aChoiceFromBeforeOwnersIsDroppedAtTheStartAsItMayHaveBeenInherited() {
        val staff = session("staff-1", Role.TEACHER, "token-a")
        graph.saveSession(staff)
        graph.sessionLock.setLockChoice(false)
        graph.saveSession(staff) // the switch's own save: the session now in the clear, so the start's reseal saves nothing
        app.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().remove("appLock.owner").commit() // as before D-157
        graph.savedSession() // the start reads the saved session
        assertTrue(graph.sessionLock.lockOn(Role.TEACHER), "the role default: the old choice may have been someone else's")
        graph.sessionLock.setLockChoice(false) // chosen again, now theirs
        graph.clearSession()
        graph.saveSession(staff.copy(token = "token-b"))
        assertFalse(graph.sessionLock.lockOn(Role.TEACHER), "kept for them from now on")
    }

    @Test
    fun theSwitchKeepsAChoiceOnlyWhileItsSessionStillShows() {
        // MainActivity's Settings switch, inside the composable shell these tests do not draw (D-157).
        val shell = listOf("src/main/java/com/starucation/app/MainActivity.kt", "androidApp/src/main/java/com/starucation/app/MainActivity.kt")
            .map(::File).first { it.exists() }.readText()
        val guard = shell.indexOf("?.session?.token == s.session.token")
        val choice = shell.indexOf("graph.sessionLock.setLockChoice(on)")
        assertTrue(guard in 0 until choice, "the session check comes before the choice is kept")
    }

    private companion object {
        const val FAR_FUTURE = 4_102_444_800_000L
    }
}
