package com.starucation.core.format

import com.starucation.core.model.Money

/** Digit shapes. Arabic schools may use Arabic-Indic digits by their locale setting. */
enum class Digits {
    LATIN, ARABIC_INDIC;

    fun apply(text: String): String = when (this) {
        LATIN -> text
        ARABIC_INDIC -> buildString(text.length) {
            for (c in text) append(if (c in '0'..'9') ('٠' + (c - '0')) else c)
        }
    }
}

/** Number symbols for a locale, supplied by the platform layer from the school's locale. */
data class NumberSymbols(
    val decimal: Char = '.',
    val grouping: Char = ',',
    val digits: Digits = Digits.LATIN,
    /** True when the currency code goes after the amount (e.g. "12,50 EUR", "١٢٫٥٠٠ JOD"). */
    val codeAfter: Boolean = false,
)

/**
 * ISO 4217 minor-unit exponents for currencies that are not 2.
 * Everything not listed uses 2. Source: ISO 4217 list.
 */
private val MINOR_UNITS: Map<String, Int> = mapOf(
    "BHD" to 3, "IQD" to 3, "JOD" to 3, "KWD" to 3, "LYD" to 3, "OMR" to 3, "TND" to 3,
    "BIF" to 0, "CLP" to 0, "DJF" to 0, "GNF" to 0, "ISK" to 0, "JPY" to 0, "KMF" to 0,
    "KRW" to 0, "PYG" to 0, "RWF" to 0, "UGX" to 0, "UYI" to 0, "VND" to 0, "VUV" to 0,
    "XAF" to 0, "XOF" to 0, "XPF" to 0,
)

fun minorUnits(currency: String): Int {
    require(Regex("^[A-Z]{3}$").matches(currency)) { "not an ISO 4217 code" }
    return MINOR_UNITS[currency] ?: 2
}

/**
 * Formats money from integer minor units with the currency's own decimals.
 * Integer arithmetic only: no floating point anywhere (section 12).
 * The ISO code is shown rather than a symbol, so no amount is ever ambiguous.
 */
fun formatMoney(money: Money, symbols: NumberSymbols = NumberSymbols()): String {
    val exp = minorUnits(money.currency)
    val negative = money.minor < 0
    // Work on the magnitude as a decimal string to stay safe at Long.MIN_VALUE.
    val magnitude = money.minor.toString().removePrefix("-")
    val padded = magnitude.padStart(exp + 1, '0')
    val whole = padded.substring(0, padded.length - exp)
    val fraction = padded.substring(padded.length - exp)
    val grouped = whole.reversed().chunked(3).joinToString(symbols.grouping.toString()).reversed()
    val number = (if (negative) "-" else "") + grouped + (if (exp > 0) symbols.decimal + fraction else "")
    val shaped = symbols.digits.apply(number)
    return if (symbols.codeAfter) "$shaped ${money.currency}" else "${money.currency} $shaped"
}

/**
 * Reads an amount the person typed into integer minor units of [currency], or null when it is not a plain amount.
 * Latin, Arabic-Indic and Eastern Arabic-Indic digits; one decimal mark ('.', ',' or '٫') with no more decimals
 * than the currency has; spaces are ignored. No grouping marks and no sign, so "1,250" is read as 1.25 in a
 * two-decimal currency and never as 1250. Integer arithmetic only.
 */
fun parseAmount(text: String, currency: String): Long? {
    val exp = minorUnits(currency)
    val plain = buildString {
        for (c in text.trim()) when (c) {
            in '٠'..'٩' -> append('0' + (c - '٠'))
            in '۰'..'۹' -> append('0' + (c - '۰'))
            '٫', ',' -> append('.')
            ' ', ' ' -> Unit
            else -> append(c)
        }
    }
    val m = Regex("""^(\d{1,15})(?:\.(\d*))?$""").matchEntire(plain) ?: return null
    val fraction = m.groupValues[2]
    if (fraction.length > exp) return null
    var factor = 1L
    repeat(exp) { factor *= 10 }
    val minor = if (exp == 0) 0L else fraction.padEnd(exp, '0').toLong()
    return m.groupValues[1].toLong() * factor + minor
}
