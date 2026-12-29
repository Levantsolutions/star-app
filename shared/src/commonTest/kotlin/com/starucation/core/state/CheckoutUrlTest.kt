package com.starucation.core.state

import com.starucation.core.api.MobileApi
import com.starucation.core.platform.secondCheckoutReading
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The card checkout page's address (D-311): one table, run on the JVM against `java.net.URI` and on the iOS simulator
 * against `NSURLComponents`, so both platforms open exactly the same addresses, and no more than Android did before.
 * Most refused rows are stopped by the core's own check (the prefix, the characters, the length) before the platform
 * parser is asked; [thePlatformParserRefusesOnItsOwn] asks the parser directly.
 */
class CheckoutUrlTest {
    @Test
    fun stripesOwnCheckoutPageOpens() {
        for (url in ACCEPTED) assertTrue(PayModel.isSafeCheckout(url), url)
    }

    @Test
    fun nothingElseOpens() {
        for (url in REFUSED) assertFalse(PayModel.isSafeCheckout(url), shown(url))
    }

    @Test
    fun thePlatformParserRefusesOnItsOwn() {
        assertTrue(secondCheckoutReading("https://checkout.stripe.com/c/pay/cs_test_a1B2c3"))
        for (url in listOf(
            "https://user@checkout.stripe.com/c", "https://user:pw@checkout.stripe.com/c", "https://checkout.stripe.com:443/c",
            "https://checkout.stripe.com:8443/c", "https://checkout%2Estripe.com/c", "https://checkout.stripe%2ecom/c",
            "https://%63heckout.stripe.com/c", "http://checkout.stripe.com/c", "https://evil.example/c",
            "https://checkout.stripe.com.evil.example/c", "ftp://checkout.stripe.com/c", "checkout.stripe.com/c", "",
        )) assertFalse(secondCheckoutReading(url), url)
    }

