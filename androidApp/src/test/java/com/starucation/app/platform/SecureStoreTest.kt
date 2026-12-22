package com.starucation.app.platform

import android.app.Application
import android.content.Context
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.security.GeneralSecurityException
import java.security.KeyStoreException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D-139 (MASVS-GAP-5): a key the Keystore does not wrap is refused and removed with the store's entries; a Keystore that
 * fails for a moment throws and keeps everything (D-129). Robolectric has no Keystore, so the key opening is given.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SecureStoreTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences(SecureStore.KEYSET_PREFS, Context.MODE_PRIVATE)
    private val dir get() = File(app.noBackupFilesDir, "secure")

    private val key: Aead = run {
        AeadConfig.register()
        KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }

    private fun wrapped(name: String) = SecureStore(app, name) { SecureStore.OpenedKeyset(key, usingKeystore = true) }

    private fun files(name: String) = dir.listFiles().orEmpty().filter { it.name.startsWith("$name-") }

    @Test
    fun onlyAKeyTheKeystoreWrapsIsUsed() {
        assertEquals(KeysetVerdict.USE, keysetVerdict(usingKeystore = true))
        assertEquals(KeysetVerdict.REFUSE, keysetVerdict(usingKeystore = false))
    }

    @Test
    fun writesReadsRefusesATamperedEntryAndClears() {
        val store = wrapped("t-roundtrip")
        store.write("a", "demo value")
        assertEquals("demo value", store.read("a"))
        assertFalse(files("t-roundtrip").single().readText().contains("demo value"), "nothing readable on disk")
        // An entry changed on disk reads as nothing and is removed.
        files("t-roundtrip").single().apply { writeBytes(readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }) }
        assertNull(store.read("a"))
        assertTrue(files("t-roundtrip").isEmpty())
        store.write("a", "1"); store.write("b", "2")
        store.clear()
        assertTrue(files("t-roundtrip").isEmpty())
        assertNull(store.read("b"))
    }

    @Test
    fun aKeyInTheClearIsRemovedWithTheEntriesAndNeverUsed() {
        wrapped("t-clear").write("sessions", "demo session")
        prefs.edit().putString("star_keyset_t-clear", "00aa").putString("star_keyset_t-other", "00bb").commit()
        var opened = 0
        val store = SecureStore(app, "t-clear") { opened++; SecureStore.OpenedKeyset(null, usingKeystore = false) }
        assertEquals(0, opened, "made without touching the key (PERF-1)")

        assertNull(store.read("sessions"))
        assertTrue(store.droppedEntries, "the caller is told an entry went, so it asks to sign in again")
        assertTrue(files("t-clear").isEmpty(), "the store's entries are gone")
        assertFalse(prefs.contains("star_keyset_t-clear"), "the key in the clear is gone")
        assertEquals("00bb", prefs.getString("star_keyset_t-other", null), "another store's key is untouched")
        assertFailsWith<SecureStore.Unavailable> { store.write("sessions", "new") }
        assertTrue(files("t-clear").isEmpty(), "nothing is written under a key in the clear")
        assertEquals(1, opened, "refused once for this run")
    }

    @Test
    fun aRefusalWithNothingStoredIsNotALostSession() {
        val store = SecureStore(app, "t-empty") { SecureStore.OpenedKeyset(null, usingKeystore = false) }
        assertFailsWith<SecureStore.Unavailable> { store.write("a", "b") }
        assertFalse(store.droppedEntries)
    }

    @Test
    fun aKeystoreFailingForAMomentThrowsAndKeepsEverything() {
        wrapped("t-moment").write("sessions", "demo session")
        prefs.edit().putString("star_keyset_t-moment", "00cc").commit()
        var failing = true
        val store = SecureStore(app, "t-moment") {
            if (failing) throw KeyStoreException("busy")
            SecureStore.OpenedKeyset(key, usingKeystore = true)
        }
        assertFailsWith<GeneralSecurityException> { store.read("sessions") }
        assertFailsWith<GeneralSecurityException> { store.write("other", "x") }
        assertEquals(1, files("t-moment").size, "the entry is kept")
        assertTrue(prefs.contains("star_keyset_t-moment"), "the wrapped key is kept")
        assertFalse(store.droppedEntries)
        failing = false
        assertEquals("demo session", store.read("sessions"), "the next use tries again")
    }

    @Test
    fun theDemoKeepsItsProgressInMemoryWhenTheStoreRefuses() {
        val demo = EncryptedDemoProgressStore(SecureStore(app, "t-demo") { SecureStore.OpenedKeyset(null, usingKeystore = false) })
        demo.save("{}") // no crash
        assertNull(demo.load())
    }
}
