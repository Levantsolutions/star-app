package com.starucation.core.ios

import com.starucation.core.offline.OfflineStore
import com.starucation.core.session.AccountScope
import com.starucation.core.session.SchoolSession
import com.starucation.core.session.stableHash

/**
 * I5e (D-330): the offline copy's encrypted files, made in Swift (StarEncryptedFiles: AES-GCM under a key held in the
 * Keychain), as the signature check is (D-322). Names are the core's own entry names; the Swift side names each file
 * by a hash of it, so no name reaches a file name.
 */
interface EncryptedEntries {
    /** The entry's text, or null: none kept, no key, or a file that does not open (it is then deleted). */
    fun read(entry: String): String?

    /** False when nothing was written: no folder, no key, or a Keychain that does not answer. */
    fun put(entry: String, words: String): Boolean

    /** Every entry and the key, so the next write starts a new copy under a new key. */
    fun clear()
}

/**
 * The offline copy for [s]'s account (prompt section 18), as Android's `AppGraph.offlineStore` keeps it: one account
 * at a time, so another account's copy is shredded first, and every read and write checks the owner again and that
 * the session is still [live]. Null when the copy cannot be claimed; the caller then keeps none this run.
 */
internal fun claimOfflineCopy(entries: EncryptedEntries, s: SchoolSession, live: () -> Boolean, nowMillis: () -> Long): OfflineStore? {
    if (!live()) return null
    val owner = stableHash(AccountScope.owner(s))
    if (entries.read(OWNER) != owner) {
        entries.clear()
        if (!entries.put(OWNER, owner)) return null
    }
    return OwnedOfflineCopy(entries, owner, live, nowMillis)
}

private class OwnedOfflineCopy(
    private val entries: EncryptedEntries,
    private val owner: String,
    private val live: () -> Boolean,
    private val nowMillis: () -> Long,
) : OfflineStore {
    /** An answer that lands after sign-out, or after another account claimed the copy, reads and writes nothing. */
    private fun mine(): Boolean = live() && entries.read(OWNER) == owner

    override fun read(name: String): String? = if (mine()) entries.read(COPY + name) else null

    override fun write(name: String, value: String) {
        // When the copy was last written, so a copy no one signs in to read again can go after 7 days (D-139).
        if (mine() && entries.put(COPY + name, value)) entries.put(WRITTEN, nowMillis().toString())
    }

    override fun clear() {
        if (mine()) entries.clear()
    }
}

private const val OWNER = "owner"
private const val COPY = "copy:"
private const val WRITTEN = "written"
