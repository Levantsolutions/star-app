package com.starucation.app.platform

import android.app.Application
import android.content.Context
import com.google.crypto.tink.Aead
import com.google.crypto.tink.BinaryKeysetWriter
import com.google.crypto.tink.CleartextKeysetHandle
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.subtle.Hex
import java.io.ByteArrayOutputStream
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
@Config(sdk = [36], application = Application::class)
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

    // ---- a key in the clear left in the preferences (D-139): told apart on Tink's own bytes ----

    private val handle = run { AeadConfig.register(); KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")) }

    private fun cleartextBytes() = ByteArrayOutputStream().also { CleartextKeysetHandle.write(handle, BinaryKeysetWriter.withOutputStream(it)) }.toByteArray()

    private fun wrappedBytes(): ByteArray {
        val master = KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
        return ByteArrayOutputStream().also { handle.write(BinaryKeysetWriter.withOutputStream(it), master) }.toByteArray()
    }

    @Test
    fun aKeysetInTheClearIsToldApartFromAWrappedOneOnRealBytes() {
        assertTrue(isCleartextKeyset(cleartextBytes()), "a Keyset proto with key material")
        assertFalse(isCleartextKeyset(wrappedBytes()), "an EncryptedKeyset proto")
        assertFalse(isCleartextKeyset(ByteArray(0)))
        assertFalse(isCleartextKeyset(byteArrayOf(1, 2, 3, 4, 5)))
    }

    @Test
    fun aKeyInTheClearStoredByAnEarlierStartIsFoundBeforeTinkOpensIt() {
        prefs.edit().putString("star_keyset_t-left", Hex.encode(cleartextBytes()))
            .putString("star_keyset_t-wrapped", Hex.encode(wrappedBytes()))
            .putString("star_keyset_t-bad", "zz").commit()
        assertTrue(SecureStore.storedCleartextKeyset(app, "t-left") != null, "refused even if the Keystore works now")
        assertNull(SecureStore.storedCleartextKeyset(app, "t-wrapped"), "a wrapped key is opened by Tink (D-129 if it fails)")
        assertNull(SecureStore.storedCleartextKeyset(app, "t-bad"))
        assertNull(SecureStore.storedCleartextKeyset(app, "t-none"))
    }

    // ---- an exposed token is ended, not trusted (D-139) ----

    @Test
    fun aRefusedStoreHandsOverOnlyItsTokensToKeepBeforeRemovingTheKeyAndEntriesThenStartsTheirEnd() {
        wrapped("t-exposed").apply { write("sessions", """{"token":"tok-1","me":{"name":"Demo"}}"""); write("other", "x") }
        prefs.edit().putString("star_keyset_t-exposed", "00aa").commit()
        val seen = mutableListOf<String>()
        val handedOver = mutableListOf<ExposedToken>()
        var filesWhenKept = -1
        var keyWhenKept = false
        var filesWhenEnded = -1
        var keyWhenEnded = true
        val entry = ExposedEntry(
            name = "sessions",
            tokensIn = { text -> seen += text; listOf(Regex("\"token\":\"([^\"]+)").find(text)!!.groupValues[1]) },
            keep = { tokens ->
                handedOver += tokens; filesWhenKept = files("t-exposed").size; keyWhenKept = prefs.contains("star_keyset_t-exposed")
                ({ filesWhenEnded = files("t-exposed").size; keyWhenEnded = prefs.contains("star_keyset_t-exposed") })
            },
        )
        val store = SecureStore(app, "t-exposed", entry) { SecureStore.OpenedKeyset(null, usingKeystore = false, cleartext = key) }

        assertNull(store.read("sessions"), "the store itself still reads nothing")
        assertNull(store.read("other"))
        assertEquals(1, seen.size, "only the one token entry was decrypted, once")
        assertEquals(1, handedOver.size)
        assertEquals(2, filesWhenKept, "kept as pending while the entries were still there (a stop then loses nothing)")
        assertTrue(keyWhenKept, "and the key")
        assertEquals(0, filesWhenEnded, "the end starts once the entries are gone")
        assertFalse(keyWhenEnded, "and the key in the clear")
        assertFalse(handedOver.single().toString().contains("tok-1"), "never printed")
        assertEquals("tok-1", handedOver.single().take())
        assertNull(handedOver.single().take(), "read once, then gone")
        assertTrue(store.refused)
        assertFailsWith<SecureStore.Unavailable> { store.write("sessions", "x") }
    }

    @Test
    fun aRefusedStoreWithNoTokenEntryOrNoTokenHandsOverNothing() {
        var calls = 0
        val entry = ExposedEntry("sessions", { listOf("never") }, { calls++; {} })
        SecureStore(app, "t-none-saved", entry) { SecureStore.OpenedKeyset(null, usingKeystore = false, cleartext = key) }.read("sessions")
        wrapped("t-no-key").write("sessions", "{}")
        SecureStore(app, "t-no-key", entry) { SecureStore.OpenedKeyset(null, usingKeystore = false, cleartext = null) }.read("sessions")
        assertEquals(0, calls)
        assertTrue(files("t-no-key").isEmpty())
    }

    @Test
    fun aKeepThatFailsNeverStopsTheRefusal() {
        wrapped("t-keep-throws").write("sessions", "{}")
        val entry = ExposedEntry("sessions", { listOf("tok") }) { error("no pending store") }
        val store = SecureStore(app, "t-keep-throws", entry) { SecureStore.OpenedKeyset(null, usingKeystore = false, cleartext = key) }
        assertNull(store.read("sessions"))
        assertTrue(store.refused)
        assertTrue(files("t-keep-throws").isEmpty())
    }

    @Test
    fun theKeyInTheClearIsGivenOnOnlyToAStoreThatHoldsTokens() {
        prefs.edit().putString("star_keyset_t-holds", Hex.encode(cleartextBytes()))
            .putString("star_keyset_t-holds-not", Hex.encode(cleartextBytes())).commit()
        val holds = SecureStore.openWithKeystore(app, "t-holds", holdsTokens = true)
        val holdsNot = SecureStore.openWithKeystore(app, "t-holds-not", holdsTokens = false)
        assertFalse(holds.usingKeystore)
        assertFalse(holdsNot.usingKeystore)
        assertNull(holds.aead, "never the store's key")
        assertNull(holdsNot.aead)
        assertTrue(holds.cleartext != null, "a store with an ExposedEntry can decrypt its token entry once")
        assertNull(holdsNot.cleartext, "any other store never gets the key in the clear")
        val sealed = handle.getPrimitive(Aead::class.java).encrypt("x".toByteArray(), "n".toByteArray())
        assertEquals("x", holds.cleartext!!.decrypt(sealed, "n".toByteArray()).decodeToString(), "it is that stored key")
    }

    @Test
    fun theDemoStoreNeverDecryptsUnderAKeyInTheClear() {
        wrapped("t-demo-clear").write("demo-progress", "{\"step\":3}")
        val demo = EncryptedDemoProgressStore(SecureStore(app, "t-demo-clear") { SecureStore.OpenedKeyset(null, usingKeystore = false, cleartext = key) })
        assertNull(demo.load(), "the demo's progress is dropped")
        assertTrue(files("t-demo-clear").isEmpty())
    }
}
