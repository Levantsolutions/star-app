package com.starucation.core.api

import com.starucation.core.data.QueueSubmission
import com.starucation.core.data.TeacherAssignment
import com.starucation.core.json.arr
import com.starucation.core.json.bool
import com.starucation.core.json.int
import com.starucation.core.json.obj
import com.starucation.core.json.objOrNull
import com.starucation.core.json.objects
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import kotlinx.serialization.json.JsonObject

/**
 * Step 1.4 (wiring step 6b, contract 21e0ab03): `GET teacher/assignments` and `teacher/grading-queue`, read only. Of the
 * listed fields only what the screens show is read: no instructions, points, attempts, scores, presence flags or the
 * AI-draft flag, and no group members. Pupils come by name only.
 */
class TeacherWorkApi(private val api: MobileApi) {

    suspend fun assignments(token: String): ApiResult<List<TeacherAssignment>> =
        api.call(ContractV1.TEACHER_ASSIGNMENTS, token, parse = ::parseAssignments)

    suspend fun gradingQueue(token: String): ApiResult<List<QueueSubmission>> =
        api.call(ContractV1.TEACHER_GRADING_QUEUE, token, parse = ::parseQueue)

    companion object {
        /** The contract's bound on the assessments answered. */
        const val MAX_ASSIGNMENTS = 300

        fun parseAssignments(json: JsonObject): List<TeacherAssignment> = json.arr("items").objects().map { o ->
            TeacherAssignment(
                id = o.str("id"),
                title = o.str("title"),
                classId = o.str("classId"),
                className = o.str("className"),
                dueAt = o.strOrNull("dueAt")?.takeIf { it.isNotBlank() },
                submissions = o.int("submissions").coerceAtLeast(0),
                graded = o.int("graded").coerceAtLeast(0),
                pending = o.int("pending").coerceAtLeast(0),
            )
        }.distinctBy { it.id }.take(MAX_ASSIGNMENTS)

        fun parseQueue(json: JsonObject): List<QueueSubmission> = json.arr("items").objects().map { o ->
            val assignment = o.obj("assignment")
            QueueSubmission(
                id = o.str("id"),
                pupilName = o.obj("student").str("name"),
                assignmentTitle = assignment.str("title"),
                className = assignment.str("className"),
                submittedAt = o.strOrNull("submittedAt")?.takeIf { it.isNotBlank() },
                late = o.bool("late"),
                groupName = o.objOrNull("group")?.str("name")?.takeIf { it.isNotBlank() },
            )
        }.distinctBy { it.id }
    }
}
