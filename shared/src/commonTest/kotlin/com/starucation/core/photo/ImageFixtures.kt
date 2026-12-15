package com.starucation.core.photo

/** Small well-formed PNG and WebP files for tests; [extra] chunks are put before the image data. The CRCs are not real. */
object ImageFixtures {
    private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    fun pngChunk(type: String, data: ByteArray = ByteArray(0)): ByteArray =
        be(data.size) + type.encodeToByteArray() + data + byteArrayOf(0, 0, 0, 0)

    fun png(vararg extra: ByteArray): ByteArray =
        SIGNATURE + pngChunk("IHDR", be(1) + be(1) + byteArrayOf(8, 2, 0, 0, 0)) +
            extra.fold(ByteArray(0)) { a, b -> a + b } + pngChunk("IDAT", byteArrayOf(1, 2, 3)) + pngChunk("IEND")

    fun webpChunk(type: String, data: ByteArray): ByteArray =
        type.encodeToByteArray() + le(data.size) + data + if (data.size % 2 == 1) byteArrayOf(0) else ByteArray(0)

    fun webp(vararg extra: ByteArray): ByteArray {
        val body = "WEBP".encodeToByteArray() + webpChunk("VP8X", ByteArray(10)) + webpChunk("VP8 ", byteArrayOf(1, 2, 3)) +
            extra.fold(ByteArray(0)) { a, b -> a + b }
        return "RIFF".encodeToByteArray() + le(body.size) + body
    }

    /** The start of a HEIC photo as an iPhone writes it: an `ftyp` box with the `heic` brand. */
    fun heicHead(brand: String = "heic"): ByteArray = be(24) + "ftyp$brand".encodeToByteArray() + be(0) + "mif1heic".encodeToByteArray()

    private fun be(n: Int) = byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte())
    private fun le(n: Int) = byteArrayOf(n.toByte(), (n ushr 8).toByte(), (n ushr 16).toByte(), (n ushr 24).toByte())
}
