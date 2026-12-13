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
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod as KtorMethod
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
                headers { request.headers.forEach { (k, v) -> append(k, v) } }
                request.body?.let { setBody(it) }
            }
            val headerMap = response.headers.entries().associate { (k, v) -> k to v.joinToString(",") }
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
    }
}
