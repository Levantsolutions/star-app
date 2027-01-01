package com.starucation.core.state

/**
 * The display sizes kept on a phone, one per person under the shared core's hashed key (I9c2b, D-353): the iOS app
 * keeps them in one Keychain entry as lines of `<key>=<size>`, oldest first, at most [DISPLAY_SIZES_KEPT]. Android keeps
 * each under its own preference key (DisplaySizeMemory.kt), so the cap is a recorded difference. The sizes are
 * Android's DisplaySize names, in the Appearance sheet's order.
 */
val DISPLAY_SIZE_NAMES: List<String> = listOf("SMALL", "DEFAULT", "LARGE", "EXTRA_LARGE")

/** The most display sizes kept: past it, the oldest goes. */
const val DISPLAY_SIZES_KEPT: Int = 16

/** The size everyone has until they choose one. */
const val DISPLAY_SIZE_DEFAULT: String = "DEFAULT"

/** One person's display size, under a key that is a hash, never an id. */
class DisplaySizeLine(val personKey: String, val keptSize: String)

/** Whether [text] is a key as AccountKeyHashes.displaySizeKey makes it: "displaySize." and 24 lower-case hex digits. */
fun isDisplaySizeKey(text: String): Boolean =
    text.length == DISPLAY_KEY_LENGTH && text.startsWith(DISPLAY_KEY_PREFIX) &&
        text.drop(DISPLAY_KEY_PREFIX.length).all { it in HEX_DIGITS }

/**
 * The lines of [keptText], or null when it is not exactly lines of a key and a size: a line that is not, a key that
 * repeats, or more than [DISPLAY_SIZES_KEPT] lines. Nothing is repaired; a null reads as the default for everyone.
 */
fun parseDisplaySizes(keptText: String): List<DisplaySizeLine>? {
    if (keptText.isEmpty()) return emptyList()
    val lines = mutableListOf<DisplaySizeLine>()
    for (row in keptText.split("\n")) {
        val halves = row.split("=")
        val fits = halves.size == 2 && isDisplaySizeKey(halves[0]) && halves[1] in DISPLAY_SIZE_NAMES &&
            lines.none { it.personKey == halves[0] }
        if (!fits) return null
        lines.add(DisplaySizeLine(halves[0], halves[1]))
    }
    return lines.takeIf { it.size <= DISPLAY_SIZES_KEPT }
}

/** The size kept under [personKey], or the default. */
fun displaySizeNameOf(keptLines: List<DisplaySizeLine>, personKey: String): String =
    keptLines.firstOrNull { it.personKey == personKey }?.keptSize ?: DISPLAY_SIZE_DEFAULT

/** [keptLines] with [personKey]'s line last at [pickedSize], the oldest dropped past [DISPLAY_SIZES_KEPT]. */
fun rewriteDisplaySizes(keptLines: List<DisplaySizeLine>, personKey: String, pickedSize: String): List<DisplaySizeLine> =
    (keptLines.filter { it.personKey != personKey } + DisplaySizeLine(personKey, pickedSize)).takeLast(DISPLAY_SIZES_KEPT)

/** [keptLines] as they are kept. */
fun writeDisplaySizes(keptLines: List<DisplaySizeLine>): String = keptLines.joinToString("\n") { it.personKey + "=" + it.keptSize }

private const val DISPLAY_KEY_PREFIX = "displaySize."
private const val DISPLAY_KEY_LENGTH = 36
private const val HEX_DIGITS = "0123456789abcdef"
