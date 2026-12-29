package com.starucation.core.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The platform seams (D-308), run on both platforms: commonTest runs on the JVM with the Android implementations and
 * on the iOS simulator with the iOS ones. SHA-256 answers are the published FIPS 180-2 test vectors.
 */
class PlatformTest {
    private val sha = platformSha256()
    private val random = platformRandomBytes()

    @Test
    fun sha256KnownAnswers() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", sha.hexOf(""))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha.hexOf("abc"))
        assertEquals(
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            sha.hexOf("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"),
        )
        assertEquals("cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0", sha.hexOf("a".repeat(1_000_000)))
        // Text is hashed as its UTF-8 bytes: an Arabic word, as a token may never be but a key might.
        assertEquals("80eff1a750bb540045622ad23c148c8875790515e3f768c77d5dff8c1d221b49", sha.hexOf("\u0645\u0631\u062D\u0628\u0627"))
        assertEquals(32, sha.digest(ByteArray(0)).size)
    }

    @Test
    fun hexIsLowerCaseTwoCharactersAByte() {
        assertEquals("", ByteArray(0).toLowerHex())
        assertEquals("000fff7f80", byteArrayOf(0, 0x0f, -1, 0x7f, -128).toLowerHex())
    }

    @Test
    fun randomBytesHaveTheSizeAskedAndDiffer() {
        assertEquals(0, random.next(0).size)
        assertEquals(1, random.next(1).size)
        assertEquals(24, random.next(24).size)
        assertNotEquals(random.next(32).toLowerHex(), random.next(32).toLowerHex())
        assertFailsWith<IllegalArgumentException> { random.next(-1) }
    }

    @Test
    fun randomBytesCoverEveryValue() {
        // 16,384 bytes miss some value with probability under 256 x (255/256)^16384, about 4e-26: a stuck or narrow
        // generator fails, a working one never does. No black-box test tells SecureRandom from a weak generator; the
        // code (the platform's generator, nothing else) is the guard there.
        val seen = random.next(16_384).map { it.toInt() and 0xFF }.toSet()
        assertEquals(256, seen.size)
    }

    @Test
    fun isoInstants() {
        assertEquals(0L, parseIsoInstantMillis("1970-01-01T00:00:00Z"))
        assertEquals(1_798_529_400_000L, parseIsoInstantMillis("2026-12-29T07:30:00Z"))
        assertEquals(1_798_529_400_124L, parseIsoInstantMillis("2026-12-29T07:30:00.124Z"))
        assertEquals(1_798_529_400_001L, parseIsoInstantMillis("2026-12-29T07:30:00.001Z"))
        assertNull(parseIsoInstantMillis(""))
        assertNull(parseIsoInstantMillis("not a date"))
        assertNull(parseIsoInstantMillis("2026-12-29"))
        assertNull(parseIsoInstantMillis("2026-13-01T00:00:00Z"))
        assertNull(parseIsoInstantMillis("2026-12-29T25:00:00Z"))
        assertTrue(parseIsoInstantMillis("2026-12-29T07:30:00Z")!! < parseIsoInstantMillis("2026-12-29T07:30:01Z")!!)
    }

    @Test
    fun offsetsAndLongFractionsReadTheSameOnBothPlatforms() {
        // The forms where java.time and NSISO8601DateFormatter differ: the common parser gives one answer (D-308).
        assertEquals(1_798_518_600_000L, parseIsoInstantMillis("2026-12-29T07:30:00+03:00"))
        assertEquals(1_798_549_200_000L, parseIsoInstantMillis("2026-12-29T07:30:00-05:30"))
        assertEquals(1_798_529_400_000L, parseIsoInstantMillis("2026-12-29T07:30:00+00:00"))
        assertEquals(1_798_529_400_000L, parseIsoInstantMillis("2026-12-29T07:30:00-00:00"))
        assertEquals(1_798_518_600_124L, parseIsoInstantMillis("2026-12-29T07:30:00.124+03:00"))
        // Four to nine decimals: rounded down to the millisecond, never up.
        assertEquals(1_798_529_400_123L, parseIsoInstantMillis("2026-12-29T07:30:00.1239Z"))
        assertEquals(1_798_529_400_123L, parseIsoInstantMillis("2026-12-29T07:30:00.123456Z"))
        assertEquals(1_798_529_400_999L, parseIsoInstantMillis("2026-12-29T07:30:00.999999999Z"))
        assertEquals(1_798_529_400_500L, parseIsoInstantMillis("2026-12-29T07:30:00.5Z"))
        // Before 1970, and a leap day.
        assertEquals(-1_000L, parseIsoInstantMillis("1969-12-31T23:59:59Z"))
        assertEquals(-500L, parseIsoInstantMillis("1969-12-31T23:59:59.5Z"))
        assertEquals(1_709_164_800_000L, parseIsoInstantMillis("2024-02-29T00:00:00Z"))
        // Refused on both: what the strict form leaves out.
        for (text in listOf(
            "2026-12-29T07:30:00z", "2026-12-29t07:30:00Z", "2026-12-29T07:30Z", "2026-12-29T24:00:00Z",
            "2026-12-29T23:59:60Z", "2026-12-29T07:30:00.Z", "2026-12-29T07:30:00.1234567890Z", "2026-12-29T07:30:00+19:00",
            "2026-12-29T07:30:00+18:30", "2026-12-29T07:30:00+0300", "2026-12-29T07:30:00+03", "2023-02-29T00:00:00Z",
            "2026-04-31T00:00:00Z", " 2026-12-29T07:30:00Z", "2026-12-29T07:30:00Z ", "+2026-12-29T07:30:00Z",
            "2026-12-29T07:30:00+03:00:15", "-0001-01-01T00:00:00Z",
            // Arabic-Indic digits: never read as numbers on either platform.
            "\u0662\u0660\u0662\u0666-12-29T07:30:00Z",
        )) {
            assertNull(parseIsoInstantMillis(text), text)
        }
        assertEquals(1_798_464_600_000L, parseIsoInstantMillis("2026-12-29T07:30:00+18:00"))
    }
}
