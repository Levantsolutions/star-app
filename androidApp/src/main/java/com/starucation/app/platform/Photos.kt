package com.starucation.app.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import com.starucation.core.photo.JpegMetadata
import com.starucation.core.photo.PhotoLimits
import com.starucation.core.photo.PhotoScratch
import com.starucation.core.photo.ScratchFiles
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The app-private folder the camera app writes into (shared through a FileProvider limited to it).
 * Not the gallery (nothing goes to MediaStore), not the cache, and excluded from backup like the
 * rest of the app's files. Files live only until the photo is read.
 */
class AndroidScratchFiles(private val context: Context) : ScratchFiles {
    private val dir: File get() = File(context.filesDir, DIR).apply { mkdirs() }

    override fun create(): String = File.createTempFile("capture-", ".jpg", dir).name
    override fun delete(name: String): Boolean = File(dir, name).delete()
    override fun list(): List<String> = dir.list()?.toList().orEmpty()

    /** The content address the camera app writes to. */
    fun uriFor(name: String): Uri = FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, File(dir, name))

    companion object {
        const val DIR = "photos-in-progress"
        const val AUTHORITY_SUFFIX = ".photos"

        fun scratch(context: Context) = PhotoScratch(AndroidScratchFiles(context.applicationContext))
    }
}

/**
 * Turns a photo into what may be uploaded: decoded, turned upright, scaled to at most 2,048 px,
 * re-encoded as JPEG (which leaves the original's metadata behind), then stripped of any metadata
 * segment and checked. The result exists only in memory.
 */
object PhotoPrep {
    private val QUALITIES = intArrayOf(85, 70, 55)

    /** Returns the clean JPEG, or null if the photo cannot be read or made small enough. */
    fun prepare(context: Context, uri: Uri): ByteArray? {
        val bitmap = try { decode(context, uri) } catch (ignored: Exception) { null } ?: return null
        try {
            for (q in QUALITIES) {
                val out = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, q, out)
                val clean = JpegMetadata.strip(out.toByteArray())
                if (PhotoLimits.acceptable(clean)) return clean
            }
            return null
        } finally {
            bitmap.recycle()
        }
    }

    private fun decode(context: Context, uri: Uri): Bitmap? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // ImageDecoder applies the EXIF orientation itself and reads JPEG, PNG, WebP and HEIC.
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val scale = PhotoLimits.MAX_EDGE.toDouble() / max(info.size.width, info.size.height)
                if (scale < 1) {
                    decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1), (info.size.height * scale).roundToInt().coerceAtLeast(1))
                }
            }
        } else decodeLegacy(context, uri)

    /** Android 8.0 and 8.1: sample down while decoding, then turn upright from the EXIF orientation. */
    private fun decodeLegacy(context: Context, uri: Uri): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PhotoLimits.MAX_EDGE) sample *= 2
        val raw = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            ?: return null
        val degrees = resolver.openInputStream(uri)?.use {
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
