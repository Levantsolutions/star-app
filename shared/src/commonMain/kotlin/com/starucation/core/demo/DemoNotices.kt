package com.starucation.core.demo

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.AbsenceReason
import com.starucation.core.data.CollectorRelation
import com.starucation.core.data.FamilyNotice
import com.starucation.core.data.FamilyNotices
import com.starucation.core.data.NoticeKind
import com.starucation.core.data.NoticeStatus
import com.starucation.core.data.NoticesData
import com.starucation.core.format.plusDays
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role

/**
 * The demo's family notices, made up for a guardian's first child: an absence for an appointment later this week,
 * which can be cancelled, and a pickup change the school has seen. No network call. A cancel is held in memory for
 * this visit only, never saved.
 */
internal class DemoNotices(
    private val data: DemoDataset,
    personaId: String,
    private val today: () -> CalendarDate,
    private val nowIso: (hoursAgo: Int) -> String,
) : NoticesData {
    private val persona = data.personas.first { it.id == personaId }

    /** This visit's cancels, by notice id. */
    private val cancelled = mutableSetOf<String>()

    override suspend fun familyNotices(): ApiResult<FamilyNotices> {
        if (persona.role != Role.GUARDIAN) return ApiResult.Failed(ApiError.Forbidden("forbidden"))
        return ApiResult.Ok(FamilyNotices(today().iso(), notices()))
    }

    override suspend fun cancelNotice(id: String, kind: NoticeKind): ApiResult<FamilyNotice> {
        if (persona.role != Role.GUARDIAN) return ApiResult.Failed(ApiError.Forbidden("forbidden"))
        val n = notices().firstOrNull { it.id == id && it.kind == kind } ?: return ApiResult.Failed(ApiError.NotFound)
        if (!n.cancellable) return ApiResult.Failed(ApiError.Conflict("not_cancellable"))
        cancelled += id
        return ApiResult.Ok(n.copy(status = NoticeStatus.CANCELLED, cancellable = false))
    }

    private fun notices(): List<FamilyNotice> {
        val child = persona.children.firstOrNull() ?: return emptyList()
        val date = today()
        val language = data.school(data.children.first { it.id == child }.schoolId).dataLanguage
        val absenceDay = date.plusDays(ABSENCE_IN_DAYS).iso()
        val absence = FamilyNotice(
            id = ABSENCE_ID, kind = NoticeKind.ABSENCE, studentId = child,
            status = if (ABSENCE_ID in cancelled) NoticeStatus.CANCELLED else NoticeStatus.OPEN,
            firstDay = absenceDay, lastDay = absenceDay, reason = AbsenceReason.APPOINTMENT, collectorName = null,
            collectorRelation = null, note = null, acknowledgedAt = null, createdAt = nowIso(CREATED_HOURS_AGO),
            cancellable = ABSENCE_ID !in cancelled,
        )
        val pickupDay = date.plusDays(1).iso()
        val pickup = FamilyNotice(
            id = PICKUP_ID, kind = NoticeKind.PICKUP, studentId = child, status = NoticeStatus.ACKNOWLEDGED,
            firstDay = pickupDay, lastDay = pickupDay, reason = null, collectorName = demoCollector(language),
            collectorRelation = CollectorRelation.GRANDPARENT, note = null, acknowledgedAt = nowIso(2),
            createdAt = nowIso(CREATED_HOURS_AGO), cancellable = false,
        )
        return listOf(pickup, absence)
    }

    companion object {
        const val ABSENCE_ID = "demo-notice-absence"
        const val PICKUP_ID = "demo-notice-pickup"
        private const val ABSENCE_IN_DAYS = 3
        private const val CREATED_HOURS_AGO = 20
    }
}

/** A made-up collector, in the school's data language. */
private fun demoCollector(language: String) = when (language) {
    "ar" -> "سلمى خوري"
    "fr" -> "Hélène Moreau"
    else -> "Margaret Hughes"
}
