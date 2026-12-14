package com.starucation.core.net

/**
 * The small HTTP surface the core needs. The real implementation (Ktor) lives in
 * `net/ktor/`; tests use fakes. Keeping this interface tiny means the contract
 * logic is tested without a network.
 *
 * Rules every implementation must follow (section 10 of docs/PROMPT.md):
 * - TLS only, system trust store, no certificate pinning (school addresses vary);
 * - no cookies, no HTTP cache (every answer is `no-store`);
 * - a timeout on every request; cancellation when the caller is cancelled.
 */
interface HttpTransport {
    suspend fun execute(request: HttpRequest): HttpResponse
}

enum class HttpMethod(val idempotent: Boolean) {
    GET(true), PUT(true), DELETE(true), POST(false),

    /** Never retried: a cancel that reached the server must not be sent twice (wiring step 3d-3). */
    PATCH(false)
}

data class HttpRequest(
    val method: HttpMethod,
    /** Absolute https URL. Never carries personal data in the query beyond what the contract defines. */
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
    /**
     * A binary body, sent instead of [body] (a multipart upload, contract step 1.6). The headers then carry its
     * `Content-Type` and `Content-Length`; the transport passes both with the bytes. Never printed.
     */
    val bytes: ByteArray? = null,
    /**
     * A binary answer is wanted (the signing document, contract step 1.3 part 2b): a 2xx body is read as bytes, in
     * memory only, up to [MAX_BINARY_BYTES], into [HttpResponse.bytes]; an error answer is still read as text.
     */
    val binary: Boolean = false,
) {
    init { require(body == null || bytes == null) { "one body only" } }

    override fun toString(): String = "HttpRequest($method ${redactUrl(url)})"

    override fun equals(other: Any?): Boolean = other is HttpRequest && method == other.method && url == other.url &&
        headers == other.headers && body == other.body && bytes.contentEquals(other.bytes) && binary == other.binary

    override fun hashCode(): Int = ((method.hashCode() * 31 + url.hashCode()) * 31 + headers.hashCode()) * 31 + (body?.hashCode() ?: 0)

    companion object {
        /** The largest binary answer read (a signing document). A longer one is not read on, and comes back without bytes. */
        const val MAX_BINARY_BYTES = 30L * 1024 * 1024
    }
}

data class HttpResponse(
    val status: Int,
    val headers: Map<String, String> = emptyMap(),
    val body: String = "",
    /** A 2xx binary answer ([HttpRequest.binary]); null otherwise, or when it was over the limit. Never printed. */
    val bytes: ByteArray? = null,
) {
    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    /** Never prints the body: it can hold personal data or a token. */
    override fun toString(): String = "HttpResponse($status)"

    override fun equals(other: Any?): Boolean = other is HttpResponse && status == other.status && headers == other.headers &&
        body == other.body && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = (status * 31 + headers.hashCode()) * 31 + body.hashCode()
}

/** Thrown by transports for network-level failures (no connection, timeout). */
class NetworkUnavailable(cause: Throwable? = null) : Exception("network unavailable", cause)

/** Drops the query string and fragment so URLs can appear in diagnostics. */
fun redactUrl(url: String): String = url.substringBefore('#').substringBefore('?')
