package com.starucation.core.platform

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * I10b (D-373): Foundation's answers for tags with no region, through its likely subtags (CLDR: ar is ar-EG, xx has
 * none and reads the world's week), where the JDK reads Sunday for all three (SchoolWeekJvmTest). Recorded per D-350,
 * not picked around: a school whose tag has no region may start its week on another day on iOS than on Android.
 */
class SchoolWeekIosTest {
    @Test
    fun bareTagsReadAsFoundationReadsThem() {
        assertEquals(7, schoolWeekStart("en"), "en is en-US: Sunday")
        assertEquals(6, schoolWeekStart("ar"), "ar is ar-EG: Saturday")
        assertEquals(1, schoolWeekStart("xx"), "no region: the world's Monday")
    }
}
