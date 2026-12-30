package com.starucation.core.ios

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** I5c (D-323): the Darwin session keeps no answer, cookie or credential. Runs on the iOS simulator (the macOS job). */
class KeepNothingDarwinTest {
    @Test
    fun theSessionKeepsNothing() {
        val config = platform.Foundation.NSURLSessionConfiguration.defaultSessionConfiguration()
        KeepNothingDarwin.keepNothing(config)
        assertNull(config.URLCache)
        assertEquals(platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData, config.requestCachePolicy)
        assertNull(config.HTTPCookieStorage)
        assertFalse(config.HTTPShouldSetCookies)
        assertEquals(platform.Foundation.NSHTTPCookieAcceptPolicyNever, config.HTTPCookieAcceptPolicy)
        assertNull(config.URLCredentialStorage)
    }

}
