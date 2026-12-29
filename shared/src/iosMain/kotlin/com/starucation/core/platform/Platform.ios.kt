package com.starucation.core.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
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
