package com.starucation.core.platform

import com.starucation.core.format.epochDayToDate
import com.starucation.core.format.toEpochDay
import com.starucation.core.model.CalendarDate
import kotlin.math.floor
import platform.Foundation.NSDate
import platform.Foundation.NSTimeZone
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.knownTimeZoneNames
import platform.Foundation.localTimeZone
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.timeZoneWithName

/**
 * The school clock on Foundation (D-309). Only the zone's offset from UTC comes from `NSTimeZone`; the date and the
 * time are worked out here from that offset, so no calendar or locale setting of the device can change them, and a
 * skipped or repeated time resolves as `java.time` resolves it on Android.
 */
private class FoundationSchoolClock(private val now: () -> Long) : SchoolClock {
    override fun nowMillis(): Long = now()

    override fun today(zone: String?): CalendarDate = epochDayToDate(localMillis(nowZoneOf(zone)).floorDiv(MILLIS_PER_DAY))

    override fun timeOfDay(zone: String?): String {
        val minute = localMillis(nowZoneOf(zone)).mod(MILLIS_PER_DAY) / MILLIS_PER_MINUTE
        return clockText(minute / MINUTES_PER_HOUR, minute % MINUTES_PER_HOUR)
    }

    override fun hourOfDay(): Int = (localMillis(NSTimeZone.localTimeZone).mod(MILLIS_PER_DAY) / MILLIS_PER_HOUR).toInt()

    override fun instantOf(zone: String?, day: CalendarDate, clock: String): String {
        val tz = nowZoneOf(zone)
        val local = day.toEpochDay() * SECONDS_PER_DAY + clockMinutes(clock) * SECONDS_PER_MINUTE
        // The offsets a day either side; at most one change falls between them. Both fit in a repeated hour: the
        // earlier offset wins. Neither fits in a skipped hour: the earlier offset again, which moves the time later
        // by the gap. Both as java.time's ZonedDateTime.of does.
        val before = offsetSeconds(tz, local - SECONDS_PER_DAY)
        val after = offsetSeconds(tz, local + SECONDS_PER_DAY)
        val offset = if (offsetSeconds(tz, local - before) != before && offsetSeconds(tz, local - after) == after) after else before
        return isoUtcSeconds((local - offset) * MILLIS_PER_SECOND)
    }

    override fun momentOf(iso: String, zone: String?): SchoolMoment? {
        val local = wallMillis(zoneOf(zone) ?: return null, parseIsoInstantMillis(iso) ?: return null)
        val minute = local.mod(MILLIS_PER_DAY) / MILLIS_PER_MINUTE
        return SchoolMoment(epochDayToDate(local.floorDiv(MILLIS_PER_DAY)), clockText(minute / MINUTES_PER_HOUR, minute % MINUTES_PER_HOUR))
    }

    private fun localMillis(tz: NSTimeZone): Long = wallMillis(tz, now())

    /** The zone of a "now" reading: the device's for a zone not known or refused (D-371's known limit). */
    private fun nowZoneOf(zone: String?): NSTimeZone = zoneOf(zone) ?: NSTimeZone.localTimeZone

    /**
     * The school's zone by the common rule (D-371): the device's when none is known, the named zone when Foundation
     * knows it by exactly that name, and none otherwise, so a refused text never reads as the device's zone. Exactly:
     * the name is one of Foundation's known names (an exact-case list, so a look-up that finds a zone file on a
     * case-insensitive disk cannot pass `Europe/PARIS`) and the zone's own name equals it (so a renamed link is
     * refused), as java.time refuses both. "UTC" is kept whatever Foundation names it (it may say "GMT"): offset 0.
     */
    private fun zoneOf(zone: String?): NSTimeZone? = when (val read = readSchoolZone(zone)) {
        SchoolZone.Phone -> NSTimeZone.localTimeZone
        is SchoolZone.Named -> if (read.id == "UTC" || NSTimeZone.knownTimeZoneNames.any { it == read.id }) {
            NSTimeZone.timeZoneWithName(read.id)?.takeIf { it.name == read.id || read.id == "UTC" }
        } else {
            null
        }
        SchoolZone.Refused -> null
    }
}

/** [millis] on the wall clock of [tz]: the instant plus the zone's offset at that instant. */
private fun wallMillis(tz: NSTimeZone, millis: Long): Long = millis + offsetSeconds(tz, millis.floorDiv(MILLIS_PER_SECOND)) * MILLIS_PER_SECOND

/** The zone's offset from UTC, in seconds, at [epochSecond]. */
private fun offsetSeconds(tz: NSTimeZone, epochSecond: Long): Long =
    tz.secondsFromGMTForDate(NSDate.dateWithTimeIntervalSince1970(epochSecond.toDouble())).toLong()

actual fun schoolClockAt(nowMillis: () -> Long): SchoolClock = FoundationSchoolClock(nowMillis)

actual fun systemNowMillis(): Long = floor(NSDate().timeIntervalSince1970 * MILLIS_PER_SECOND).toLong()

private const val MILLIS_PER_SECOND = 1_000L
private const val MILLIS_PER_MINUTE = 60_000L
private const val MILLIS_PER_HOUR = 3_600_000L
private const val MILLIS_PER_DAY = 86_400_000L
private const val SECONDS_PER_MINUTE = 60L
private const val SECONDS_PER_DAY = 86_400L
private const val MINUTES_PER_HOUR = 60L
