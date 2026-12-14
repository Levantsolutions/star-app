package com.starucation.core.net

import kotlin.random.Random

/**
 * A `multipart/form-data` body (contract step 1.6), built in memory: no file is written. Each part's file name is
 * chosen by the caller and must be neutral (`receipt.pdf`), never the name the person's file had.
 */
class MultipartBody internal constructor(val bytes: ByteArray, val contentType: String) {
    /** Never prints the content: it is a person's document. */
    override fun toString(): String = "MultipartBody(${bytes.size} bytes)"
}

/** One file to send: a neutral [fileName] (`attachment.pdf`), never the person's own, its [mime] type and its bytes. */
class FilePart(val fileName: String, val mime: String, val content: ByteArray) {
    /** Never prints the content. */
    override fun toString(): String = "FilePart($mime, ${content.size} bytes)"
}

object Multipart {
    private const val BOUNDARY_LENGTH = 32
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
    private const val MAX_TRIES = 8

    /** One `file` part named [field] with [content] of type [mime]; no other field. */
    fun singleFile(field: String, fileName: String, mime: String, content: ByteArray, random: Random = Random.Default): MultipartBody =
        build(null, field, listOf(FilePart(fileName, mime, content)), random)

    /**
     * A text field [textField] holding [text] (the inbox's `payload`, JSON text), then one part named [fileField] for each
     * of [files], in order (contract step 1.6). Every part name is neutral and chosen by the caller.
     */
    fun form(textField: String, text: String, fileField: String, files: List<FilePart>, random: Random = Random.Default): MultipartBody =
        build(textField to text, fileField, files, random)

    private fun build(text: Pair<String, String>?, fileField: String, files: List<FilePart>, random: Random): MultipartBody {
        require(SAFE_TOKEN.matches(fileField) && (text == null || SAFE_TOKEN.matches(text.first))) { "unsafe part header" }
        require(files.all { SAFE_FILE.matches(it.fileName) && SAFE_MIME.matches(it.mime) }) { "unsafe part header" }
        val textBytes = text?.second?.encodeToByteArray()
        val contents = files.map { it.content } + listOfNotNull(textBytes)
        var boundary = newBoundary(random)
        var tries = 1
        while (contents.any { contains(it, ("--$boundary").encodeToByteArray()) }) {
            check(tries < MAX_TRIES) { "no free boundary" }
            boundary = newBoundary(random); tries++
        }
        var out = ByteArray(0)
        if (text != null && textBytes != null) {
            out += "--$boundary\r\nContent-Disposition: form-data; name=\"${text.first}\"\r\n\r\n".encodeToByteArray() + textBytes + "\r\n".encodeToByteArray()
        }
        for (f in files) {
            val head = "--$boundary\r\nContent-Disposition: form-data; name=\"$fileField\"; filename=\"${f.fileName}\"\r\nContent-Type: ${f.mime}\r\n\r\n"
            out += head.encodeToByteArray() + f.content + "\r\n".encodeToByteArray()
        }
        out += "--$boundary--\r\n".encodeToByteArray()
        return MultipartBody(out, "multipart/form-data; boundary=$boundary")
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
