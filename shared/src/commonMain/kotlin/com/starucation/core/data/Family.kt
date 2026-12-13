package com.starucation.core.data

import com.starucation.core.api.ApiResult
import com.starucation.core.model.Money

/**
 * A guardian's children and the school's announcements (contract v1 step 1.2, wiring step 3a). Every answer is read
 * fresh: nothing here is kept in the offline copy (docs/SECURITY.md).
 */
interface FamilyData {
    /** One linked child's page. A child the guardian is not linked to, or of another school, is [com.starucation.core.api.ApiError.NotFound]. */
    suspend fun childPage(id: String): ApiResult<ChildPage>

    /** The live announcements the person's audience sees, pinned first, then newest. */
    suspend fun announcements(): ApiResult<List<Announcement>>
}

/**
 * The overview's summary of one child for home: the 30-day attendance and the progress, both as the school counts
 * them. Null parts are not shown. The risk level and decisions stay on the child's page on the web.
 */
data class ChildSummary(val attendancePct: Int?, val progressPct: Int?, val classNames: List<String>)

/** One class of a child: the class, its subject and teachers (lead first), with the child's progress and attendance there. */
data class Enrollment(
    val className: String,
    val subject: String?,
    val teachers: List<String>,
    val progressPct: Int?,
    val attendancePct: Int?,
)

/** A credential the school issued to the child, by title; [revoked] ones stay listed and say so. */
data class Credential(val id: String, val title: String, val issuedAt: String, val revoked: Boolean)

/** One invoice of the child: what is still open, and when it is due ([dueAt], an ISO instant the screen dates in the school's zone). */
data class ChildFee(val id: String, val description: String, val open: Money, val status: FeeStatus, val dueAt: String)

enum class FeeStatus {
    PENDING, PAID, OVERDUE, CANCELLED, REFUNDED, OTHER;

    companion object {
        fun fromWire(value: String): FeeStatus = entries.firstOrNull { it.name == value && it != OTHER } ?: OTHER
    }
}

/** One linked child's page: only the parts the contract states field by field. */
data class ChildPage(
    val id: String,
    val name: String,
    val enrollments: List<Enrollment>,
    val credentials: List<Credential>,
    val fees: List<ChildFee>,
)

/** A live announcement. Title and body are plain text written by the school; [publishedAt] is an ISO instant. */
data class Announcement(
    val id: String,
    val title: String,
    val body: String,
    val className: String?,
    val pinned: Boolean,
    val publishedAt: String?,
    val author: String?,
)
