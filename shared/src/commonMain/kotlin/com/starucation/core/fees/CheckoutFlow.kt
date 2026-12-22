package com.starucation.core.fees

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.data.CheckoutStatus
import com.starucation.core.data.CheckoutStep
import com.starucation.core.data.FeesData
import com.starucation.core.data.Receipt

/**
 * Paying one invoice by card (contract v1 step 1.5, wiring step 4b). The app never sees card data: it asks the platform
 * for a checkout, opens the provider's hosted page outside the app, and reads the result from the platform afterwards.
 * Only `paid` from that read means paid; coming back from the browser tab never does.
 *
 * Each payment attempt has its own random `Idempotency-Key`. The key is kept for the next tap only when the platform says
 * the same attempt is still being prepared (409 `checkout_in_progress`), or when the request may have reached it but no
 * answer came back (offline, unreachable, or a server error other than the contract's 502/503; after a server error the key is
 * sent once more at most), so a retry cannot start a second checkout. Only the person's tap resends it, for the same invoice,
 * and the key is dropped once the checkout starts and when the fees screen closes ([leave]). Every other answer ends the attempt and the next
 * tap sends a new key. A 403 `step_up_required` asks for a code: the attempt and its key are held in memory while the
 * prompt is open, and the confirmed request is sent once more with the same key (PLANNED-STEPS "Step-up", D-122); a second
 * refusal is shown, never looped. Leaving the prompt, or paying another invoice meanwhile, drops that attempt. A key held
 * after a server error and then refused for a step-up may so be sent three times in all; it is still the same attempt,
 * and a second server error still ends it.
 *
 * At most one checkout per invoice is held. While one is open, "Pay" on that invoice reads its result first and opens the
 * same page again if it is still pending, rather than starting another. Keys and URLs live in memory only, never in
 * saved state, logs or notifications. A started checkout's ref and invoice id are also kept in [memory] (D-113), so its
 * result can still be read after the app was closed by the system; a checkout read back after that has no URL, so a pending
 * one is not reopened. A kept checkout is dropped once its result is settled (paid, closed, or missing) and after
 * 24 hours, and [clear] drops everything (sign-out).
 */
