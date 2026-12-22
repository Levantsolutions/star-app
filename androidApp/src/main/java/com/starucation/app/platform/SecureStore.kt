package com.starucation.app.platform

import android.content.Context
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import com.starucation.core.demo.DemoProgressStore
import java.io.File
import java.security.GeneralSecurityException
import kotlin.io.encoding.Base64

/**
 * Encrypted key-value storage. Values are sealed with an AES-256-GCM key that is itself
 * wrapped by an Android Keystore key, so nothing readable is ever written to disk.
 * Each entry is bound to its name (associated data), so entries cannot be swapped.
 * Not backed up (see data_extraction_rules.xml).
 */
class SecureStore(private val context: Context, private val fileName: String) {
    private val dir = File(context.noBackupFilesDir, "secure").apply { mkdirs() }
    // Unwrapping the key through the Keystore is slow, so it happens at first use, not when the app builds its stores
    // on the main thread at start (PERF-1). Once only, even when two threads ask at the same time.
    private val aead: Aead by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        AeadConfig.register()
        AndroidKeysetManager.Builder()
            .withSharedPref(context, "star_keyset_$fileName", "star_keyset_prefs")
            .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
            .withMasterKeyUri("android-keystore://star_master_$fileName")
            .build()
            .keysetHandle
            .getPrimitive(Aead::class.java)
    }

    private fun file(name: String) = File(dir, "$fileName-" + com.starucation.core.session.stableHash(name))

    fun read(name: String): String? {
        val f = file(name)
        if (!f.exists()) return null
        // The key is unwrapped outside the catch: a Keystore that fails (now or for a moment) throws, as it did when
        // the key was unwrapped at start, and never deletes the entry as if it were damaged.
        val key = aead
        return try {
            key.decrypt(f.readBytes(), name.toByteArray()).decodeToString()
        } catch (ignored: GeneralSecurityException) {
            f.delete(); null
        }
    }

    fun write(name: String, value: String) {
        val tmp = File(dir, file(name).name + ".tmp")
        tmp.writeBytes(aead.encrypt(value.toByteArray(), name.toByteArray()))
        if (!tmp.renameTo(file(name))) { tmp.delete(); error("could not save") }
    }

    fun delete(name: String) { file(name).delete() }

    /** Removes every entry of this store (sign-out of the last school, Reset demo). */
    fun clear() {
        dir.listFiles()?.filter { it.name.startsWith("$fileName-") }?.forEach { it.delete() }
    }
}

class EncryptedDemoProgressStore(private val store: SecureStore) : DemoProgressStore {
    override fun load() = store.read("demo-progress")
    override fun save(json: String) = store.write("demo-progress", json)
    override fun clear() = store.delete("demo-progress")
}

/**
 * Pinned app-config keys from build configuration: `kid:epoch:base64,kid:epoch:base64` (the platform's
 * current and next keys, each with the epoch it signs). Throws on a malformed entry, so a bad value
 * fails loudly in development; release builds check the same format at build time.
 */
@OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
fun parsePinnedKeys(config: String): Map<String, com.starucation.core.update.PinnedKey> =
    config.split(',').map { it.trim() }.filter { it.isNotEmpty() }.associate { entry ->
        val parts = entry.split(':')
        require(parts.size == 3) { "config key must be kid:epoch:base64" }
        parts[0] to com.starucation.core.update.PinnedKey(parts[1].toLong(), kotlin.io.encoding.Base64.decode(parts[2]))
    }
