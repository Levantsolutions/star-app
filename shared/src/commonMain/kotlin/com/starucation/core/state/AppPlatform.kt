package com.starucation.core.state

import com.starucation.core.model.CalendarDate
import com.starucation.core.offline.StoreThread
import com.starucation.core.platform.SchoolClock
import com.starucation.core.platform.systemNowMillis
import com.starucation.core.platform.systemSchoolClock

/**
 * What [AppModel] needs that only the platform knows (I3i, D-314): Android passes the same functions its `AppViewModel`
 * called, so its behaviour is unchanged.
 */
class AppPlatform(
    /** Where the offline store encrypts, writes, reads and decrypts (PERF-6): the IO threads. */
    val storeThread: StoreThread,
    /**
     * The safeguarding concern being written goes (journey 14.7): at sign-out, the demo, Welcome, another person. The
     * draft itself never leaves the platform's own holder; only its clear is called from here.
     */
    val clearConcern: () -> Unit,
    /** The calendar day of a platform instant in the school's zone, the phone's when unknown; null when not an instant. */
    val schoolDay: (iso: String, zone: String?) -> CalendarDate?,
    /** Whether this build offers the demo. */
    val demoEnabled: Boolean,
    /** Milliseconds since 1970. */
    val now: () -> Long = ::systemNowMillis,
    /**
     * The school clock behind the demo's "today", its times of day and its instants (D-309, D-350): the system's by
     * default on both platforms; a test passes a fixed one, so what the demo draws is the same on every run.
     */
    val schoolClock: SchoolClock = systemSchoolClock(),
)
