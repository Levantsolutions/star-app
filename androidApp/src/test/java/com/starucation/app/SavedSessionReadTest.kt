package com.starucation.app

import android.app.Application
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import com.starucation.app.platform.SecureStore
import com.starucation.core.host.ApiHost
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.session.SchoolSession
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.security.KeyStoreException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** D-139: the saved session at start; a Keystore failing for a moment never sweeps a valid account's data. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SavedSessionReadTest {
    private val app = RuntimeEnvironment.getApplication()
    private val key: Aead = run {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }

    private fun store(name: String) = SecureStore(app, name) { SecureStore.OpenedKeyset(key, usingKeystore = true) }.also { it.clear() }
    private val session = SchoolSession(ApiHost.production, "T", NOW + 1, Me("1", "Demo", Role.GUARDIAN, "Demo School", null))
    private fun parse(text: String) = if (text == "good") session else null

    @Test
    fun aKeystoreFailingForAMomentThrowsAndSweepsNothing() {
        store("t-ss-moment").write("sessions", "good")
        val failing = SecureStore(app, "t-ss-moment") { throw KeyStoreException("busy") }
        var swept = 0
        assertFailsWith<KeyStoreException> { savedSessionIn(failing, "sessions", ::parse, NOW) { swept++ } }
        assertEquals(0, swept)
    }

    @Test
    fun aValidSessionIsReturnedAndNothingSwept() {
        val s = store("t-ss-good").apply { write("sessions", "good") }
        var swept = 0
        assertEquals(session, savedSessionIn(s, "sessions", ::parse, NOW) { swept++ })
        assertEquals(0, swept)
    }

    @Test
    fun noneOrABadShapeOrExpiredSweeps() {
        var swept = 0
        assertNull(savedSessionIn(store("t-ss-none"), "sessions", ::parse, NOW) { swept++ })
        assertNull(savedSessionIn(store("t-ss-bad").apply { write("sessions", "bad") }, "sessions", ::parse, NOW) { swept++ })
        savedSessionIn(store("t-ss-old").apply { write("sessions", "good") }, "sessions", ::parse, NOW + 2) { swept++ }
        assertEquals(3, swept)
    }

    @Test
    fun aSessionRemovedWithARefusedKeyAsksToSignInAgain() {
        store("t-ss-refused").write("sessions", "good")
        val refused = SecureStore(app, "t-ss-refused") { SecureStore.OpenedKeyset(null, usingKeystore = false) }
        assertFailsWith<SecureStore.Unavailable> { savedSessionIn(refused, "sessions", ::parse, NOW) { } }
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
