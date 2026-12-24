package com.starucation.app.platform

/**
 * What the app lock's layer does to the saved session and the offline copy (MASVS-GAP-7, D-142), apart from the
 * stores, so each rule can be tested with a software key:
 * - the session is sealed when the lock is on for that person and the phone can hold the key; otherwise it is stored
 *   as before and any lock key goes;
 * - a new data key, or the layer turned off, wipes the offline copy (what was sealed under the old key cannot open);
 * - with the layer on, an offline copy is sealed too: not written while locked, and a copy in the clear is not read;
 * - what [carry] holds (the open card checkouts, D-154) is carried across a change of data key: read with the key it
 *   was stored under, while that still opens it, and stored again under the new one (or in the clear when the layer goes
 *   off). What could not be read then is dropped.
 */
internal class SessionSeal(
    private val lock: LockLayer,
    private val carry: Carried = Carried.None,
    private val clearOffline: () -> Unit,
) {
    /** A value kept across a change of the data key (D-154). */
    interface Carried {
        /** The name it is sealed under. */
        val name: String

        /** The value as it opens now, or null when there is none or it cannot be opened. */
        fun takeOut(): String?

        /** Stores [plain] as the layer now wants it; null drops whatever is left (it could not be read). */
        fun putBack(plain: String?)

        /**
         * Stores [sealed], already sealed under the new data key in the same hold of the layer as the key itself (D-261):
         * a close by another window since then cannot leave it unwritable. Null drops whatever is left.
         */
        fun putBackSealed(sealed: String?)

        object None : Carried {
            // Never sealed under: None carries nothing, so its value is always null.
            override val name = ""
            override fun takeOut(): String? = null
            override fun putBack(plain: String?) = Unit
            override fun putBackSealed(sealed: String?) = Unit
        }
    }

    /** The session text as it is stored for a person whose lock is [wanted]; [sealed] says whether it was sealed. */
    class Stored(val text: String, val sealed: Boolean) {
        override fun toString() = "Stored(sealed=$sealed)"
    }

    @Suppress("TooGenericExceptionCaught")
    fun session(wanted: Boolean, name: String, text: String): Stored {
        if (wanted && lock.supported()) {
            // Sealed under the open data key, or a new one when the layer is locked or off (a sign-in).
            // The new key and its seal in one hold of the layer: a close between them never stores it in the clear (D-249).
            val sealed = lock.sealOrNull(name, text) ?: turnOnAndSeal(name, text)
            if (sealed != null) return Stored(sealed, sealed = true)
        }
        // The lock key goes too when nothing was sealed yet (one made ahead at a sign-in for a person whose lock is off).
        val wasActive = lock.active()
        val carried = if (wasActive) carry.takeOut() else null
        lock.turnOff()
        if (wasActive) {
            clearOffline()
            carry.putBack(carried)
        }
        return Stored(text, sealed = false)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun turnOnAndSeal(name: String, text: String): String? {
        // Read before the new key: open under the old one only if that is still open, or in the clear if the layer was off.
        val carried = carry.takeOut()
        return try {
            // The session and what is carried, both sealed under the new key in its one hold (D-261): another window's
            // lock after it can no longer drop what is carried for want of an open key.
            lock.turnOnAndSeal(name to text, carry.name to carried)?.let { (session, held) ->
                // A failed clear of the offline copy never undoes the seal (the liaison's L-1, D-263): taken by the
                // turn-on's catch below, it turned the layer off and stored the session in the clear. What it left is
                // not read while the layer is on (a copy in the clear, or one sealed under the old key).
                runCatching { clearOffline() }
                carry.putBackSealed(held)
                session
            }
        } catch (e: LockLayer.SealFailed) {
            // The new key is on and open but the seal failed (the liaison's L2, D-249): as before D-249, nothing of the
            // session is written, never in the clear; the layer stays on with the new key, the offline copy (unreadable
            // under it) goes and what was carried goes back under it. The save fails, and the session stays in memory
            // under the lock until it ends.
            // Never in place of the seal's own failure, which the save takes quietly (D-263).
            runCatching { clearOffline() }
            carry.putBack(carried)
            throw e
        } catch (ignored: Exception) {
            // The lock's own store refused its key, or the Keystore failed: no seal this time, nothing half made is kept;
            // what was carried goes back, in the clear, as the layer is off.
            lock.turnOff()
            carry.putBack(carried)
            null
        }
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
