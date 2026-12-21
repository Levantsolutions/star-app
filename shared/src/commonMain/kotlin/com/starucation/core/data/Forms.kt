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

/** A question on a form (openapi `FormField`). `type` is the platform's word. */
data class FormField(
    val id: String,
    val label: String,
    val helpText: String?,
    val type: String,
    val required: Boolean,
    val options: List<String>,
) {
    /** How the app answers this question on a slip, or null when only the school's website can (D-120). */
    val answer: AnswerKind? get() = AnswerKind.of(type)
}

/**
 * The questions the app answers on a permission slip (D-120), each sent as a string. The contract names no field types
 * (openapi `FormField.type` is free text), so the app answers only the types it knows and fails closed: a slip with a
 * required question of any other type is signed on the school's website, and an optional one is left unanswered.
 * [maxLength] is the app's own bound on what can be typed; the contract sets none, and a longer answer the platform
 * refuses comes back as a 422.
 */
enum class AnswerKind(val maxLength: Int, val multiline: Boolean) {
    /** `TEXT`: one line. */
    SHORT(SHORT_ANSWER_MAX, multiline = false),

    /** `TEXTAREA`: several lines. */
    LONG(LONG_ANSWER_MAX, multiline = true);

    companion object {
        /** Exactly the platform's words, upper case as served; anything else is not answered in the app. */
        fun of(type: String): AnswerKind? = when (type) {
            "TEXT" -> SHORT
            "TEXTAREA" -> LONG
            else -> null
        }
    }
}

private const val SHORT_ANSWER_MAX = 500
private const val LONG_ANSWER_MAX = 5_000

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
     * A required question the app cannot answer (D-120): such a slip is signed on the school's website. Questions the
     * app answers, and optional ones it does not, leave the slip signable here.
     */
    val needsWeb: Boolean get() = fields.any { it.required && it.answer == null }

    /** The questions the app answers on this slip, in the form's order. */
    val answerable: List<FormField> get() = fields.filter { it.answer != null }
}

/**
 * What the app sends to sign a slip: a decision per child, the typed name as the signature, the answers to the slip's
 * questions (field id to text, only questions the app answers and only those answered), and the checksum exactly as
 * the detail gave it. Consent is always `true`: the person ticks it before the button works. The typed name and the
 * answers are personal, so they never print.
 */
class SlipSignature(
    val decisions: List<Pair<String, SlipDecision>>,
    val typedName: String,
    val formChecksum: String,
    val answers: Map<String, String> = emptyMap(),
) {
    override fun toString(): String = "SlipSignature(decisions=${decisions.size}, answers=${answers.size}, name=<redacted>)"
}

/** The answer to a signature. */
data class SlipResult(val signed: Int, val granted: Int, val declined: Int, val signedAt: String)
