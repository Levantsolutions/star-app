package com.starucation.core.demo

import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.data.EarlierAnswers
import com.starucation.core.data.FormDetail
import com.starucation.core.data.FormField
import com.starucation.core.data.FormSummary
import com.starucation.core.data.FormsData
import com.starucation.core.data.SlipChild
import com.starucation.core.data.SlipDecision
import com.starucation.core.data.SlipMine
import com.starucation.core.data.SlipResult
import com.starucation.core.data.SlipSignature
import com.starucation.core.data.SlipValue
import com.starucation.core.data.SlipView
import com.starucation.core.format.plusDays
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role

/**
 * The demo's forms, made up from the dataset: each guardian's form from the dataset (shown read only, as in real mode)
 * and a permission slip for the class trip. No network call and no step-up: the demo has no codes. A signature is held
 * in memory for this visit only, never saved; the typed name and the answers are not kept at all.
 */
internal class DemoForms(
    private val data: DemoDataset,
    personaId: String,
    private val today: () -> CalendarDate,
    private val nowIso: (hoursAgo: Int) -> String,
    private val atSchoolTime: (CalendarDate, String) -> String = { d, _ -> noonUtc(d) },
) : FormsData {
    private val persona = data.personas.first { it.id == personaId }

    /** This visit's slip decisions, by child. */
    private val signed = mutableMapOf<String, SlipMine>()

    /** This visit's slip answers: replaced as a whole by each signature, as the platform does (D-120). Never saved. */
    private var answers: Map<String, SlipValue> = emptyMap()

    override suspend fun forms(): ApiResult<List<FormSummary>> {
        if (persona.role != Role.GUARDIAN) return ApiResult.Failed(ApiError.Forbidden("forbidden"))
        return ApiResult.Ok(details().map { d ->
            FormSummary(
                d.id, d.title, d.description, audience = if (d.className != null) "CLASS" else "SCHOOL", className = d.className,
                status = d.status, dueAt = d.dueAt, permissionSlip = d.permissionSlip, fieldCount = d.fields.size,
                answered = d.answered, answeredAt = d.answeredAt,
            )
        })
    }

    override suspend fun form(id: String): ApiResult<FormDetail> {
        if (persona.role != Role.GUARDIAN) return ApiResult.Failed(ApiError.Forbidden("forbidden"))
        return details().firstOrNull { it.id == id }?.let { ApiResult.Ok(it) } ?: ApiResult.Failed(ApiError.NotFound)
    }

    override suspend fun signSlip(id: String, signature: SlipSignature): ApiResult<SlipResult> {
        if (persona.role != Role.GUARDIAN) return ApiResult.Failed(ApiError.Forbidden("forbidden"))
        val detail = details().firstOrNull { it.id == id }
        val slip = detail?.slip ?: return ApiResult.Failed(ApiError.NotFound)
        if (signature.formChecksum != slip.formChecksum) return ApiResult.Failed(ApiError.Conflict("changed"))
        if (signature.typedName.isBlank() || signature.decisions.isEmpty()) return ApiResult.Failed(ApiError.Invalid(null))
        if (signature.decisions.any { (child, _) -> slip.children.none { it.id == child } }) return ApiResult.Failed(ApiError.NotFound)
        // As the platform: a missing required answer is a 422. The answers themselves are not kept.
        val missing = detail.fields.filter { it.required && signature.answers[it.id].let { v -> v == null || (v is SlipValue.Text && v.text.isBlank()) } }
        if (missing.isNotEmpty()) return ApiResult.Failed(ApiError.Invalid(null, "Required: " + missing.joinToString { it.label }))
        val at = nowIso(0)
        signature.decisions.forEach { (child, d) -> signed[child] = SlipMine(d, at) }
        if (!slip.withdrawOnly) answers = signature.answers
        val granted = signature.decisions.count { it.second == SlipDecision.GRANTED }
        return ApiResult.Ok(SlipResult(signature.decisions.size, granted, signature.decisions.size - granted, at))
    }

    override suspend fun confirmStepUp(code: String): StepUpAnswer = StepUpAnswer.Confirmed(byRecoveryCode = false, until = nowIso(0))

    private fun details(): List<FormDetail> {
        if (persona.children.isEmpty()) return emptyList()
        val school = data.school(persona.schoolId)
        val words = demoFormWords(school.dataLanguage)
        val date = today()
        val kids = persona.children.map { id -> data.children.first { it.id == id } }
        val first = kids.first()
        val trip = kids.filter { it.className == first.className }
        val slip = FormDetail(
            id = SLIP_ID, title = words.slipTitle, description = words.slipDescription, className = first.className, status = "OPEN",
            dueAt = atSchoolTime(date.plusDays(SLIP_DUE_DAYS), "17:00"), permissionSlip = true,
            // One required question and one optional, answered in the app (D-120).
            fields = listOf(
                FormField("slip-contact", words.contact, null, "TEXT", required = true, options = emptyList()),
                FormField("slip-notes", words.notes, words.notesHelp, "PARAGRAPH", required = false, options = emptyList()),
                FormField("slip-lunch", words.lunch, null, "CHOICE", required = false, options = words.lunchOptions),
            ),
            answeredAt = signed.values.maxOfOrNull { it.signedAt }, answered = trip.any { it.id in signed }, canRespond = true,
            earlier = EarlierAnswers(answers),
            slip = SlipView(
                consentText = words.consent, formChecksum = "demo-checksum-1", status = "OPEN",
                children = trip.map { SlipChild(it.id, it.name, signed[it.id]) }, canSign = true, withdrawOnly = false,
            ),
        )
        val forms = data.forms.filter { it.forId == persona.id }.map { t ->
            FormDetail(
                id = t.id, title = t.title, description = null, className = null, status = "OPEN",
                dueAt = t.dueInDays?.let { atSchoolTime(date.plusDays(it), "17:00") }, permissionSlip = false,
                fields = listOf(
                    FormField("contact", words.contact, null, "TEXT", required = true, options = emptyList()),
                    FormField("notes", words.notes, words.notesHelp, "PARAGRAPH", required = false, options = emptyList()),
                ),
                answeredAt = null, answered = false, canRespond = true, slip = null,
            )
        }
        return listOf(slip) + forms
    }

    companion object {
        const val SLIP_ID = "demo-form-trip-slip"
        private const val SLIP_DUE_DAYS = 9
    }
}

