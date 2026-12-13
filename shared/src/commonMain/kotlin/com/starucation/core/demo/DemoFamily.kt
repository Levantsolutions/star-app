package com.starucation.core.demo

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.Announcement
import com.starucation.core.data.ChildFee
import com.starucation.core.data.ChildPage
import com.starucation.core.data.Enrollment
import com.starucation.core.data.FamilyData
import com.starucation.core.data.FeeStatus
import com.starucation.core.format.plusDays
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import com.starucation.core.model.Role

/** The demo's children's pages and announcements, from the made-up dataset. No network call. */
internal class DemoFamily(
    private val data: DemoDataset,
    private val progress: DemoProgress,
    personaId: String,
    private val today: () -> CalendarDate,
    private val nowIso: (hoursAgo: Int) -> String,
) : FamilyData {
    private val persona = data.personas.first { it.id == personaId }

    /** A linked child's page: one class line per subject on the child's timetable, and the child's invoices. */
    override suspend fun childPage(id: String): ApiResult<ChildPage> {
        if (persona.role != Role.GUARDIAN || id !in persona.children) return ApiResult.Failed(ApiError.NotFound)
        val child = data.children.first { it.id == id }
        val enrollments = data.lessons.filter { it.forId == id }.groupBy { it.subject }.map { (subject, lessons) ->
            Enrollment(child.className, subject, lessons.mapNotNull { it.teacher }.distinct(), progressPct = null, attendancePct = null)
        }
        val date = today()
        val fees = data.invoices.filter { it.forId == id }.map {
            val paid = it.paid || progress.isDone(it.id)
            val status = when {
                paid -> FeeStatus.PAID
                it.dueInDays < 0 -> FeeStatus.OVERDUE
                else -> FeeStatus.PENDING
            }
            val due = date.plusDays(it.dueInDays)
            // Noon UTC is the same calendar day in every school's zone.
            val dueAt = "${due.year}-${pad(due.month)}-${pad(due.day)}T12:00:00.000Z"
            ChildFee(it.id, it.title, if (paid) Money(0, it.amount.currency) else it.amount, status, dueAt)
        }
        return ApiResult.Ok(ChildPage(child.id, child.name, enrollments, credentials = emptyList(), fees = fees))
    }

    /** The school's announcements, pinned first, then newest; everyone at the school sees them. */
    override suspend fun announcements(): ApiResult<List<Announcement>> = ApiResult.Ok(
        data.announcements.filter { it.schoolId == persona.schoolId }
            .sortedWith(compareByDescending<DemoAnnouncement> { it.pinned }.thenBy { it.hoursAgo })
            .map { Announcement(it.id, it.title, it.body, className = null, pinned = it.pinned, publishedAt = nowIso(it.hoursAgo), author = null) }
    )

    private fun pad(n: Int) = n.toString().padStart(2, '0')
}
