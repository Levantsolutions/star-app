package com.starucation.app.platform

import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference

/**
 * The Keystore key the app lock is bound to (MASVS-GAP-7, D-142). [AndroidLockKeys] is the real one; tests give a fake
 * with a software key, so the layer can be tested without the Keystore. What differs on a phone is listed for the
 * owner's device round in docs/HANDOFF.md.
 */
interface LockKeys {
    /** True when this phone can hold a key that only opens after the person authenticates (D-142). */
    fun supported(): Boolean

    /** Makes the key pair if it is missing. False when the phone cannot make it. */
    fun ensure(): Boolean

    /** Seals [secret] with the public half: no authentication is needed to seal. */
    fun wrap(secret: ByteArray): ByteArray

    /**
     * A cipher ready to open a wrapped secret, to hand to the prompt; it works only once the person has authenticated.
     * Throws [Gone] when the key no longer exists or the phone made it unusable (the screen lock removed, and on Android 9
     * and 10 a new fingerprint).
     */
    fun unwrapCipher(): Cipher

    /** Opens [wrapped] with the [cipher] the prompt gave back after the person authenticated. */
    fun unwrap(cipher: Cipher, wrapped: ByteArray): ByteArray

    fun delete()

    /** The key is gone for good: what was sealed under it cannot be opened again. Says nothing about the key. */
    class Gone : GeneralSecurityException("the app lock key can no longer be used")
}

/** Where the layer keeps the wrapped data key: an entry of the existing secure storage. */
interface LockEntries {
    fun read(name: String): String?
    fun write(name: String, value: String)
    fun delete(name: String)
}

/**
 * The lock layer (D-142): with the lock on, the session and the offline copy are sealed with a data key that only the
 * person's authentication opens, then stored by the existing secure storage as before. The data key is held in memory
 * only while the app is unlocked; [close] drops it, so a locked app holds nothing that opens the session.
 *
 * The data key is wrapped by the public half of [keys], so the session can be sealed at sign-in without a prompt;
 * opening it needs the private half, which the Keystore releases only through the prompt.
 */
class LockLayer(private val keys: LockKeys, private val entries: LockEntries, private val random: SecureRandom = SecureRandom()) {
    @Volatile private var dataKey: ByteArray? = null
    /**
     * Whether a wrapped data key is stored, read once and then kept, so the main thread's lock check reads no file; with
     * the generation every turn-on and turn-off moves (D-402), so a first read that raced one is never kept.
     */
    private val activeKnown = AtomicReference(Known(0, null))

    /** What [active] knows, and the turn-ons and turn-offs so far. */
    private data class Known(val generation: Int, val active: Boolean?)

    /**
     * True while values are sealed: a wrapped data key is stored. Read without the layer's lock (the main thread at a
     * lock, D-402): the read is kept only when no turn-on or turn-off came between the snapshot and the keeping; else
     * the newer answer stands.
     */
    fun active(): Boolean {
        val seen = activeKnown.get()
        seen.active?.let { return it }
        val stored = entries.read(WRAPPED) != null
        if (activeKnown.compareAndSet(seen, Known(seen.generation, stored))) return stored
        return activeKnown.get().active ?: stored
    }

    /** Moves the generation and sets what is known, under the layer's lock (turnOn, turnOff). */
    private fun knownNow(active: Boolean) = activeKnown.updateAndGet { Known(it.generation + 1, active) }

    /** True while the data key is in memory (the app is unlocked). */
    fun isOpen(): Boolean = dataKey != null

    fun supported(): Boolean = keys.supported()

    /** Makes the key pair ahead of a sign-in, off the main thread, so sealing then needs no slow key generation. */
    @Synchronized
    fun prepare(): Boolean = keys.supported() && keys.ensure()

    /**
     * A new data key, wrapped and stored, and held open: anything sealed under an earlier data key cannot be read again.
     * False (and nothing stored) when the phone cannot make the key.
     */
    @Synchronized
    fun turnOn(): Boolean {
        if (!keys.supported() || !keys.ensure()) return false
        val key = ByteArray(KEY_BYTES).also(random::nextBytes)
        // A key that could not be wrapped or stored is zeroed, never left in memory (D-249 review nit).
        var stored = false
        try {
            entries.write(WRAPPED, Base64.getEncoder().encodeToString(keys.wrap(key)))
            stored = true
        } finally {
            if (!stored) key.fill(0)
        }
        knownNow(true)
        replaceKey(key)
        return true
    }

