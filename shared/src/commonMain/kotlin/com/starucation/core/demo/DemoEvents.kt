package com.starucation.core.demo

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.data.EventCharge
import com.starucation.core.data.EventChild
import com.starucation.core.data.EventCounts
import com.starucation.core.data.EventFee
import com.starucation.core.data.EventList
import com.starucation.core.data.EventReplyResult
import com.starucation.core.data.EventResponse
import com.starucation.core.data.EventWindow
import com.starucation.core.data.EventsData
import com.starucation.core.data.SchoolEvent
import com.starucation.core.format.plusDays
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import com.starucation.core.model.Role

/**
 * The demo's school events, made up from the dataset's children. No network call. Replies are held in memory for
 * this visit only, never saved, so a reply in the demo never outlives the app.
 */
internal class DemoEvents(
    private val data: DemoDataset,
    personaId: String,
    private val today: () -> CalendarDate,
    private val atSchoolTime: (CalendarDate, String) -> String = { d, _ -> noonUtc(d) },
) : EventsData {
    private val persona = data.personas.first { it.id == personaId }

    /** This visit's replies, by event and child. */
    private val replies = mutableMapOf<Pair<String, String>, EventResponse>()

    override suspend fun events(window: EventWindow): ApiResult<EventList> {
        if (persona.role != Role.GUARDIAN) return ApiResult.Failed(ApiError.Forbidden("forbidden"))
        val date = today()
        val shown = demoEvents(data, persona, date, atSchoolTime).filter { (it.day >= date) == (window == EventWindow.UPCOMING) }
        val ordered = if (window == EventWindow.UPCOMING) shown.sortedBy { it.day } else shown.sortedByDescending { it.day }
        return ApiResult.Ok(EventList(ordered.map { withReplies(it.event) }, truncated = false))
    }

    override suspend fun event(id: String): ApiResult<SchoolEvent> {
        if (persona.role != Role.GUARDIAN) return ApiResult.Failed(ApiError.Forbidden("forbidden"))
        val found = demoEvents(data, persona, today(), atSchoolTime).firstOrNull { it.event.id == id } ?: return ApiResult.Failed(ApiError.NotFound)
        return ApiResult.Ok(withReplies(found.event))
    }

    override suspend fun replyEvent(id: String, studentId: String, response: EventResponse): ApiResult<EventReplyResult> {
        if (persona.role != Role.GUARDIAN) return ApiResult.Failed(ApiError.Forbidden("forbidden"))
        val date = today()
        val found = demoEvents(data, persona, date, atSchoolTime).firstOrNull { it.event.id == id } ?: return ApiResult.Failed(ApiError.NotFound)
        if (found.event.children.none { it.studentId == studentId }) return ApiResult.Failed(ApiError.NotFound)
        if (found.event.cancelled || found.day < date) return ApiResult.Failed(ApiError.Conflict("closed"))
        replies[id to studentId] = response
        val after = withReplies(found.event)
        return ApiResult.Ok(
            EventReplyResult(response, after.counts, studentId, after.children.first { it.studentId == studentId }.charge, released = emptyList())
        )
    }

    /** The event with this visit's replies on it: each child's answer, the counts, and a demo charge for a priced "going". */
    private fun withReplies(e: SchoolEvent): SchoolEvent {
        val children = e.children.map { c ->
            val r = replies[e.id to c.studentId] ?: c.response
            val priced = r == EventResponse.GOING && e.fee?.amount != null
            val charge = if (priced) EventCharge("DEMO-${e.id.uppercase()}-${c.studentId.uppercase()}", "demo") else null
            c.copy(response = r, charge = charge)
        }
        fun count(r: EventResponse, base: Int) = base + children.count { it.response == r } - e.children.count { it.response == r }
        val counts = EventCounts(
            count(EventResponse.GOING, e.counts.going), count(EventResponse.MAYBE, e.counts.maybe), count(EventResponse.NOT_GOING, e.counts.notGoing),
        )
        return e.copy(children = children, counts = counts, myResponse = children.lastOrNull { it.response != null }?.response)
    }
}

/** A demo event and the school day it falls on. */
internal class DemoEvent(val day: CalendarDate, val event: SchoolEvent)

/**
 * The demo's events for a guardian's children, relative to [date]: a free one and a priced class trip coming up, one
 * cancelled, and one past. The demo calendar shows the same events. Titles are in the school's data language.
 */
