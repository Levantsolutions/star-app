package com.starucation.core.api

import com.starucation.core.data.AttemptState
import com.starucation.core.data.PupilDue
import com.starucation.core.data.PupilGrade
import com.starucation.core.data.PupilProgress
import com.starucation.core.data.PupilTask
import com.starucation.core.data.Timetable
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arr
import com.starucation.core.json.numberOrNull
import com.starucation.core.json.objOrNull
import com.starucation.core.json.objects
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import kotlinx.serialization.json.JsonObject

/**
 * Step pupil (wiring step 5, contract 21e0ab03): `GET pupil/overview`, `pupil/work`, `pupil/progress` and
 * `pupil/timetable`, feature `pupil`, for a STUDENT's native token only (another role gets 403). Every answer is the
 * pupil's own data. Only the fields the contract lists are read, and of those only what the screens show.
 */
class PupilApi(private val api: MobileApi) {

    suspend fun dueSoon(token: String): ApiResult<List<PupilDue>> = api.call(ContractV1.PUPIL_OVERVIEW, token, parse = ::parseDueSoon)

    suspend fun work(token: String): ApiResult<List<PupilTask>> = api.call(ContractV1.PUPIL_WORK, token, parse = ::parseWork)

    suspend fun progress(token: String): ApiResult<PupilProgress> = api.call(ContractV1.PUPIL_PROGRESS, token, parse = ::parseProgress)

    /** The same shape as the family timetable; `children` is always empty for a pupil. */
    suspend fun timetable(token: String): ApiResult<Timetable> =
        api.call(ContractV1.PUPIL_TIMETABLE, token, parse = TimetableApi::parseTimetable)

    companion object {
        /**
         * `dueSoon[]` of the overview. The contract marks none of its fields required, so an item without an id or a
         * title is left out rather than shown blank.
         */
        fun parseDueSoon(json: JsonObject): List<PupilDue> = json.arr("dueSoon").objects().mapNotNull { o ->
            val id = o.strOrNull("id")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val title = o.strOrNull("title")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            PupilDue(id, title, o.strOrNull("className"), o.strOrNull("dueAt"))
        }.distinctBy { it.id }

        /** `tasks[]`, each with its latest attempt (`submission`, required but nullable). A repeated id keeps its first. */
        fun parseWork(json: JsonObject): List<PupilTask> = json.arr("tasks").objects().map { o ->
            if (!o.containsKey("submission")) throw JsonShapeException("missing 'submission'")
            PupilTask(
                id = o.str("id"),
                title = o.str("title"),
                className = o.strOrNull("className"),
                subjectName = o.strOrNull("subjectName"),
                dueAt = o.strOrNull("dueAt"),
                attempt = attemptOf(o.objOrNull("submission")),
            )
        }.distinctBy { it.id }

        /** Marked once it has a marking time, handed in once it has a hand-in time, otherwise started. */
        internal fun attemptOf(submission: JsonObject?): AttemptState = when {
            submission == null -> AttemptState.NONE
            submission.strOrNull("gradedAt") != null -> AttemptState.MARKED
            submission.strOrNull("submittedAt") != null -> AttemptState.HANDED_IN
            else -> AttemptState.STARTED
        }

        /** `{ overallAvg, graded[] }`, newest first as sent. A graded item without an id or a task name is left out. */
        fun parseProgress(json: JsonObject): PupilProgress {
            if (!json.containsKey("overallAvg")) throw JsonShapeException("missing 'overallAvg'")
            val graded = json.arr("graded").objects().mapNotNull { o ->
                val id = o.strOrNull("id")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val task = o.strOrNull("task")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                PupilGrade(
                    id = id, task = task, className = o.strOrNull("className"), grade = o.numberOrNull("grade"),
                    total = o.numberOrNull("total"), feedback = o.strOrNull("feedback")?.takeIf { it.isNotBlank() },
                    gradedAt = o.strOrNull("gradedAt"),
                )
            }.distinctBy { it.id }
            return PupilProgress(json.numberOrNull("overallAvg"), graded)
        }
    }
}
