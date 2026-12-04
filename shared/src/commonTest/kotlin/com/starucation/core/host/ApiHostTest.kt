package com.starucation.core.host

import kotlin.test.Test
import kotlin.test.assertEquals

class ApiHostTest {
    @Test
    fun releaseIsAlwaysProduction() {
        assertEquals(ApiHost.PRODUCTION, ApiHost.forBuild(devBuild = false, devOrigin = "https://dev.example.org").origin)
    }

    @Test
    fun devBuildUsesConfiguredOriginOnly() {
        assertEquals("https://dev.example.org", ApiHost.forBuild(true, " https://Dev.Example.org ").origin)
        assertEquals(ApiHost.UNCONFIGURED_DEV, ApiHost.forBuild(true, "").origin)
    }

    @Test
    fun devBuildNeverFallsBackToProduction() {
        listOf(
            "http://dev.example.org", "https://dev.example.org/", "https://dev.example.org:8443",
            "https://user@dev.example.org", "https://dev.example.org?x=1", "https://192.168.1.1",
            "dev.example.org", "https://Kids.example.org",
        ).forEach { assertEquals(ApiHost.UNCONFIGURED_DEV, ApiHost.forBuild(true, it).origin, it) }
    }
}
