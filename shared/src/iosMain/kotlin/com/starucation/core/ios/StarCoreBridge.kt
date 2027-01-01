package com.starucation.core.ios

import com.starucation.core.format.NumberSymbols
import com.starucation.core.format.formatMoney as formatCoreMoney
import com.starucation.core.model.Money
import com.starucation.core.net.HttpTransport
import com.starucation.core.net.ktor.KtorTransport
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.engine.darwin.DarwinClientEngineConfig
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * What the SwiftUI app calls on the shared core (docs/IOS.md section 2.3, step I2b), through plain Kotlin/Native
 * interop and no helper library: Swift sees this object as `StarCoreBridge.shared`. Default arguments and generic
 * interfaces do not reach Swift, so each entry here has a fixed signature.
 */
object StarCoreBridge {
    /** The transport for the platform client: Ktor with the Darwin engine (URLSession, so ATS and the system trust
     * store apply; D-004), its session keeping nothing (I5c, D-323). While requests are held (D-339) it is
     * [HeldTransport], and no Ktor client is made at all. */
    fun transport(): HttpTransport = when (IOS_REQUESTS_ALLOWED) { true -> KtorTransport(KeepNothingDarwin); false -> HeldTransport }

    /** An amount from minor units with the Latin defaults Android passes (D-050), e.g. "QAR 1,250.00". A currency that
     * is not an ISO 4217 code throws, which Swift sees as `throws` instead of the app ending. */
    @Throws(IllegalArgumentException::class)
    fun formatMoney(minor: Long, currency: String): String = formatCoreMoney(Money(minor, currency), NumberSymbols())
}

/** A watch Swift holds for as long as a screen shows; [cancel] ends it, so nothing outlives the screen. */
class Watch internal constructor(private val scope: CoroutineScope) {
    fun cancel() = scope.cancel()
}

/**
 * Delivers each value of [flow] to [onEach] on the main thread until the returned [Watch] is cancelled. A StateFlow
 * has no Swift form, so a screen's ObservableObject watches its shared state holder through this (docs/IOS.md 2.2).
 * A failure of the flow ends the watch quietly (no log, D-061) rather than the app: the screen keeps its last state.
 */
fun <T> watch(flow: Flow<T>, onEach: (T) -> Unit): Watch {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CoroutineExceptionHandler { _, _ -> })
    scope.launch { flow.collect { onEach(it) } }
    return Watch(scope)
}

/**
 * I5c (D-323): the Darwin engine with a session that keeps nothing, as OkHttp keeps nothing on Android (KtorTransport:
 * no cookie storage, no HTTP cache). URLSession's default configuration would keep answers in the shared URL cache, on
 * disk, and credentials and cookies in the shared stores; here every request goes to the network, nothing is cached,
 * no cookie is sent or kept (with no cookie storage, there is none to accept one into) and no credential is stored.
 * Redirects stay KtorTransport's: not followed. The base is Darwin's default session configuration; CFNetwork may still
 * keep its per-app HSTS and Alt-Svc records (host names only, no personal data), D-323.
 */
internal object KeepNothingDarwin : HttpClientEngineFactory<DarwinClientEngineConfig> {
    override fun create(block: DarwinClientEngineConfig.() -> Unit): HttpClientEngine = Darwin.create {
        block()
        configureSession(keepNothing)
    }

    /** The session settings, on their own so the iOS tests can apply them to a fresh configuration and read them. */
    internal val keepNothing: platform.Foundation.NSURLSessionConfiguration.() -> Unit = {
        setURLCache(null)
        setRequestCachePolicy(platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData)
        setHTTPCookieStorage(null)
        setHTTPShouldSetCookies(false)
        setURLCredentialStorage(null)
    }
}
