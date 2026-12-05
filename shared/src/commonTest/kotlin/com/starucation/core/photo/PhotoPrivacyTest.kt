package com.starucation.core.photo

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhotoPrivacyTest {
    private fun seg(marker: Int, payload: ByteArray): ByteArray {
        val len = payload.size + 2
        return byteArrayOf(0xFF.toByte(), marker.toByte(), (len shr 8).toByte(), len.toByte()) + payload
    }

    private fun ascii(s: String) = s.encodeToByteArray()
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    // Image segments, kept byte for byte.
    private val dqt = seg(0xDB, ByteArray(65) { it.toByte() })
    private val sof = seg(0xC0, bytes(8, 0, 16, 0, 16, 1, 1, 0x11, 0))
    private val dht = seg(0xC4, bytes(0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x2A))
    // Scan header, then entropy-coded data holding stuffed FF00 and a restart marker.
    private val sos = seg(0xDA, bytes(1, 1, 0, 0, 63, 0)) + bytes(0x12, 0xFF, 0x00, 0x34, 0xFF, 0xD0, 0x56)
    private val image = dqt + sof + dht + sos

    private val exifWithGps = seg(0xE1, ascii("Exif\u0000\u0000") + ascii("GPSLatitude 49.2827 GPSLongitude -123.1207 Model Pixel"))
    private val xmp = seg(0xE1, ascii("http://ns.adobe.com/xap/1.0/\u0000<x:xmpmeta>photoshop:City Vancouver</x:xmpmeta>"))
    private val iptc = seg(0xED, ascii("Photoshop 3.0\u0000by-line Jane Doe"))
    private val icc = seg(0xE2, ascii("ICC_PROFILE\u0000profile"))
    private val jfif = seg(0xE0, ascii("JFIF\u0000") + bytes(1, 1, 0, 0, 1, 0, 1, 0, 0))
    private val comment = seg(0xFE, ascii("taken at 12 Home Street"))

    private val soi = bytes(0xFF, 0xD8)
    private val eoi = bytes(0xFF, 0xD9)
    private val camera = soi + jfif + exifWithGps + xmp + icc + iptc + comment + image + eoi + ascii("TRAILER location 49.28")

    @Test
    fun stripRemovesEveryMetadataSegmentAndTrailingBytes() {
        assertEquals(listOf(0xE0, 0xE1, 0xE1, 0xE2, 0xED, 0xFE), JpegMetadata.metadataMarkers(camera))
        assertFalse(JpegMetadata.isClean(camera))
        val clean = JpegMetadata.strip(camera)
        assertContentEquals(soi + image + eoi, clean)
        assertTrue(JpegMetadata.isClean(clean))
        val text = clean.decodeToString()
        listOf("GPS", "Exif", "Vancouver", "Jane", "Home Street", "TRAILER", "Pixel", "ICC").forEach { assertFalse(it in text, it) }
    }

    @Test
    fun stripKeepsACleanImageUnchangedAndIsIdempotent() {
        val plain = soi + image + eoi
        assertContentEquals(plain, JpegMetadata.strip(plain))
        assertContentEquals(JpegMetadata.strip(camera), JpegMetadata.strip(JpegMetadata.strip(camera)))
    }

    @Test
    fun fillBytesBeforeAMarkerAreHandled() {
        val withFill = soi + bytes(0xFF) + exifWithGps + image + eoi
        assertTrue(JpegMetadata.isClean(JpegMetadata.strip(withFill)))
    }

    @Test
    fun notAJpegOrBrokenIsRefused() {
        assertFailsWith<IllegalArgumentException> { JpegMetadata.strip(ascii("\u0089PNG....")) }
        assertFailsWith<IllegalArgumentException> { JpegMetadata.strip(soi + exifWithGps.copyOf(10)) }
        assertFailsWith<IllegalArgumentException> { JpegMetadata.strip(soi + image) }
        assertFalse(JpegMetadata.isClean(ascii("not an image")))
        assertFalse(JpegMetadata.isClean(soi + image + eoi + ascii("x")))
    }

    private class FakeFolder : ScratchFiles {
        val files = mutableSetOf<String>()
        private var n = 0
        override fun create() = "photo-${++n}.jpg".also { files += it }
        override fun delete(name: String) = files.remove(name)
        override fun list() = files.toList()
    }

    @Test
    fun theCameraFileIsDeletedAfterUseOrCancel() {
        val folder = FakeFolder()
        val scratch = PhotoScratch(folder)
        val used = scratch.newCapture()
        val cancelled = scratch.newCapture()
        assertEquals(setOf(used, cancelled), folder.files)
        scratch.done(used) // read for upload
        scratch.done(cancelled) // cancelled
        assertTrue(folder.files.isEmpty())
        assertTrue(scratch.pending.isEmpty())
    }

    @Test
    fun leftoversFromAnEarlierRunAreSwept() {
        val folder = FakeFolder().apply { files += listOf("left-1.jpg", "left-2.jpg") }
        val scratch = PhotoScratch(folder)
        scratch.newCapture()
        assertEquals(3, scratch.sweep())
        assertTrue(folder.files.isEmpty())
    }
}
