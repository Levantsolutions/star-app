package com.starucation.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.toArgb
import com.starucation.app.ui.theme.StarDarkColors
import com.starucation.app.ui.theme.StarLightColors
import android.media.ExifInterface
import com.starucation.app.platform.PhotoPrep
import com.starucation.core.expenses.ReceiptType
import com.starucation.core.photo.ImageMetadata
import com.starucation.core.photo.JpegMetadata
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D-112: every picture is decoded and re-encoded before upload, so no EXIF, GPS location or text survives, whatever its
 * type. Each test makes a made-up picture carrying a GPS position and a marker string, runs it through [PhotoPrep], and
 * checks that the result is clean, holds neither, and is at most 2,048 px on its long side.
 *
 * HEIC is not covered here: the test machine has no HEIC encoder to make one. A HEIC photo takes the JPEG path below,
 * and its detection is covered in the shared ImageMetadataTest.
 */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UploadPrepTest {
    @get:Rule val folder = TemporaryFolder()

    private val marker = "MadeUpCam GPS 12.3456"

    @Test
    fun aJpegLosesItsExifAndLocation() {
        val file = folder.newFile("in.jpg")
        file.writeBytes(encode(picture(), Bitmap.CompressFormat.JPEG))
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "12/1,20/1,4416/100")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "65/1,25/1,5556/100")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
            setAttribute(ExifInterface.TAG_MAKE, marker)
            setAttribute(ExifInterface.TAG_DATETIME, "2026:12:01 08:15:00")
            saveAttributes()
        }
        assertTrue(ExifInterface(file.path).getLatLong(FloatArray(2)), "the made-up photo carries a location")
        assertContains(String(file.readBytes(), Charsets.ISO_8859_1), marker)

        val out = assertNotNull(PhotoPrep.prepare(file, ReceiptType.JPEG))
        assertTrue(JpegMetadata.isClean(out))
        assertFalse(ExifInterface(ByteArrayInputStream(out)).getLatLong(FloatArray(2)), "no location survived")
        assertClean(out)
    }

    @Test
    fun aPngLosesItsExifAndTextChunks() {
        val plain = encode(picture(), Bitmap.CompressFormat.PNG)
        val tiff = "MM".toByteArray() + byteArrayOf(0, 42, 0, 0, 0, 8) + marker.toByteArray()
        val tagged = insertAfterHeader(plain, pngChunk("eXIf", tiff) + pngChunk("tEXt", "Comment\u0000$marker".toByteArray()))
        val chunks = assertNotNull(ImageMetadata.pngChunks(tagged))
        assertTrue("eXIf" in chunks && "tEXt" in chunks, "the made-up picture carries metadata: $chunks")
        val file = folder.newFile("in.png").apply { writeBytes(tagged) }

        val out = assertNotNull(PhotoPrep.prepare(file, ReceiptType.PNG))
        assertTrue(ImageMetadata.isCleanPng(out))
        assertClean(out)
    }

    @Test
    fun aWebpLosesItsExifAndXmp() {
        val bitmap = picture()
        val plain = encode(bitmap, Bitmap.CompressFormat.WEBP_LOSSY)
        val tagged = extendedWebp(plain, 3000, 1500, webpChunk("EXIF", marker.toByteArray()) + webpChunk("XMP ", marker.toByteArray()))
        val chunks = assertNotNull(ImageMetadata.webpChunks(tagged))
        assertTrue("EXIF" in chunks && "XMP " in chunks, "the made-up picture carries metadata: $chunks")
        val file = folder.newFile("in.webp").apply { writeBytes(tagged) }

        val out = assertNotNull(PhotoPrep.prepare(file, ReceiptType.WEBP))
        assertTrue(ImageMetadata.isCleanWebp(out))
        assertClean(out)
    }

    @Test
    fun aTransparentPictureSentAsJpegIsLaidOnWhite() {
        val clear = Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888).apply { eraseColor(0) }
        val file = folder.newFile("clear.png").apply { writeBytes(encode(clear, Bitmap.CompressFormat.PNG)) }
        val out = assertNotNull(PhotoPrep.prepare(file, ReceiptType.JPEG))
        val back = BitmapFactory.decodeByteArray(out, 0, out.size)
        val pixel = back.getPixel(10, 10)
        assertTrue((pixel and 0xFF) > 240 && (pixel shr 8 and 0xFF) > 240 && (pixel shr 16 and 0xFF) > 240, "white, not black")
    }

    @Test
    fun aPdfIsNeverAPicture() {
        val file = folder.newFile("in.pdf").apply { writeBytes("%PDF-1.4 made up".toByteArray()) }
        assertNull(PhotoPrep.prepare(file, ReceiptType.PDF))
    }

    /** The result holds no trace of the marker and is scaled to 2,048 px on its long side. */
    private fun assertClean(out: ByteArray) {
        assertFalse(String(out, Charsets.ISO_8859_1).contains("MadeUpCam"), "the marker survived")
        assertFalse(String(out, Charsets.ISO_8859_1).contains("12.3456"), "the position survived")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(out, 0, out.size, bounds)
        assertEquals(2048, maxOf(bounds.outWidth, bounds.outHeight))
    }

    @Test
    fun thePhotoFlattenTokenIsPureWhiteInBothThemes() {
        // D-212: Photos flattens onto its own token; it must stay opaque white (ARGB -1), the colour used before D-204,
        // and the same in the dark set, so uploaded pixels never follow the theme or the screens' surface.
        assertEquals(-1, StarLightColors.photoFlatten.toArgb())
        assertEquals(-1, StarDarkColors.photoFlatten.toArgb())
    }

    /** A made-up 3,000 by 1,500 picture: two flat areas, nothing personal. */
    private fun picture(): Bitmap = Bitmap.createBitmap(3000, 1500, Bitmap.Config.ARGB_8888).apply {
        eraseColor(StarLightColors.ink.toArgb())
        for (x in 0 until 1500) for (y in 0 until 50) setPixel(x, y, StarLightColors.surface.toArgb())
        setHasAlpha(false)
    }

    private fun encode(bitmap: Bitmap, format: Bitmap.CompressFormat): ByteArray =
        ByteArrayOutputStream().also { bitmap.compress(format, 90, it) }.toByteArray()

    private fun pngChunk(type: String, data: ByteArray): ByteArray {
        val typeBytes = type.toByteArray()
        val crc = CRC32().apply { update(typeBytes); update(data) }.value
        return be(data.size) + typeBytes + data + be(crc.toInt())
    }

    /** [extra] placed right after the IHDR chunk (8-byte signature, then 25 bytes of IHDR), before the image data. */
    private fun insertAfterHeader(png: ByteArray, extra: ByteArray): ByteArray {
        val at = 8 + 25
        return png.copyOfRange(0, at) + extra + png.copyOfRange(at, png.size)
    }

    private fun webpChunk(type: String, data: ByteArray): ByteArray =
        type.toByteArray() + le(data.size) + data + if (data.size % 2 == 1) byteArrayOf(0) else ByteArray(0)

    /**
     * Adds [extra] after the image and flags the file as carrying EXIF and XMP: a simple WebP (one VP8 chunk) is rewritten
     * in the extended form; an extended one (VP8X first, as some encoders write) keeps its header with the flags added.
     */
    private fun extendedWebp(webp: ByteArray, width: Int, height: Int, extra: ByteArray): ByteArray {
        val flags = 0x08 or 0x04
        val first = String(webp.copyOfRange(12, 16), Charsets.ISO_8859_1)
        val chunks = when (first) {
            "VP8X" -> webp.copyOfRange(12, webp.size).also { it[8] = (it[8].toInt() or flags).toByte() }
            "VP8 " -> webpChunk("VP8X", byteArrayOf(flags.toByte(), 0, 0, 0) + le24(width - 1) + le24(height - 1)) +
                webp.copyOfRange(12, webp.size)
            else -> error("an unexpected WebP: $first")
        }
        val body = "WEBP".toByteArray() + chunks + extra
        return "RIFF".toByteArray() + le(body.size) + body
    }

    private fun be(n: Int) = byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte())
    private fun le(n: Int) = byteArrayOf(n.toByte(), (n ushr 8).toByte(), (n ushr 16).toByte(), (n ushr 24).toByte())
    private fun le24(n: Int) = byteArrayOf(n.toByte(), (n ushr 8).toByte(), (n ushr 16).toByte())
}
