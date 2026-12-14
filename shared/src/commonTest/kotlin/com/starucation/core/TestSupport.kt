package com.starucation.core

import com.starucation.core.api.MobileApi
import com.starucation.core.net.HttpRequest
import com.starucation.core.net.HttpResponse
import com.starucation.core.net.HttpTransport
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/**
 * Runs a suspend block whose fakes never actually suspend. Works on every target without coroutine
 * test libraries. Returns Unit, so `@Test fun x() = runSuspend { ... }` stays a void method (JUnit).
 */
fun runSuspend(block: suspend () -> Unit) {
    var result: Result<Unit>? = null
    block.startCoroutine(Continuation(EmptyCoroutineContext) { result = it })
    checkNotNull(result) { "block suspended; fakes must answer at once" }.getOrThrow()
}

/** Answers requests from a queue and records what was sent. */
class FakeTransport(vararg answers: Any) : HttpTransport {
    private val queue = ArrayDeque(answers.toList())
    val sent = mutableListOf<HttpRequest>()

    override suspend fun execute(request: HttpRequest): HttpResponse {
        sent += request
        return when (val next = queue.removeFirstOrNull() ?: error("no answer queued for ${request.url}")) {
            is HttpResponse -> next
            is Throwable -> throw next
            else -> error("bad fake answer")
        }
    }
}

/** The step 1.1 marker every platform answer carries. */
val PLATFORM = mapOf(MobileApi.PLATFORM_MARKER to MobileApi.PLATFORM_MARKER_VALUE)

fun ok(body: String) = HttpResponse(200, PLATFORM, body = body)
/** An answer from the platform itself: contract v1 errors are JSON `{ "error": string, "code"?: string }`. */
fun status(code: Int, body: String = """{"error":"refused"}""", headers: Map<String, String> = emptyMap()) =
    HttpResponse(code, PLATFORM + mapOf("Content-Type" to "application/json; charset=utf-8") + headers, body)

/** An answer from something in front of the platform (a login wall, a proxy, a captive portal). */
fun edge(code: Int, body: String = "<html><body>Log in to continue</body></html>", contentType: String? = "text/html") =
    HttpResponse(code, if (contentType == null) emptyMap() else mapOf("Content-Type" to contentType), body)
