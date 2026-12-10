package com.starucation.app.ui.components

import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle

/*
 * Hyphenation for [WordSafeText]'s last resort: a word too wide for its place even at the smallest label size
 * (German's "Hausaufgaben" on a tile at 200% text) is split between syllables with a hyphen, never cut or shrunk more.
 */

/** What [WordSafeText] shows: the text (with line breaks and hyphens when it had to hyphenate), its size and lines. */
internal class FittedText(val text: String, val style: TextStyle, val maxLines: Int)

/**
 * [words] set line by line, whole where they fit and hyphenated where one is too wide ([hyphenBreaks]), at the
 * largest size from 100% down to [minScale] that needs no more lines than [maxLines] (two at least). Null when no size
 * works.
 */
internal fun hyphenated(
    words: List<String>, style: TextStyle, width: Int, maxLines: Int, minScale: Float, measurer: TextMeasurer,
): FittedText? {
    val lines = maxOf(maxLines, 2)
    val steps = ((1f - minScale) / TEXT_SCALE_STEP + 0.5f).toInt()
    for (step in 0..steps) {
        val s = style.scaled((1f - step * TEXT_SCALE_STEP).coerceAtLeast(minScale))
        val set = setLines(words, width) { measurer.measure(it, s, maxLines = 1, softWrap = false).size.width }
        if (set != null && set.size <= lines) return FittedText(set.joinToString("\n"), s, lines)
    }
    return null
}

/** Lines of [words] no wider than [width] (as [widthOf] measures them), hyphenating a word that needs it; null if one cannot be. */
internal fun setLines(words: List<String>, width: Int, widthOf: (String) -> Int): List<String>? {
    val lines = mutableListOf<String>()
    var line = ""
    val queue = ArrayDeque(words)
    while (queue.isNotEmpty()) {
        val word = queue.removeFirst()
        val joined = if (line.isEmpty()) word else "$line $word"
        when {
            widthOf(joined) <= width -> line = joined
            line.isNotEmpty() && widthOf(word) <= width -> { lines += line; line = word }
            else -> {
                // The longest first part (with its hyphen) that fits after what the line already holds.
                val before = if (line.isEmpty()) "" else "$line "
                val cut = hyphenBreaks(word).lastOrNull { widthOf(before + withHyphen(word, it)) <= width }
                when {
                    cut != null -> { lines += before + withHyphen(word, cut); line = ""; queue.addFirst(word.substring(cut)) }
                    line.isNotEmpty() -> { lines += line; line = ""; queue.addFirst(word) }
                    else -> return null
                }
            }
        }
    }
    if (line.isNotEmpty()) lines += line
    return lines
}

private fun withHyphen(word: String, cut: Int) = word.substring(0, cut) + if (word[cut - 1] == '-') "" else "-"

/**
 * Where [word] may be hyphenated, as the indexes its second part would start at. Between syllables of a Latin-script
 * word, by the usual rule: of the consonants between two vowels, the last goes to the next syllable ("Stun-den",
 * "Fens-ter"); "sch", "ch", "ck", "ph", "th" count as one, and a consonant with "l" or "r" after it stays with it
 * ("unter-schreiben", "Stunden-plan"). Also after a hyphen the word already has. Two letters at least stay before a
 * break and three after. None in other scripts (Arabic labels wrap between their words).
 */
internal fun hyphenBreaks(word: String): List<Int> {
    val breaks = sortedSetOf<Int>()
    word.forEachIndexed { i, c -> if (c == '-') breaks += i + 1 }
    val units = soundUnits(word)
    var k = 0
    while (k < units.size) {
        if (!units[k].vowel) {
            k++
            continue
        }
        var end = k + 1
        while (end < units.size && units[end].consonant) end++
        syllableStart(units, k, end)?.let { breaks += it }
        k = end
    }
    return breaks.filter { it in 2..word.length - 3 && (word[it - 1].isLetter() || word[it - 1] == '-') && word[it].isLetter() }
}

/** Where the syllable after the vowel at [vowel] starts, when [next] is the next vowel after only consonants; else null. */
private fun syllableStart(units: List<SoundUnit>, vowel: Int, next: Int): Int? {
    val run = next - vowel - 1
    if (next >= units.size || !units[next].vowel || run == 0) return null
    val clusterStart = run >= 2 && units[next - 2].text.lowercase() in OBSTRUENTS && units[next - 1].text.lowercase() in LIQUIDS
    return units[if (clusterStart) next - 2 else next - 1].start
}

/** A letter, or letters that sound as one ("sch"); marked vowel or consonant only in Latin script. */
private class SoundUnit(val start: Int, val text: String) {
    private val latin = text.all { it.lowercaseChar() in 'a'..'z' || it.lowercaseChar() in VOWELS || it.lowercaseChar() in LATIN_EXTRA }
    val vowel = latin && text.length == 1 && text[0].lowercaseChar() in VOWELS
    val consonant = latin && !vowel
}

private fun soundUnits(word: String): List<SoundUnit> {
    val units = mutableListOf<SoundUnit>()
    var i = 0
    while (i < word.length) {
        val length = UNIT_GROUPS.firstOrNull { word.regionMatches(i, it, 0, it.length, ignoreCase = true) }?.length ?: 1
        units += SoundUnit(i, word.substring(i, i + length))
        i += length
    }
    return units
}

private val UNIT_GROUPS = listOf("sch", "ch", "ck", "ph", "th", "sh", "qu", "gn")
private const val VOWELS = "aeiouyäöüàâæéèêëîïôœùûÿ"
private const val LATIN_EXTRA = "ßçñ"
private val OBSTRUENTS = setOf("b", "c", "d", "f", "g", "k", "p", "t", "v", "sch", "ph", "th")
private val LIQUIDS = setOf("l", "r")
