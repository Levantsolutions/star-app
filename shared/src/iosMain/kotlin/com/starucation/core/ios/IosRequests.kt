package com.starucation.core.ios

import com.starucation.core.net.HttpRequest
import com.starucation.core.net.HttpResponse
import com.starucation.core.net.HttpTransport
import com.starucation.core.net.NetworkUnavailable

/**
 * I8b1a (D-339): whether an iOS build may send a request. Off: no request leaves an iOS build until the owner says yes,
 * and turning this on is a PR the owner approves. A compile-time constant, read nowhere but [StarCoreBridge.transport];
 * never taken from the signed config, the server, a setting or the environment.
 */
const val IOS_REQUESTS_ALLOWED = false

/**
 * The switch as the app may read it (D-356): whether Welcome offers Sign in. The constant never leaves this file, and
 * this is its one reader besides [StarCoreBridge.transport].
 */
fun requestsAllowed(): Boolean = IOS_REQUESTS_ALLOWED

/**
 * The transport while requests are held (D-339): it opens nothing and sends nothing, and answers every request as no
 * network, which MobileApi maps to ApiError.Offline. No screen reaches a send while the switch is off, so this is a
 * backstop nobody sees.
 */
internal object HeldTransport : HttpTransport {
    override suspend fun execute(request: HttpRequest): HttpResponse = throw NetworkUnavailable()
}
