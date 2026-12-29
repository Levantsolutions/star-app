package com.starucation.core.platform

import java.time.Instant
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** D-314 on the JVM: the demo's "hours ago" text is `Instant.toString()` of a millisecond instant, as before. */
class IsoTextParityTest {
    @Test
    fun theSameAsInstantToString() {
        val random = Random(314)
        val edges = listOf(0L, -1L, 999L, 1_000L, 1_001L, -1_000L, -999L, 1_798_529_400_000L, 1_798_529_400_120L, 253_402_300_799_999L)
        (edges + List(200_000) { random.nextLong(-62_135_596_800_000L, 253_402_300_799_999L) }).forEach { ms ->
            assertEquals(Instant.ofEpochMilli(ms).toString(), isoUtcMillisText(ms), "$ms")
        }
    }
}
