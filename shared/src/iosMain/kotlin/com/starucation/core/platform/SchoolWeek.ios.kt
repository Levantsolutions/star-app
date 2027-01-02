package com.starucation.core.platform

import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarIdentifierGregorian
import platform.Foundation.NSLocale
import platform.Foundation.currentLocale

/**
 * The school's first weekday by Foundation's CLDR data (I10b, D-373): the tag's locale when [weekTagUsable] reads a
 * language from it (the common rule, so the fallback is Android's), else the phone's, in the Gregorian calendar, as
 * ISO. The only home of Foundation's calendar and locale names in the app's Kotlin (the privacy gate holds it).
 */
actual fun schoolWeekStart(tag: String?): Int {
    val locale = tag?.takeIf(::weekTagUsable)?.let { NSLocale(localeIdentifier = it) } ?: NSLocale.currentLocale
    val calendar = NSCalendar(calendarIdentifier = NSCalendarIdentifierGregorian) ?: return MONDAY
    calendar.locale = locale
    return isoWeekdayOfFoundation(calendar.firstWeekday.toInt())
}

/** ISO Monday, should Foundation give no Gregorian calendar (it always does). */
private const val MONDAY = 1