    /** No more sealing: the wrapped data key and the Keystore key go. */
    @Synchronized
    fun turnOff() {
        close()
        entries.delete(WRAPPED)
        knownNow(false)
        keys.delete()
    }

    /** Every [close], whoever made it: a lock, a 401's or expiry's session gone, a turn-off (D-223). */
    private val closeCount = java.util.concurrent.atomic.AtomicInteger()

    /** Drops the data key from memory: the layer's values cannot be read until [open] again. */
    @Synchronized
    fun close() {
        closeCount.incrementAndGet()
        dataKey?.fill(0)
        dataKey = null
    }

    /** Holds [key] open; a data key already held is zeroed first, so no copy of it stays in memory (D-249 MEM-1). */
    private fun replaceKey(key: ByteArray) {
        dataKey?.takeIf { it !== key }?.fill(0)
        dataKey = key
    }

    /** How many times the key was closed (D-223). */
    val closes: Int get() = closeCount.get()

    /** The cipher for the prompt. Throws [LockKeys.Gone] when the data key can never be opened again. */
    fun unlockCipher(): Cipher {
        if (entries.read(WRAPPED) == null) throw LockKeys.Gone()
        return keys.unwrapCipher()
    }

    /**
     * Opens the data key with the [cipher] the prompt gave back. False on any failure: nothing is opened and nothing
     * decrypted is kept (D-142).
     */
    @Synchronized
    @Suppress("TooGenericExceptionCaught")
    fun open(cipher: Cipher): Boolean = try {
        val wrapped = Base64.getDecoder().decode(checkNotNull(entries.read(WRAPPED)))
        val key = keys.unwrap(cipher, wrapped)
        if (key.size == KEY_BYTES) { replaceKey(key); true } else { key.fill(0); false }
    } catch (ignored: Exception) {
        false
    }

    /** True when [stored] was sealed by this layer. */
    fun isSealed(stored: String): Boolean = stored.startsWith(PREFIX)

    /**
     * [turnOn] and a [seal] of each value in one hold of the layer (D-249 review M1-race, D-261): no close from another
     * thread can fall between the new key and the seals, which would leave the session stored in the clear or drop what is
     * carried. A null value seals to null. Null when the phone cannot make the key.
     */
    @Synchronized
    @Suppress("TooGenericExceptionCaught")
    fun turnOnAndSeal(vararg values: Pair<String, String?>): List<String?>? {
        if (!turnOn()) return null
        // A seal that fails after the new key is its own failure, never a failed turn-on (the liaison's L2, D-249): the
        // caller then writes nothing, rather than the session in the clear.
        return try {
            values.map { (name, plain) -> plain?.let { seal(name, it) } }
        } catch (e: Exception) {
            throw SealFailed(e)
        }
    }

    /**
     * The new data key is on and open, but sealing under it failed: nothing is to be written (D-249). A security
     * exception, so the session's save takes it as it takes a key that failed: quietly, writing nothing (MED-1).
     */
    class SealFailed(cause: Throwable) : GeneralSecurityException("the value could not be sealed", cause)

    /** [seal], or null when the layer is locked at that moment (closed from another thread). */
    @Synchronized
    fun sealOrNull(name: String, plain: String): String? = if (dataKey == null) null else seal(name, plain)

    /** Seals [plain] under the open data key, bound to [name]. Throws [IllegalStateException] while locked. */
    @Synchronized
    fun seal(name: String, plain: String): String {
        val key = checkNotNull(dataKey) { "locked" }
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val c = Cipher.getInstance(AES_GCM)
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
        c.updateAAD(name.encodeToByteArray())
        return PREFIX + Base64.getEncoder().encodeToString(iv + c.doFinal(plain.encodeToByteArray()))
    }

    /** Opens a value [seal] made for [name], or null while locked or if it does not open (another data key, tampered). */
    @Synchronized
    @Suppress("TooGenericExceptionCaught")
    fun unseal(name: String, stored: String): String? {
        val key = dataKey ?: return null
        if (!isSealed(stored)) return null
        return try {
            val bytes = Base64.getDecoder().decode(stored.removePrefix(PREFIX))
            val c = Cipher.getInstance(AES_GCM)
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
            c.updateAAD(name.encodeToByteArray())
            c.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
        } catch (ignored: Exception) {
            null
        }
    }

    override fun toString() = "LockLayer(open=${isOpen()})"

    private companion object {
        const val WRAPPED = "lock-data-key"
        const val PREFIX = "L1:"
        const val AES_GCM = "AES/GCM/NoPadding"
        const val KEY_BYTES = 32
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
