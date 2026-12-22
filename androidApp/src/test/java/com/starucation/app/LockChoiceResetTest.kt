package com.starucation.app

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import com.starucation.core.model.Role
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
    fun a401KeepsTheChoiceForTheSamePerson() {
        val g = afterChoice(on = false) { clearSession() }
        assertFalse(g.sessionLock.lockOn(Role.TEACHER))
    }

    @Test
    fun anExpiredSealedSessionKeepsTheChoiceForTheSamePerson() {
        val g = afterChoice(on = false) { sessionLock.forgetLockedSession() }
        assertFalse(g.sessionLock.lockOn(Role.TEACHER))
    }

    @Test
    fun aNewGraphReadsTheResetToo() {
        afterChoice(on = false) { dropRefusedSession("person-1") }
        assertTrue(AppGraph(app).sessionLock.lockOn(Role.STAFF), "kept on disk as the default, across a restart")
    }
}
