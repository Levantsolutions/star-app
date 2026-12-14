package com.starucation.core.net

import kotlin.random.Random

/**
 * A `multipart/form-data` body with one file part (contract step 1.6), built in memory: no file is written. The part's
 * file name is chosen by the caller and must be neutral (`receipt.pdf`), never the name the person's file had.
 */
class MultipartBody internal constructor(val bytes: ByteArray, val contentType: String) {
    /** Never prints the content: it is a person's document. */
    override fun toString(): String = "MultipartBody(${bytes.size} bytes)"
}

object Multipart {
    private const val BOUNDARY_LENGTH = 32
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
    private const val MAX_TRIES = 8

    /** One `file` part named [field] with [content] of type [mime]; no other field. */
    fun singleFile(field: String, fileName: String, mime: String, content: ByteArray, random: Random = Random.Default): MultipartBody {
        require(SAFE_TOKEN.matches(field) && SAFE_FILE.matches(fileName) && SAFE_MIME.matches(mime)) { "unsafe part header" }
        var boundary = newBoundary(random)
        var tries = 1
        while (contains(content, ("--$boundary").encodeToByteArray())) {
            check(tries < MAX_TRIES) { "no free boundary" }
            boundary = newBoundary(random); tries++
        }
        val head = "--$boundary\r\nContent-Disposition: form-data; name=\"$field\"; filename=\"$fileName\"\r\nContent-Type: $mime\r\n\r\n"
        val tail = "\r\n--$boundary--\r\n"
        return MultipartBody(head.encodeToByteArray() + content + tail.encodeToByteArray(), "multipart/form-data; boundary=$boundary")
    }

    private fun newBoundary(random: Random): String =
        "starucation" + (1..BOUNDARY_LENGTH).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")

    internal fun contains(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty() || needle.size > haystack.size) return needle.isEmpty()
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return true
        }
        return false
    }

    private val SAFE_TOKEN = Regex("^[a-z]{1,16}$")
    private val SAFE_FILE = Regex("^[a-z]{1,16}\\.[a-z]{3,4}$")
    private val SAFE_MIME = Regex("^[a-z]+/[a-z0-9.+-]+$")
}
