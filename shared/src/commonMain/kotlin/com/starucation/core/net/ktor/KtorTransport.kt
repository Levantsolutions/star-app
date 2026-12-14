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
            val response = client.request(request.url) {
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
            val headerMap = response.headers.entries().associate { (k, v) -> k to v.joinToString(",") }
            if (request.binary && response.status.value in 200..299) {
                // Read in memory only, never to a file, and never more than the limit (+1 to tell an over-long answer).
                val bytes = response.bodyAsChannel().readRemaining(HttpRequest.MAX_BINARY_BYTES + 1).readByteArray()
                return HttpResponse(response.status.value, headerMap, bytes = bytes.takeIf { it.size <= HttpRequest.MAX_BINARY_BYTES })
            }
            return HttpResponse(response.status.value, headerMap, response.bodyAsText())
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw NetworkUnavailable(e)
        } catch (e: io.ktor.client.plugins.HttpRequestTimeoutException) {
            throw NetworkUnavailable(e)
        }
    }

    fun close() = client.close()

    companion object {
        const val REQUEST_TIMEOUT_MILLIS = 20_000L
        const val CONNECT_TIMEOUT_MILLIS = 10_000L
        private const val CONTENT_TYPE = "Content-Type"
        private const val CONTENT_LENGTH = "Content-Length"
    }
}
