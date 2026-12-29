package com.starucation.core.state

import com.starucation.core.api.ApiError
import com.starucation.core.api.FeesApi
import com.starucation.core.data.Invoice
import com.starucation.core.data.Receipt
import com.starucation.core.data.SchoolDataSource
import com.starucation.core.fees.CheckoutFlow
import com.starucation.core.fees.CheckoutMemory
import com.starucation.core.model.Me
import com.starucation.core.model.Role
import com.starucation.core.platform.platformRandomBytes
import com.starucation.core.platform.secondCheckoutReading
import kotlin.io.encoding.Base64
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * What the fees screen shows about paying. Held in memory only, never saved: no key, ref or URL is in it (they stay in
 * [CheckoutFlow], which keeps only a started checkout's ref, D-113), only which invoice the latest outcome is about.
 */
data class PayState(
    /** The latest outcome, shown once; never [CheckoutFlow.State.Open], which is acted on at once. */
    val outcome: CheckoutFlow.State = CheckoutFlow.State.Idle,
    /** True while a request is on its way: every "Pay" is disabled, so a double tap sends nothing twice. */
    val inFlight: Boolean = false,
    /** The invoices with a checkout open, which offer "Check payment". */
    val open: Set<String> = emptySet(),
    /** Demo only: the receipt of the payment just simulated. */
    val lastReceipt: Receipt? = null,
)

/**
 * Paying a fee by card (wiring step 4b). The checkout page opens outside the app through [CheckoutFlow]; this model only
 * runs it on [scope] and keeps one request at a time. [opener] is given by the screen with each tap and is never kept.
 */
class PayModel(
    private val source: SchoolDataSource,
    private val scope: CoroutineScope,
    newKey: () -> String,
    /** Where a started checkout's ref is kept across the app being closed (D-113). */
    memory: CheckoutMemory,
    now: () -> Long,
    private val onError: (ApiError) -> Unit,
    /** Reads the fee list (and Today) again after a payment or a refusal that may have changed an invoice. */
    private val refresh: suspend () -> Unit,
) {
    private val flow = CheckoutFlow(source, stepUp = { source.confirmStepUp(it) }, newKey = newKey, memory = memory, nowMillis = now)
    private val _state = MutableStateFlow(PayState(open = flow.openCheckouts().toSet()))
    val state: StateFlow<PayState> = _state

    /** The person's own tap on "Pay". Ignored while anything is on its way. */
    fun pay(invoiceId: String, opener: (String) -> Unit) = run(invoiceId, opener) { flow.pay(invoiceId) }

    /** The code typed into the step-up prompt. */
    fun confirmStepUp(code: String, opener: (String) -> Unit) {
        val s = _state.value.outcome as? CheckoutFlow.State.StepUp ?: return
        if (s.busy) return
        _state.value = _state.value.copy(outcome = s.copy(busy = true, problem = null))
        run(s.invoiceId, opener, busyOk = true) { flow.confirmStepUp(code) }
    }

    /** Leaves the step-up prompt: that attempt ends and nothing is sent. Not while its code is being checked. */
    fun cancelStepUp() {
        val s = _state.value.outcome as? CheckoutFlow.State.StepUp ?: return
        if (s.busy) return
        flow.cancelStepUp()
        _state.value = _state.value.copy(outcome = CheckoutFlow.State.Idle, inFlight = false)
    }

    /** "Check payment" on one invoice. */
    fun check(invoiceId: String) = run(invoiceId, opener = {}) { flow.readResult(invoiceId) }

    /** Coming back to the app: reads the result of every open checkout, one after another. */
    fun checkOpen() {
        val ids = flow.openCheckouts()
        // Coming back from the authenticator app with the step-up prompt open leaves the prompt as it is.
        if (ids.isEmpty() || _state.value.inFlight || _state.value.outcome is CheckoutFlow.State.StepUp) return
        _state.value = _state.value.copy(inFlight = true)
        scope.launch {
            // Every result is acted on (a refresh after a payment); the one shown is the most important.
            val results = ids.map { id -> guarded(id) { flow.readResult(id) } }
            val shown = results.minByOrNull(::rank)
            results.filter { it !== shown && it !is CheckoutFlow.State.Pending }.forEach { settle(it, opener = {}) }
            shown?.let { settle(it, opener = {}) }
            _state.value = _state.value.copy(inFlight = false, open = flow.openCheckouts().toSet())
        }
    }

    private fun rank(s: CheckoutFlow.State): Int = when (s) {
        is CheckoutFlow.State.Paid -> 0
        is CheckoutFlow.State.Expired -> 1
        is CheckoutFlow.State.Refused -> 2
        is CheckoutFlow.State.Pending -> 3
        else -> 4
    }

    /** Clears the shown outcome (the person read it). */
    fun dismiss() {
        if (_state.value.inFlight || _state.value.outcome is CheckoutFlow.State.StepUp) return
        _state.value = _state.value.copy(outcome = CheckoutFlow.State.Idle, lastReceipt = null)
    }

    /** Leaving the fees screen: unanswered keys and the step-up prompt are dropped; a started checkout stays to check. */
    fun leave() {
        flow.leave()
        _state.value = _state.value.copy(outcome = CheckoutFlow.State.Idle, lastReceipt = null, open = flow.openCheckouts().toSet())
    }

    /** Sign-out: every key, ref and URL is dropped. */
    fun clear() {
        flow.clear()
        _state.value = PayState()
    }

    /** Runs one request; [busyOk] only for the step-up confirm, which already marked the prompt busy. */
    private fun run(invoiceId: String, opener: (String) -> Unit, busyOk: Boolean = false, call: suspend () -> CheckoutFlow.State) {
        val s = _state.value
        if (!busyOk && (s.inFlight || s.outcome is CheckoutFlow.State.StepUp)) return
        val busy = if (s.outcome is CheckoutFlow.State.StepUp) s.outcome else CheckoutFlow.State.Idle
        _state.value = s.copy(inFlight = true, outcome = busy)
        scope.launch {
            settle(guarded(invoiceId) { call() }, opener)
            // A step-up answer that no longer counts shows nothing: the prompt must not stay busy.
            val shown = _state.value.outcome
            val outcome = if (shown is CheckoutFlow.State.StepUp && shown.busy) CheckoutFlow.State.Idle else shown
            _state.value = _state.value.copy(inFlight = false, outcome = outcome, open = flow.openCheckouts().toSet())
        }
    }

    /** Shows [result]; opens the page when it is ready. Returns what is shown. */
    private suspend fun settle(result: CheckoutFlow.State, opener: (String) -> Unit): CheckoutFlow.State? {
        when (result) {
            is CheckoutFlow.State.Open -> {
                // Opened only if the URL is still Stripe's own checkout page by Android's own reading of it.
                if (isSafeCheckout(result.url)) {
                    // No browser on the phone (a kiosk or work profile): nothing opened, but the checkout is kept so
                    // "Check payment" still reads its result.
                    val opened = try { opener(result.url); true } catch (ignored: Exception) { false }
                    val problem = CheckoutFlow.State.Refused(result.invoiceId, CheckoutFlow.Problem.CannotOpen)
                    _state.value = _state.value.copy(outcome = if (opened) CheckoutFlow.State.Pending(result.invoiceId) else problem)
                } else {
                    flow.forget(result.invoiceId)
                    _state.value = _state.value.copy(outcome = CheckoutFlow.State.Refused(result.invoiceId, CheckoutFlow.Problem.CannotOpen))
                }
            }
            is CheckoutFlow.State.Simulated -> {
                _state.value = _state.value.copy(outcome = CheckoutFlow.State.Idle, lastReceipt = result.receipt)
                refresh()
            }
            is CheckoutFlow.State.Paid, is CheckoutFlow.State.Expired -> {
                _state.value = _state.value.copy(outcome = result)
                refresh()
            }
            is CheckoutFlow.State.Refused -> {
                (result.problem as? CheckoutFlow.Problem.Error)?.let { onError(it.error) }
                _state.value = _state.value.copy(outcome = result)
                if (result.refresh) refresh()
            }
            CheckoutFlow.State.Idle -> return null
            else -> _state.value = _state.value.copy(outcome = result)
        }
        return result
    }

    /** Anything the client throws shows as a problem, never a crash or a button stuck disabled. */
    private suspend fun guarded(invoiceId: String, call: suspend () -> CheckoutFlow.State): CheckoutFlow.State =
        try {
            call()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: Exception) {
            CheckoutFlow.State.Refused(invoiceId, CheckoutFlow.Problem.Error(ApiError.Unexpected))
        }

    companion object {
        private const val KEY_BYTES = 24
        private val random = platformRandomBytes()

        /** A new payment attempt's key: 24 random bytes, URL-safe base64 (24 bytes need no padding: 32 characters). */
        fun newPaymentKey(): String = Base64.UrlSafe.encode(random.next(KEY_BYTES))

        /** Pay shows only for a guardian (the contract's only paying role), on an owed invoice the source allows. */
        fun offersPay(invoice: Invoice, me: Me?, demo: Boolean): Boolean =
            invoice.open && invoice.canPay && (demo || me?.role == Role.GUARDIAN)

        /**
         * The checkout page opens only when three readings agree (D-311): the core's own ([FeesApi.isCardCheckoutUrl]:
         * https, exactly `checkout.stripe.com/`, printable ASCII, no backslash), a strict check of every character after
         * it ([isStrictCheckoutRest], what `java.net.URI` accepts there), and the platform's own URL parser
         * ([secondCheckoutReading]: `java.net.URI` on Android, `NSURLComponents` on iOS) reading the same scheme and host
         * with no user part or port. The first check already held for every URL the checkout flow hands over.
         */
        fun isSafeCheckout(url: String): Boolean =
            FeesApi.isCardCheckoutUrl(url) && isStrictCheckoutRest(url.removePrefix(FeesApi.CARD_CHECKOUT_PREFIX)) &&
                secondCheckoutReading(url)

        /**
         * The path, query and fragment after the checkout prefix, character by character as `java.net.URI` reads them
         * (RFC 2396): path characters, then an optional `?` query and one optional `#` fragment, every `%` followed by
         * two hex digits. Anything else (`"`, `<`, `>`, `^`, a backquote, `{`, `|`, `}`, a second `#`, `[` or `]`, a
         * stray `%`) is refused, so a laxer platform parser can never accept more than Android did; raw brackets in the
         * query or fragment, which `java.net.URI` took and RFC 3986 does not, are the one narrowing, so both platforms
         * accept exactly the same URLs.
         */
        internal fun isStrictCheckoutRest(rest: String): Boolean {
            // One pass, no regex: a pattern like (a|%XX)* recurses once per character in the JVM's and Kotlin/Native's
            // regex engines, which can overflow the stack on a 2,000-character address (D-311 review).
            var part = PATH
            var i = 0
            while (i < rest.length) {
                val c = rest[i]
                when {
                    c == '%' -> {
                        if (i + 2 >= rest.length || !isHex(rest[i + 1]) || !isHex(rest[i + 2])) return false
                        i += 2
                    }
                    c == '?' && part == PATH -> part = QUERY
                    c == '#' && part != FRAGMENT -> part = FRAGMENT
                    c in PATH_CHARS -> Unit
                    c == '?' -> Unit // in the query or the fragment
                    else -> return false
                }
                i++
            }
            return true
        }

        private fun isHex(c: Char): Boolean = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

        private const val PATH = 0
        private const val QUERY = 1
        private const val FRAGMENT = 2

        /**
         * RFC 2396 path characters as java.net.URI takes them: letters, digits, `-_.!~*'()`, `:@&=+$,` and `;/`. The
         * query and the fragment take the same and `?`; java.net.URI also takes a raw `[` or `]` there, RFC 3986 (iOS)
         * does not, so neither does this. A second `#` is never taken.
         */
        private const val PATH_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.!~*'():@&=+$,;/"
    }
}
