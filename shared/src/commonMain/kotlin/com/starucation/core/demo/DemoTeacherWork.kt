package com.starucation.core.demo

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.QueueSubmission
import com.starucation.core.data.TeacherAssignment
import com.starucation.core.data.TeacherWorkData
import com.starucation.core.format.plusDays
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role

/**
 * The demo teacher's assessments and grading queue (wiring step 6b), read only. Built from the made-up homework of the
 * pupils in the classes the demo teacher has lessons with; the counts are made up and the queue matches them.
 */
internal class DemoTeacherWork(
    private val data: DemoDataset,
    private val personaId: String,
    private val today: () -> CalendarDate,
    private val nowIso: (hoursAgo: Int) -> String,
    private val atSchoolTime: (CalendarDate, String) -> String,
) : TeacherWorkData {
    private val persona get() = data.personas.first { it.id == personaId }

    override suspend fun assignments(): ApiResult<List<TeacherAssignment>> {
        if (persona.role != Role.TEACHER) return ApiResult.Failed(ApiError.NotFound)
        val taught = data.lessons.filter { it.forId == persona.id }.mapNotNull { it.classId }.toSet()
        val classOf = data.pupils.associate { it.id to it.classId }
        val work = data.homework.mapNotNull { h -> classOf[h.forId]?.takeIf { it in taught }?.let { it to h } }
            .distinctBy { (classId, h) -> classId to h.title }
            .sortedBy { (_, h) -> h.dueInDays }
        val list = work.mapIndexed { i, (classId, h) ->
            val size = data.pupils.count { it.classId == classId }
            // Soonest due first, with the most handed in; the later ones have some marked already.
            val submissions = (size - FEWER_EACH * i).coerceIn(0, size)
            val graded = if (i == 0) 0 else submissions / 2
            TeacherAssignment(
                id = "${h.id}#$classId", title = h.title, classId = classId,
                className = data.classes.firstOrNull { it.id == classId }?.name.orEmpty(),
                dueAt = atSchoolTime(today().plusDays(h.dueInDays), DUE_TIME),
                submissions = submissions, graded = graded, pending = submissions - graded,
            )
        }
        return ApiResult.Ok(list)
    }

    /** A few of each assessment's waiting submissions, in the order they came in. */
    override suspend fun gradingQueue(): ApiResult<List<QueueSubmission>> {
        val assignments = (assignments() as? ApiResult.Ok)?.value ?: return ApiResult.Failed(ApiError.NotFound)
        val queue = assignments.flatMap { a ->
            data.pupils.filter { it.classId == a.classId }.take(minOf(a.pending, PER_ASSIGNMENT)).mapIndexed { i, p ->
                QueueSubmission("${a.id}#${p.id}", p.name, a.title, a.className, nowIso(i + 1), late = false, groupName = null)
            }
        }
        return ApiResult.Ok(queue)
    }

    private companion object {
        const val DUE_TIME = "15:00"
        const val FEWER_EACH = 1
        const val PER_ASSIGNMENT = 3
    }
}