class CheckoutFlow(
    private val source: FeesData,
    private val stepUp: suspend (code: String) -> StepUpAnswer,
    private val newKey: () -> String,
    private val memory: CheckoutMemory = CheckoutMemory.None,
    private val nowMillis: () -> Long = { 0L },
) {

    sealed interface Problem {
        data object WrongCode : Problem
        /** 403 `two_step_setup_required` on step-up: the account has no authenticator app. */
        data object NoAuthenticator : Problem
        /** The repeated request was refused again for a step-up: the app does not ask a third time. */
        data object StepUpNotAccepted : Problem
        /** 409 `checkout_in_progress`: the same attempt is still being prepared. The next tap sends the same key. */
        data object StillPreparing : Problem
        /** 429: try again shortly. Nothing is retried on its own. */
        data object TryShortly : Problem
        /** The invoice cannot be paid now (paid, cancelled, nothing due, missing, or refused as sent). The list is read again. */
        data object NotPayable : Problem
        /** The answer was not a checkout the app can open safely (not the card provider's own page). Nothing was opened. */
        data object CannotOpen : Problem
        data class Error(val error: ApiError) : Problem
    }

    sealed interface State {
        data object Idle : State
        data class Busy(val invoiceId: String) : State
        data class StepUp(val invoiceId: String, val busy: Boolean = false, val problem: Problem? = null) : State
        /** Open [url] outside the app now. */
        data class Open(val invoiceId: String, val url: String) : State {
            override fun toString(): String = "Open(invoiceId=$invoiceId, url=<redacted>)"
        }
        /** The hosted page is open or was left; the platform has no payment yet. */
        data class Pending(val invoiceId: String) : State
        data class Paid(val invoiceId: String) : State
        /** Demo only: a simulated payment finished at once. */
        data class Simulated(val invoiceId: String, val receipt: Receipt) : State
        /** That checkout closed without a payment (timed out, or the invoice was settled another way). */
        data class Expired(val invoiceId: String) : State
        /** [refresh]: read the fee list again, because the invoice may have changed. */
        data class Refused(val invoiceId: String, val problem: Problem, val refresh: Boolean = false) : State
    }

    private class Attempt(var key: String?, var ref: String? = null, var url: String? = null, var serverErrors: Int = 0) {
        /** When the hosted checkout started (set with [ref]). */
        var startedAt: Long = 0L
        override fun toString(): String = "Attempt(<redacted>)"
    }

    /** The text last read from or written to [memory], so an unchanged state is not written again. */
    private var saved: String? = load()

    /** Invoice id to its one attempt; the checkouts kept from before the app was closed come back without a URL. */
    private val attempts: MutableMap<String, Attempt> = HeldCheckout.decode(saved, nowMillis()).associateTo(mutableMapOf()) {
        it.invoiceId to Attempt(key = null, ref = it.ref).apply { startedAt = it.startedAtMillis }
    }

    init {
        // What was kept but is no longer held (over 24 hours old, or not as written) is removed from the store at once.
        sync()
    }

    /** The invoice waiting for a step-up code. */
    private var waiting: String? = null

    /** Moves on at every [clear] and [cancelStepUp], so an older answer can neither hold nor re-send anything. */
    private var generation = 0

    /** True while a hosted checkout is held for [invoiceId] (its result can be read). */
    fun hasCheckout(invoiceId: String): Boolean { dropOld(); return attempts[invoiceId]?.ref != null }

    /** The invoices with a hosted checkout held, for reading their results when the person comes back to the app. */
    fun openCheckouts(): List<String> { dropOld(); return attempts.filterValues { it.ref != null }.keys.toList() }

    /** Drops the checkout held for [invoiceId] (the app refused to open its page). */
    fun forget(invoiceId: String) { attempts.remove(invoiceId); sync() }

    /**
     * Leaving the fees screen: every key not yet answered with a checkout is dropped, and so is the step-up prompt. A
     * checkout already started stays held (its key is gone already), so its result can still be read on coming back.
     */
    fun leave() {
        attempts.entries.removeAll { it.value.ref == null }
        waiting = null
        generation++
        sync()
    }

    /** Drops every key, ref and URL, and the kept checkouts (sign-out, or leaving the account). */
    fun clear() {
        attempts.clear(); waiting = null; generation++
        saved = null
        runCatching { memory.clear() }
    }

    /** Leaves the step-up prompt without a code: that attempt ends. */
    fun cancelStepUp() {
        waiting?.let { attempts.remove(it) }
        waiting = null
        generation++
        sync()
    }

    /** The person's tap on "Pay" for [invoiceId]. */
    suspend fun pay(invoiceId: String): State = try { payNow(invoiceId) } finally { sync() }

    private suspend fun payNow(invoiceId: String): State {
        dropOld()
        // A code prompt is open: Pay on the same invoice shows it again and sends nothing; Pay on another invoice leaves
        // it, dropping its attempt and key, so no attempt is ever held without its prompt (D-122).
        waiting?.let { open -> if (open == invoiceId) return State.StepUp(open) else cancelStepUp() }
        val held = attempts[invoiceId]
        if (held?.ref != null) return payAgain(invoiceId)
        val attempt = held ?: Attempt(newKey()).also { attempts[invoiceId] = it }
        return send(invoiceId, attempt, afterStepUp = false, asked = generation)
    }

    /** A checkout is already held: read its result first, and open the same page again only while it is pending. */
    private suspend fun payAgain(invoiceId: String): State = when (val s = read(invoiceId)) {
        is State.Pending -> attempts[invoiceId]?.url?.let { State.Open(invoiceId, it) } ?: s
        is State.Expired -> {
            // Closed without a payment: a new attempt with a new key.
            val attempt = Attempt(newKey()).also { attempts[invoiceId] = it }
            send(invoiceId, attempt, afterStepUp = false, asked = generation)
        }
        else -> s
    }

    /** Reads the result of the held checkout for [invoiceId] ("Check payment", or coming back to the app). */
    suspend fun readResult(invoiceId: String): State = try { read(invoiceId) } finally { sync() }

    private suspend fun read(invoiceId: String): State {
        dropOld()
        val attempt = attempts[invoiceId]
        val ref = attempt?.ref ?: return State.Idle
        val asked = generation
        val r = source.checkoutStatus(ref, invoiceId)
        if (asked != generation || attempts[invoiceId] !== attempt) return State.Idle
        return when (r) {
            is ApiResult.Ok -> when (r.value) {
                CheckoutStatus.PAID -> { attempts.remove(invoiceId); State.Paid(invoiceId) }
                CheckoutStatus.PENDING -> State.Pending(invoiceId)
                CheckoutStatus.EXPIRED -> { attempts.remove(invoiceId); State.Expired(invoiceId) }
            }
            is ApiResult.Failed -> when (r.error) {
                ApiError.NotFound -> { attempts.remove(invoiceId); State.Refused(invoiceId, Problem.NotPayable, refresh = true) }
                is ApiError.TooManyRequests -> State.Refused(invoiceId, Problem.TryShortly)
                else -> State.Refused(invoiceId, Problem.Error(r.error))
            }
        }
    }

    /** The code typed into the step-up prompt: an authenticator code or a recovery code. */
    suspend fun confirmStepUp(code: String): State = try { confirm(code) } finally { sync() }

    private suspend fun confirm(code: String): State {
        val invoiceId = waiting ?: return State.Idle
        val asked = generation
        var answered = false
        val a = try {
            stepUp(code.trim()).also { answered = true }
        } finally {
            // The code check ended without an answer the flow can read (it threw or was cancelled): if this prompt is
            // still the one open, it goes, and its held attempt with it; another invoice's prompt opened meanwhile stays.
            if (!answered && asked == generation && waiting == invoiceId) cancelStepUp()
        }
        // Any answer counts only if the person is still on that prompt; a prompt left meanwhile shows nothing.
        if (asked != generation || waiting != invoiceId) return State.Idle
        return when (a) {
            // Sent once more with the same Idempotency-Key (PLANNED-STEPS "Step-up"; SEC-4): it is the same attempt.
            is StepUpAnswer.Confirmed -> {
                waiting = null
                val attempt = attempts[invoiceId] ?: return State.Idle
                send(invoiceId, attempt, afterStepUp = true, asked = asked)
            }
            StepUpAnswer.WrongCode -> State.StepUp(invoiceId, problem = Problem.WrongCode)
            StepUpAnswer.NoAuthenticator -> end(invoiceId, State.Refused(invoiceId, Problem.NoAuthenticator))
            is StepUpAnswer.Failed ->
                if (a.error == ApiError.SignInAgain || a.error == ApiError.UpdateRequired) end(invoiceId, State.Refused(invoiceId, Problem.Error(a.error)))
                else State.StepUp(invoiceId, problem = Problem.Error(a.error))
        }
    }

    private suspend fun send(invoiceId: String, attempt: Attempt, afterStepUp: Boolean, asked: Int): State {
        val key = attempt.key ?: return State.Idle
        val r = source.checkout(invoiceId, key)
        if (asked != generation || attempts[invoiceId] !== attempt) return State.Idle
        return when (r) {
            is ApiResult.Ok -> when (val step = r.value) {
                is CheckoutStep.Hosted -> {
                    // The checkout started: its key is never sent again (a new attempt gets a new key).
                    attempt.key = null
                    attempt.ref = step.ref
                    attempt.url = step.url
                    attempt.startedAt = nowMillis()
                    State.Open(invoiceId, step.url)
                }
                is CheckoutStep.Simulated -> end(invoiceId, State.Simulated(invoiceId, step.receipt))
            }
            is ApiResult.Failed -> refused(invoiceId, r.error, afterStepUp)
        }
    }

    private fun refused(invoiceId: String, error: ApiError, afterStepUp: Boolean): State = when (error) {
        ApiError.StepUpRequired ->
            if (afterStepUp) end(invoiceId, State.Refused(invoiceId, Problem.StepUpNotAccepted))
            // The attempt, with its key, is held in memory while the prompt is open; leaving the prompt drops it.
            else { waiting = invoiceId; State.StepUp(invoiceId) }
        // The same attempt is still being prepared: keep its key for the person's next tap.
        is ApiError.Conflict ->
            if (error.code == IN_PROGRESS) State.Refused(invoiceId, Problem.StillPreparing)
            else end(invoiceId, State.Refused(invoiceId, if (error.code in ATTEMPT_ENDED) Problem.Error(error) else Problem.NotPayable, refresh = true))
        // The contract's 502 and 503 (`checkout_failed`) started nothing: the next tap is a new attempt.
        // Any other server error may have been stored against the key, so the same key is sent at most once more: a second
        // server error ends the attempt, or the invoice could replay that error until sign-out.
        is ApiError.Server -> if (error.status in FAILED_STATUSES || serverErrorAgain(invoiceId)) end(invoiceId, State.Refused(invoiceId, Problem.Error(error)))
            else State.Refused(invoiceId, Problem.Error(error))
        // No answer, or one from in front of the platform: the request may have reached it, so a retry must be the same
        // attempt (the same key answers with the first answer and starts nothing new).
        ApiError.Offline, ApiError.ServiceUnreachable -> State.Refused(invoiceId, Problem.Error(error))
        ApiError.NotFound, is ApiError.Invalid -> end(invoiceId, State.Refused(invoiceId, Problem.NotPayable, refresh = true))
        is ApiError.TooManyRequests -> end(invoiceId, State.Refused(invoiceId, Problem.TryShortly))
        ApiError.Unexpected -> end(invoiceId, State.Refused(invoiceId, Problem.CannotOpen))
        else -> end(invoiceId, State.Refused(invoiceId, Problem.Error(error)))
    }

    private fun serverErrorAgain(invoiceId: String): Boolean {
        val attempt = attempts[invoiceId] ?: return true
        attempt.serverErrors += 1
        return attempt.serverErrors > 1
    }

    /** Every answer that ends the attempt drops its key. */
    private fun end(invoiceId: String, state: State): State { attempts.remove(invoiceId); return state }

    /** A checkout started 24 hours ago or more is no longer held: its result shows in the fee list. */
    private fun dropOld() {
        val now = nowMillis()
        if (attempts.entries.removeAll { (id, a) -> a.ref?.let { HeldCheckout(it, id, a.startedAt).expired(now) } == true }) sync()
    }

    private fun encodeHeld(): String? {
        val held = attempts.mapNotNull { (id, a) -> a.ref?.let { HeldCheckout(it, id, a.startedAt) } }.sortedBy { it.startedAtMillis }
        return if (held.isEmpty()) null else HeldCheckout.encode(held)
    }

    /** Writes the held checkouts to [memory] when they changed; a store that fails is left as it is. */
    private fun sync() {
        val text = encodeHeld()
        if (text == saved) return
        saved = text
        runCatching { if (text == null) memory.clear() else memory.save(text) }
    }

    private fun load(): String? = runCatching { memory.load() }.getOrNull()

    companion object {
        const val IN_PROGRESS = "checkout_in_progress"

        /** 409 codes about the attempt itself rather than the invoice: start again with a new key. */
        private val ATTEMPT_ENDED = setOf("checkout_abandoned", "idempotency_key_reused")

        /** The contract's `checkout_failed` statuses: the provider refused, so nothing was started. */
        private val FAILED_STATUSES = setOf(502, 503)
    }
}
