package com.starucation.app

import android.app.Application
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import com.starucation.app.platform.SecureStore
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.session.SchoolSession
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * D-152, through the real [AppGraph]: a save of a session that a wipe has ended (the app lock switch's save landing
 * just after a sign-out, a refused session, a 401, or the lock's key gone) writes nothing; a new sign-in after the wipe
 * saves as before. The stores use a software key, as Robolectric has no Keystore. Sign-out itself is not run (its
 * platform part makes network calls); it shares the wipe with a refused session (AccountWipeTest).
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SessionSavedAfterWipeTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val key: Aead = run {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }
    private fun graph() = AppGraph(app) { name, exposed ->
        SecureStore(app, name, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) }
    }
    private fun session(token: String, g: AppGraph) =
        SchoolSession(g.host, token, FAR_FUTURE, Me("person-1", "Person", Role.TEACHER, "River School", null))

    /** What is on disk: the saved session's raw entry, read with the same key. */
    private fun onDisk(): String? =
        SecureStore(app, "session") { SecureStore.OpenedKeyset(key, usingKeystore = true) }.read("sessions")

    @Before
    fun clean() { File(app.noBackupFilesDir, "secure").deleteRecursively() }

    private fun assertLateSaveWritesNothing(wipe: AppGraph.(SchoolSession) -> Unit) {
        val g = graph()
        val s = session("token-a", g)
        g.saveSession(s)
        assertEquals("token-a", g.savedSession()?.token, "saved while signed in")
        g.wipe(s)
        g.saveSession(s) // the lock switch's save, landing after the wipe
        assertNull(onDisk(), "nothing of the wiped session is written back")
        assertNull(g.savedSession())
        val next = session("token-b", g)
        g.saveSession(next)
        assertEquals("token-b", g.savedSession()?.token, "a new sign-in after the wipe saves")
    }

    @Test
    fun afterTheSignOutWipe() = assertLateSaveWritesNothing { s -> dropRefusedSession(s.me.id) }

    @Test
    fun afterA401() = assertLateSaveWritesNothing { clearSession(it.token) }

    @Test
    fun afterTheLockKeyIsGone() = assertLateSaveWritesNothing { sessionLock.forgetLockedSession(com.starucation.core.session.Refusals.tokenKey(it.token)) }

    @Test
    fun aSessionReadAtTheStartIsEndedByItsWipe() {
        val first = graph()
        first.saveSession(session("token-a", first))
        // A new run reads the session saved by the last one, then a 401 clears it; the switch's save comes after.
        val g = graph()
        val s = g.savedSession()!!
        g.clearSession("token-a")
        g.saveSession(s)
        assertNull(onDisk())
    }

    private companion object {
        const val FAR_FUTURE = 4_102_444_800_000L
    }
}
