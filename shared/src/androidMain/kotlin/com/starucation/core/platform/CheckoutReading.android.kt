package com.starucation.core.platform

import java.net.URI
import java.net.URISyntaxException

/** `java.net.URI`, strict (RFC 2396): the reading the Android app has always made (D-311). */
internal actual fun secondCheckoutReading(url: String): Boolean {
    val uri = try { URI(url) } catch (ignored: URISyntaxException) { return false }
    return uri.scheme == "https" && uri.rawAuthority == CHECKOUT_HOST && uri.host == CHECKOUT_HOST && uri.rawUserInfo == null && uri.port == -1
}
