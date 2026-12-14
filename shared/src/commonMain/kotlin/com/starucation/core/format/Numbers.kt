package com.starucation.core.format

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * A mark or an average with Western digits whatever the language: whole numbers without a fraction, others to one
 * decimal place with a full stop ("18", "18.5"). No locale formatter is used, so no other digits can appear.
 */
fun formatScore(value: Double): String {
    val tenths = (value * TENTHS).roundToLong()
    val whole = abs(tenths) / TENTHS_LONG
    val fraction = abs(tenths) % TENTHS_LONG
    val sign = if (tenths < 0) "-" else ""
    return if (fraction == 0L) "$sign$whole" else "$sign$whole.$fraction"
}

private const val TENTHS = 10.0
private const val TENTHS_LONG = 10L
