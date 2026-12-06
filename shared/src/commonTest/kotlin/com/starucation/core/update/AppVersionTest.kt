package com.starucation.core.update

import com.starucation.core.json.JsonShapeException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AppVersionTest {
    @Test
    fun aTestBuildsNumberCountsAsItsVersion() {
        assertEquals(AppVersion(0, 1, 0), AppVersion.parse("0.1.0-dev.42"))
        assertEquals(AppVersion(0, 1, 0), AppVersion.parse("0.1.0"))
        assertTrue(AppVersion.parse("0.1.0-dev.42") < AppVersion(0, 2, 0))
    }

    @Test
    fun anythingElseIsRefused() {
        listOf("", "0.1", "0.1.0.1", "v0.1.0", "-dev.42", "0.x.0-dev.1").forEach { assertFailsWith<JsonShapeException>(it) { AppVersion.parse(it) } }
    }
}
