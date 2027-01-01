package com.starucation.core.session

import com.starucation.core.api.Refusal
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

// I8s1 (D-337): moved from androidApp's AppLockStores.kt unchanged, so the iOS app's lock (I5f2b) keeps one of these
// for its process as Android does; Android names it through a typealias in its old package.
/** The [WindowTells] of the process (D-227, D-230): the key's closes as locks, and a few ended sessions, newest last. */
class ProcessWindowTells : WindowTells {
    private val windowLockCount = MutableStateFlow(0)

    override val windowLocks: StateFlow<Int> = windowLockCount

    override fun noteWindowLock() = windowLockCount.update { it + 1 }

    private val ends = MutableStateFlow<List<SessionEnd>>(emptyList())

    override val sessionEnds: StateFlow<List<SessionEnd>> = ends

    // A few only (D-230): each window acts on news at once; an older end matches no session still shown. A token's
    // newest end replaces its earlier one; each store-wide end stays its own entry (re-check L4).
    override fun noteSessionEnd(tokenKey: String, cause: SessionEnd.Cause, refusal: Refusal?, account: String?) =
        ends.update { list ->
            val seq = (list.lastOrNull()?.seq ?: 0) + 1
            // A later 401 or expiry of the same token never weakens an earlier sign-out's or refusal's end (review
            // CC-6): its cause, refusal and account are kept.
            // Not for the store-wide end, which every wipe shares: each wipe's own cause and account stand (re-verifier).
            val earlier = list.lastOrNull { it.tokenKey == tokenKey && tokenKey != SessionEnd.WIPED }
                ?.takeIf { it.cause != SessionEnd.Cause.ENDED && cause == SessionEnd.Cause.ENDED }
            val end = earlier?.copy(seq = seq) ?: SessionEnd(seq, tokenKey, cause, refusal, account)
            (list.filter { it.tokenKey != tokenKey || tokenKey == SessionEnd.WIPED } + end).takeLast(ENDS_KEPT)
        }

    private companion object {
        /** How many ended sessions are kept for the other windows (D-230). */
        const val ENDS_KEPT = 8
    }
}
