package com.starucation.core.api

import com.starucation.core.data.ClassRegister
import com.starucation.core.data.Mark
import com.starucation.core.data.RegisterChange
import com.starucation.core.data.RegisterRow
import com.starucation.core.data.RosterPupil
import com.starucation.core.data.SavedRow
import com.starucation.core.data.TeachingClass
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arr
import com.starucation.core.json.int
import com.starucation.core.json.isPresent
import com.starucation.core.json.numberOrNull
import com.starucation.core.json.obj
import com.starucation.core.json.objOrNull
import com.starucation.core.json.objects
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import com.starucation.core.model.CalendarDate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Step 1.4 (wiring step 6a, contract 21e0ab03): `GET teacher/classes`, `teacher/roster`, `teacher/attendance` and
 * `PUT teacher/attendance`, for TEACHER, PRINCIPAL and VICEPRINCIPAL native tokens. Pupils come by id and name only.
 * Of the listed fields only what the screens show is read: no capacity, term, colleagues, progress, risk, the notice's
 * details or the month grid.
 */
class TeacherApi(private val api: MobileApi) {

    suspend fun classes(token: String): ApiResult<List<TeachingClass>> = api.call(ContractV1.TEACHER_CLASSES, token, parse = ::parseClasses)

    suspend fun roster(token: String, classId: String): ApiResult<List<RosterPupil>> =
        api.call(ContractV1.TEACHER_ROSTER, token, query = "classId=${MobileApi.encodeQuery(classId)}", parse = ::parseRoster)

    suspend fun register(token: String, classId: String, date: CalendarDate?): ApiResult<ClassRegister> {
        val query = "classId=${MobileApi.encodeQuery(classId)}" + (date?.let { "&date=${it.iso()}" } ?: "")
        return api.call(ContractV1.TEACHER_ATTENDANCE, token, query = query, parse = ::parseRegister)
    }

    suspend fun save(token: String, classId: String, date: CalendarDate, changes: List<RegisterChange>): ApiResult<List<SavedRow>> {
        val body = saveBody(classId, date, changes) ?: return ApiResult.Failed(ApiError.Invalid(null))
        return api.call(ContractV1.TEACHER_ATTENDANCE_SAVE, token, body = body, parse = ::parseSaved)
    }

    companion object {
        const val MAX_ROWS = 300

        fun parseClasses(json: JsonObject): List<TeachingClass> = json.arr("items").objects().map { o ->
            TeachingClass(
                id = o.str("id"),
                name = o.str("name"),
                subjectName = o.objOrNull("subject")?.strOrNull("name")?.takeIf { it.isNotBlank() },
                room = o.strOrNull("room")?.takeIf { it.isNotBlank() },
                schedule = o.strOrNull("schedule")?.takeIf { it.isNotBlank() },
                students = o.int("students"),
            )
        }.distinctBy { it.id }

        fun parseRoster(json: JsonObject): List<RosterPupil> = json.arr("items").objects().map { o ->
            RosterPupil(o.str("enrollmentId"), o.str("name"), o.str("classId"), o.numberOrNull("attendancePct"))
        }.distinctBy { it.enrollmentId }

        fun parseRegister(json: JsonObject): ClassRegister {
            val cls = json.obj("class")
            val rows = json.arr("rows").objects().map { o ->
                if (!o.containsKey("notice")) throw JsonShapeException("missing 'notice'")
                RegisterRow(
                    enrollmentId = o.str("enrollmentId"),
                    name = o.str("name"),
                    mark = markOf(o.strOrNull("status")),
                    note = o.strOrNull("note"),
                    attendancePct = o.numberOrNull("attendancePct"),
                    familyNotice = o["notice"].isPresent(),
                )
            }.distinctBy { it.enrollmentId }
            return ClassRegister(cls.str("id"), cls.str("name"), CalendarDate.parse(json.str("date")), rows)
        }

        fun parseSaved(json: JsonObject): List<SavedRow> = json.arr("rows").objects().map { o ->
            SavedRow(o.str("enrollmentId"), markOf(o.strOrNull("status")), o.strOrNull("note"), o.numberOrNull("attendancePct"))
        }

        /** An unknown status reads as not taken rather than being guessed. */
        fun markOf(status: String?): Mark? = Mark.entries.firstOrNull { it.name == status }

        /**
         * `{ classId, date, rows: [{ enrollmentId, status, note }] }` with no other field. Each row carries the note
         * it was loaded with (null when none), because the platform clears a note a save leaves out. Null for no rows,
         * more than [MAX_ROWS] or a repeated row.
         */
        fun saveBody(classId: String, date: CalendarDate, changes: List<RegisterChange>): String? {
            if (changes.isEmpty() || changes.size > MAX_ROWS) return null
            if (changes.map { it.enrollmentId }.toSet().size != changes.size) return null
            return buildJsonObject {
                put("classId", classId)
                put("date", date.iso())
                putJsonArray("rows") {
                    changes.forEach { c ->
                        addJsonObject {
                            put("enrollmentId", c.enrollmentId)
                            put("status", c.mark.name)
                            put("note", c.note)
                        }
                    }
                }
            }.toString()
        }
    }
}
