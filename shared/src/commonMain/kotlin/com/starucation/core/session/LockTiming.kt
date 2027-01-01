package com.starucation.core.session

/** After this long in the background the app locks (PROMPT.md 11, D-129). */
const val LOCK_AFTER_MILLIS = 5 * 60 * 1000L

/**
 * Whether the app has been away long enough to lock (D-129), lifted from Android's MainActivity for both platforms
 * (I5f2a, D-333) with the expression unchanged: [at] is when the app went to the background, 0 when it has not; [now]
 * the wall clock. A clock set backwards counts as away, so changing the time cannot skip the lock.
 */
fun lockDue(at: Long, now: Long): Boolean = at != 0L && (now - at >= LOCK_AFTER_MILLIS || now < at)
