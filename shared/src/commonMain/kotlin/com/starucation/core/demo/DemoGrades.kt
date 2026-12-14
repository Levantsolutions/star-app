package com.starucation.core.demo

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.GradesData
import com.starucation.core.data.PupilGrade
import com.starucation.core.data.PupilProgress
import com.starucation.core.format.plusDays
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import kotlin.math.roundToInt

/**
 * Graded work in the demo (wiring step 5): the student persona's own, newest first. Another persona has none, as a
 * real pupil route answers only a pupil.
 */
internal class DemoGrades(
    private val data: DemoDataset,
    private val personaId: String,
    private val today: () -> CalendarDate,
    private val nowIso: (hoursAgo: Int) -> String,
) : GradesData {
    override suspend fun progress(): ApiResult<PupilProgress> {
        val persona = data.personas.first { it.id == personaId }
        if (persona.role != Role.STUDENT) return ApiResult.Failed(ApiError.NotFound)
        val mine = data.grades.filter { it.forId == persona.pupilId }.sortedBy { it.daysAgo }
        val graded = mine.map {
            PupilGrade(
                id = it.id, task = it.task, className = it.className, grade = it.grade.toDouble(), total = it.total.toDouble(),
                feedback = it.feedback, gradedAt = nowIso(it.daysAgo * HOURS_PER_DAY), gradedOn = today().plusDays(-it.daysAgo),
            )
        }
        val average = mine.takeIf { it.isNotEmpty() }?.map { it.grade * PERCENT / it.total }?.average()
        return ApiResult.Ok(PupilProgress(average?.let { (it * TENTHS).roundToInt() / TENTHS }, graded))
    }

    private companion object {
        const val HOURS_PER_DAY = 24
        const val PERCENT = 100.0
        const val TENTHS = 10.0
    }
}
