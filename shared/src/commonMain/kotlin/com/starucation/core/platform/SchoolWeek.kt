package com.starucation.core.platform

/**
 * The first day of the school's week, ISO (Monday 1 to Sunday 7), from the school's locale tag (the capability
 * answer's `school.locale`) by the platform's own CLDR data (I10b, D-373): java.time's WeekFields on Android, exactly
 * as Android's Timetable reads it, and Foundation's Gregorian calendar on iOS. A tag no language can be read from
 * ([weekTagUsable] false), and no tag, take the phone's locale, on both platforms alike.
 */
expect fun schoolWeekStart(tag: String?): Int

/**
 * Whether [tag] gives a language, as `java.util.Locale.forLanguageTag(tag).language` is not empty (the liaison's ruling
 * 1 on I10b): its first subtag is two to eight ASCII letters and not the lower-case `und`, or it is one of the
 * irregular `i-` tags java.time maps to a language. Foundation reads almost any text as a locale, so iOS asks this
 * rule, not Foundation, whether to fall back; a JVM test holds it to forLanguageTag over a large set of tags.
 */
fun weekTagUsable(tag: String?): Boolean {
    if (tag == null) return false
    // ASCII only, as java.util.Locale matches these tags: Kotlin's lowercase() would make the Kelvin sign a `k`.
    if (tag.map { if (it in 'A'..'Z') it + ('a' - 'A') else it }.joinToString("") in IRREGULAR_WITH_LANGUAGE) return true
    val first = tag.substringBefore('-')
    return first.length in 2..8 && first.all { it in 'a'..'z' || it in 'A'..'Z' } && first != "und"
}

/** Foundation's `firstWeekday` (Sunday 1 to Saturday 7) as ISO (Monday 1 to Sunday 7). */
fun isoWeekdayOfFoundation(foundationDay: Int): Int = (foundationDay + 5) % 7 + 1

/** The irregular grandfathered tags java.time gives a language (i-enochian has none, so it is not here). */
private val IRREGULAR_WITH_LANGUAGE = setOf(
    "i-ami", "i-bnn", "i-default", "i-hak", "i-klingon", "i-lux", "i-mingo", "i-navajo", "i-pwn", "i-tao", "i-tay", "i-tsu",
)
