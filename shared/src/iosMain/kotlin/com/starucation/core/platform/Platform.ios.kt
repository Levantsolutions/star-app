package com.starucation.core.platform

import kotlin.math.roundToLong
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.Foundation.NSISO8601DateFormatWithFractionalSeconds
import platform.Foundation.NSISO8601DateFormatWithInternetDateTime
import platform.Foundation.NSISO8601DateFormatter
import platform.Foundation.timeIntervalSince1970
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecSuccess
import platform.Security.kSecRandomDefault

@OptIn(ExperimentalForeignApi::class)
actual fun platformRandomBytes(): RandomBytes = RandomBytes { size ->
    require(size >= 0) { "a negative size" }
    val out = ByteArray(size)
    if (size > 0) {
        val status = out.usePinned { SecRandomCopyBytes(kSecRandomDefault, size.convert(), it.addressOf(0)) }
        check(status == errSecSuccess) { "the platform's secure random failed" }
    }
    out
}

@OptIn(ExperimentalForeignApi::class)
actual fun platformSha256(): Sha256 = Sha256 { data ->
    val out = ByteArray(CC_SHA256_DIGEST_LENGTH)
    out.usePinned { o ->
        if (data.isEmpty()) {
            CC_SHA256(null, 0u, o.addressOf(0).reinterpret<UByteVar>())
        } else {
            data.usePinned { d -> CC_SHA256(d.addressOf(0), data.size.convert(), o.addressOf(0).reinterpret<UByteVar>()) }
        }
    }
    out
}

private const val MICROS_PER_SECOND = 1_000_000.0
private const val MICROS_PER_MILLI = 1_000L

actual fun parseIsoInstantMillis(text: String): Long? {
    val withFraction = NSISO8601DateFormatter().apply {
        formatOptions = NSISO8601DateFormatWithInternetDateTime or NSISO8601DateFormatWithFractionalSeconds
    }
    val date = withFraction.dateFromString(text) ?: NSISO8601DateFormatter().dateFromString(text) ?: return null
    // Whole microseconds first, then milliseconds rounded down as java.time does, so 0.124 s is 124 ms, not 123.
    val micros = (date.timeIntervalSince1970 * MICROS_PER_SECOND).roundToLong()
    return micros.floorDiv(MICROS_PER_MILLI)
}
