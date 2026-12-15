package com.starucation.core.photo

import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptLimits
import com.starucation.core.expenses.ReceiptType
import com.starucation.core.photo.ImageFixtures.png
import com.starucation.core.photo.ImageFixtures.pngChunk
import com.starucation.core.photo.ImageFixtures.webp
import com.starucation.core.photo.ImageFixtures.webpChunk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImageMetadataTest {
    private val gps = "GPS 49.2827 -123.1207".encodeToByteArray()

    @Test
    fun aPlainPngOrWebpIsClean() {
        assertEquals(listOf("IHDR", "IDAT", "IEND"), ImageMetadata.pngChunks(png()))
        assertTrue(ImageMetadata.isCleanPng(png()))
        assertEquals(listOf("VP8X", "VP8 "), ImageMetadata.webpChunks(webp()))
        assertTrue(ImageMetadata.isCleanWebp(webp()))
        // A colour profile is not personal.
        assertTrue(ImageMetadata.isCleanPng(png(pngChunk("iCCP", byteArrayOf(1)))))
    }

    @Test
    fun anyMetadataChunkMakesItUnclean() {
        for (type in listOf("eXIf", "tEXt", "zTXt", "iTXt", "tIME")) assertFalse(ImageMetadata.isCleanPng(png(pngChunk(type, gps))), type)
        for (type in listOf("EXIF", "XMP ")) assertFalse(ImageMetadata.isCleanWebp(webp(webpChunk(type, gps))), type)
    }

    @Test
    fun aFileThatDoesNotParseToItsEndIsNeverClean() {
        val good = png()
        assertFalse(ImageMetadata.isCleanPng(good + gps), "bytes after IEND")
        assertFalse(ImageMetadata.isCleanPng(good.copyOf(good.size - 2)), "cut short")
        assertFalse(ImageMetadata.isCleanPng(good.copyOf(8)), "signature only")
        assertFalse(ImageMetadata.isCleanPng(ByteArray(0)))
        val w = webp()
        assertFalse(ImageMetadata.isCleanWebp(w + gps), "bytes past the RIFF size")
        assertFalse(ImageMetadata.isCleanWebp(w.copyOf(w.size - 1)), "cut short")
        assertFalse(ImageMetadata.isCleanWebp("RIFF\u0004\u0000\u0000\u0000WEBP".encodeToByteArray()), "no chunks")
        // A chunk length that runs past the end.
        val long = png().also { it[8] = 0x7F }
        assertNull(ImageMetadata.pngChunks(long))
    }

    @Test
    fun onlyACleanPictureIsSendable() {
        val limits = ReceiptLimits.CONTRACT
        assertTrue(limits.sendable(ReceiptFile(png(), ReceiptType.PNG)))
        assertFalse(limits.sendable(ReceiptFile(png(pngChunk("eXIf", gps)), ReceiptType.PNG)))
        assertTrue(limits.sendable(ReceiptFile(webp(), ReceiptType.WEBP)))
        assertFalse(limits.sendable(ReceiptFile(webp(webpChunk("EXIF", gps)), ReceiptType.WEBP)))
        // A PDF goes as it is.
        assertTrue(limits.sendable(ReceiptFile("%PDF-1.4 /Author (x)".encodeToByteArray(), ReceiptType.PDF)))
    }

    @Test
    fun heicIsReadOnlyToBecomeAJpeg() {
        val heic = ImageFixtures.heicHead()
        assertTrue(ReceiptType.isHeif(heic))
        assertTrue(ReceiptType.isHeif(ImageFixtures.heicHead("mif1")))
        assertFalse(ReceiptType.isHeif(ImageFixtures.heicHead("isom")), "an MP4 video")
        assertFalse(ReceiptType.isHeif(heic.copyOf(11)))
        assertNull(ReceiptType.sniff(heic), "never a type that is sent")
        val all = ReceiptLimits.CONTRACT
        assertEquals(ReceiptLimits.Intake.Image(ReceiptType.JPEG), all.intake(heic))
        assertTrue("image/heic" in all.mimeTypes && "image/heif" in all.mimeTypes)
        assertNull(all.intake(heic, heif = false), "a device that cannot decode HEIC does not take one")
        assertFalse("image/heic" in all.mimeTypes(heif = false) || "image/heif" in all.mimeTypes(heif = false))
        assertTrue("image/jpeg" in all.mimeTypes(heif = false))
        // Without JPEG among the types taken, a HEIC photo cannot go up at all.
        val noJpeg = all.copy(types = setOf(ReceiptType.PNG, ReceiptType.PDF))
        assertNull(noJpeg.intake(heic))
        assertFalse("image/heic" in noJpeg.mimeTypes)
    }

    @Test
    fun everyImageIsReencodedAsItsOwnTypeAndAPdfGoesAsItIs() {
        val all = ReceiptLimits.CONTRACT
        assertEquals(ReceiptLimits.Intake.Document, all.intake("%PDF-1.7".encodeToByteArray()))
        assertEquals(ReceiptLimits.Intake.Image(ReceiptType.PNG), all.intake(png()))
        assertEquals(ReceiptLimits.Intake.Image(ReceiptType.WEBP), all.intake(webp()))
        assertEquals(ReceiptLimits.Intake.Image(ReceiptType.JPEG), all.intake(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte())))
        assertNull(all.intake("GIF89a".encodeToByteArray()))
        assertNull(all.copy(types = setOf(ReceiptType.PDF)).intake(png()), "a type not taken")
    }
}
