package com.starucation.app

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.Envelope
import com.starucation.core.data.EnvelopeStatus
import com.starucation.core.data.PageSize
import com.starucation.core.data.SignField
import com.starucation.core.data.SignFieldType
import com.starucation.core.data.SignValue
import com.starucation.core.data.Signer
import com.starucation.core.data.SignerRole
import com.starucation.core.data.SignerStatus
import com.starucation.core.data.SigningData
import com.starucation.core.data.SigningItem
import com.starucation.core.data.SigningList
import com.starucation.core.data.SigningSession
import com.starucation.core.data.SigningState
import com.starucation.core.data.WaitingSigner

/** Made-up envelopes for the signing tests and screenshots: demo names only, no real document. */
object SigningFixtures {
    const val ID = "env-1"

    fun field(id: String, type: SignFieldType, page: Int = 1, required: Boolean = true, answered: Boolean = false, shown: String? = null) =
        SignField(id, type, page, x = 10.0, y = 70.0, width = 40.0, height = 8.0, required = required, label = null, answered = answered,
            shown = shown, completedAt = null)

    val fields = listOf(
        field("sig", SignFieldType.SIGNATURE, page = 2),
        field("date", SignFieldType.DATE, page = 2),
        field("agree", SignFieldType.CHECKBOX, page = 1, required = false),
    )

    fun session(
        state: SigningState = SigningState.READY, turn: Boolean = true, fields: List<SignField> = SigningFixtures.fields, pages: Int = 2,
        documentAvailable: Boolean = true,
    ) = SigningSession(
        state = state, turn = turn, today = "2026-12-14", documentAvailable = documentAvailable,
        envelope = Envelope(
            id = ID, title = "Field trip consent", message = "Please read and sign by Friday.", status = EnvelopeStatus.SENT,
            pageCount = pages, pages = List(pages) { PageSize(612.0, 792.0) }, sentAt = "2026-12-10T15:00:00Z",
            expiresAt = "2026-12-18T23:00:00Z", completedAt = null, senderName = "School Office", documentTitle = "Trip consent form",
            fileName = "form.pdf", voidReason = null,
        ),
        signer = Signer("s-1", "Parent One", SignerRole.SIGNER, 1, SignerStatus.VIEWED, null, null, null, null),
        fields = fields,
        waitingFor = listOf(WaitingSigner("Teacher One", SignerRole.APPROVER, SignerStatus.PENDING)),
    )

    val list = SigningList(
        listOf(
            SigningItem(ID, "Field trip consent", EnvelopeStatus.SENT, SigningState.READY, true, "School Office", "Trip consent form",
                "2026-12-10T15:00:00Z", "2026-12-18T23:00:00Z", null),
            SigningItem("env-2", "Photo permission", EnvelopeStatus.PARTIALLY_SIGNED, SigningState.WAITING, false, "School Office",
                "Photo permission form", "2026-12-01T15:00:00Z", null, null),
            SigningItem("env-3", "Club rules", EnvelopeStatus.COMPLETED, SigningState.COMPLETED, false, "Teacher One", "Club rules",
                "2026-11-20T15:00:00Z", null, "2026-11-22T15:00:00Z"),
        ),
        truncated = false,
    )

    val pdf = "%PDF-1.4 made up".encodeToByteArray()

    /** A source whose answers each test sets; it records what was sent. */
    class Fake : SigningData {
        var listAnswer: ApiResult<SigningList> = ApiResult.Ok(list)
        val sessions = ArrayDeque<ApiResult<SigningSession>>()
        var lastSession: ApiResult<SigningSession> = ApiResult.Ok(session())
        var document: ApiResult<ByteArray> = ApiResult.Ok(pdf)
        val signAnswers = ArrayDeque<ApiResult<SigningSession>>()
        val sent = mutableListOf<Map<String, SignValue>>()
        var sessionReads = 0
        var documentReads = 0

        override suspend fun signingList(): ApiResult<SigningList> = listAnswer
        override suspend fun signingSession(id: String): ApiResult<SigningSession> {
            sessionReads++
            if (id != ID) return ApiResult.Failed(ApiError.NotFound)
            return sessions.removeFirstOrNull()?.also { lastSession = it } ?: lastSession
        }
        override suspend fun signingDocument(id: String): ApiResult<ByteArray> {
            documentReads++
            return document
        }
        override suspend fun sign(id: String, session: SigningSession, values: Map<String, SignValue>): ApiResult<SigningSession> {
            sent += values
            return signAnswers.removeFirstOrNull() ?: ApiResult.Failed(ApiError.StepUpRequired)
        }
    }
}
