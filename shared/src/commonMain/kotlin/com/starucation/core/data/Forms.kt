package com.starucation.core.data

import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer

/**
 * Forms and permission slips addressed to a guardian (contract v1 step 1.2, feature `forms`; wiring step 3d-2). The
 * contract serves the list, one form, and signing a permission slip; it has no route to answer a form that is not a
 * slip, so such a form is shown read only. Every answer is read fresh and held in memory only (docs/SECURITY.md).
 */
interface FormsData {
    /** The open forms and permission slips the guardian may answer. */
    suspend fun forms(): ApiResult<List<FormSummary>>

    /** One form. A draft, a form not addressed to the guardian, or another school's, is [com.starucation.core.api.ApiError.NotFound]. */
    suspend fun form(id: String): ApiResult<FormDetail>

    /** Signs a permission slip after the person's own tap. Never retried. Needs a fresh step-up (`consent.sign`). */
    suspend fun signSlip(id: String, signature: SlipSignature): ApiResult<SlipResult>

    /** Confirms the person with a code (`POST /api/v1/mobile/step-up`). The code is sent once and never kept. */
    suspend fun confirmStepUp(code: String): StepUpAnswer
}

/** One entry of the forms list (openapi `Form`). `status` and `audience` are the platform's words. */
data class FormSummary(
    val id: String,
    val title: String,
    val description: String?,
    val audience: String,
    val className: String?,
    val status: String,
    val dueAt: String?,
    val permissionSlip: Boolean,
    val fieldCount: Int,
    val answered: Boolean,
    val answeredAt: String?,
)

/** A question on a form (openapi `FormField`). `type` is the platform's word; the app does not answer fields. */
data class FormField(
    val id: String,
    val label: String,
    val helpText: String?,
    val type: String,
    val required: Boolean,
    val options: List<String>,
)

/** A permission slip decision for one child. */
enum class SlipDecision(val wire: String) {
    GRANTED("GRANTED"),
    DECLINED("DECLINED");

    companion object {
        /** Null for a value the contract does not list. */
        fun of(wire: String): SlipDecision? = entries.firstOrNull { it.wire == wire }
    }
}

/** The guardian's own decision for a child, when one was given. */
data class SlipMine(val decision: SlipDecision, val signedAt: String)

/** One of the guardian's linked children on the slip. */
data class SlipChild(val id: String, val name: String, val mine: SlipMine?)

/** The guardian's view of a permission slip (openapi `SlipView`). */
data class SlipView(
    val consentText: String,
    val formChecksum: String,
    val status: String,
    val children: List<SlipChild>,
    val canSign: Boolean,
    val withdrawOnly: Boolean,
)

/** One form as the guardian sees it. Only `submittedAt` of the guardian's earlier answer is read. */
data class FormDetail(
    val id: String,
    val title: String,
    val description: String?,
    val className: String?,
    val status: String,
    val dueAt: String?,
    val permissionSlip: Boolean,
    val fields: List<FormField>,
    val answeredAt: String?,
    val answered: Boolean,
    val canRespond: Boolean,
    val slip: SlipView?,
) {
    /**
     * The app signs a slip without `answers`, so a slip with a required question is signed on the web. A slip whose
     * questions are all optional can be signed here.
     */
    val needsAnswers: Boolean get() = fields.any { it.required }
}

/**
 * What the app sends to sign a slip: a decision per child, the typed name as the signature, and the checksum exactly
 * as the detail gave it. Consent is always `true`: the person ticks it before the button works. The typed name is
 * personal, so it never prints.
 */
class SlipSignature(val decisions: List<Pair<String, SlipDecision>>, val typedName: String, val formChecksum: String) {
    override fun toString(): String = "SlipSignature(decisions=${decisions.size}, name=<redacted>)"
}

/** The answer to a signature. */
data class SlipResult(val signed: Int, val granted: Int, val declined: Int, val signedAt: String)
