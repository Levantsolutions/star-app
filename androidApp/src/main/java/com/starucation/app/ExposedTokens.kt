package com.starucation.app

import com.starucation.app.platform.ExposedToken
import com.starucation.app.platform.SecureStore
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.session.PendingSignOuts
import kotlin.concurrent.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/** What the platform's answer to ending an exposed token means (D-139). */
internal enum class ExposedTokenOutcome { ENDED, RETRY_LATER }

/** Ended when the platform confirms it, or answers 401 (the token was already invalid); anything else is tried later. */
internal fun exposedTokenOutcome(result: ApiResult<Unit>): ExposedTokenOutcome = when {
    result is ApiResult.Ok -> ExposedTokenOutcome.ENDED
    (result as? ApiResult.Failed)?.error == ApiError.SignInAgain -> ExposedTokenOutcome.ENDED
    else -> ExposedTokenOutcome.RETRY_LATER
}

/**
 * An exposed token is ended, not trusted (D-139, MASVS-GAP-5). A session or pending sign-out token found in a store
 * whose key was in the clear is first sealed as a pending sign-out ([keepFirst], before the refused store deletes its
 * key and entries, so a stop at any point loses none), then sent once to the existing sign-out call ([end]: every
 * session of that token ended, on the one host), never used to sign in or read anything. A confirmed end (or a 401)
 * drops it from the pending sign-outs; any other answer leaves it there for the start-up retry. When no pending store
 * can keep it (the Keystore fails for the fresh store too), it is ended all the same and, if that fails, sealed once
 * more if a store works by then, or dropped: it expires on the platform by itself. Tokens are never printed.
 */
