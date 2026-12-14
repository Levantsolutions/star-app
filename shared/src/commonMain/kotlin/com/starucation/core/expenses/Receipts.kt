package com.starucation.core.expenses

import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.photo.JpegMetadata

/** The four receipt types the platform takes (step 1.6), each with the neutral part name it is sent under. */
enum class ReceiptType(val mime: String, val ext: String) {
    PDF("application/pdf", "pdf"), JPEG("image/jpeg", "jpg"), PNG("image/png", "png"), WEBP("image/webp", "webp");

    /** The file name sent with the part: never the person's own file name. */
    val partName: String get() = "receipt.$ext"

    /** The file name an inbox attachment is sent under. */
    val attachmentName: String get() = "attachment.$ext"

    companion object {
        fun fromMime(mime: String): ReceiptType? = entries.firstOrNull { it.mime.equals(mime.trim(), ignoreCase = true) }

        /** The type the bytes really are, by their first bytes, whatever the file is called; null for anything else. */
        fun sniff(bytes: ByteArray): ReceiptType? = when {
            starts(bytes, PDF_MAGIC) -> PDF
            starts(bytes, JPEG_MAGIC) -> JPEG
            starts(bytes, PNG_MAGIC) -> PNG
            starts(bytes, RIFF) && bytes.size >= WEBP_AT + WEBP_MAGIC.size && WEBP_MAGIC.indices.all { bytes[WEBP_AT + it] == WEBP_MAGIC[it] } -> WEBP
            else -> null
        }

        private fun starts(bytes: ByteArray, magic: ByteArray) = bytes.size >= magic.size && magic.indices.all { bytes[it] == magic[it] }

        private val PDF_MAGIC = "%PDF-".encodeToByteArray()
        private val JPEG_MAGIC = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        private val PNG_MAGIC = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        private val RIFF = "RIFF".encodeToByteArray()
        private val WEBP_MAGIC = "WEBP".encodeToByteArray()
        private const val WEBP_AT = 8
    }
}

/**
 * A receipt ready to send: its bytes, held in memory only, and their checked type. Never printed: [toString] gives the
 * type and size only. The person's file name is not part of it.
 */
class ReceiptFile(val bytes: ByteArray, val type: ReceiptType) {
    override fun toString(): String = "ReceiptFile($type, ${bytes.size} bytes)"
}

/**
 * The upload limits: the contract's own (PDF, JPEG, PNG or WebP; 4 MB a file; 10 receipts on a claim, or 3 attachments
 * of 4 MB together on an inbox message), narrowed by what the capability answer lists, never widened. [maxTotalBytes]
 * is the limit on the files together, when there is one.
 */
data class ReceiptLimits(val maxBytes: Long, val maxFiles: Int, val types: Set<ReceiptType>, val maxTotalBytes: Long? = null) {
    enum class Problem { TYPE, SIZE, COUNT }

    /** The picker's MIME filter. */
    val mimeTypes: List<String> get() = types.map { it.mime }

    /** The first check, on the bytes as picked: what they really are, or null when that type is not taken. */
    fun typeOf(bytes: ByteArray): ReceiptType? = ReceiptType.sniff(bytes)?.takeIf { it in types }

    /** The last check, on the bytes actually sent (after a photo is prepared). */
    fun fits(bytes: ByteArray): Boolean = bytes.isNotEmpty() && bytes.size <= maxBytes

    /**
     * The check before anything is sent: the bytes are what [ReceiptFile.type] says and a type taken here, they fit, and a
     * JPEG carries no metadata (it went through the photo preparation, so no location leaves the phone).
     */
    fun sendable(file: ReceiptFile): Boolean =
        typeOf(file.bytes) == file.type && fits(file.bytes) && (file.type != ReceiptType.JPEG || JpegMetadata.isClean(file.bytes))

    /** Whether one more receipt may join [held] receipts. */
    fun roomFor(held: Int): Boolean = held < maxFiles

    /** Whether [held] files, together, are within [maxTotalBytes]. */
    fun fitsTogether(held: List<ReceiptFile>): Boolean = maxTotalBytes == null || held.sumOf { it.bytes.size.toLong() } <= maxTotalBytes

    /** The check before a message with [files] is sent: not too many, each [sendable], and within the total. */
    fun sendableAll(files: List<ReceiptFile>): Boolean = files.size <= maxFiles && files.all(::sendable) && fitsTogether(files)

    companion object {
        const val CONTRACT_MAX_BYTES = 4L * 1024 * 1024
        const val CONTRACT_MAX_FILES = 10

        /** An inbox message takes up to 3 files, 4 MB together (step 1.6); GIF is not among the types at all. */
        const val INBOX_MAX_FILES = 3
        const val INBOX_MAX_TOTAL_BYTES = 4L * 1024 * 1024

        val CONTRACT = ReceiptLimits(CONTRACT_MAX_BYTES, CONTRACT_MAX_FILES, ReceiptType.entries.toSet())

        val INBOX = ReceiptLimits(CONTRACT_MAX_BYTES, INBOX_MAX_FILES, ReceiptType.entries.toSet(), INBOX_MAX_TOTAL_BYTES)

        /** The inbox's limits: the contract's, narrowed by the answer's `uploads` (its `maxFiles` is per request). */
        fun inbox(answer: CapabilityAnswer): ReceiptLimits {
            val base = from(answer)
            return base.copy(
                maxFiles = answer.uploadMaxFiles?.takeIf { it > 0 }?.coerceAtMost(INBOX_MAX_FILES) ?: INBOX_MAX_FILES,
                maxTotalBytes = INBOX_MAX_TOTAL_BYTES,
            )
        }

        fun from(answer: CapabilityAnswer): ReceiptLimits {
            val listed = answer.uploadTypes.mapNotNull(ReceiptType::fromMime).toSet()
            return ReceiptLimits(
                maxBytes = answer.uploadMaxBytes?.takeIf { it > 0 }?.coerceAtMost(CONTRACT_MAX_BYTES) ?: CONTRACT_MAX_BYTES,
                // `uploads.maxFiles` is per request (the inbox takes 3); a receipt goes up alone, and a claim holds 10.
                maxFiles = CONTRACT_MAX_FILES,
                types = if (answer.uploadTypes.isEmpty()) CONTRACT.types else listed,
            )
        }
    }
}
