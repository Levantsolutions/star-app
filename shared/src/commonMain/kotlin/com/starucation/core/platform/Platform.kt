package com.starucation.core.platform

import com.starucation.core.format.toEpochDay
import com.starucation.core.model.CalendarDate

/**
 * Cryptographically secure random bytes, from the platform's own generator: `SecureRandom` on Android,
 * `SecRandomCopyBytes` on iOS (step I3c, D-308). No generator is written here.
 */
fun interface RandomBytes {
    /** [size] fresh random bytes; [size] must not be negative. */
    fun next(size: Int): ByteArray
}

/** SHA-256 from the platform's own digest: `MessageDigest` on Android, CommonCrypto's `CC_SHA256` on iOS (D-308). */
fun interface Sha256 {
    fun digest(data: ByteArray): ByteArray
}

/** The platform's secure random bytes. */
expect fun platformRandomBytes(): RandomBytes

/** The platform's SHA-256. */
expect fun platformSha256(): Sha256

/**
 * Milliseconds since 1970 for an ISO-8601 instant, `YYYY-MM-DDThh:mm:ss[.f]` then `Z` or an offset `+hh:mm`/`-hh:mm`
 * (up to 18 hours), with up to nine decimals, rounded down to the millisecond as java.time does; null for anything
 * else (a lower-case `z`, no seconds, `24:00`, a leap second, an impossible date). Read here in common code, not by
 * each platform's own parser, so Android and iOS give the same answer for every input (D-308): `java.time.Instant`
 * and `NSISO8601DateFormatter` differ on offsets and long fractions. Not cryptography.
 */
fun parseIsoInstantMillis(text: String): Long? {
    val m = ISO_INSTANT.matchEntire(text) ?: return null
    val g = m.groupValues
    val day = try {
        CalendarDate(g[1].toInt(), g[2].toInt(), g[3].toInt())
    } catch (ignored: IllegalArgumentException) {
        return null
    }
    val (hour, minute, second) = Triple(g[4].toInt(), g[5].toInt(), g[6].toInt())
    if (hour > MAX_HOUR || minute > MAX_MINUTE || second > MAX_SECOND) return null
    val millis = g[7].padEnd(MILLI_DIGITS, '0').take(MILLI_DIGITS).toInt()
    val offsetMinutes = if (g[8] == "Z") {
        0
    } else {
        val (oh, om) = g[10].toInt() to g[11].toInt()
        if (oh > MAX_OFFSET_HOURS || om > MAX_MINUTE || (oh == MAX_OFFSET_HOURS && om > 0)) return null
        (if (g[9] == "-") -1 else 1) * (oh * MINUTES_PER_HOUR + om)
    }
    val minutes = (day.toEpochDay() * HOURS_PER_DAY + hour) * MINUTES_PER_HOUR + minute - offsetMinutes
    return minutes * MILLIS_PER_MINUTE + second * MILLIS_PER_SECOND + millis
}

// ASCII digits only ([0-9], not \d), so no engine can read other scripts' digits on one platform and not the other.
private val ISO_INSTANT =
    Regex("""^([0-9]{4})-([0-9]{2})-([0-9]{2})T([0-9]{2}):([0-9]{2}):([0-9]{2})(?:\.([0-9]{1,9}))?(Z|([+-])([0-9]{2}):([0-9]{2}))$""")
private const val MAX_HOUR = 23
private const val MAX_MINUTE = 59
private const val MAX_SECOND = 59
private const val MAX_OFFSET_HOURS = 18
private const val MILLI_DIGITS = 3
private const val HOURS_PER_DAY = 24L
private const val MINUTES_PER_HOUR = 60
private const val MILLIS_PER_MINUTE = 60_000L
private const val MILLIS_PER_SECOND = 1_000L

/** Lower-case hex, two characters a byte. Encoding only, no cryptography. */
fun ByteArray.toLowerHex(): String {
    val out = CharArray(size * 2)
    for ((k, b) in withIndex()) {
        val v = b.toInt() and BYTE_MASK
        out[2 * k] = HEX[v ushr NIBBLE]
        out[2 * k + 1] = HEX[v and NIBBLE_MASK]
    }
    return out.concatToString()
}

/** The SHA-256 of [text]'s UTF-8 bytes as lower-case hex: the one-way form a token is matched by (D-215, D-225). */
fun Sha256.hexOf(text: String): String = digest(text.encodeToByteArray()).toLowerHex()

private const val HEX = "0123456789abcdef"
private const val BYTE_MASK = 0xFF
private const val NIBBLE = 4
private const val NIBBLE_MASK = 0x0F
