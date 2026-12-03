package com.starucation.core.format

import com.starucation.core.model.CalendarDate

/** Days since 1970-01-01 for a calendar date (proleptic Gregorian). Zone-free by construction. */
fun CalendarDate.toEpochDay(): Long {
    val y = if (month <= 2) year - 1L else year.toLong()
    val era = (if (y >= 0) y else y - 399) / 400
    val yoe = y - era * 400
    val m = month.toLong()
    val doy = (153 * (if (m > 2) m - 3 else m + 9) + 2) / 5 + day - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era * 146097 + doe - 719468
}

fun epochDayToDate(epochDay: Long): CalendarDate {
    val z = epochDay + 719468
    val era = (if (z >= 0) z else z - 146096) / 146097
    val doe = z - era * 146097
    val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
    val y = yoe + era * 400
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val d = (doy - (153 * mp + 2) / 5 + 1).toInt()
    val m = (if (mp < 10) mp + 3 else mp - 9).toInt()
    return CalendarDate((if (m <= 2) y + 1 else y).toInt(), m, d)
}

fun CalendarDate.plusDays(days: Int): CalendarDate = epochDayToDate(toEpochDay() + days)

/** ISO day of week, Monday = 1 ... Sunday = 7. */
fun CalendarDate.isoDayOfWeek(): Int = (((toEpochDay() + 3) % 7 + 7) % 7).toInt() + 1

/**
 * Month names in the user's language, from the wording catalogue (never a fixed
 * locale). Twelve entries, January first.
 */
data class MonthNames(val short: List<String>) {
    init { require(short.size == 12) }
}

/**
 * Formats a calendar date with the month as a word, e.g. "2 Sep 2026" (section 12).
 * Day-month-year order with the month as a word reads the same for every school,
 * and digits follow the school's numbering setting.
 */
fun formatCalendarDate(date: CalendarDate, months: MonthNames, digits: Digits = Digits.LATIN): String =
    digits.apply("${date.day} ${months.short[date.month - 1]} ${date.year}")
