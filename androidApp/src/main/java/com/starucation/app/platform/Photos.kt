package com.starucation.app.platform

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.FileProvider
import com.starucation.app.ui.theme.StarLightColors
import com.starucation.core.expenses.ReceiptType
import com.starucation.core.photo.ImageMetadata
import com.starucation.core.photo.JpegMetadata
import com.starucation.core.photo.PhotoLimits
import com.starucation.core.photo.PhotoScratch
import com.starucation.core.photo.ScratchFiles
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The app-private folder the camera app writes into (shared through a FileProvider limited to it).
 * Not the gallery (nothing goes to MediaStore), not the cache, and excluded from backup like the
 * rest of the app's files. Files live only until the photo is read.
 */
class AndroidScratchFiles(private val context: Context) : ScratchFiles {
    private val dir: File get() = File(context.filesDir, DIR)

    // Only a new capture makes the folder: a sweep or a delete never does, so after a wipe a camera app still holding
    // an old address finds no folder to write into (D-155).
    override fun create(): String = File.createTempFile("capture-", ".jpg", dir.apply { mkdirs() }).name
    override fun delete(name: String): Boolean = File(dir, name).delete()
    override fun list(): List<String> = dir.list()?.toList().orEmpty()

    /** The content address the camera app writes to. */
    fun uriFor(name: String): Uri = FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, File(dir, name))

    companion object {
        const val DIR = "photos-in-progress"
        const val AUTHORITY_SUFFIX = ".photos"

        fun scratch(context: Context) = PhotoScratch(AndroidScratchFiles(context.applicationContext))

        /**
         * Every photo still in the folder goes, with the folder (D-155): a photo can show a child or their work, so none
         * outlives the session it was taken in. Run by every wipe; the folder is made again when a photo is next taken.
         */
        fun wipe(context: Context) {
            // A camera app still open takes back nothing: its write grant to every capture address ends first.
            runCatching {
                context.revokeUriPermission(
                    Uri.parse("content://" + context.packageName + AUTHORITY_SUFFIX + "/"),
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            File(context.filesDir, DIR).deleteRecursively()
        }
    }
}

/**
 * Turns a picture into what may be uploaded (D-112): decoded, turned upright, scaled to at most 2,048 px on its long
 * side, and re-encoded, which leaves everything of the original file behind (its EXIF, GPS location, XMP and text).
 * A JPEG is then stripped of any metadata segment; every result is checked before it is returned. A HEIC or HEIF photo
 * is re-encoded as a JPEG; a PNG or WebP as itself. The result exists only in memory.
 */
object PhotoPrep {
    private val QUALITIES = intArrayOf(85, 70, 55)

    /** PNG is lossless; the quality is ignored. */
    private const val PNG_QUALITY = 100

    /**
     * Returns the clean picture as [sendAs], or null if it cannot be read, or (a JPEG) cannot be made small enough. A
     * PNG or WebP may come back larger than the upload limit; the caller then tries a JPEG (for a PNG) or refuses it.
     */
    fun prepare(context: Context, uri: Uri, sendAs: ReceiptType = ReceiptType.JPEG): ByteArray? =
        prepare(FromUri(context.contentResolver, uri), sendAs)

    /** The same, from a file (the tests' way in). */
    internal fun prepare(file: File, sendAs: ReceiptType): ByteArray? = prepare(FromFile(file), sendAs)

    /** Where the picture is read from: opened as often as the decoding needs. */
    private interface Input {
        fun open(): InputStream?

        @RequiresApi(Build.VERSION_CODES.P)
        fun source(): ImageDecoder.Source
    }

    private class FromUri(private val resolver: ContentResolver, private val uri: Uri) : Input {
        override fun open(): InputStream? = resolver.openInputStream(uri)

        @RequiresApi(Build.VERSION_CODES.P)
        override fun source(): ImageDecoder.Source = ImageDecoder.createSource(resolver, uri)
    }

    private class FromFile(private val file: File) : Input {
        override fun open(): InputStream = file.inputStream()

        @RequiresApi(Build.VERSION_CODES.P)
        override fun source(): ImageDecoder.Source = ImageDecoder.createSource(file)
    }

    private fun prepare(input: Input, sendAs: ReceiptType): ByteArray? {
        if (sendAs == ReceiptType.PDF) return null
        val bitmap = try { decode(input) } catch (ignored: Exception) { null } ?: return null
        try {
            return when (sendAs) {
                ReceiptType.JPEG -> jpeg(bitmap)
                ReceiptType.PNG -> encode(bitmap, Bitmap.CompressFormat.PNG, PNG_QUALITY)?.takeIf(ImageMetadata::isCleanPng)
                ReceiptType.WEBP -> webp(bitmap)
                ReceiptType.PDF -> null
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun jpeg(bitmap: Bitmap): ByteArray? {
        // JPEG has no transparency: a transparent picture is laid on white, not left to turn black.
        val opaque = if (bitmap.hasAlpha()) onWhite(bitmap) else bitmap
        try {
            for (q in QUALITIES) {
                val clean = JpegMetadata.strip(encode(opaque, Bitmap.CompressFormat.JPEG, q) ?: return null)
                if (PhotoLimits.acceptable(clean)) return clean
            }
            return null
        } finally {
            if (opaque !== bitmap) opaque.recycle()
        }
    }

    private fun webp(bitmap: Bitmap): ByteArray? {
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
        }
        var last: ByteArray? = null
        for (q in QUALITIES) {
            last = encode(bitmap, format, q)?.takeIf(ImageMetadata::isCleanWebp) ?: return null
            if (last.size <= PhotoLimits.MAX_BYTES) return last
        }
        return last
    }

    private fun encode(bitmap: Bitmap, format: Bitmap.CompressFormat, quality: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        return if (bitmap.compress(format, quality, out)) out.toByteArray() else null
    }

    private fun onWhite(bitmap: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            // Its own token (D-212), white in both themes: a change to the screens' surface never changes uploaded photos.
            drawColor(StarLightColors.photoFlatten.toArgb())
            drawBitmap(bitmap, 0f, 0f, null)
        }
        return out
    }

    private fun decode(input: Input): Bitmap? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // ImageDecoder applies the EXIF orientation itself and reads JPEG, PNG, WebP and HEIC.
            ImageDecoder.decodeBitmap(input.source()) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val scale = PhotoLimits.MAX_EDGE.toDouble() / max(info.size.width, info.size.height)
                if (scale < 1) {
                    decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1), (info.size.height * scale).roundToInt().coerceAtLeast(1))
                }
            }
        } else decodeLegacy(input)

    /** Android 8.0 and 8.1: sample down while decoding, then turn upright from the EXIF orientation. */
    private fun decodeLegacy(input: Input): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        input.open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PhotoLimits.MAX_EDGE) sample *= 2
        val raw = input.open()?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            ?: return null
        val degrees = input.open()?.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f
        val scale = (PhotoLimits.MAX_EDGE.toFloat() / max(raw.width, raw.height)).coerceAtMost(1f)
        if (degrees == 0f && scale == 1f) return raw
        val matrix = Matrix().apply { postRotate(degrees); postScale(scale, scale) }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true).also { if (it !== raw) raw.recycle() }
    }
}
