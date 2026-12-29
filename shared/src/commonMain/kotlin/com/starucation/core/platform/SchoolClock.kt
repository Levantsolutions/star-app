package com.starucation.core.platform

import com.starucation.core.format.epochDayToDate
import com.starucation.core.model.CalendarDate

/**
 * The time where the school is (step I3d, D-309): "now", the date and the time of day in the school's IANA time zone,
 * and the instant of a school-time "HH:mm" on a day, as the platform writes it. A zone that is null or unknown means
 * the device's own zone, as before (contract v1 does not send the zone; the capability answer will, school.timeZone).
 * Zone rules come from the platform: `java.time` on Android, `NSTimeZone` and `NSCalendar` on iOS.
 */
interface SchoolClock {
    /** Milliseconds since 1970, UTC. */
    fun nowMillis(): Long

    /** Today's date in [zone]. */
    fun today(zone: String?): CalendarDate

    /** The time of day in [zone] as "HH:mm", Western digits. */
    fun timeOfDay(zone: String?): String

    /** The hour of day, 0 to 23, in the device's zone (the greeting). */
    fun hourOfDay(): Int

    /**
     * The instant of [clock] ("HH:mm") on [day] in [zone], as `YYYY-MM-DDThh:mm:ssZ`. A time the zone skips (a
     * daylight-saving gap) or repeats may resolve differently on Android and iOS; school times do not fall there.
     */
    fun instantOf(zone: String?, day: CalendarDate, clock: String): String
}

/** A school clock whose "now" is [nowMillis]: the real time in the app, a fixed one in tests. */
expect fun schoolClockAt(nowMillis: () -> Long): SchoolClock

/** Milliseconds since 1970 from the platform's clock. */
expect fun systemNowMillis(): Long

/** The school clock on the real time. */
fun systemSchoolClock(): SchoolClock = schoolClockAt(::systemNowMillis)

/** [millis] as `YYYY-MM-DDThh:mm:ssZ`, whole seconds, as `java.time.Instant` writes a whole-second instant. */
fun isoUtcSeconds(millis: Long): String {
    val day = epochDayToDate(millis.floorDiv(MILLIS_PER_DAY))
    val secondOfDay = millis.mod(MILLIS_PER_DAY) / MILLIS_PER_SECOND_L
    val h = secondOfDay / SECONDS_PER_HOUR
    val m = secondOfDay % SECONDS_PER_HOUR / SECONDS_PER_MINUTE
    val s = secondOfDay % SECONDS_PER_MINUTE
    return "${day.iso()}T${two(h)}:${two(m)}:${two(s)}Z"
}

private fun two(n: Long): String = n.toString().padStart(2, '0')

private const val MILLIS_PER_DAY = 86_400_000L
private const val MILLIS_PER_SECOND_L = 1_000L
private const val SECONDS_PER_HOUR = 3_600L
private const val SECONDS_PER_MINUTE = 60L
