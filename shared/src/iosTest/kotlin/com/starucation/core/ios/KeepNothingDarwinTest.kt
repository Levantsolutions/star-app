package com.starucation.core.ios

import io.ktor.client.engine.darwin.DarwinClientEngineConfig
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
        assertKeepsNothing(config)
    }

    /** #263 review (M1): the engine the factory makes applies the settings after a caller's own, which cannot undo them. */
    @Test
    fun theEngineKeepsNothingWhateverTheCallerSets() {
        val engine = KeepNothingDarwin.create { configureSession { setHTTPShouldSetCookies(true) } }
        try {
            val config = platform.Foundation.NSURLSessionConfiguration.defaultSessionConfiguration()
            (engine.config as DarwinClientEngineConfig).sessionConfig(config)
            assertKeepsNothing(config)
        } finally {
            engine.close()
        }
    }

    private fun assertKeepsNothing(config: platform.Foundation.NSURLSessionConfiguration) {
        assertNull(config.URLCache)
        assertEquals(platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData, config.requestCachePolicy)
        assertNull(config.HTTPCookieStorage)
        assertFalse(config.HTTPShouldSetCookies)
        assertNull(config.URLCredentialStorage)
    }
}
