package com.starucation.core.platform

import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.format.DateTimeParseException

private val secureRandom = SecureRandom()

actual fun platformRandomBytes(): RandomBytes = RandomBytes { size ->
    require(size >= 0) { "a negative size" }
    ByteArray(size).also(secureRandom::nextBytes)
}

actual fun platformSha256(): Sha256 = Sha256 { data -> MessageDigest.getInstance("SHA-256").digest(data) }

actual fun parseIsoInstantMillis(text: String): Long? =
    try {
        Instant.parse(text).toEpochMilli()
    } catch (ignored: DateTimeParseException) {
        null
    } catch (ignored: ArithmeticException) {
        null
    }
