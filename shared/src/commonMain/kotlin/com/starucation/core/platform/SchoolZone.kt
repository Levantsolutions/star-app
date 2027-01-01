package com.starucation.core.platform

/**
 * How the app reads a school's time zone text (I10-0b, D-371), the one rule for both platforms: Android's java.time
 * and iOS's NSTimeZone each read more forms than a school's zone can be ("+03:00", "GMT+3", "EST", links such as
 * "US/Pacific"), and not the same ones, so the text is judged here first, in common code, and only a name this rule
 * accepts reaches the platform's look-up.
 */
sealed interface SchoolZone {
    /** No zone is known (contract v1 sends none): the device's own zone, as before. */
    data object Phone : SchoolZone

    /**
     * An IANA region name, or "UTC", for the platform to resolve; one it cannot resolve is refused there. Only
     * [readSchoolZone] makes one (an internal constructor), so no text reaches a platform's look-up unjudged.
     */
    class Named internal constructor(val id: String) : SchoolZone {
        override fun equals(other: Any?): Boolean = other is Named && other.id == id
        override fun hashCode(): Int = id.hashCode()
        override fun toString(): String = "Named($id)"
    }

    /**
     * A text that is not such a name. A date or a time of an instant in it is none on either platform, never the
     * device's zone; "now" readings (today, the time of day, a school-time instant) keep the device's zone (D-371).
     */
    data object Refused : SchoolZone
}

/**
 * [text] as the app reads a school's zone: null is [SchoolZone.Phone]; exactly "UTC", or an IANA area (Africa,
 * America, Antarctica, Arctic, Asia, Atlantic, Australia, Europe, Indian, Pacific) and one or two place segments,
 * each an ASCII capital then up to 29 ASCII letters, digits, `_`, `+` or `-`, is [SchoolZone.Named]; anything else is
 * [SchoolZone.Refused]: an empty or blank text, an offset, an abbreviation, `Etc/` and the legacy link areas, lower
 * case, a letter outside ASCII, a space or a slash out of place. The server's zone list (419 names: "UTC" and region
 * zones, no segment over 14 characters) is inside this rule.
 */
fun readSchoolZone(text: String?): SchoolZone = when {
    text == null -> SchoolZone.Phone
    // matchEntire: the whole text or nothing, on both engines (a find with `$` could end before a final newline on one).
    text == UTC || REGION.matchEntire(text) != null -> SchoolZone.Named(text)
    else -> SchoolZone.Refused
}

/**
 * Whether Foundation's look-up of [id] stands (D-371; G13 attempt 1 after run 53203372213): [resolvedName] is the
 * name of the zone `timeZoneWithName(id)` gave (null: none), [knownNames] Foundation's known names. Foundation may
 * keep an older name for a current one (`Asia/Kolkata` resolving to a zone named `Asia/Calcutta`, the list holding
 * `Asia/Calcutta`), so a differently spelled name is accepted; a case variant is refused, whether the look-up resolved
 * it to its own spelling or echoed the text back (a case-insensitive disk), as java.time refuses it. "UTC" stands
 * whatever Foundation names it (it may say "GMT": no case variant, so the same rule). Pure, so the JVM tests it with
 * made-up lists; iOS's clock calls it.
 */
fun foundationAccepts(id: String, resolvedName: String?, knownNames: Collection<String>): Boolean = when {
    resolvedName == null -> false
    knownNames.any { it != id && it.equals(id, ignoreCase = true) } -> false
    resolvedName != id && resolvedName.equals(id, ignoreCase = true) -> false
    else -> true
}

private const val UTC = "UTC"

// ASCII only ([A-Z], not \p{Lu} or \w) and no IGNORE_CASE, so no engine reads another script's letters, or another
// case, on one platform and not the other.
private val REGION = Regex("""^(Africa|America|Antarctica|Arctic|Asia|Atlantic|Australia|Europe|Indian|Pacific)(/[A-Z][A-Za-z0-9_+-]{0,29}){1,2}$""")
