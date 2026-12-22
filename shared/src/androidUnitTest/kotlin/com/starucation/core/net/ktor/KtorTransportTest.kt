package com.starucation.core.net.ktor

import com.starucation.core.net.HttpMethod
import com.starucation.core.net.HttpRequest
import com.starucation.core.net.NetworkUnavailable
import kotlinx.coroutines.runBlocking
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.engine.okhttp.OkHttpConfig
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * MASVS NETWORK-1 (D-166): the production transport itself, on the production engine (OkHttp). An interceptor stands in
 * for the server, so nothing leaves the machine: it answers each request and records what was sent.
 */
class KtorTransportTest {
    private val seen = mutableListOf<okhttp3.Request>()

    private fun transport(answer: (okhttp3.Request) -> Response) = KtorTransport(OkHttp) {
        engine { (this as OkHttpConfig).addInterceptor(Interceptor { chain -> chain.request().also { seen += it }.let(answer) }) }
    }

    private fun okhttp3.Request.reply(code: Int, body: String = "", vararg headers: Pair<String, String>): Response =
        Response.Builder().request(this).protocol(Protocol.HTTP_1_1).code(code).message("x")
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .body(body.toResponseBody("application/json".toMediaType())).build()

    private val url = "https://app.example.test/api/v1/mobile/me"

    @Test
    fun onlyHttpsIsSentAndAPlainAddressNeverLeaves() = runBlocking<Unit> {
        val t = transport { it.reply(200) }
        assertFailsWith<IllegalArgumentException> { t.execute(HttpRequest(HttpMethod.GET, "http://app.example.test/api")) }
        assertTrue(seen.isEmpty(), "nothing was sent")
    }

    @Test
    fun aRedirectIsNeverFollowedSoTheTokenStaysWithItsHost() = runBlocking<Unit> {
        val t = transport { it.reply(302, "", "Location" to "https://elsewhere.example.test/steal") }
        val answer = t.execute(HttpRequest(HttpMethod.GET, url, headers = mapOf("Authorization" to "Bearer secret")))
        assertEquals(302, answer.status)
        assertEquals(1, seen.size, "only the first request")
        assertEquals("app.example.test", seen.single().url.host)
    }

    @Test
    fun noCookieIsKeptBetweenRequests() = runBlocking<Unit> {
        val t = transport { it.reply(200, "{}", "Set-Cookie" to "sid=abc; Path=/; Secure") }
        t.execute(HttpRequest(HttpMethod.GET, url))
        t.execute(HttpRequest(HttpMethod.GET, url))
        assertNull(seen[1].header("Cookie"), "the second request carries no cookie")
    }

    @Test
    fun theAnswerAndTheHeadersSentComeThrough() = runBlocking<Unit> {
        val t = transport { it.reply(200, """{"ok":true}""", "X-Test" to "yes") }
        val answer = t.execute(HttpRequest(HttpMethod.POST, url, headers = mapOf("Authorization" to "Bearer secret"), body = "{}"))
        assertEquals(200, answer.status)
        assertEquals("""{"ok":true}""", answer.body)
        assertEquals("Bearer secret", seen.single().header("Authorization"))
        assertEquals("POST", seen.single().method)
    }

    @Test
    fun aFailedConnectionIsANetworkProblem() = runBlocking<Unit> {
        val t = transport { throw IOException("no route") }
        assertFailsWith<NetworkUnavailable> { t.execute(HttpRequest(HttpMethod.GET, url)) }
    }

    @Test
    fun aBinaryAnswerSaidToBeTooLargeIsNotRead() = runBlocking<Unit> {
        val t = transport { it.reply(200, "abc", "Content-Length" to (HttpRequest.MAX_BINARY_BYTES + 1).toString()) }
        val answer = t.execute(HttpRequest(HttpMethod.GET, url, binary = true))
        assertEquals(200, answer.status)
        assertNull(answer.bytes, "not read on")
    }
}
