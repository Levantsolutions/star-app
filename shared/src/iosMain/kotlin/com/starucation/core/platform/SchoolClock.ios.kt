package com.starucation.core.platform

import com.starucation.core.model.CalendarDate
import kotlin.math.roundToLong
import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarIdentifierGregorian
import platform.Foundation.NSCalendarUnitDay
import platform.Foundation.NSCalendarUnitHour
import platform.Foundation.NSCalendarUnitMinute
import platform.Foundation.NSCalendarUnitMonth
import platform.Foundation.NSCalendarUnitYear
import platform.Foundation.NSDate
import platform.Foundation.NSDateComponents
import platform.Foundation.NSTimeZone
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.localTimeZone
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.timeZoneWithName

/** The school clock on Foundation (D-309): zone rules from `NSTimeZone`, fields from a Gregorian `NSCalendar`. */
private class FoundationSchoolClock(private val now: () -> Long) : SchoolClock {
    override fun nowMillis(): Long = now()

    override fun today(zone: String?): CalendarDate {
        val c = calendar(zoneOf(zone)).components(NSCalendarUnitYear or NSCalendarUnitMonth or NSCalendarUnitDay, fromDate = date(now()))
        return CalendarDate(c.year.toInt(), c.month.toInt(), c.day.toInt())
    }

    override fun timeOfDay(zone: String?): String {
        val c = calendar(zoneOf(zone)).components(NSCalendarUnitHour or NSCalendarUnitMinute, fromDate = date(now()))
        return c.hour.toString().padStart(2, '0') + ":" + c.minute.toString().padStart(2, '0')
    }

    override fun hourOfDay(): Int = calendar(NSTimeZone.localTimeZone).component(NSCalendarUnitHour, fromDate = date(now())).toInt()

    override fun instantOf(zone: String?, day: CalendarDate, clock: String): String {
        val m = CLOCK.matchEntire(clock) ?: throw IllegalArgumentException("not a clock time")
        val (hour, minute) = m.groupValues[1].toInt() to m.groupValues[2].toInt()
        require(hour <= MAX_HOUR && minute <= MAX_MINUTE) { "not a clock time" }
        val (y, mo, d) = Triple(day.year.toLong(), day.month.toLong(), day.day.toLong())
        val (h, mi) = hour.toLong() to minute.toLong()
        val parts = NSDateComponents().apply {
            this.year = y
            this.month = mo
            this.day = d
            this.hour = h
            this.minute = mi
            this.second = 0L
        }
        val at = calendar(zoneOf(zone)).dateFromComponents(parts) ?: throw IllegalArgumentException("not a time in that zone")
        return isoUtcSeconds((at.timeIntervalSince1970 * MILLIS_PER_SECOND).roundToLong())
    }

    private fun zoneOf(zone: String?): NSTimeZone = zone?.let { NSTimeZone.timeZoneWithName(it) } ?: NSTimeZone.localTimeZone

    private fun calendar(zone: NSTimeZone): NSCalendar =
        (NSCalendar.calendarWithIdentifier(NSCalendarIdentifierGregorian) ?: error("no Gregorian calendar")).also { it.timeZone = zone }

    private fun date(millis: Long): NSDate = NSDate.dateWithTimeIntervalSince1970(millis / MILLIS_PER_SECOND)
}

actual fun schoolClockAt(nowMillis: () -> Long): SchoolClock = FoundationSchoolClock(nowMillis)

actual fun systemNowMillis(): Long = (NSDate().timeIntervalSince1970 * MILLIS_PER_SECOND).roundToLong()

private val CLOCK = Regex("^([0-9]{2}):([0-9]{2})$")
private const val MAX_HOUR = 23
private const val MAX_MINUTE = 59
private const val MILLIS_PER_SECOND = 1_000.0
