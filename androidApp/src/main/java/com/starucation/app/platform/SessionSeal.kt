package com.starucation.app.platform

/**
 * What the app lock's layer does to the saved session and the offline copy (MASVS-GAP-7, D-142), apart from the
 * stores, so each rule can be tested with a software key:
 * - the session is sealed when the lock is on for that person and the phone can hold the key; otherwise it is stored
 *   as before and any lock key goes;
 * - a new data key, or the layer turned off, wipes the offline copy (what was sealed under the old key cannot open);
 * - with the layer on, an offline copy is sealed too: not written while locked, and a copy in the clear is not read.
 */
internal class SessionSeal(private val lock: LockLayer, private val clearOffline: () -> Unit) {
    /** The session text as it is stored for a person whose lock is [wanted]; [sealed] says whether it was sealed. */
    class Stored(val text: String, val sealed: Boolean) {
        override fun toString() = "Stored(sealed=$sealed)"
    }

    @Suppress("TooGenericExceptionCaught")
    fun session(wanted: Boolean, name: String, text: String): Stored {
        if (wanted && lock.supported()) {
            // Sealed under the open data key, or a new one when the layer is locked or off (a sign-in).
            val sealed = lock.sealOrNull(name, text) ?: if (turnOn()) lock.sealOrNull(name, text) else null
            if (sealed != null) return Stored(sealed, sealed = true)
        }
        // The lock key goes too when nothing was sealed yet (one made ahead at a sign-in for a person whose lock is off).
        val wasActive = lock.active()
        lock.turnOff()
        if (wasActive) clearOffline()
        return Stored(text, sealed = false)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun turnOn(): Boolean = try {
        lock.turnOn().also { on -> if (on) clearOffline() }
    } catch (ignored: Exception) {
        // The lock's own store refused its key, or the Keystore failed: no seal this time, nothing half made is kept.
        lock.turnOff()
        false
    }

    /** An offline copy as stored, or null when it must not be written now (the layer is on and locked). */
    fun copyToStore(name: String, value: String): String? =
        if (lock.active()) lock.sealOrNull(name, value) else value

    /** An offline copy as read: opened when sealed, nothing while locked, nothing in the clear while the layer is on. */
    fun copyFromStore(name: String, raw: String): String? = when {
        lock.isSealed(raw) -> lock.unseal(name, raw)
        lock.active() -> null
        else -> raw
    }

    /** The saved session's text: opened when sealed (null while locked), or as stored. */
    fun sessionFromStore(name: String, raw: String): String? = if (lock.isSealed(raw)) lock.unseal(name, raw) else raw
}
