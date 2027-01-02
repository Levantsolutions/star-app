package com.starucation.core.platform

/**
 * The first day of the school's week, ISO (Monday 1 to Sunday 7), from the school's locale tag (the capability
 * answer's `school.locale`) by the app's own table, the same on every phone (I10b, D-373, the liaison's ruling on G13
 * attempt 2): the tag's region in [WEEK_FIRST_DAY_CLDR49], else Monday, CLDR's "001". A tag with no region, a tag no
 * language can be read from ([weekTagUsable] false, "und" included) and no tag all read Monday. No phone data is read:
 * the platform's school locales are ten tags that each carry a region, so a school's week never depends on a phone's
 * CLDR copy, which is how iOS 18.5 and JDK 21 came to disagree on the Emirates (run 53272194326).
 */
fun schoolWeekStart(tag: String?): Int = weekRegion(tag)?.let { WEEK_FIRST_DAY_CLDR49[it] } ?: MONDAY

/**
 * Whether [tag] gives a language, as `java.util.Locale.forLanguageTag(tag).language` is not empty: its first subtag is
 * two to eight ASCII letters and not the lower-case `und`, or it is one of the twelve irregular `i-` tags java.time maps
 * to a language. A JVM test holds it to forLanguageTag over a large set of tags.
 */
fun weekTagUsable(tag: String?): Boolean {
    if (tag == null) return false
    // ASCII only, as java.util.Locale matches these tags: Kotlin's lowercase() would make the Kelvin sign a `k`.
    if (asciiLower(tag) in IRREGULAR_WITH_LANGUAGE) return true
    val first = tag.substringBefore('-')
    return first.length in 2..8 && first.all(::isAsciiLetter) && first != "und"
}

/**
 * [tag]'s region, upper-cased, as `java.util.Locale.forLanguageTag(tag).country` reads it (a JVM test holds the two
 * equal over a large set of tags), or null when it has none or gives no language: the language, then up to three
 * extlangs (three letters each, after a language of any length, as java.util.Locale reads them), an optional four-letter
 * script, then a region of two letters or three digits. A grandfathered tag reads as java.time maps it. Extensions (`-u-fw-` among them) are not read.
 */
fun weekRegion(tag: String?): String? {
    if (tag == null || !weekTagUsable(tag)) return null
    val lower = asciiLower(tag)
    // "und" in any letter case has no region (the liaison's ruling on attempt 2), where java.util.Locale keeps "UND"
    if (lower.substringBefore('-') == "und") return null
    GRANDFATHERED_REGION[lower]?.let { return it.ifEmpty { null } }
    if (lower.startsWith("i-")) return null
    val parts = tag.split('-')
    var at = 1
    // up to three extlangs, after a language of any length, as java.util.Locale's parser reads them
    var extlangs = 0
    while (at < parts.size && extlangs < 3 && parts[at].length == 3 && parts[at].all(::isAsciiLetter)) {
        at++; extlangs++
    }
    if (at < parts.size && parts[at].length == 4 && parts[at].all(::isAsciiLetter)) at++
    val region = parts.getOrNull(at) ?: return null
    return when {
        region.length == 2 && region.all(::isAsciiLetter) -> asciiUpper(region)
        region.length == 3 && region.all { it in '0'..'9' } -> region
        else -> null
    }
}

/** ISO Monday, CLDR's "001": a region not in the table, and every tag with no region. */
const val MONDAY = 1

/**
 * CLDR 49.0's weekData firstDay for every ISO region whose week does not start on Monday, region by region (ICU4J 79.1's
 * `Calendar.getWeekDataForRegion(region).firstDayOfWeek`, read locally on 2 Jan 2027, no dependency; D-373): 71
 * regions, 5 Friday, 6 Saturday, 7 Sunday. It equals JDK 21's WeekFields for every ISO region but AE (Saturday there,
 * Monday here) and IS (Monday there, Sunday here). commonTest pins every entry, its size and the default.
 */
val WEEK_FIRST_DAY_CLDR49: Map<String, Int> = mapOf(
    "AF" to 6, "AG" to 7, "AS" to 7, "BD" to 7, "BH" to 6, "BR" to 7, "BS" to 7, "BT" to 7, "BW" to 7, "BZ" to 7,
    "CA" to 7, "CO" to 7, "DJ" to 6, "DM" to 7, "DO" to 7, "DZ" to 6, "EG" to 6, "ET" to 7, "GT" to 7, "GU" to 7,
    "HK" to 7, "HN" to 7, "ID" to 7, "IL" to 7, "IN" to 7, "IQ" to 6, "IR" to 6, "IS" to 7, "JM" to 7, "JO" to 6,
    "JP" to 7, "KE" to 7, "KH" to 7, "KR" to 7, "KW" to 6, "LA" to 7, "LY" to 6, "MH" to 7, "MM" to 7, "MO" to 7,
    "MT" to 7, "MV" to 5, "MX" to 7, "MZ" to 7, "NI" to 7, "NP" to 7, "OM" to 6, "PA" to 7, "PE" to 7, "PH" to 7,
    "PK" to 7, "PR" to 7, "PT" to 7, "PY" to 7, "QA" to 6, "SA" to 7, "SD" to 6, "SG" to 7, "SV" to 7, "SY" to 6,
    "TH" to 7, "TT" to 7, "TW" to 7, "UM" to 7, "US" to 7, "VE" to 7, "VI" to 7, "WS" to 7, "YE" to 7, "ZA" to 7,
    "ZW" to 7,
)

/** The irregular grandfathered tags java.time gives a language (i-enochian has none, so it is not here). */
private val IRREGULAR_WITH_LANGUAGE = setOf(
    "i-ami", "i-bnn", "i-default", "i-hak", "i-klingon", "i-lux", "i-mingo", "i-navajo", "i-pwn", "i-tao", "i-tay", "i-tsu",
)

/** The grandfathered tags as java.time maps them to a region ("" for none); every other `i-` tag has none. */
private val GRANDFATHERED_REGION = mapOf(
    "en-gb-oed" to "GB", "sgn-be-fr" to "", "sgn-be-nl" to "", "sgn-ch-de" to "", "art-lojban" to "", "cel-gaulish" to "",
    "no-bok" to "", "no-nyn" to "", "zh-guoyu" to "", "zh-hakka" to "", "zh-min" to "", "zh-min-nan" to "", "zh-xiang" to "",
)

private fun isAsciiLetter(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z'

private fun asciiLower(text: String): String = text.map { if (it in 'A'..'Z') it + ('a' - 'A') else it }.joinToString("")

private fun asciiUpper(text: String): String = text.map { if (it in 'a'..'z') it - ('a' - 'A') else it }.joinToString("")
