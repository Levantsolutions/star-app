package com.starucation.core.photo

/**
 * The check run on a PNG or WebP before it is sent (D-112), beside [JpegMetadata] for JPEG. The app re-encodes every
 * picture, which writes no metadata; this confirms it. A file is clean only when it parses to its end and holds no chunk
 * that can carry metadata: EXIF (camera, time, GPS location), XMP, or text.
 */
object ImageMetadata {
    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    /** PNG chunks that carry metadata rather than the picture: EXIF, the three text kinds, and the time. */
    private val PNG_METADATA = setOf("eXIf", "tEXt", "zTXt", "iTXt", "tIME")

    /** WebP chunks that carry metadata. */
    private val WEBP_METADATA = setOf("EXIF", "XMP ")

    private const val PNG_LENGTH = 4
    private const val PNG_TYPE = 4
    private const val PNG_CRC = 4
    private const val RIFF_HEADER = 12
    private const val CHUNK_HEADER = 8

    /** The chunk types of [png] in order, or null when it is not a well-formed PNG ending in IEND. */
    fun pngChunks(png: ByteArray): List<String>? {
        if (png.size < PNG_SIGNATURE.size || !PNG_SIGNATURE.indices.all { png[it] == PNG_SIGNATURE[it] }) return null
        val found = mutableListOf<String>()
        var i = PNG_SIGNATURE.size
        while (i + PNG_LENGTH + PNG_TYPE <= png.size) {
            val length = bigEndian(png, i)
            if (length < 0) return null
            val type = png.copyOfRange(i + PNG_LENGTH, i + PNG_LENGTH + PNG_TYPE).decodeToString()
            val next = i.toLong() + PNG_LENGTH + PNG_TYPE + length + PNG_CRC
            if (next > png.size) return null
            found += type
            i = next.toInt()
            if (type == "IEND") return found.takeIf { i == png.size }
        }
        return null
    }

    /** The chunk types of [webp] in order, or null when it is not a well-formed WebP. */
    fun webpChunks(webp: ByteArray): List<String>? {
        if (webp.size < RIFF_HEADER || webp.copyOfRange(0, 4).decodeToString() != "RIFF" ||
            webp.copyOfRange(8, 12).decodeToString() != "WEBP"
        ) return null
        val end = littleEndian(webp, 4) + CHUNK_HEADER
        if (end != webp.size.toLong()) return null
        val found = mutableListOf<String>()
        var i = RIFF_HEADER
        while (i < webp.size) {
            if (i + CHUNK_HEADER > webp.size) return null
            val size = littleEndian(webp, i + 4)
            val next = i.toLong() + CHUNK_HEADER + size + (size and 1L)
            if (next > webp.size) return null
            found += webp.copyOfRange(i, i + 4).decodeToString()
            i = next.toInt()
        }
        return found.takeIf { it.isNotEmpty() }
    }

    fun isCleanPng(png: ByteArray): Boolean = pngChunks(png)?.none { it in PNG_METADATA } ?: false

    fun isCleanWebp(webp: ByteArray): Boolean = webpChunks(webp)?.none { it in WEBP_METADATA } ?: false

    private fun bigEndian(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0xFF) shl 24) or ((b[at + 1].toInt() and 0xFF) shl 16) or
            ((b[at + 2].toInt() and 0xFF) shl 8) or (b[at + 3].toInt() and 0xFF)

    private fun littleEndian(b: ByteArray, at: Int): Long =
        (b[at].toLong() and 0xFF) or ((b[at + 1].toLong() and 0xFF) shl 8) or
            ((b[at + 2].toLong() and 0xFF) shl 16) or ((b[at + 3].toLong() and 0xFF) shl 24)
}
