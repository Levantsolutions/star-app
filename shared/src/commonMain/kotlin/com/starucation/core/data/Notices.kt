package com.starucation.core.data

import com.starucation.core.api.ApiResult

/**
 * The absence notices and pickup changes a guardian wrote (contract v1 step 1.2, feature `notices`; wiring step 3d-3).
 * They show on home and on each child's page. The school reads them; the app never says when. Every answer is read
 * fresh and held in memory only (docs/SECURITY.md): a collector's name or a note is never saved, logged or put in a
 * notification.
 */
interface NoticesData {
    /** The guardian's own notices that have not ended, with the school's today. */
    suspend fun familyNotices(): ApiResult<FamilyNotices>

    /** Cancels one of the guardian's notices before its first day. Never retried. 409 when it has started or is not open. */
    suspend fun cancelNotice(id: String, kind: NoticeKind): ApiResult<FamilyNotice>

    /**
     * Sends a new absence notice or pickup change (wiring step 3d-3b). Never retried. 422 for days outside the school's
     * rules, 409 for an overlap or a pickup already on file. The answer is the notice as the school holds it.
     */
    suspend fun sendNotice(notice: NewNotice): ApiResult<FamilyNotice>
}

/**
 * What a guardian writes in a new notice (`POST /api/v1/mobile/family/notices`). Days are YYYY-MM-DD in the school's
 * zone. Held in memory only until it is sent; [toString] never prints a collector's name or a note.
 */
sealed interface NewNotice {
    val studentId: String
    val note: String?

    data class Absence(
        override val studentId: String,
        val firstDay: String,
        val lastDay: String,
        val reason: AbsenceReason,
        override val note: String?,
    ) : NewNotice {
        override fun toString() = "NewNotice.Absence(firstDay=$firstDay, lastDay=$lastDay, reason=$reason)"
    }

    data class Pickup(
        override val studentId: String,
        val day: String,
        val collectorName: String,
        val collectorRelation: CollectorRelation,
        override val note: String?,
    ) : NewNotice {
        override fun toString() = "NewNotice.Pickup(day=$day, relation=$collectorRelation)"
    }
}

/** `GET /api/v1/mobile/family/notices`: the school's today (YYYY-MM-DD) and the notices. */
data class FamilyNotices(val today: String, val notices: List<FamilyNotice>)

enum class NoticeKind(val wire: String) {
    ABSENCE("absence"),
    PICKUP("pickup");

    companion object {
        fun of(wire: String): NoticeKind? = entries.firstOrNull { it.wire == wire }
    }
}

enum class NoticeStatus(val wire: String) {
    OPEN("OPEN"),
    ACKNOWLEDGED("ACKNOWLEDGED"),
    CANCELLED("CANCELLED");

    companion object {
        fun of(wire: String): NoticeStatus? = entries.firstOrNull { it.wire == wire }
    }
}

enum class AbsenceReason(val wire: String) {
    ILLNESS("ILLNESS"),
    APPOINTMENT("APPOINTMENT"),
    FAMILY("FAMILY"),
    OBSERVANCE("OBSERVANCE"),
    OTHER("OTHER");

    companion object {
        fun of(wire: String): AbsenceReason? = entries.firstOrNull { it.wire == wire }
    }
}

enum class CollectorRelation(val wire: String) {
    PARENT("PARENT"),
    GRANDPARENT("GRANDPARENT"),
    RELATIVE("RELATIVE"),
    FAMILY_FRIEND("FAMILY_FRIEND"),
    CARER("CARER"),
    DRIVER("DRIVER"),
    OTHER("OTHER");

    companion object {
        fun of(wire: String): CollectorRelation? = entries.firstOrNull { it.wire == wire }
    }
}

/**
 * One notice (openapi `Notice`). Days are YYYY-MM-DD in the school's zone; a pickup has the same first and last day.
 * [reason] is set on an absence, [collectorName] and [collectorRelation] on a pickup. Plain text only.
 */
data class FamilyNotice(
    val id: String,
    val kind: NoticeKind,
    val studentId: String,
    val status: NoticeStatus,
    val firstDay: String,
    val lastDay: String,
    val reason: AbsenceReason?,
    val collectorName: String?,
    val collectorRelation: CollectorRelation?,
    val note: String?,
    val acknowledgedAt: String?,
    val createdAt: String,
    val cancellable: Boolean,
) {
    /** The collector's name and the note are a family's personal details: never printed. */
    override fun toString() = "FamilyNotice(id=$id, kind=$kind, status=$status)"
}
