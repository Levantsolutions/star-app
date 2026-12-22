package com.starucation.app

import com.starucation.app.platform.ExposedToken
import com.starucation.app.platform.SecureStore
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.session.PendingSignOuts
import kotlin.concurrent.withLock
import kotlinx.coroutines.CancellationException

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
 * whose key was in the clear is sent once to the existing sign-out call ([endSessions]: every session of that token
 * ended, on the one host), never used to sign in or read anything, and then forgotten whatever the answer. When the
 * call cannot be made (offline, or any answer but a 401), the token is sealed again as a pending sign-out
 * ([keepForRetry], a Keystore-backed store; false when that store cannot keep it either), so the start-up retry sends
 * it later. A token that cannot be kept is dropped and counted in [dropped]: it expires on the platform by itself.
 * Runs off the main thread (the caller's IO scope). Tokens are never printed.
 */
internal class ExposedTokens(
    private val endSessions: suspend (token: String) -> ApiResult<Unit>,
    private val keepForRetry: (token: String) -> Boolean,
) {
    /** Tokens that could neither be ended nor kept for a retry in this run (a count only, nothing of the token). */
    private val droppedCount = java.util.concurrent.atomic.AtomicInteger()
    val dropped: Int get() = droppedCount.get()

    suspend fun end(tokens: List<ExposedToken>) = tokens.forEach { end(it) }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun end(exposed: ExposedToken) {
        val token = exposed.take() ?: return
        val outcome = try {
            exposedTokenOutcome(endSessions(token))
        } catch (e: CancellationException) {
            keep(token)
            throw e
        } catch (ignored: Exception) {
            ExposedTokenOutcome.RETRY_LATER
        }
        if (outcome == ExposedTokenOutcome.RETRY_LATER) keep(token)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun keep(token: String) {
        val kept = try { keepForRetry(token) } catch (ignored: Exception) { false }
        if (!kept) droppedCount.incrementAndGet()
    }
}

/**
 * The pending sign-out store and its lock (D-030). A store that refused its key stays unavailable for the run, so an
 * exposed token kept for a retry goes into a fresh store made by [make] (a new key, wrapped by the Keystore when it
 * works), which then replaces it for every later use in this run (D-139).
 */
internal class PendingStore(private val make: () -> SecureStore) {
    val lock = java.util.concurrent.locks.ReentrantLock()

    @Volatile var store: SecureStore = make()
        private set

    /** Seals [token] as a pending sign-out; false when it cannot be kept (the fresh store refused its key too). */
    @Suppress("TooGenericExceptionCaught")
    fun keep(token: String): Boolean = lock.withLock {
        // The current store may find its key in the clear only now, at this write: then one fresh store is tried.
        repeat(2) {
            if (store.refused) store = make()
            val s = store
            try {
                s.write(ENTRY, PendingSignOuts.add(s.read(ENTRY), token))
                return@withLock true
            } catch (ignored: Exception) {
                if (!s.refused || it == 1) return@withLock false // failing now, or the fresh store refused too
            }
        }
        false
    }

    companion object {
        const val ENTRY = "pending-sign-out"
    }
}
