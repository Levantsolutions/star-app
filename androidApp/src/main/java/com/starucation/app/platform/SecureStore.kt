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
 *
 * A key the Keystore does not wrap is never used (D-139, MASVS-GAP-5): when the Keystore cannot be used, Tink keeps the
 * data key in the clear in `star_keyset_prefs` instead of failing. The store then removes that key and its own entries
 * and stays unavailable until the app starts again: reads give nothing, writes throw [Unavailable]. A Keystore that
 * fails while a wrapped key exists is different: Tink throws, the store throws (D-129) and keeps every entry.
 */
class SecureStore internal constructor(
    private val context: Context,
    private val fileName: String,
    private val openKeyset: () -> OpenedKeyset,
) {
    constructor(context: Context, fileName: String) : this(context, fileName, { openWithKeystore(context, fileName) })

    /** The data key as Tink opened it; [aead] is null when the key is not wrapped by the Keystore. */
    internal class OpenedKeyset(val aead: Aead?, val usingKeystore: Boolean)

    /** A write to a store that refused a key the Keystore does not protect (D-139). Says nothing about the key. */
    class Unavailable : IllegalStateException("secure storage is unavailable: the Android Keystore cannot protect its key")

    private val dir = File(context.noBackupFilesDir, "secure").apply { mkdirs() }

    /** True once this store refused an unprotected key and removed entries it held: the caller asks to sign in again. */
    @Volatile var droppedEntries: Boolean = false
        private set

    // Unwrapping the key through the Keystore is slow, so it happens at first use, not when the app builds its stores
    // on the main thread at start (PERF-1). Once only, even when two threads ask at the same time. A throw is not kept:
    // the next use tries again. A refusal is kept (null) until the app starts again.
    private val aead: Aead? by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        val opened = openKeyset()
        when (keysetVerdict(opened.usingKeystore)) {
            KeysetVerdict.USE -> checkNotNull(opened.aead)
            KeysetVerdict.REFUSE -> { refuse(); null }
        }
    }

    /** Removes the key Tink kept in the clear (this store's only) and every entry of this store; never reads either. */
    private fun refuse() {
        context.getSharedPreferences(KEYSET_PREFS, Context.MODE_PRIVATE).edit().remove(keysetName(fileName)).commit()
        droppedEntries = entries().isNotEmpty()
        clear()
    }

    private fun entries(): List<File> = dir.listFiles()?.filter { it.name.startsWith("$fileName-") }.orEmpty()

    private fun file(name: String) = File(dir, "$fileName-" + com.starucation.core.session.stableHash(name))

    fun read(name: String): String? {
        val f = file(name)
        if (!f.exists()) return null
        // The key is unwrapped outside the catch: a Keystore that fails (now or for a moment) throws, as it did when
        // the key was unwrapped at start, and never deletes the entry as if it were damaged.
        val key = aead ?: return null
        return try {
            key.decrypt(f.readBytes(), name.toByteArray()).decodeToString()
        } catch (ignored: GeneralSecurityException) {
            f.delete(); null
        }
    }

    fun write(name: String, value: String) {
        val key = aead ?: throw Unavailable()
        val tmp = File(dir, file(name).name + ".tmp")
        tmp.writeBytes(key.encrypt(value.toByteArray(), name.toByteArray()))
        if (!tmp.renameTo(file(name))) { tmp.delete(); error("could not save") }
    }

    fun delete(name: String) { file(name).delete() }

    /** Removes every entry of this store (sign-out of the last school, Reset demo). */
    fun clear() {
        entries().forEach { it.delete() }
    }

    internal companion object {
        const val KEYSET_PREFS = "star_keyset_prefs"
        fun keysetName(fileName: String) = "star_keyset_$fileName"

        private fun openWithKeystore(context: Context, fileName: String): OpenedKeyset {
            AeadConfig.register()
            val manager = AndroidKeysetManager.Builder()
                .withSharedPref(context, keysetName(fileName), KEYSET_PREFS)
                .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
                .withMasterKeyUri("android-keystore://star_master_$fileName")
                .build()
            // Tink 1.15 reads or makes the key in the clear when the Keystore cannot be used, and says so only here.
            if (!manager.isUsingKeystore) return OpenedKeyset(null, usingKeystore = false)
            return OpenedKeyset(manager.keysetHandle.getPrimitive(Aead::class.java), usingKeystore = true)
        }
    }
}

/** What a store does with the key Tink opened (D-139). */
internal enum class KeysetVerdict { USE, REFUSE }

/**
 * A key wrapped by the Keystore is used. A key Tink holds in the clear (the Keystore could not be used when it was made
 * or read) is refused: removed with the store's entries, never used, never read back. A Keystore failure while a
 * wrapped key exists never reaches here: Tink throws, and the store throws and keeps its entries (D-129).
 */
internal fun keysetVerdict(usingKeystore: Boolean): KeysetVerdict = if (usingKeystore) KeysetVerdict.USE else KeysetVerdict.REFUSE

class EncryptedDemoProgressStore(private val store: SecureStore) : DemoProgressStore {
    override fun load() = store.read("demo-progress")
    // A store that refused an unprotected key keeps the demo's progress in memory only, until the app starts again (D-139).
    override fun save(json: String) = try { store.write("demo-progress", json) } catch (ignored: SecureStore.Unavailable) { }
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
