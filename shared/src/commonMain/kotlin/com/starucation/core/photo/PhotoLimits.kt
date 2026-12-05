package com.starucation.core.photo

/** Upload limits (APIS-NEEDED #10): one JPEG of at most 4 MB and 2,048 px on its longer side, metadata removed. */
object PhotoLimits {
    const val MAX_BYTES = 4 * 1024 * 1024
    const val MAX_EDGE = 2048

    /** True when [jpeg] may be sent: within the size limit and free of metadata. */
    fun acceptable(jpeg: ByteArray): Boolean = jpeg.size <= MAX_BYTES && JpegMetadata.isClean(jpeg)
}