/** The demo's form words, in the school's data language. */
private class DemoFormWords(
    val slipTitle: String,
    val slipDescription: String,
    val consent: String,
    val contact: String,
    val notes: String,
    val notesHelp: String,
    val lunch: String,
    val lunchOptions: List<String>,
)

private fun demoFormWords(language: String) = when (language) {
    "ar" -> DemoFormWords(
        "إذن رحلة المتحف",
        "يُرجى الموافقة على رحلة الصف إلى متحف المدينة أو رفضها.",
        "أوافق على مشاركة طفلي في رحلة الصف إلى متحف المدينة، بالحافلة مع فريق المدرسة. وقد أبلغت المدرسة بأي احتياجات طبية.",
        "رقم هاتف للطوارئ",
        "معلومات أخرى تودّون إبلاغ المدرسة بها",
        "اتركوه فارغًا إن لم توجد.",
        "الغداء في يوم الرحلة",
        listOf("غداء من المنزل", "غداء من المدرسة"),
    )
    "fr" -> DemoFormWords(
        "Autorisation de sortie au musée",
        "Merci d'accepter ou de refuser la sortie de classe au musée de la ville.",
        "J'autorise mon enfant à participer à la sortie de classe au musée de la ville, en car avec l'équipe de l'établissement. " +
            "J'ai informé l'établissement de tout besoin médical.",
        "Téléphone en cas d'urgence",
        "Autres informations pour l'établissement",
        "Laisser vide s'il n'y en a pas.",
        "Déjeuner le jour de la sortie",
        listOf("Repas apporté de la maison", "Repas de la cantine"),
    )
    else -> DemoFormWords(
        "Museum trip permission",
        "Please give or refuse permission for the class trip to the city museum.",
        "I give permission for my child to take part in the class trip to the city museum, travelling by coach with school " +
            "staff. I have told the school about any medical needs.",
        "Emergency contact phone",
        "Anything else the school should know",
        "Leave blank if there is nothing.",
        "Lunch on the trip day",
        listOf("Packed lunch from home", "School lunch"),
    )
}
