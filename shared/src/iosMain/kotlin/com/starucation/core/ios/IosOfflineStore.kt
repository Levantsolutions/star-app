package com.starucation.core.ios

import com.starucation.core.offline.OfflineStore
import com.starucation.core.platform.PlatformLock
import com.starucation.core.session.AccountScope
import com.starucation.core.session.SchoolSession
import com.starucation.core.session.stableHash

/**
 * I5e (D-330): the offline copy's encrypted files, made in Swift (StarEncryptedFiles: AES-GCM under a key held in the
 * Keychain), as the signature check is (D-322). Names are the core's own entry names; the Swift side names each file
 * by a hash of it, so no name reaches a file name.
 */
/** What a read of one entry found (R3's E-M1 on #278): as StarStoreRead, UNREADABLE is never MISSING (D-324). */
enum class EntryOutcome { PRESENT, MISSING, UNREADABLE }

/** A read's answer: [entryText] only when [outcome] is PRESENT (PRESENT with no text counts as UNREADABLE). */
class EntryRead(val outcome: EntryOutcome, val entryText: String?)

interface EncryptedEntries {
    /**
     * The entry's text (PRESENT); MISSING when none is kept, no key is kept, or the file did not open (it is then
     * deleted); UNREADABLE when it cannot be told now: no folder, a Keychain that does not answer, or a file that
     * cannot be read (the device locked under complete protection).
     */
    fun read(entry: String): EntryRead

    /** False when nothing was written: no folder, no key, or a Keychain that does not answer. */
    fun put(entry: String, words: String): Boolean

    /** Every entry and the key, so the next write starts a new copy under a new key. */
    fun clear()
}

/** The entry's text when it is PRESENT, else null. */
private fun EncryptedEntries.found(entry: String): String? =
    read(entry).let { if (it.outcome == EntryOutcome.PRESENT) it.entryText else null }

/**
 * The offline copy for [s]'s account (prompt section 18), as Android's `AppGraph.offlineStore` keeps it: one account
 * at a time, so another account's copy is shredded first, and every read and write checks the owner again and that
 * the session is still [live], under the graph's account [lock] with every clear (Android's accountLock, D-152: nothing
 * wiped is written again; R3's E-L1). Null when the copy cannot be claimed; the caller then keeps none this run. An owner
 * that cannot be read now claims nothing and clears nothing (R3's E-M1): only another account's copy, or none, is
 * shredded.
 */
internal fun claimOfflineCopy(
    entries: EncryptedEntries,
    s: SchoolSession,
    live: () -> Boolean,
    nowMillis: () -> Long,
    lock: PlatformLock,
    /** The app lock's seal of each copy (D-142, D-400): sealed while the layer is on. */
    seal: CopySeal = CopySeal.Clear,
): OfflineStore? = lock.withLock {
    if (!live()) return@withLock null
    val owner = stableHash(AccountScope.owner(s))
    val kept = entries.read(OWNER)
    when {
        kept.outcome == EntryOutcome.PRESENT && kept.entryText == owner -> Unit
        kept.outcome == EntryOutcome.PRESENT && kept.entryText != null || kept.outcome == EntryOutcome.MISSING -> {
            entries.clear()
            if (!entries.put(OWNER, owner)) return@withLock null
        }
        else -> return@withLock null
    }
    OwnedOfflineCopy(entries, owner, live, nowMillis, lock, seal)
}

private class OwnedOfflineCopy(
    private val entries: EncryptedEntries,
    private val owner: String,
    private val live: () -> Boolean,
    private val nowMillis: () -> Long,
    private val lock: PlatformLock,
    private val seal: CopySeal,
) : OfflineStore {
    /** An answer that lands after sign-out, or after another account claimed the copy, reads and writes nothing. */
    private fun mine(): Boolean = live() && entries.found(OWNER) == owner

    override fun read(name: String): String? = lock.withLock {
        if (mine()) entries.found(COPY + name)?.let { seal.copyFromStore(COPY + name, it) } else null
    }

    override fun write(name: String, value: String) {
        lock.withLock {
            // When the copy was last written, so a copy no one signs in to read again can go after 7 days (D-139).
            // With the app lock on, each copy is sealed under its key too (D-142): not written while locked.
            val kept = seal.copyToStore(COPY + name, value)
            if (mine() && kept != null && entries.put(COPY + name, kept)) entries.put(WRITTEN, nowMillis().toString())
        }
    }

    override fun clear() {
        lock.withLock { if (mine()) entries.clear() }
    }
}

private const val OWNER = "owner"
private const val COPY = "copy:"
private const val WRITTEN = "written"
