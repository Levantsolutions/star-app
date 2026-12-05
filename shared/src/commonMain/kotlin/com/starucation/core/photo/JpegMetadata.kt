package com.starucation.core.photo

/**
 * Removes every metadata segment from a JPEG before it is uploaded: EXIF (camera, time, GPS location),
 * XMP, IPTC, ICC profiles, comments and any thumbnail they carry (all APPn and COM segments), and any
 * bytes after the end-of-image marker. The image data itself is copied unchanged.
 *
 * The app re-encodes every photo first (which already drops most metadata); this is the second,
 * checked pass. [isClean] is the check run before anything is sent.
 */
object JpegMetadata {
    private const val MARKER = 0xFF
    private const val SOI = 0xD8
    private const val EOI = 0xD9
    private const val SOS = 0xDA
    private const val TEM = 0x01
    private const val COM = 0xFE
    private val RST = 0xD0..0xD7
    private val APP = 0xE0..0xEF

    /** True for segments that carry metadata rather than image data. */
    fun isMetadata(marker: Int): Boolean = marker in APP || marker == COM

    /** A copy of [jpeg] without metadata. Throws [IllegalArgumentException] if it is not a well-formed JPEG. */
    fun strip(jpeg: ByteArray): ByteArray {
        val out = Bytes(jpeg.size)
        walk(jpeg) { marker, from, to -> if (!isMetadata(marker)) out.append(jpeg, from, to) }
        return out.toByteArray()
    }

    /** The metadata markers present, in order (for example 0xE1 for EXIF). Empty when clean. */
    fun metadataMarkers(jpeg: ByteArray): List<Int> {
        val found = mutableListOf<Int>()
        walk(jpeg) { marker, _, _ -> if (isMetadata(marker)) found += marker }
        return found
    }

    /** True when [jpeg] is a well-formed JPEG with no metadata and nothing after its end. */
    fun isClean(jpeg: ByteArray): Boolean = try {
        var trailing = false
        walk(jpeg, onTrailing = { trailing = true }) { _, _, _ -> }
        metadataMarkers(jpeg).isEmpty() && !trailing
    } catch (ignored: IllegalArgumentException) {
        false
    }

    /**
     * Calls [segment] with each marker and the byte range [from, to) that holds it (marker, length and
     * payload; for SOS also the entropy-coded data after it). Stops at EOI.
     */
    @Suppress("CyclomaticComplexMethod", "NestedBlockDepth")
    private fun walk(jpeg: ByteArray, onTrailing: () -> Unit = {}, segment: (marker: Int, from: Int, to: Int) -> Unit) {
        fun at(i: Int): Int = jpeg[i].toInt() and 0xFF
        require(jpeg.size >= 4 && at(0) == MARKER && at(1) == SOI) { "not a JPEG" }
        segment(SOI, 0, 2)
        var i = 2
        while (i < jpeg.size) {
            require(at(i) == MARKER) { "expected a marker" }
            var m = i + 1
            while (m < jpeg.size && at(m) == MARKER) m++ // fill bytes
            require(m < jpeg.size) { "truncated" }
            val marker = at(m)
            val start = m - 1
            when {
                marker == EOI -> {
                    segment(EOI, start, m + 1)
                    if (m + 1 < jpeg.size) onTrailing()
                    return
                }
                marker == SOI -> throw IllegalArgumentException("nested image")
                marker == TEM || marker in RST -> { segment(marker, start, m + 1); i = m + 1 }
                else -> {
                    require(m + 2 < jpeg.size) { "truncated" }
                    val length = (at(m + 1) shl 8) or at(m + 2)
                    require(length >= 2) { "bad segment length" }
                    var end = m + 1 + length
                    require(end <= jpeg.size) { "truncated" }
                    if (marker == SOS) {
                        // Entropy-coded data runs until a marker that is neither stuffing (FF00) nor a restart.
                        while (end < jpeg.size - 1 && !(at(end) == MARKER && at(end + 1) != 0 && at(end + 1) !in RST)) end++
                        if (end >= jpeg.size - 1) throw IllegalArgumentException("truncated")
                    }
                    segment(marker, start, end)
                    i = end
                }
            }
        }
        throw IllegalArgumentException("no end of image")
    }

    /** A growable byte buffer (common code has no ByteArrayOutputStream). */
    private class Bytes(capacity: Int) {
        private var data = ByteArray(maxOf(capacity, 16))
        private var size = 0

        fun append(src: ByteArray, from: Int, to: Int) {
            val n = to - from
            if (size + n > data.size) data = data.copyOf(maxOf(data.size * 2, size + n))
            src.copyInto(data, size, from, to)
            size += n
        }

        fun toByteArray(): ByteArray = data.copyOf(size)
    }
}
