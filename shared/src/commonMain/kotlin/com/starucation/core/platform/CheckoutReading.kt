package com.starucation.core.platform

/**
 * The platform's own reading of a card checkout URL (D-311), the second of the readings that must agree before the
 * page opens: the platform's URL parser finds the scheme `https`, the host exactly `checkout.stripe.com` (as written,
 * not decoded), and no user, password or port. False when the parser refuses the text. `java.net.URI` on Android,
 * `NSURLComponents` on iOS.
 */
internal expect fun secondCheckoutReading(url: String): Boolean

/** The only host a card checkout opens on. */
internal const val CHECKOUT_HOST = "checkout.stripe.com"
