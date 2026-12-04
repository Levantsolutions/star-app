package com.starucation.core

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

fun ok(body: String) = HttpResponse(200, body = body)
fun status(code: Int, body: String = "{}", headers: Map<String, String> = emptyMap()) = HttpResponse(code, headers, body)
