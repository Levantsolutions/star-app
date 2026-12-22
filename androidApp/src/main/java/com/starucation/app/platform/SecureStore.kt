package com.starucation.app.platform

import android.content.Context
import com.google.crypto.tink.Aead
import com.google.crypto.tink.BinaryKeysetReader
import com.google.crypto.tink.CleartextKeysetHandle
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import com.google.crypto.tink.proto.Keyset
import com.google.crypto.tink.subtle.Hex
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
 * A key found in the clear in the preferences is refused even when the Keystore works now: Tink would read it as a key in
 * the clear and still say it uses the Keystore (a key left by an earlier start that stopped before its refusal).
 *
 * A store that holds platform tokens names that one entry in an [ExposedEntry]. An exposed token is ended, not trusted
 * (D-139): when the key is refused, that entry alone is decrypted once with the key in the clear and only the tokens in
 * it are handed to [ExposedEntry.keep], which seals them as pending sign-outs before the key and the entries are removed;
 * the end it gives back then runs (they are used only to sign out).
 */
class SecureStore internal constructor(
    private val context: Context,
    private val fileName: String,
    private val exposed: ExposedEntry? = null,
    private val openKeyset: () -> OpenedKeyset,
) {
    constructor(context: Context, fileName: String, exposed: ExposedEntry? = null) :
        this(context, fileName, exposed, { openWithKeystore(context, fileName, holdsTokens = exposed != null) })

    /**
     * The data key as Tink opened it; [aead] is null when the key is not wrapped by the Keystore. [cleartext] is that
     * unwrapped key, given only to a store with an [ExposedEntry], and used only by [tokensUnderRefusedKey].
     */
    internal class OpenedKeyset(val aead: Aead?, val usingKeystore: Boolean, val cleartext: Aead? = null) {
        override fun toString() = "OpenedKeyset(usingKeystore=$usingKeystore)"
    }

    /** A write to a store that refused a key the Keystore does not protect (D-139). Says nothing about the key. */
    class Unavailable : IllegalStateException("secure storage is unavailable: the Android Keystore cannot protect its key")

    private val dir = File(context.noBackupFilesDir, "secure").apply { mkdirs() }

    /** True once this store refused an unprotected key and removed entries it held: the caller asks to sign in again. */
    @Volatile var droppedEntries: Boolean = false
        private set

    /** True once this store refused an unprotected key: it stays unavailable until the app starts again. */
    @Volatile var refused: Boolean = false
        private set

    // Unwrapping the key through the Keystore is slow, so it happens at first use, not when the app builds its stores
    // on the main thread at start (PERF-1). Once only, even when two threads ask at the same time. A throw is not kept:
    // the next use tries again. A refusal is kept (null) until the app starts again.
    private val aead: Aead? by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        val opened = openKeyset()
        when (keysetVerdict(opened.usingKeystore)) {
            KeysetVerdict.USE -> checkNotNull(opened.aead)
            KeysetVerdict.REFUSE -> {
                // Once, before the key and the entries go: the tokens only, nothing else is read under this key.
                val tokens = exposed?.let { tokensUnderRefusedKey(opened.cleartext, it) }.orEmpty()
                // Kept as pending sign-outs before anything is deleted, so a stop from here on loses none (D-139).
                val end = if (tokens.isNotEmpty()) keepFirst(tokens) else null
                refuse()
                end?.let(::startEnd)
                null
            }
        }
    }

    /**
     * The only use of a key in the clear: [entry]'s one entry is decrypted and only the tokens in it are kept. Called
     * from the refusal above and nowhere else; anything that fails gives no tokens (they then expire on the platform).
     */
    @Suppress("TooGenericExceptionCaught")
    private fun tokensUnderRefusedKey(cleartext: Aead?, entry: ExposedEntry): List<ExposedToken> = try {
        val f = file(entry.name)
        if (cleartext == null || !f.exists()) {
            emptyList()
        } else {
            entry.tokensIn(cleartext.decrypt(f.readBytes(), entry.name.toByteArray()).decodeToString())
                .filter { it.isNotEmpty() }.distinct().map(::ExposedToken)
        }
    } catch (ignored: Exception) {
        emptyList()
    }

    // Neither fails the refusal: a throw here would make the next use open the key again after it is gone.
    @Suppress("TooGenericExceptionCaught")
    private fun keepFirst(tokens: List<ExposedToken>): (() -> Unit)? = try { exposed?.keep?.invoke(tokens) } catch (ignored: Exception) { null }

    @Suppress("TooGenericExceptionCaught")
    private fun startEnd(end: () -> Unit) {
        try { end() } catch (ignored: Exception) { }
    }

    /** Removes the key Tink kept in the clear (this store's only) and every entry of this store. */
    private fun refuse() {
        context.getSharedPreferences(KEYSET_PREFS, Context.MODE_PRIVATE).edit().remove(keysetName(fileName)).commit()
        droppedEntries = entries().isNotEmpty()
        refused = true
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

        /**
         * The key this store keeps in the preferences when it is a key in the clear (a `Keyset` with key material, not
         * an `EncryptedKeyset`), or null: none stored, or one wrapped by the Keystore. Read before Tink opens it, because
         * Tink reads such a key and still says it uses the Keystore once the Keystore works again.
         */
        fun storedCleartextKeyset(context: Context, fileName: String): ByteArray? {
            val hex = context.getSharedPreferences(KEYSET_PREFS, Context.MODE_PRIVATE).getString(keysetName(fileName), null)
                ?: return null
            val bytes = try { Hex.decode(hex) } catch (ignored: IllegalArgumentException) { return null }
            return bytes.takeIf { isCleartextKeyset(it) }
        }

        /** Internal for tests: a key in the clear is given on ([OpenedKeyset.cleartext]) only when [holdsTokens]. */
        internal fun openWithKeystore(context: Context, fileName: String, holdsTokens: Boolean): OpenedKeyset {
            AeadConfig.register()
            storedCleartextKeyset(context, fileName)?.let { bytes ->
                val cleartext = if (holdsTokens) cleartextAead(bytes) else null
                return OpenedKeyset(null, usingKeystore = false, cleartext = cleartext)
            }
            val manager = AndroidKeysetManager.Builder()
                .withSharedPref(context, keysetName(fileName), KEYSET_PREFS)
                .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
                .withMasterKeyUri("android-keystore://star_master_$fileName")
                .build()
            // Tink 1.15 reads or makes the key in the clear when the Keystore cannot be used, and says so only here.
            // A store holding tokens gets the key in the clear once, to end them (D-139); the store never uses it as its key.
            if (!manager.isUsingKeystore) {
                val cleartext = if (holdsTokens) manager.keysetHandle.getPrimitive(Aead::class.java) else null
                return OpenedKeyset(null, usingKeystore = false, cleartext = cleartext)
            }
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

/**
 * True when [bytes] are a Tink keyset in the clear: a `Keyset` whose keys carry key material of a Tink key type. A
 * wrapped key (`EncryptedKeyset`) holds only ciphertext and its key ids, so it never reads as one.
 */
@Suppress("TooGenericExceptionCaught")
internal fun isCleartextKeyset(bytes: ByteArray): Boolean = try {
    val keyset = Keyset.parseFrom(bytes)
    keyset.keyCount > 0 && keyset.keyList.all { key ->
        key.hasKeyData() && key.keyData.typeUrl.startsWith("type.googleapis.com/google.crypto.tink.") && !key.keyData.value.isEmpty
    }
} catch (ignored: Exception) {
    false // not a keyset in the clear (a wrapped key, or bytes that are no keyset)
}

/** The Aead of a key in the clear, or null; for [SecureStore]'s refusal only. */
@Suppress("TooGenericExceptionCaught")
private fun cleartextAead(bytes: ByteArray): Aead? = try {
    CleartextKeysetHandle.read(BinaryKeysetReader.withBytes(bytes)).getPrimitive(Aead::class.java)
} catch (ignored: Exception) {
    null
}

/**
 * The one entry of a store that holds platform tokens ([name]), how to find the tokens in it ([tokensIn]), and where
 * they go if the store's key is refused ([keep], D-139): called before the store deletes its key and entries, it seals
 * the tokens as pending sign-outs and gives back their end (signed out on the platform), which the store starts once
 * its key and entries are gone.
 */
class ExposedEntry(
    val name: String,
    val tokensIn: (plaintext: String) -> List<String>,
    val keep: (List<ExposedToken>) -> () -> Unit,
)

/**
 * A token found under a key in the clear (D-139). Read once with [take], then gone. Never printed: [toString] names no
 * token. Made only by [SecureStore]'s refusal.
 */
class ExposedToken internal constructor(value: String) {
    private var value: String? = value

    /** The token, once; null after. */
    @Synchronized fun take(): String? = value.also { value = null }

    override fun toString() = "ExposedToken(hidden)"
}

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
