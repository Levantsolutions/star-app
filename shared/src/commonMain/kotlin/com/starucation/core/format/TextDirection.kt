package com.starucation.core.format

enum class TextDir { LTR, RTL }

/**
 * Direction of user-written text by its first strong character (section 12),
 * like HTML `dir="auto"`. Text with no strong character follows [fallback].
 */
fun firstStrongDirection(text: String, fallback: TextDir): TextDir {
    var i = 0
    while (i < text.length) {
        val cp = codePointAt(text, i)
        i += if (cp > 0xFFFF) 2 else 1
        when {
            isStrongRtl(cp) -> return TextDir.RTL
            isStrongLtr(cp) -> return TextDir.LTR
        }
    }
    return fallback
}

private fun codePointAt(s: String, i: Int): Int {
    val c = s[i]
    if (c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) {
        return ((c.code - 0xD800) shl 10) + (s[i + 1].code - 0xDC00) + 0x10000
    }
    return c.code
}

private fun isStrongRtl(cp: Int): Boolean =
    cp in 0x0590..0x08FF ||          // Hebrew, Arabic, Syriac, Arabic Supplement, Thaana, NKo, Samaritan, Mandaic, Arabic Extended
        cp in 0xFB1D..0xFDFF ||      // Hebrew and Arabic presentation forms A
        cp in 0xFE70..0xFEFF ||      // Arabic presentation forms B
        cp in 0x10800..0x10FFF ||    // historic RTL scripts
        cp in 0x1E800..0x1EFFF       // Mende Kikakui, Adlam, Arabic mathematical symbols

private fun isStrongLtr(cp: Int): Boolean {
    if (cp < 0x41) return false
    if (cp in 0x41..0x5A || cp in 0x61..0x7A) return true
    if (cp in 0xC0..0x24F && cp != 0xD7 && cp != 0xF7) return true
    if (isStrongRtl(cp)) return false
    // Other letters from scripts beyond Latin-1 (Greek, Cyrillic, CJK, Indic...) are LTR.
    val c = cp.toChar()
    return cp <= 0xFFFF && c.isLetter()
}

/**
 * Plain text only: strips bidi control characters a sender could use to
 * reorder what others see (Trojan-source style), keeping the text readable.
 */
fun stripBidiControls(text: String): String =
    text.filterNot { it.code in 0x202A..0x202E || it.code in 0x2066..0x2069 }
