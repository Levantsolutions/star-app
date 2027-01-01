package com.starucation.core.platform

import com.starucation.core.format.epochDayToDate
import com.starucation.core.model.CalendarDate

/**
 * The time where the school is (step I3d, D-309): "now", the date and the time of day in the school's IANA time zone,
 * and the instant of a school-time "HH:mm" on a day, as the platform writes it. A zone that is null or unknown means
 * the device's own zone, as before (contract v1 does not send the zone; the capability answer will, school.timeZone).
 * Zone rules come from the platform: `java.time` on Android, `NSTimeZone` on iOS. No locale is used: times are
 * 24-hour "HH:mm" in Western digits, as the app has always shown them, and month names come from the catalogue
 * (formatCalendarDate), never from the device.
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
     * The instant of [clock] ("HH:mm") on [day] in [zone], as `YYYY-MM-DDThh:mm:ssZ`. A time the zone repeats when
     * the clocks go back takes the earlier offset; a time it skips when they go forward moves later by the gap (as
     * `java.time` does, on both platforms).
     */
    fun instantOf(zone: String?, day: CalendarDate, clock: String): String

    /**
     * The school day and clock time of the platform instant [iso] in [zone] (I10-0, D-370): what Android's screens read
     * as `schoolDate` and `schoolClock`, so a date or a time on a card reads as the school means it on both platforms.
     * The text is read by [parseIsoInstantMillis], the one common reader, so both platforms refuse the same texts;
     * null when it reads none. Only the zone's offset at that instant comes from the platform. A zone that is null or
     * unknown is the device's own zone, as for [today].
     */
    fun momentOf(iso: String, zone: String?): SchoolMoment?
}

/** An instant where the school is: its calendar [day] and its clock time "HH:mm", 24-hour, Western digits. */
data class SchoolMoment(val day: CalendarDate, val clock: String)

/** A school clock whose "now" is [nowMillis]: the real time in the app, a fixed one in tests. */
expect fun schoolClockAt(nowMillis: () -> Long): SchoolClock

/** Milliseconds since 1970 from the platform's clock. */
expect fun systemNowMillis(): Long

/** The school clock on the real time. */
fun systemSchoolClock(): SchoolClock = schoolClockAt(::systemNowMillis)

/**
 * [millis] as `java.time.Instant.toString()` writes an instant of millisecond precision (D-314): whole seconds as
 * `YYYY-MM-DDThh:mm:ssZ`, otherwise with `.SSS` before the `Z`.
 */
fun isoUtcMillisText(millis: Long): String {
    val ms = millis.mod(MILLIS_PER_SECOND_L)
    val whole = isoUtcSeconds(millis)
    return if (ms == 0L) whole else whole.dropLast(1) + "." + ms.toString().padStart(3, '0') + "Z"
}

/** [millis] as `YYYY-MM-DDThh:mm:ssZ`, whole seconds, as `java.time.Instant` writes a whole-second instant. */
fun isoUtcSeconds(millis: Long): String {
    val day = epochDayToDate(millis.floorDiv(MILLIS_PER_DAY))
    val secondOfDay = millis.mod(MILLIS_PER_DAY) / MILLIS_PER_SECOND_L
    val h = secondOfDay / SECONDS_PER_HOUR
    val m = secondOfDay % SECONDS_PER_HOUR / SECONDS_PER_MINUTE
    val s = secondOfDay % SECONDS_PER_MINUTE
    return "${day.iso()}T${two(h)}:${two(m)}:${two(s)}Z"
}

/** The minutes after midnight of a strict "HH:mm" (00:00 to 23:59); anything else is refused. */
internal fun clockMinutes(clock: String): Long {
    val m = CLOCK.matchEntire(clock) ?: throw IllegalArgumentException("not a clock time")
    val (hour, minute) = m.groupValues[1].toLong() to m.groupValues[2].toLong()
    require(hour < HOURS_PER_DAY && minute < MINUTES_PER_HOUR) { "not a clock time" }
    return hour * MINUTES_PER_HOUR + minute
}

/** "HH:mm" for an hour and minute, Western digits. */
internal fun clockText(hour: Long, minute: Long): String = "${two(hour)}:${two(minute)}"

private fun two(n: Long): String = n.toString().padStart(2, '0')

private val CLOCK = Regex("^([0-9]{2}):([0-9]{2})$")
private const val HOURS_PER_DAY = 24L
private const val MINUTES_PER_HOUR = 60L
private const val MILLIS_PER_DAY = 86_400_000L
private const val MILLIS_PER_SECOND_L = 1_000L
private const val SECONDS_PER_HOUR = 3_600L
private const val SECONDS_PER_MINUTE = 60L
