package com.starucation.core.platform

import com.starucation.core.model.CalendarDate
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The school clock on `java.time` (D-309): the app's earlier code behind the shared interface, with the clock time
 * read as strictly as on iOS. [clock] is the real one in the app and a fixed one in tests.
 */
class JavaTimeSchoolClock(private val clock: Clock = Clock.systemUTC()) : SchoolClock {
    override fun nowMillis(): Long = clock.millis()

    override fun today(zone: String?): CalendarDate =
        LocalDate.now(clock.withZone(zoneOf(zone))).let { CalendarDate(it.year, it.monthValue, it.dayOfMonth) }

    override fun timeOfDay(zone: String?): String =
        LocalTime.now(clock.withZone(zoneOf(zone))).format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))

    override fun hourOfDay(): Int = LocalTime.now(clock.withZone(ZoneId.systemDefault())).hour

    override fun instantOf(zone: String?, day: CalendarDate, clock: String): String {
        val minutes = clockMinutes(clock).toInt()
        val time = LocalTime.of(minutes / MINUTES_PER_HOUR, minutes % MINUTES_PER_HOUR)
        return LocalDate.of(day.year, day.month, day.day).atTime(time).atZone(zoneOf(zone)).toInstant().toString()
    }

    override fun momentOf(iso: String, zone: String?): SchoolMoment? {
        val millis = parseIsoInstantMillis(iso) ?: return null
        val at = Instant.ofEpochMilli(millis).atZone(zoneOf(zone))
        return SchoolMoment(CalendarDate(at.year, at.monthValue, at.dayOfMonth), at.format(CLOCK_TEXT))
    }

    private fun zoneOf(zone: String?): ZoneId = zone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.systemDefault()
}

actual fun schoolClockAt(nowMillis: () -> Long): SchoolClock = JavaTimeSchoolClock(MillisClock(nowMillis, ZoneOffset.UTC))

actual fun systemNowMillis(): Long = System.currentTimeMillis()

/** A `java.time.Clock` whose instant is [nowMillis]. */
private class MillisClock(private val nowMillis: () -> Long, private val zone: ZoneId) : Clock() {
    override fun getZone(): ZoneId = zone
    override fun withZone(zone: ZoneId): Clock = MillisClock(nowMillis, zone)
    override fun instant(): Instant = Instant.ofEpochMilli(nowMillis())
}

private const val MINUTES_PER_HOUR = 60

/** "HH:mm", Western digits, whatever the device's locale. */
private val CLOCK_TEXT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
