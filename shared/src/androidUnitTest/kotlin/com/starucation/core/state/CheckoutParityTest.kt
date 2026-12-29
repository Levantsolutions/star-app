package com.starucation.core.state

import com.starucation.core.api.FeesApi
import java.net.URI
import java.net.URISyntaxException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * D-311 on the JVM: the shared checkout rule opens exactly what Android opened before (the core's check and then
 * `java.net.URI`, as `PayModel.isSafeCheckout` was), except a raw `[` or `]`, which RFC 3986 and so iOS refuse.
 */
class CheckoutParityTest {
    private fun before(url: String): Boolean {
        if (!FeesApi.isCardCheckoutUrl(url)) return false
        val uri = try { URI(url) } catch (ignored: URISyntaxException) { return false }
        return uri.scheme == "https" && uri.rawAuthority == "checkout.stripe.com" && uri.host == "checkout.stripe.com" &&
            uri.rawUserInfo == null && uri.port == -1
    }

    @Test
    fun theSharedRuleOpensWhatAndroidOpenedBefore() {
        val random = Random(311)
        val chars = (' '..'~').toList() + listOf('\u0000', '\t', '\n', '\u007f', '\u00e9', '\u0441', '\u2028', '\u3002')
        val common = "%2F%41#?/=&abc".toList()
        var opened = 0
        repeat(ROUNDS) {
            val rest = buildString {
                repeat(random.nextInt(0, 12)) { append(if (random.nextInt(3) == 0) common.random(random) else chars.random(random)) }
            }
            for (url in listOf(FeesApi.CARD_CHECKOUT_PREFIX + rest, "https://checkout.stripe.com" + rest, rest)) {
                val expected = before(url) && '[' !in url && ']' !in url
                assertEquals(expected, PayModel.isSafeCheckout(url), url)
                if (expected) opened++
            }
        }
        assertTrue(opened > ROUNDS / 10, "the sample opens enough addresses to mean something: $opened")
    }

    private companion object {
        const val ROUNDS = 200_000
    }
}
