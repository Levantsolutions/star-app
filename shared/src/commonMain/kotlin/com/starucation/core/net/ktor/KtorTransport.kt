package com.starucation.core.net.ktor

import com.starucation.core.net.HttpMethod
import com.starucation.core.net.HttpRequest
import com.starucation.core.net.HttpResponse
import com.starucation.core.net.HttpTransport
import com.starucation.core.net.NetworkUnavailable
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.headers
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod as KtorMethod
import io.ktor.http.content.ByteArrayContent
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray
import kotlinx.io.IOException
import kotlinx.coroutines.CancellationException

/**
 * The production transport. No cookie storage, no HTTP cache, no logging
 * plugin (a logging plugin would print tokens and personal data), a timeout on
 * every request, system trust store, no pinning. Cancellation flows from the
 * caller's scope, so closing a screen cancels its requests.
 *
 * Not compiled by scripts/local-core (needs Ktor); compiled by Gradle.
 */
class KtorTransport(engine: HttpClientEngineFactory<*>, configure: HttpClientConfig<*>.() -> Unit = {}) : HttpTransport {
    private val client = HttpClient(engine) {
        expectSuccess = false
        followRedirects = false // a redirect could move the token to another host
        install(HttpTimeout) {
            requestTimeoutMillis = REQUEST_TIMEOUT_MILLIS
            connectTimeoutMillis = CONNECT_TIMEOUT_MILLIS
            socketTimeoutMillis = REQUEST_TIMEOUT_MILLIS
        }
        configure()
    }

    override suspend fun execute(request: HttpRequest): HttpResponse {
        require(request.url.startsWith("https://")) { "TLS only" }
        try {
            if (request.binary) return binary(request)
            val response = client.request(request.url) { fill(request) }
            return HttpResponse(response.status.value, headersOf(response), response.bodyAsText())
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw NetworkUnavailable(e)
        } catch (e: io.ktor.client.plugins.HttpRequestTimeoutException) {
            throw NetworkUnavailable(e)
        }
    }

    /**
     * A binary answer, streamed (the body is not saved whole first) and read in memory only, never to a file. An answer
     * that says or turns out to be over [HttpRequest.MAX_BINARY_BYTES] is not read on and comes back without bytes; one
     * cut off part way is a network failure, so a partial document is never shown. The whole read may take
     * [BINARY_TIMEOUT_MILLIS]; a stalled socket still ends at the usual socket timeout.
     */
    private suspend fun binary(request: HttpRequest): HttpResponse =
        client.prepareRequest(request.url) {
            fill(request)
            timeout { requestTimeoutMillis = BINARY_TIMEOUT_MILLIS }
        }.execute { response ->
            val status = response.status.value
            val headerMap = headersOf(response)
            if (status !in 200..299) return@execute HttpResponse(status, headerMap, response.bodyAsText())
            val declared = response.headers[CONTENT_LENGTH]?.toLongOrNull()
            if (declared != null && declared > HttpRequest.MAX_BINARY_BYTES) return@execute HttpResponse(status, headerMap)
            val channel = response.bodyAsChannel()
            val bytes = channel.readRemaining(HttpRequest.MAX_BINARY_BYTES + 1).readByteArray()
            if (bytes.size > HttpRequest.MAX_BINARY_BYTES) return@execute HttpResponse(status, headerMap)
            val complete = channel.isClosedForRead && channel.closedCause == null && (declared == null || declared == bytes.size.toLong())
            if (!complete) throw IOException("binary answer cut off")
            HttpResponse(status, headerMap, bytes = bytes)
        }

    private fun HttpRequestBuilder.fill(request: HttpRequest) {
        method = when (request.method) {
            HttpMethod.GET -> KtorMethod.Get
            HttpMethod.POST -> KtorMethod.Post
            HttpMethod.PUT -> KtorMethod.Put
            HttpMethod.DELETE -> KtorMethod.Delete
            HttpMethod.PATCH -> KtorMethod.Patch
        }
        val bytes = request.bytes
        if (bytes == null) {
            headers { request.headers.forEach { (k, v) -> append(k, v) } }
            request.body?.let { setBody(it) }
        } else {
            // Ktor sets these two from the content itself and refuses them as headers.
            headers {
                request.headers.filterKeys { !it.equals(CONTENT_TYPE, true) && !it.equals(CONTENT_LENGTH, true) }
                    .forEach { (k, v) -> append(k, v) }
            }
            val type = request.headers.entries.first { it.key.equals(CONTENT_TYPE, true) }.value
            setBody(ByteArrayContent(bytes, ContentType.parse(type)))
        }
    }

    private fun headersOf(response: io.ktor.client.statement.HttpResponse): Map<String, String> =
        response.headers.entries().associate { (k, v) -> k to v.joinToString(",") }

    fun close() = client.close()

    companion object {
        const val REQUEST_TIMEOUT_MILLIS = 20_000L
        const val CONNECT_TIMEOUT_MILLIS = 10_000L

        /** The whole read of a binary answer (a signing document of up to 30 MB on a slow link). */
        const val BINARY_TIMEOUT_MILLIS = 120_000L
        private const val CONTENT_TYPE = "Content-Type"
        private const val CONTENT_LENGTH = "Content-Length"
    }
}
