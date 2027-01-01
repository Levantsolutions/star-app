package com.starucation.core.session

import com.starucation.core.platform.PlatformLock
import com.starucation.core.platform.hexOf
import com.starucation.core.platform.platformSha256
import kotlin.concurrent.Volatile

// I8s1 (D-337): moved from androidApp (com.starucation.app.SessionSaves) with no change of behavior, over the shared
// PlatformLock; Android passes its one account lock through the shim in its old package.
/**
 * Saves of the session and the wipes that end it, under the graph's one account lock, with a signed-out generation
 * (D-152). A save that runs after its session was wiped (a sign-out, a refused session, a 401, the lock's key gone)
 * writes nothing: before, the app lock switch's save, on its own IO thread (D-142), could land just after a sign-out's
 * wipe and write the session back, leaving the name and school on disk until the next start's 401 (D-144).
 *
 * Every session saved or read is counted in the current generation; a wipe ends the generation, and a session counted
 * in an ended one is never saved again. A new sign-in has a new token, so it is counted in the new generation and saves.
 * Only a one-way hash of each token is kept, in memory, for this run; a new run starts with none ended, and whatever it
 * reads from disk is what the last run left, so nothing of an ended session can come back across a restart either.
 * A session first saved after a wipe (a new sign-in, or a password change's new session still being saved) is not
 * ended by that wipe: the ViewModel's own check after the save removes it when the person has left (D-143).
 * The hashes of ended sessions stay until the process ends: a few per run, at most one per sign-in.
 */
class SessionSaves(private val lock: PlatformLock) {
    /** Hashes of the tokens of the current generation, and of every generation already ended. */
    private val current = HashSet<String>()
    // Read without the lock by [live] (the main thread asks it at a start and an unlock, D-230): never made to wait behind
    // a save's sealing or a wipe's file deletes. Written only under the lock. D-337: a set replaced whole under the lock
    // and read through a volatile reference, in place of the JVM's concurrent set, so a reader without the lock sees
    // every key added before it, as before.
    @Volatile private var ended: Set<String> = emptySet()

    /** Counts [token] in the current generation, unless it was ended: then false, and it stays ended. */
    fun note(token: String): Boolean = lock.withLock {
        val key = key(token)
        if (key in ended) false else { current += key; true }
    }

    /** True while [token]'s session has not been wiped: the checkouts of a wiped session are neither read nor written (D-154). */
    fun live(token: String): Boolean = key(token) !in ended

    /** Runs [write] under the account lock only while [token]'s session has not been wiped; true when it ran. */
    fun save(token: String, write: () -> Unit): Boolean = lock.withLock {
        if (!note(token)) return@withLock false
        write()
        true
    }

    /** Whole-store wipes so far in this run (D-230 re-check HIGH 2): a read that spans one never counts its token live. */
    @Volatile var wipes = 0
        private set

    /**
     * Counts a read's [token] as [note] does, unless a whole-store wipe ran since [wipesAt] (taken before the read opened
     * the session) and the token is not counted in this generation: it was wiped under the read, so it ends instead.
     */
    fun noteRead(token: String, wipesAt: Int): Boolean = lock.withLock {
        val key = key(token)
        if (wipes != wipesAt && key !in current) { ended = ended + key; false } else note(token)
    }

    /** Runs [wipe] under the account lock and ends the generation: no session counted so far is saved again. */
    fun <T> wipe(wipe: () -> T): T = lock.withLock {
        wipes++
        ended = ended + current
        current.clear()
        wipe()
    }

    /**
     * Runs [wipe] under the account lock and ends [token]'s saves only (D-230): a 401 or an expiry ends that token, not a
     * newer session counted since (a sign-in again, a password change's new session).
     */
    fun <T> wipeToken(token: String, wipe: () -> T): T = lock.withLock {
        val key = key(token)
        current -= key
        ended = ended + key
        wipe()
    }

    /** Ends the token whose one-way key ([com.starucation.core.session.Refusals.tokenKey]'s form) is [tokenKey] (D-230). */
    fun endKey(tokenKey: String) = lock.withLock {
        current -= tokenKey
        ended = ended + tokenKey
    }

    private fun key(token: String): String = sha256.hexOf(token)

    /** The platform's SHA-256 (D-308): `MessageDigest` on Android, as before; CryptoKit's on iOS. */
    private val sha256 = platformSha256()
}
