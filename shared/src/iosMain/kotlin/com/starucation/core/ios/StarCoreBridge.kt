package com.starucation.core.ios

import com.starucation.core.format.NumberSymbols
import com.starucation.core.format.formatMoney as formatCoreMoney
import com.starucation.core.model.Money
import com.starucation.core.net.HttpTransport
import com.starucation.core.net.ktor.KtorTransport
import io.ktor.client.engine.darwin.Darwin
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
     * store apply; D-004). */
    fun transport(): HttpTransport = KtorTransport(Darwin)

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