internal class ExposedTokens(
    private val endSessions: suspend (token: String) -> ApiResult<Unit>,
    private val keepPending: (token: String) -> Boolean,
    private val dropPending: (token: String) -> Unit,
) {
    /** A token taken from a refused store, and whether it is sealed as a pending sign-out. Read once; never printed. */
    class Held internal constructor(value: String, val kept: Boolean) {
        private var value: String? = value

        @Synchronized fun take(): String? = value.also { this.value = null }

        override fun toString() = "Held(kept=$kept)"
    }

    /** Before the refused store deletes anything: each token sealed as a pending sign-out by [keep]. No network. */
    fun keepFirst(tokens: List<ExposedToken>, keep: (String) -> Boolean = keepPending): List<Held> =
        tokens.mapNotNull { exposed -> exposed.take()?.let { Held(it, safely { keep(it) }) } }

    /** After the refused store deleted its key and entries: each token ended, off the main thread. */
    suspend fun end(held: List<Held>) = held.forEach { end(it) }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun end(held: Held) {
        val token = held.take() ?: return
        val outcome = try {
            exposedTokenOutcome(endSessions(token))
        } catch (e: CancellationException) {
            if (!held.kept) safely { keepPending(token) }
            throw e
        } catch (ignored: Exception) {
            ExposedTokenOutcome.RETRY_LATER
        }
        when {
            outcome == ExposedTokenOutcome.ENDED && held.kept -> safely { dropPending(token); true }
            // The fallback when no store could keep it first: sealed now if one can, otherwise dropped.
            outcome == ExposedTokenOutcome.RETRY_LATER && !held.kept -> safely { keepPending(token) }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private inline fun safely(block: () -> Boolean): Boolean = try { block() } catch (ignored: Exception) { false }
}

/**
 * The pending sign-out stores and their lock (D-030). Two slots, [MAIN] and [SPARE], each with its own key, so the
 * tokens of a slot that refuses its key go into the other one before that slot deletes anything (D-139). New sign-outs
 * go into the slot last written; a refused slot stays unavailable for the run until a write makes it again with [make]
 * (a new key, wrapped by the Keystore when it works). Every read and write of a slot is under [lock].
 */
internal class PendingStore(private val make: (slot: String) -> SecureStore) {
    val lock = java.util.concurrent.locks.ReentrantLock()

    private val slots = mutableMapOf(MAIN to make(MAIN), SPARE to make(SPARE))
    @Volatile private var current = MAIN
    /** Slots in the middle of their refusal: never a target, the store would be opened again from inside its own opening. */
    private val refusing = mutableSetOf<String>()

    /** The slot new sign-outs go into. */
    val store: SecureStore get() = lock.withLock { slots.getValue(current) }

    /** Runs [block] while [slot] refuses its key: its tokens can only go into the other slot. */
    fun <T> whileRefusing(slot: String, block: () -> T): T = lock.withLock {
        refusing += slot
        try { block() } finally { refusing -= slot }
    }

    /** Seals [token] as a pending sign-out; false when it cannot be kept (both slots refused, or the Keystore failing). */
    @Suppress("TooGenericExceptionCaught")
    fun keep(token: String): Boolean = lock.withLock {
        for (slot in listOf(current, other(current))) {
            if (slot in refusing) continue
            // A slot that refused earlier has lost its key and entries: a fresh store, with a new key.
            if (slots.getValue(slot).refused) slots[slot] = make(slot)
            val s = slots.getValue(slot)
            try {
                s.write(ENTRY, PendingSignOuts.add(s.read(ENTRY), token))
                current = slot
                return@withLock true
            } catch (ignored: Exception) {
                if (!s.refused) return@withLock false // failing now (D-129): not a refusal, the other slot is not tried
            }
        }
        false
    }

    /** Every pending sign-out in both slots; an entry with none in it is removed. */
    fun tokens(): List<String> = lock.withLock {
        SLOTS.flatMap { slot ->
            val s = slots.getValue(slot)
            val text = s.read(ENTRY)
            PendingSignOuts.decode(text).also { if (text != null && it.isEmpty()) s.delete(ENTRY) }
        }.distinct()
    }

    /** Removes [token] from both slots (the platform confirmed its end, or it was already invalid). */
    fun drop(token: String) = lock.withLock {
        SLOTS.forEach { slot ->
            val s = slots.getValue(slot)
            val text = s.read(ENTRY) ?: return@forEach
            PendingSignOuts.remove(text, token)?.let { s.write(ENTRY, it) } ?: s.delete(ENTRY)
        }
    }

    private fun other(slot: String) = if (slot == MAIN) SPARE else MAIN

    companion object {
        const val ENTRY = "pending-sign-out"
        const val MAIN = "pending"
        /** Not "pending-…": a store's files are "<name>-<hash>", and MAIN's refusal deletes every "pending-" file. */
        const val SPARE = "pending2"
        private val SLOTS = listOf(MAIN, SPARE)
    }
}

/**
 * Sign-out calls still on their way (D-139). The platform's sign-out ends every session of the account, so a sign-in
 * made while one runs would be ended with it: the ViewModel waits for [awaitSettled] (bounded) before signing in.
 */
internal class SignOutGate {
    private val running = MutableStateFlow(0)

    fun begin() = running.update { it + 1 }

    fun done() = running.update { (it - 1).coerceAtLeast(0) }

    suspend fun awaitSettled() { running.first { it == 0 } }

    /** Runs [block] on [scope] (IO) while it is counted. */
    fun launch(scope: CoroutineScope, block: suspend () -> Unit) {
        begin()
        scope.launch(Dispatchers.IO) { try { block() } finally { done() } }
    }
}

/**
 * Tokens found under a refused key (D-139), from the session store ([keep]'s `from` null) or a pending slot (`from`).
 * First, before that store deletes anything, each is sealed as a pending sign-out (never in the slot that is refusing),
 * so a stop from then on loses none. The end given back runs once the key and entries are gone: the sign-out call only,
 * off the main thread and never blocking the start, counted by [gate] so a sign-in waits for it.
 */
internal class ExposedEnding(
    private val tokens: ExposedTokens,
    private val pending: PendingStore,
    private val gate: SignOutGate,
    private val scope: CoroutineScope,
) {
    fun keep(exposed: List<ExposedToken>, from: String?): () -> Unit {
        val held = if (from == null) tokens.keepFirst(exposed) else pending.whileRefusing(from) { tokens.keepFirst(exposed) }
        return { gate.launch(scope) { tokens.end(held) } }
    }
}
