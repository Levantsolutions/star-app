package com.starucation.core.platform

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
 * Milliseconds since 1970 for an ISO-8601 instant as the platform reads it (`java.time.Instant` on Android,
 * `NSISO8601DateFormatter` on iOS, both accepting `...Z`); null when it is not one.
 */
expect fun parseIsoInstantMillis(text: String): Long?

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
