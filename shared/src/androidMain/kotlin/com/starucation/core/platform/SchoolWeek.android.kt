package com.starucation.core.platform

import java.time.temporal.WeekFields
import java.util.Locale

/**
 * Android's Timetable rule (Timetable.kt's weekStartOf, unchanged there): the tag's locale when it gives a language,
 * else the phone's, and WeekFields' first day. [weekTagUsable] is forLanguageTag's language test (a JVM test holds the
 * two equal), so this is weekStartOf exactly.
 */
actual fun schoolWeekStart(tag: String?): Int {
    val locale = tag?.takeIf(::weekTagUsable)?.let { Locale.forLanguageTag(it) } ?: Locale.getDefault()
    return WeekFields.of(locale).firstDayOfWeek.value
}
