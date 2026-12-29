package com.starucation.app

import android.app.Application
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
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * D-205: the last child chosen in a real session's shell is written and read only while that session was not wiped,
 * under the account lock with the wipes. A choice that lands after sign-out, a refused session or a 401 writes nothing,
 * so no child's hash outlives the wipe. The real graph, with software keys.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ChildMemoryAfterWipeTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val key: Aead = run {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }
    private val graph by lazy {
        AppGraph(app, SoftKeys()) { name, exposed -> SecureStore(app, name, exposed) { SecureStore.OpenedKeyset(key, usingKeystore = true) } }
    }
    private val prefs get() = app.getSharedPreferences("ui", Context.MODE_PRIVATE)
    private val session by lazy {
        SchoolSession(graph.host, "token-a", 4_102_444_800_000L, Me("person-1", "Person", Role.GUARDIAN, "River School", null, "school-a"))
    }
    private val childKey get() = displaySizeKey("user:" + AccountScope.person(session)) + ".child"

    @Before
    fun setUp() {
        File(app.noBackupFilesDir, "secure").deleteRecursively()
        prefs.edit().clear().commit()
    }

    @Test
    fun aChoiceWhileSignedInIsKept() {
        graph.saveSession(session)
        val memory = graph.childMemory(session)
        memory.remember("child-1")
        assertTrue(memory.isLast("child-1"))
        assertTrue(prefs.contains(childKey), "under the account's own key")
    }

    @Test
    fun aChoiceLandingAfterTheWipeSignOutSharesWritesNothing() = afterWipe { graph.dropRefusedSession(AccountScope.person(session)) }

    @Test
    fun aChoiceLandingAfterA401WritesNothing() = afterWipe(removes = false) { graph.clearSession("token-a") } // kept for them

    @Test
    fun aChoiceLandingAfterSignInAgainInsteadWritesNothing() = afterWipe {
        graph.sessionLock.forgetLockedAccount(com.starucation.core.session.Refusals.tokenKey(session.token)) // the lock's own key (HIGH 1 (ii))
    }

    private fun afterWipe(removes: Boolean = true, wipe: () -> Unit) {
        graph.saveSession(session)
        val memory = graph.childMemory(session) // the shell's, still open while the wipe runs
        memory.remember("child-1")
        val before = prefs.getString(childKey, null)
        wipe()
        val after = prefs.getString(childKey, null)
        if (removes) assertFalse(after != null, "the wipe took it") else assertTrue(after == before, "a 401 keeps it")
        memory.remember("child-2") // a late tap or a refresh answering after the wipe
        assertTrue(prefs.getString(childKey, null) == after, "nothing is written after the wipe")
        assertFalse(memory.isLast("child-2"))
    }
}
