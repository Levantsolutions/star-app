package com.starucation.core.expenses

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.ExpenseClaim
import com.starucation.core.data.ExpensesData
import com.starucation.core.data.NewExpenseClaim

/**
 * Making and sending a claim (wiring step 7a): each receipt is uploaded, then a draft is made naming them, then the
 * draft is submitted. Each step is sent once. A step that may have reached the platform without an answer (offline, the
 * service unreachable, a server error, an unreadable answer) is never sent again: the caller reads the list again
 * instead, and the person sees what the school holds. Making and submitting are separate, so a refused submit leaves a
 * draft the person can submit from the list. Receipts uploaded for a claim that was not made stay in the person's
 * private vault on the platform; the app keeps no copy.
 */
class ClaimFlow(private val source: ExpensesData) {

    sealed interface Problem {
        /** File [place] (1-based) was refused: wrong type, too large, or the school's storage is full. */
        data class File(val place: Int, val error: ApiError) : Problem
        /** 422 on submit: the claim has no receipt. */
        data object NeedsReceipt : Problem
        /** 409: the claim's state does not allow it any more. */
        data object Changed : Problem
        /** 404: the claim is not there for this person. */
        data object Gone : Problem
        /** 404 on create: a receipt is not the person's own upload any more, so the receipts must be chosen again. */
        data object ReceiptsRefused : Problem
        data class Error(val error: ApiError) : Problem
    }

    sealed interface Outcome {
        data class Submitted(val claim: ExpenseClaim) : Outcome
        /** The claim's receipts were replaced. */
        data class Saved(val claim: ExpenseClaim) : Outcome
        /** The draft was made but not submitted: the person submits it from the list. */
        data class Draft(val claim: ExpenseClaim, val problem: Problem) : Outcome
        /** Nothing was made or changed. */
        data class Refused(val problem: Problem) : Outcome
        /** A step may have reached the platform: nothing is sent again; the list is read again. */
        data object Uncertain : Outcome
    }

    /** Uploads [files], makes the draft and submits it. */
    suspend fun send(claim: NewExpenseClaim, files: List<ReceiptFile>): Outcome {
        val ids = when (val u = upload(files)) { is Uploaded.Ids -> u.ids; is Uploaded.Stopped -> return u.outcome }
        val draft = when (val r = source.createClaim(claim, ids)) {
            is ApiResult.Ok -> r.value
            is ApiResult.Failed -> return when {
                uncertain(r.error) -> Outcome.Uncertain
                // Nothing was made yet, so a 404 can only mean a receipt the platform does not hold as this person's own.
                r.error == ApiError.NotFound -> Outcome.Refused(Problem.ReceiptsRefused)
                else -> Outcome.Refused(problem(r.error))
            }
        }
        return when (val r = source.submitClaim(draft.id)) {
            is ApiResult.Ok -> Outcome.Submitted(r.value)
            is ApiResult.Failed -> if (uncertain(r.error)) Outcome.Uncertain else Outcome.Draft(draft, problem(r.error, submitting = true))
        }
    }

    /** Uploads [files] and makes them the receipts of the person's own draft or sent-back claim [id]. */
    suspend fun replaceReceipts(id: String, files: List<ReceiptFile>): Outcome {
        val ids = when (val u = upload(files)) { is Uploaded.Ids -> u.ids; is Uploaded.Stopped -> return u.outcome }
        return when (val r = source.replaceReceipts(id, ids)) {
            is ApiResult.Ok -> Outcome.Saved(r.value)
            is ApiResult.Failed -> if (uncertain(r.error)) Outcome.Uncertain else Outcome.Refused(problem(r.error))
        }
    }

    /** Submits the person's own draft or sent-back claim [id]. */
    suspend fun submit(id: String): Outcome = when (val r = source.submitClaim(id)) {
        is ApiResult.Ok -> Outcome.Submitted(r.value)
        is ApiResult.Failed -> if (uncertain(r.error)) Outcome.Uncertain else Outcome.Refused(problem(r.error, submitting = true))
    }

    private sealed interface Uploaded {
        data class Ids(val ids: List<String>) : Uploaded
        data class Stopped(val outcome: Outcome) : Uploaded
    }

    /** One upload after another, stopping at the first that fails. Nothing is made yet, so nothing is uncertain. */
    private suspend fun upload(files: List<ReceiptFile>): Uploaded {
        val limits = source.receiptLimits()
        if (files.size > limits.maxFiles) return Uploaded.Stopped(Outcome.Refused(Problem.File(limits.maxFiles + 1, ApiError.Invalid(COUNT))))
        val ids = mutableListOf<String>()
        files.forEachIndexed { i, file ->
            when (val r = source.uploadReceipt(file)) {
                is ApiResult.Ok -> ids += r.value
                is ApiResult.Failed -> return Uploaded.Stopped(
                    Outcome.Refused(if (r.error is ApiError.Invalid) Problem.File(i + 1, r.error) else Problem.Error(r.error))
                )
            }
        }
        return Uploaded.Ids(ids)
    }

    companion object {
        /** The code of a refusal for one receipt too many, before anything is sent. */
        const val COUNT = "count"

        /** Whether a failed write may still have reached the platform. */
        fun uncertain(error: ApiError): Boolean =
            error == ApiError.Offline || error == ApiError.ServiceUnreachable || error == ApiError.Unexpected || error is ApiError.Server

        /** On submit the platform's only refusal of the claim itself is 422 for a claim without a receipt. */
        fun problem(error: ApiError, submitting: Boolean = false): Problem = when {
            error == ApiError.NotFound -> Problem.Gone
            error is ApiError.Conflict -> Problem.Changed
            error is ApiError.Invalid && submitting -> Problem.NeedsReceipt
            else -> Problem.Error(error)
        }
    }
}
