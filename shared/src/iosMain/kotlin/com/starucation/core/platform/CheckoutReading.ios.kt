package com.starucation.core.platform

import platform.Foundation.NSURLComponents

/**
 * `NSURLComponents` (RFC 3986), iOS's own parser (D-311). The host is compared both as written and decoded, so a
 * percent-encoded host can never read as Stripe's; a URL it cannot parse is refused.
 */
internal actual fun secondCheckoutReading(url: String): Boolean {
    val c = NSURLComponents.componentsWithString(url) ?: return false
    return c.scheme == "https" && c.percentEncodedHost == CHECKOUT_HOST && c.host == CHECKOUT_HOST &&
        c.user == null && c.password == null && c.port == null
}
