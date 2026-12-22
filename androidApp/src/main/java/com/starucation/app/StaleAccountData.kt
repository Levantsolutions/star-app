package com.starucation.app

import com.starucation.app.platform.SecureStore
import com.starucation.core.fees.HeldCheckout

/**
 * What a 401 left on the phone with no sign-in since (D-139, MASVS-GAP-8). The offline copy and the checkouts are kept
 * after a 401 so the same person finds them when they sign in again (D-113, D-131); they are not kept for ever.
 */
internal object StaleAccountData {
    /** The entry beside the offline copy that holds when the copy was last written (sealed like the copy). */
    const val WRITTEN = "written"

    /** The offline copy of a person who has not signed in again is kept this long after its last write. */
    const val OFFLINE_MAX_AGE_MILLIS = 7L * 24 * 60 * 60 * 1000

    /** True when a copy last written at [writtenAt] is too old, or dated ahead of [nowMillis] (the clock moved back). */
    fun offlineTooOld(writtenAt: Long, nowMillis: Long): Boolean = nowMillis - writtenAt !in 0..OFFLINE_MAX_AGE_MILLIS

    /**
     * Run when the app starts with no session that can be used (after a 401, or an expired one), before anyone signs
     * in: the offline copy goes once it is too old, and checkouts past their own 24 hours (D-113) go. A copy written
     * before this check existed has no time beside it; its time starts now.
     */
    fun sweep(offline: SecureStore, checkouts: SecureStore, nowMillis: Long, isSealed: (String) -> Boolean = { false }) {
        if (offline.read("owner") != null) {
            val written = offline.read(WRITTEN)?.toLongOrNull()
            when {
                written == null -> offline.write(WRITTEN, nowMillis.toString())
                offlineTooOld(written, nowMillis) -> offline.clear()
            }
        }
        // Sealed under the app lock (D-154): unreadable here; the lock's own wipe removes it when its key goes.
        val held = checkouts.read("held")?.takeUnless(isSealed) ?: return
        val kept = HeldCheckout.decode(held, nowMillis)
        if (kept.isEmpty()) checkouts.delete("held") else checkouts.write("held", HeldCheckout.encode(kept))
    }
}
