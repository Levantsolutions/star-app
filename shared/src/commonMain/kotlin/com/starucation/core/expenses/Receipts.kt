package com.starucation.core.expenses

import com.starucation.core.capability.CapabilityAnswer
import com.starucation.core.photo.ImageMetadata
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

        /**
         * True for a HEIC or HEIF photo (an ISO-BMFF `ftyp` box with a HEIF brand), as an iPhone or many Android
         * cameras save. It is never sent as it is: it is only ever read in order to be re-encoded as a JPEG.
         */
        fun isHeif(bytes: ByteArray): Boolean {
            if (bytes.size < BRAND_AT + BRAND_LEN || !FTYP.indices.all { bytes[FTYP_AT + it] == FTYP[it] }) return false
            val brand = bytes.copyOfRange(BRAND_AT, BRAND_AT + BRAND_LEN).decodeToString()
            return brand in HEIF_BRANDS
        }

        private fun starts(bytes: ByteArray, magic: ByteArray) = bytes.size >= magic.size && magic.indices.all { bytes[it] == magic[it] }

        private val PDF_MAGIC = "%PDF-".encodeToByteArray()
        private val JPEG_MAGIC = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        private val PNG_MAGIC = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        private val RIFF = "RIFF".encodeToByteArray()
        private val WEBP_MAGIC = "WEBP".encodeToByteArray()
        private const val WEBP_AT = 8
        private val FTYP = "ftyp".encodeToByteArray()
        private const val FTYP_AT = 4
        private const val BRAND_AT = 8
        private const val BRAND_LEN = 4
        private val HEIF_BRANDS = setOf("heic", "heix", "hevc", "hevx", "heim", "heis", "hevm", "hevs", "mif1", "msf1")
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

    /**
     * How a picked file goes up (D-112). A PDF goes byte for byte, after the person has been told it may carry details.
     * Every image is decoded and re-encoded, so nothing of the picked file itself goes up: a PNG or WebP stays a PNG or
     * WebP, and a HEIC or HEIF photo becomes a JPEG.
     */
    sealed interface Intake {
        data object Document : Intake

        data class Image(val sendAs: ReceiptType) : Intake
    }

    /** The picker's MIME filter: the types taken, and HEIC and HEIF when a JPEG is taken (they go up as one). */
    val mimeTypes: List<String> get() = mimeTypes(heif = true)

    /** The picker's MIME filter on a device that can ([heif]) or cannot decode HEIC and HEIF (Android 8.x cannot). */
    fun mimeTypes(heif: Boolean): List<String> = types.map { it.mime } + if (heif && ReceiptType.JPEG in types) HEIF_MIMES else emptyList()

    /** The first check, on the bytes as picked: what they really are, or null when that type is not taken. */
    fun typeOf(bytes: ByteArray): ReceiptType? = ReceiptType.sniff(bytes)?.takeIf { it in types }

    /**
     * What happens to a file whose first bytes are [head], or null when it is not taken here. A HEIC or HEIF photo is
     * taken only on a device that can decode it ([heif]).
     */
    fun intake(head: ByteArray, heif: Boolean = true): Intake? {
        val type = typeOf(head)
        return when {
            type == ReceiptType.PDF -> Intake.Document
            type != null -> Intake.Image(type)
            heif && ReceiptType.isHeif(head) && ReceiptType.JPEG in types -> Intake.Image(ReceiptType.JPEG)
            else -> null
        }
    }

    /** The last check, on the bytes actually sent (after a photo is prepared). */
    fun fits(bytes: ByteArray): Boolean = bytes.isNotEmpty() && bytes.size <= maxBytes

    /**
     * The check before anything is sent: the bytes are what [ReceiptFile.type] says and a type taken here, they fit, and a
     * picture carries no metadata (it went through the photo preparation, so no location leaves the phone). A PDF is
     * sent as it is.
     */
    fun sendable(file: ReceiptFile): Boolean = typeOf(file.bytes) == file.type && fits(file.bytes) && when (file.type) {
        ReceiptType.JPEG -> JpegMetadata.isClean(file.bytes)
        ReceiptType.PNG -> ImageMetadata.isCleanPng(file.bytes)
        ReceiptType.WEBP -> ImageMetadata.isCleanWebp(file.bytes)
        ReceiptType.PDF -> true
    }

    /** Whether one more receipt may join [held] receipts. */
    fun roomFor(held: Int): Boolean = held < maxFiles

    /** Whether [held] files, together, are within [maxTotalBytes]. */
    fun fitsTogether(held: List<ReceiptFile>): Boolean = maxTotalBytes == null || held.sumOf { it.bytes.size.toLong() } <= maxTotalBytes

    /** The check before a message with [files] is sent: not too many, each [sendable], and within the total. */
    fun sendableAll(files: List<ReceiptFile>): Boolean = files.size <= maxFiles && files.all(::sendable) && fitsTogether(files)

    companion object {
        private val HEIF_MIMES = listOf("image/heic", "image/heif")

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
