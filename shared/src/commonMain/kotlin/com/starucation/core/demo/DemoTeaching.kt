package com.starucation.core.demo

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.ClassRegister
import com.starucation.core.data.Mark
import com.starucation.core.data.RegisterChange
import com.starucation.core.data.RegisterRow
import com.starucation.core.data.RosterPupil
import com.starucation.core.data.SavedRow
import com.starucation.core.data.TeachingClass
import com.starucation.core.data.TeachingData
import com.starucation.core.format.isoDayOfWeek
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role

/** The demo teacher's classes, rosters and registers (wiring step 6a). Made-up pupils; marks are kept on the device only. */
internal class DemoTeaching(
    private val data: DemoDataset,
    private val progress: DemoProgress,
    private val personaId: String,
    private val today: () -> CalendarDate,
    private val nowTime: () -> String,
) : TeachingData {
    private val persona get() = data.personas.first { it.id == personaId }

    /**
     * The classes the demo teacher has lessons with. The class of the lesson in progress or next today comes first, so the
     * register opens on it. Made-up pupils only.
     */
    override suspend fun teachingClasses(): ApiResult<List<TeachingClass>> {
        if (persona.role != Role.TEACHER) return ApiResult.Failed(ApiError.NotFound)
        val lessons = data.lessons.filter { it.forId == persona.id && it.classId != null }
        val now = nowTime()
        val current = lessons.filter { it.weekday == today().isoDayOfWeek() && now < it.end }.minByOrNull { it.start }?.classId
        val taught = data.classes.filter { c -> lessons.any { it.classId == c.id } }.sortedBy { if (it.id == current) 0 else 1 }
        val list = taught.map { c ->
            val first = lessons.filter { it.classId == c.id }.minWith(compareBy({ it.weekday }, { it.start }))
            TeachingClass(c.id, c.name, first.subject, first.room, null, data.pupils.count { it.classId == c.id })
        }
        return ApiResult.Ok(list)
    }

    override suspend fun roster(classId: String): ApiResult<List<RosterPupil>> {
        if (!teaches(classId)) return ApiResult.Failed(ApiError.NotFound)
        val pupils = data.pupils.filter { it.classId == classId }
        return ApiResult.Ok(pupils.mapIndexed { i, p -> RosterPupil(p.id, p.name, classId, demoAttendance(i)) })
    }

    override suspend fun register(classId: String, date: CalendarDate?): ApiResult<ClassRegister> {
        if (!teaches(classId)) return ApiResult.Failed(ApiError.NotFound)
        val day = date ?: today()
        if (day > today()) return ApiResult.Failed(ApiError.Invalid("date"))
        val key = registerKey(classId, day)
        val rows = data.pupils.filter { it.classId == classId }.mapIndexed { i, p ->
            val mark = Mark.entries.firstOrNull { progress.isDone("$key#${it.name.lowercase()}:${p.id}") }
            RegisterRow(p.id, p.name, mark, null, demoAttendance(i), familyNotice = day == today() && i == 1)
        }
        val className = data.classes.firstOrNull { it.id == classId }?.name.orEmpty()
        return ApiResult.Ok(ClassRegister(classId, className, day, rows))
    }

    /** Recorded on the device only. Only the rows sent change; saving again replaces their marks. */
    override suspend fun saveRegister(classId: String, date: CalendarDate, changes: List<RegisterChange>): ApiResult<List<SavedRow>> {
        if (!teaches(classId)) return ApiResult.Failed(ApiError.NotFound)
        val ids = data.pupils.filter { it.classId == classId }.map { it.id }.toSet()
        val sent = changes.map { it.enrollmentId }
        val valid = changes.isNotEmpty() && changes.size <= MAX_REGISTER_ROWS && sent.toSet().size == sent.size && ids.containsAll(sent)
        if (!valid || date > today()) return ApiResult.Failed(ApiError.Invalid("rows"))
        val key = registerKey(classId, date)
        val mine = sent.toSet()
        progress.forget { k -> k.startsWith("$key#") && k.substringAfterLast(':') in mine }
        progress.markDone(changes.map { "$key#${it.mark.name.lowercase()}:${it.enrollmentId}" })
        val pct = data.pupils.filter { it.classId == classId }.mapIndexed { i, p -> p.id to demoAttendance(i) }.toMap()
        return ApiResult.Ok(changes.map { SavedRow(it.enrollmentId, it.mark, it.note, pct[it.enrollmentId]) })
    }

    private fun teaches(classId: String): Boolean =
        persona.role == Role.TEACHER && data.lessons.any { it.forId == persona.id && it.classId == classId }

    private fun registerKey(classId: String, date: CalendarDate) = "register:${persona.id}:$classId:${date.iso()}"

    /** A made-up attendance rate, fixed per place on the register. */
    private fun demoAttendance(index: Int): Double = (100 - (index * 7) % 23).toDouble()

    private companion object {
        const val MAX_REGISTER_ROWS = 300
    }
}