internal fun demoEvents(data: DemoDataset, persona: DemoPersona, date: CalendarDate, at: (CalendarDate, String) -> String): List<DemoEvent> {
    if (persona.role != Role.GUARDIAN || persona.children.isEmpty()) return emptyList()
    val school = data.school(persona.schoolId)
    val kids = persona.children.map { id -> data.children.first { it.id == id } }
    val first = kids.first()
    val words = demoEventWords(school.dataLanguage)
    fun event(spec: DemoEventSpec): DemoEvent {
        val day = date.plusDays(spec.offset)
        return DemoEvent(
            day,
            SchoolEvent(
                id = "demo-event-${spec.key}", title = spec.text.first, description = spec.text.second, place = spec.text.third,
                startsAt = at(day, spec.times.first), endsAt = at(day, spec.times.second), audience = if (spec.className != null) "CLASS" else "SCHOOL",
                className = spec.className, groupName = null, capacity = spec.capacity,
                cancelledAt = if (spec.cancelled) at(date.plusDays(-1), "10:00") else null, counts = spec.counts, myResponse = null,
                children = spec.who.map { EventChild(it.id, it.name, spec.answered, charge = null) }, fee = spec.fee,
            ),
        )
    }
    return listOf(
        DemoEventSpec("fair", FAIR_DAYS, "16:00" to "18:00", words.fair, kids, counts = EventCounts(41, 12, 3)),
        DemoEventSpec(
            "trip", TRIP_DAYS, "09:00" to "15:00", words.trip, kids.filter { it.className == first.className },
            className = first.className, capacity = TRIP_CAPACITY, counts = EventCounts(18, 2, 1),
            fee = EventFee(Money(TRIP_FEE_MINOR, school.currency), date.plusDays(TRIP_DAYS - 2).iso(), awaitingApproval = false),
        ),
        DemoEventSpec("coffee", COFFEE_DAYS, "08:30" to "09:30", words.coffee, kids, cancelled = true, counts = EventCounts(9, 4, 0)),
        DemoEventSpec("sports", SPORTS_DAYS, "09:00" to "14:00", words.sports, kids, counts = EventCounts(120, 0, 6), answered = EventResponse.GOING),
    ).map(::event)
}

/** What makes one demo event: its key, its day from today, its school times, its words and who it is for. */
private data class DemoEventSpec(
    val key: String,
    val offset: Int,
    val times: Pair<String, String>,
    val text: Triple<String, String, String>,
    val who: List<DemoChild>,
    val className: String? = null,
    val capacity: Int? = null,
    val cancelled: Boolean = false,
    val fee: EventFee? = null,
    val counts: EventCounts = EventCounts(0, 0, 0),
    val answered: EventResponse? = null,
)

/** Title, description and place of each demo event, in the school's data language. */
private class DemoEventWords(
    val fair: Triple<String, String, String>,
    val trip: Triple<String, String, String>,
    val coffee: Triple<String, String, String>,
    val sports: Triple<String, String, String>,
)

private fun demoEventWords(language: String) = when (language) {
    "ar" -> DemoEventWords(
        Triple("معرض العلوم", "يعرض الطلاب مشاريعهم العلمية. العائلات مدعوة.", "قاعة المدرسة"),
        Triple("رحلة إلى المتحف", "رحلة الصف إلى متحف المدينة. يُرجى إحضار وجبة غداء.", "متحف المدينة"),
        Triple("قهوة الصباح للعائلات", "لقاء غير رسمي مع فريق المدرسة.", "المكتبة"),
        Triple("اليوم الرياضي", "سباقات وألعاب للجميع.", "ملعب المدرسة"),
    )
    "fr" -> DemoEventWords(
        Triple("Fête de la science", "Les élèves présentent leurs projets. Les familles sont invitées.", "Salle polyvalente"),
        Triple("Sortie au musée", "Sortie de classe au musée de la ville. Prévoir un pique-nique.", "Musée de la ville"),
        Triple("Café des familles", "Rencontre informelle avec l'équipe.", "CDI"),
        Triple("Journée sportive", "Courses et jeux pour tous.", "Stade du lycée"),
    )
    else -> DemoEventWords(
        Triple("Science fair", "Pupils show their science projects. Families are welcome.", "School hall"),
        Triple("Museum trip", "A class trip to the city museum. Please bring a packed lunch.", "City museum"),
        Triple("Families' coffee morning", "An informal chat with the school team.", "Library"),
        Triple("Sports day", "Races and games for everyone.", "School field"),
    )
}

private const val FAIR_DAYS = 5
private const val TRIP_DAYS = 12
private const val COFFEE_DAYS = 8
private const val SPORTS_DAYS = -9
private const val TRIP_CAPACITY = 30
private const val TRIP_FEE_MINOR = 1500L
