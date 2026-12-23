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
 * The questions the app answers on a permission slip (D-120), with the platform's own rules (its answer check, read by
 * the liaison at platform main dc88edc1). The type words are exactly the platform's; `FILE` and `SIGNATURE` are not
 * answered in the app (no upload, and typed-name consent is with counsel, D-081(6)), and any word not listed here
 * fails closed: a required one sends the slip to the school's website.
 */
enum class AnswerKind(val maxLength: Int) {
    /** `TEXT`: one line, sent as a string, at most 2,000 characters after trimming. */
    SHORT(SHORT_ANSWER_MAX),

    /** `PARAGRAPH`: several lines, sent as a string, at most 8,000 characters after trimming. */
    LONG(LONG_ANSWER_MAX),

    /** `NUMBER`: sent as a finite JSON number. */
    NUMBER(NUMBER_INPUT_MAX),

    /** `DATE`: a calendar day, sent as `yyyy-MM-dd`. */
    DATE(DATE_LENGTH),

    /** `CHOICE` and `DROPDOWN`: one of the field's options, sent as that exact string. */
    ONE(OPTION_MAX),

    /** `CHECKBOX`: any of the field's options, sent as a list of those exact strings. */
    MANY(OPTION_MAX);

    companion object {
        fun of(type: String): AnswerKind? = when (type) {
            "TEXT" -> SHORT
            "PARAGRAPH" -> LONG
            "NUMBER" -> NUMBER
            "DATE" -> DATE
            "CHOICE", "DROPDOWN" -> ONE
            "CHECKBOX" -> MANY
            else -> null
        }
    }
}

private const val SHORT_ANSWER_MAX = 2_000
private const val LONG_ANSWER_MAX = 8_000
private const val NUMBER_INPUT_MAX = 32
private const val DATE_LENGTH = 10
private const val OPTION_MAX = 120

/**
 * One answer as it goes on the wire (contract: a string, a finite number or a list of strings). Answers are personal
 * (health or contact details), so none of these ever prints its value.
 */
sealed interface SlipValue {
    data class Text(val text: String) : SlipValue { override fun toString() = "Text(<redacted>)" }
    data class Number(val value: Double) : SlipValue { override fun toString() = "Number(<redacted>)" }
    data class Texts(val texts: List<String>) : SlipValue { override fun toString() = "Texts(${texts.size})" }
}

/** The guardian's own earlier answers to the form, by field id (`myResponse.answers`). Never printed. */
class EarlierAnswers(val values: Map<String, SlipValue>) {
    override fun toString(): String = "EarlierAnswers(${values.size})"
    override fun equals(other: Any?): Boolean = other is EarlierAnswers && other.values == values
    override fun hashCode(): Int = values.hashCode()

    companion object {
        val NONE = EarlierAnswers(emptyMap())
    }
}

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
data class SlipChild(val id: String, val name: String, val mine: SlipMine?) {
    /** Kept out of logs and crash text (SEC-8, D-170): the child's name. */
    override fun toString() = "SlipChild(id=$id, mine=$mine)"
}

/** The guardian's view of a permission slip (openapi `SlipView`). */
data class SlipView(
    val consentText: String,
    val formChecksum: String,
    val status: String,
    val children: List<SlipChild>,
    val canSign: Boolean,
    val withdrawOnly: Boolean,
)

/** One form as the guardian sees it, with the guardian's earlier answers when it is a slip (D-120). */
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
    /** The guardian's earlier answers, read so a new signature can send the whole set (D-120). Memory only. */
    val earlier: EarlierAnswers = EarlierAnswers.NONE,
) {
    /**
     * A required question the app cannot answer (D-120): such a slip is signed on the school's website. Questions the
     * app answers, and optional ones it does not, leave the slip signable here.
     */
    val needsWeb: Boolean get() = fields.any { it.required && it.answer == null } || mightWipe

    /**
     * The guardian answered before, and a question the app does not answer (`FILE`, `SIGNATURE`) has no earlier value
     * the app could send back. The platform replaces the whole response, so signing here could wipe an answer given on
     * the web (for example one stored in a shape the app does not read): such a slip is signed on the website (D-120). A
     * withdrawal sends no answers, so it is never held up by this.
     */
    val mightWipe: Boolean get() =
        answered && slip != null && !slip.withdrawOnly && fields.any { q ->
            val v = earlier.values[q.id]
            val kind = q.answer
            // A question the app does not answer, with nothing it could send back; or an earlier answer in a shape the
            // app cannot show for its question (a list for a text question, say).
            if (kind == null) v == null else v != null && (kind == AnswerKind.MANY) != (v is SlipValue.Texts)
        }

    /** The questions the app answers on this slip, in the form's order. */
    val answerable: List<FormField> get() = fields.filter { it.answer != null }
}

/**
 * What the app sends to sign a slip: a decision per child, the typed name as the signature, the whole set of answers
 * (the platform replaces the guardian's earlier response with it while the slip is open, D-120), and the checksum
 * exactly as the detail gave it. Consent is always `true`: the person ticks it before the button works. The typed name and the
 * answers are personal, so they never print.
 */
class SlipSignature(
    val decisions: List<Pair<String, SlipDecision>>,
    val typedName: String,
    val formChecksum: String,
    val answers: Map<String, SlipValue> = emptyMap(),
) {
    override fun toString(): String = "SlipSignature(decisions=${decisions.size}, answers=${answers.size}, name=<redacted>)"
}

/** The answer to a signature. */
data class SlipResult(val signed: Int, val granted: Int, val declined: Int, val signedAt: String)
