package com.starucation.core.data

import com.starucation.core.api.ApiResult

/**
 * Signing documents (contract step 1.3 part 2b, feature `signing`, wiring step 8c). The account's own envelopes only:
 * the platform matches the signed-in account, never an email. The document is shown before signing, and Sign stays off
 * until every page has been shown and every required field holds a valid value ([SigningRules]). Values and drawn
 * strokes live in memory only and are never saved, logged or printed.
 */
interface SigningData {
    /** The account's envelopes, newest first, at most 100. */
    suspend fun signingList(): ApiResult<SigningList>

    /** One envelope's session. Opening it on the account's turn records it as viewed. */
    suspend fun signingSession(id: String): ApiResult<SigningSession>

    /**
     * The document as PDF bytes, in memory only. 410 (declined, voided or expired) reads as [SigningApiCodes.GONE]
     * in a conflict; 409 is a stored file that no longer matches the envelope.
     */
    suspend fun signingDocument(id: String): ApiResult<ByteArray>

    /** Signs with [values] (field id to value) after a fresh step-up `consent.sign`. Sent once, never repeated by itself. */
    suspend fun sign(id: String, session: SigningSession, values: Map<String, SignValue>): ApiResult<SigningSession>
}

/** The codes the signing API gives refusals the platform answers without one. */
object SigningApiCodes {
    /** 410: the envelope was declined, voided or expired; the document can no longer be shown. */
    const val GONE = "gone"

    /** A 2xx document that is not a PDF, or over the size limit: never shown. */
    const val NOT_PDF = "not_pdf"
}

/** Where the account stands on one envelope. Anything the app does not know reads as [CLOSED]: nothing is offered. */
enum class SigningState(val wire: String) {
    READY("ready"), WAITING("waiting"), SIGNED("signed"), COMPLETED("completed"), DECLINED("declined"), VOIDED("voided"),
    EXPIRED("expired"), CLOSED("");

    companion object {
        fun of(wire: String): SigningState = entries.firstOrNull { it.wire == wire && it != CLOSED } ?: CLOSED
    }
}

/** The envelope's status as the platform words it; unknown reads as [OTHER]. */
enum class EnvelopeStatus { SENT, PARTIALLY_SIGNED, COMPLETED, DECLINED, VOIDED, EXPIRED, OTHER;

    companion object {
        fun of(wire: String): EnvelopeStatus = entries.firstOrNull { it.name == wire && it != OTHER } ?: OTHER
    }
}

enum class SignerRole { SIGNER, APPROVER, OTHER;

    companion object {
        fun of(wire: String): SignerRole = entries.firstOrNull { it.name == wire && it != OTHER } ?: OTHER
    }
}

enum class SignerStatus { PENDING, VIEWED, SIGNED, DECLINED, OTHER;

    companion object {
        fun of(wire: String): SignerStatus = entries.firstOrNull { it.name == wire && it != OTHER } ?: OTHER
    }
}

/** A field's type. An unknown one can never be filled in the app, so a required unknown field keeps Sign off. */
enum class SignFieldType { SIGNATURE, INITIALS, DATE, TEXT, CHECKBOX, OTHER;

    companion object {
        fun of(wire: String): SignFieldType = entries.firstOrNull { it.name == wire && it != OTHER } ?: OTHER
    }
}

data class SigningList(val items: List<SigningItem>, val truncated: Boolean) {
    override fun toString(): String = "SigningList(items=${items.size}, truncated=$truncated)"
}

/** One envelope in the list. Prints its id and state only. */
data class SigningItem(
    val id: String,
    val title: String,
    val status: EnvelopeStatus,
    val state: SigningState,
    val turn: Boolean,
    val senderName: String,
    val documentTitle: String,
    val sentAt: String?,
    val expiresAt: String?,
    val completedAt: String?,
) {
    override fun toString(): String = "SigningItem(id=$id, state=$state, turn=$turn)"
}

/** A page's size in PDF points. */
data class PageSize(val width: Double, val height: Double)

data class Envelope(
    val id: String,
    val title: String,
    val message: String?,
    val status: EnvelopeStatus,
    val pageCount: Int,
    val pages: List<PageSize>,
    val sentAt: String?,
    val expiresAt: String?,
    val completedAt: String?,
    val senderName: String,
    val documentTitle: String,
    val fileName: String,
    val voidReason: String?,
) {
    override fun toString(): String = "Envelope(id=$id, status=$status, pageCount=$pageCount)"
}

/** The account's own signing row. */
data class Signer(
    val id: String,
    val name: String,
    val role: SignerRole,
    val orderIndex: Int,
    val status: SignerStatus,
    val viewedAt: String?,
    val signedAt: String?,
    val declinedAt: String?,
    val declineReason: String?,
) {
    override fun toString(): String = "Signer(id=$id, role=$role, status=$status)"
}

/**
 * One of the account's fields. [x], [y], [width] and [height] are percentages of the page; [page] counts from 1.
 * [answered] says a value is stored; [shown] is a stored TEXT or DATE value to display (a stored signature is never
 * read into the app).
 */
data class SignField(
    val id: String,
    val type: SignFieldType,
    val page: Int,
    val x: Double,
    val y: Double,
    val width: Double,
    val height: Double,
    val required: Boolean,
    val label: String?,
    val answered: Boolean,
    val shown: String?,
    val completedAt: String?,
) {
    override fun toString(): String = "SignField(id=$id, type=$type, page=$page, required=$required, answered=$answered)"
}

/** A row due before the account's turn. */
data class WaitingSigner(val name: String, val role: SignerRole, val status: SignerStatus) {
    override fun toString(): String = "WaitingSigner(role=$role, status=$status)"
}

data class SigningSession(
    val state: SigningState,
    val turn: Boolean,
    /** The school's date; a DATE field takes it. */
    val today: String,
    /** Whether the document may be viewed now. The app always asks for it by id on its own route, never this URL. */
    val documentAvailable: Boolean,
    val envelope: Envelope,
    val signer: Signer,
    val fields: List<SignField>,
    val waitingFor: List<WaitingSigner>,
) {
    override fun toString(): String =
        "SigningSession(id=${envelope.id}, state=$state, turn=$turn, fields=${fields.size}, waitingFor=${waitingFor.size})"
}

/** A point of a drawn stroke: x and y on the pad, and milliseconds since the stroke began. */
data class StrokePoint(val x: Double, val y: Double, val ms: Long) {
    override fun toString(): String = "StrokePoint"
}

/** A value for one field. Never printed: it is the person's signature or their words. */
sealed interface SignValue {
    /** A SIGNATURE or INITIALS field, typed. */
    class Typed(val text: String) : SignValue {
        override fun toString(): String = "Typed(<redacted>)"
    }

    /** A SIGNATURE or INITIALS field, drawn on a pad of [width] by [height]. */
    class Drawn(val width: Double, val height: Double, val strokes: List<List<StrokePoint>>) : SignValue {
        override fun toString(): String = "Drawn(strokes=${strokes.size})"
    }

    /** A TEXT field. */
    class Text(val text: String) : SignValue {
        override fun toString(): String = "Text(<redacted>)"
    }

    /** A CHECKBOX field, ticked. */
    data object Checked : SignValue
}