    @Test
    fun aKeyIsRandomAndWhatTheContractAccepts() {
        val keys = List(200) { PayModel.newPaymentKey() }
        assertTrue(keys.all { it.length == 32 && MobileApi.isIdempotencyKey(it) }, keys.first())
        // The same alphabet as before (java.util.Base64's URL-safe encoder, no padding): letters, digits, '-' and '_'.
        assertTrue(keys.all { k -> k.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' } })
        assertTrue(keys.joinToString("").toSet().containsAll(listOf('-', '_')), "both URL-safe characters appear in 6,400")
        assertEquals(keys.size, keys.toSet().size, "every attempt gets its own key")
    }

    private companion object {
        /** The URL with anything outside printable ASCII written as \\uXXXX, so a failure names the row. */
        fun shown(url: String): String =
            url.map { if (it in ' '..'~') it.toString() else "\\u" + it.code.toString(16).padStart(4, '0') }.joinToString("")

        val ACCEPTED = listOf(
            "https://checkout.stripe.com/c/pay/cs_test_a1B2c3",
            "https://checkout.stripe.com/",
            "https://checkout.stripe.com/c/pay/cs_live_a1B2c3D4e5F6g7H8i9J0",
            "https://checkout.stripe.com/c/pay/cs_live_a1B2c3?locale=ar&x=1",
            // Stripe's hosted pages carry one fragment; one, of the characters java.net.URI allows, stays accepted.
            "https://checkout.stripe.com/c/pay/cs_live_a1B2c3#fidkdWxOYHwnPyd1blpxYHZxWjA0TWZ%2BQ0lfXUY",
            "https://checkout.stripe.com/c/pay/cs_test_a1%2Fb2",
            "https://checkout.stripe.com/c/pay/a-b_c.d~e!f*g'h(i)j;k:l@m&n=o+p\$q,r",
            // The longest the core's check takes (2,048 characters), plain and as escapes: read in one pass, no recursion.
            "https://checkout.stripe.com/" + "a".repeat(2020),
            "https://checkout.stripe.com/" + "%41".repeat(673),
            "https://checkout.stripe.com/c?" + "a=1&".repeat(500) + "#" + "b".repeat(14),
        )

        val REFUSED = listOf(
            // Not https.
            "http://checkout.stripe.com/c/pay/x", "HTTPS://checkout.stripe.com/c", "Https://checkout.stripe.com/c",
            "intent://checkout.stripe.com/#Intent;end", "javascript:alert(1)", "", "//checkout.stripe.com/c",
            "https:/checkout.stripe.com/c", "https:checkout.stripe.com/c",
            // Another host, or this one written another way.
            "https://checkout.stripe.com.evil.example/c", "https://evil.example/checkout.stripe.com", "https://pay.stripe.com/c",
            "https://CHECKOUT.STRIPE.COM/c", "https://Checkout.stripe.com/c", "https://checkout.stripe.com./c",
            "https://checkout.stripe.com", "https://checkout.stripe.com?x", "https://checkout.stripe.com#x",
            // A user part.
            "https://user@checkout.stripe.com/c", "https://user:pw@checkout.stripe.com/c", "https://@checkout.stripe.com/c",
            "https://checkout.stripe.com@evil.example/c",
            // A port.
            "https://checkout.stripe.com:443/c", "https://checkout.stripe.com:8443/c", "https://checkout.stripe.com:/c",
            // Percent-encoded dots or slashes in the host.
            "https://checkout%2Estripe.com/c", "https://checkout.stripe%2ecom/c", "https://checkout.stripe.com%2F@evil.example/",
            "https://evil.example%2F.checkout.stripe.com/c", "https://%63heckout.stripe.com/c",
            // International and punycode hosts.
            "https://checkout.str\u00edpe.com/c", "https://\u0441heckout.stripe.com/c", "https://checkout.xn--strpe-4qa.com/c",
            "https://xn--checkout-stripe-com.example/c", "https://checkout\u3002stripe.com/c",
            // A backslash.
            "https://checkout.stripe.com\\@evil.example/", "https://checkout.stripe.com/\\evil.example", "https:\\\\checkout.stripe.com/c",
            // Whitespace and control characters.
            " https://checkout.stripe.com/c", "https://checkout.stripe.com/c ", "https://checkout.stripe.com/c pay",
            "https://checkout.stripe.com/c\tpay", "https://checkout.stripe.com/c\n", "https://checkout.stripe.com/c\r\n",
            "https://checkout.stripe.com/c\u0000", "https://checkout.stripe.com/c\u007f", "https://checkout.stripe.com/c\u00a0",
            "https://checkout.stripe.com/c\u2028", "https://checkout.stripe.com/c\u200b", "https://checkout.stripe.com/\u202ec",
            // Characters neither parser takes, or one takes and the other does not.
            "https://checkout.stripe.com/c|d", "https://checkout.stripe.com/c{d}", "https://checkout.stripe.com/c<d>",
            "https://checkout.stripe.com/c\"d", "https://checkout.stripe.com/c^d", "https://checkout.stripe.com/c`d",
            "https://checkout.stripe.com/c%", "https://checkout.stripe.com/c%2", "https://checkout.stripe.com/c%zz",
            "https://checkout.stripe.com/c[0]", "https://checkout.stripe.com/c?a[0]=1", "https://checkout.stripe.com/c#a[0]",
            "https://checkout.stripe.com/c[", "https://checkout.stripe.com/c]", "https://checkout.stripe.com/c?a]",
            "https://checkout.stripe.com/c?[a", "https://checkout.stripe.com/c#[a", "https://checkout.stripe.com/c#a]",
            "https://checkout.stripe.com/c\u00e9",
            // A '#' in the host part, or more than one fragment.
            "https://checkout.stripe#.com/c", "https://checkout.stripe.com#@evil.example/c", "https://checkout#.stripe.com/c",
            "https://checkout.stripe.com/c##", "https://checkout.stripe.com/c#a#b", "https://checkout.stripe.com/#a/#",
            // Too long.
            "https://checkout.stripe.com/" + "a".repeat(2048),
        )
    }
}
