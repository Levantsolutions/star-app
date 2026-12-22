package com.starucation.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import com.starucation.app.R
import com.starucation.app.ui.components.CenteredMessage
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SectionTitle
import com.starucation.app.ui.components.Skeleton
import com.starucation.app.ui.components.StarChip
import com.starucation.app.ui.components.chipGroup
import com.starucation.app.ui.components.findActivity
import com.starucation.app.ui.isolate
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.theme.MinTouchTarget
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.api.ApiError
import com.starucation.core.capability.Module
import com.starucation.core.data.FormDetail
import com.starucation.core.data.FormField
import com.starucation.core.data.FormSummary
import com.starucation.core.data.SlipChild
import com.starucation.core.data.SlipDecision
import com.starucation.core.data.SlipView
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.forms.SlipFlow

/**
 * Forms (step 1.2, feature `forms`; wiring step 3d-2): the list and one form's page. A permission slip is signed here
 * with the name the person types (decision D-081): the full consent text and the step-up notice show before the sign
 * button, the name field starts empty every time, and nothing typed is kept once the page closes. A slip's questions
 * of the types the app knows are answered on the page before the name (D-120). A form that is not a slip is answered
 * on the school's website (the contract has no route for it), and so is a slip with a required question of another type.
 */
@Composable
fun FormsScreen(padding: PaddingValues, model: ShellModel, focusId: String?) {
    LaunchedEffect(focusId) { if (focusId != null) model.forms.open(focusId) }
    // Leaving the screen for another tab drops the open page, any typed name and a signature held for a step-up.
    // A rotation keeps them: the page is still in front of the person.
    val activity = LocalContext.current.findActivity()
    DisposableEffect(Unit) { onDispose { if (activity?.isChangingConfigurations != true) model.forms.close() } }
    val state by model.forms.state.collectAsState()
    if (state.openId != null) {
        if (state.sign is SlipFlow.State.StepUp) SlipStepUp(padding, model, state.sign as SlipFlow.State.StepUp) else FormPage(padding, model, state)
        return
    }
    LaunchedEffect(Unit) { model.forms.refreshList() }
    val zone = model.state.collectAsState().value.schoolTimeZone
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { Text(stringResource(R.string.module_forms), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() }) }
        when (val l = state.list) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { Notice(familyProblem(l.error), NoticeTone.ERROR) }
            is Load.Ready -> formList(l.value, zone) { model.forms.open(it) }
        }
    }
}

private fun LazyListScope.formList(forms: List<FormSummary>, zone: String?, onOpen: (String) -> Unit) {
    if (forms.isEmpty()) {
        item { CenteredMessage(stringResource(R.string.forms_none)) }
        return
    }
    items(forms, key = { it.id }) { f ->
        FamilyCard {
            FamilyMuted(stringResource(if (f.permissionSlip) R.string.forms_kind_slip else R.string.forms_kind_form))
            Text(isolate(f.title), style = MaterialTheme.typography.titleMedium)
            f.className?.let { FamilyMuted(isolate(it)) }
            dueLine(f.dueAt, zone)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            FamilyMuted(answeredLine(f.answered, f.answeredAt, zone))
            QuietButton(stringResource(R.string.forms_open), { onOpen(f.id) })
        }
    }
}

@Composable
private fun dueLine(dueAt: String?, zone: String?): String? =
    dueAt?.let { schoolDate(it, zone) }?.let { stringResource(R.string.family_fee_due, formatCalendarDate(it, monthNames())) }

@Composable
private fun answeredLine(answered: Boolean, answeredAt: String?, zone: String?): String {
    if (!answered) return stringResource(R.string.forms_not_answered)
    val day = answeredAt?.let { schoolDate(it, zone) } ?: return stringResource(R.string.forms_answered)
    return stringResource(R.string.forms_answered_on, formatCalendarDate(day, monthNames()))
}

/** One form's page. Back returns to the list and drops anything typed. */
@Composable
private fun FormPage(padding: PaddingValues, model: ShellModel, state: FormsState) {
    val close = { model.forms.close() }
    BackHandler(onBack = close)
    val shell = model.state.collectAsState().value
    val canWrite = shell.engine.canWrite(Module.FORMS)
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { QuietButton(stringResource(R.string.cd_back), close) }
        when (val d = state.detail) {
            Load.Loading -> item { Skeleton(3) }
            is Load.Failed -> item { Notice(familyProblem(d.error), NoticeTone.ERROR) }
            is Load.Ready -> {
                formHeader(d.value, shell.schoolTimeZone)
                val slip = d.value.slip
                if (slip == null) {
                    questions(d.value)
                } else {
                    slipPart(d.value, slip, state, SlipActions(model.forms, SlipFlow.signable(d.value, canWrite), canWrite))
                }
            }
        }
    }
}

private fun LazyListScope.formHeader(f: FormDetail, zone: String?) {
    item { Text(isolate(f.title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() }) }
    item {
        FamilyCard {
            FamilyMuted(stringResource(if (f.permissionSlip) R.string.forms_kind_slip else R.string.forms_kind_form))
            f.className?.let { Text(isolate(it), style = MaterialTheme.typography.bodyMedium) }
            dueLine(f.dueAt, zone)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            FamilyMuted(answeredLine(f.answered, f.answeredAt, zone))
        }
    }
    // The description is the school's text: plain text, never markup.
    f.description?.takeIf { it.isNotBlank() }?.let { item { Text(isolate(it), style = MaterialTheme.typography.bodyLarge) } }
}

/** A form that is not a slip: its questions, read only. The contract has no route to answer it. */
private fun LazyListScope.questions(f: FormDetail) {
    item { Notice(stringResource(if (f.canRespond) R.string.forms_answer_on_web else R.string.forms_closed), NoticeTone.INFO) }
    if (f.fields.isNotEmpty()) item { SectionTitle(stringResource(R.string.forms_questions)) }
    items(f.fields, key = { it.id }) { q ->
        FamilyCard {
            Text(isolate(q.label), style = MaterialTheme.typography.titleSmall)
            q.helpText?.takeIf { it.isNotBlank() }?.let { FamilyMuted(isolate(it)) }
            if (q.required) FamilyMuted(stringResource(R.string.forms_required))
        }
    }
}

/** What the slip part needs besides the slip: the model to act on, and whether this person can sign it here. */
private class SlipActions(val model: FormsModel, val signable: Boolean, val canWrite: Boolean)

/**
 * The slip, in the order the person reads it: the full consent text, each child with their decision, the name field
 * and the consent tick, the step-up notice, then the sign button.
 */
private fun LazyListScope.slipPart(f: FormDetail, slip: SlipView, state: FormsState, a: SlipActions) {
    item { SectionTitle(stringResource(R.string.forms_consent_title)) }
    // The consent text is shown in full, exactly as returned, before anything can be signed.
    item { FamilyCard { Text(isolate(slip.consentText), style = MaterialTheme.typography.bodyLarge) } }
    item { SectionTitle(stringResource(R.string.forms_children)) }
    val choosable = if (a.signable) SlipFlow.choosable(slip) else emptySet()
    val busy = state.sign == SlipFlow.State.Sending
    items(slip.children, key = { it.id }) { c -> ChildDecision(c, slip.withdrawOnly, state.decisions[c.id], c.id in choosable && !busy, a.model) }
    if (!a.signable) slipQuestionsReadOnly(f)
    when {
        f.needsWeb -> item { Notice(stringResource(R.string.forms_slip_on_web), NoticeTone.INFO) }
        !a.canWrite -> item { FamilyMuted(stringResource(R.string.forms_slip_read_only)) }
        !a.signable -> item { FamilyMuted(stringResource(R.string.forms_slip_closed)) }
        else -> {
            // A withdrawal asks no questions and sends no answers (D-120(3)).
            if (!slip.withdrawOnly) slipQuestions(f, state, a.model)
            signPart(f, state, a.model, slip.withdrawOnly)
        }
    }
    (state.sign as? SlipFlow.State.Signed)?.let { s ->
        item { Notice(stringResource(R.string.forms_signed, s.result.granted.toString(), s.result.declined.toString()), NoticeTone.SUCCESS) }
    }
}

/** The slip's questions, read only, when it cannot be signed here. */
private fun LazyListScope.slipQuestionsReadOnly(f: FormDetail) {
    if (f.fields.isEmpty()) return
    item { SectionTitle(stringResource(R.string.forms_questions)) }
    items(f.fields, key = { "q-" + it.id }) { q -> QuestionCard(q, onWeb = false) }
}

/**
 * The slip's questions in the form's order (D-120): a field for each question the app answers, empty at first, and the
 * others (optional, or the slip would be signed on the website) read only with a pointer to the website.
 */
private fun LazyListScope.slipQuestions(f: FormDetail, state: FormsState, model: FormsModel) {
    if (f.fields.isEmpty()) return
    item { SectionTitle(stringResource(R.string.forms_questions)) }
    val busy = state.sign == SlipFlow.State.Sending
    // Once the name is typed, an empty required answer is marked, so TalkBack and the eye find what is missing.
    val missing = if (state.typedName.isBlank()) emptySet() else SlipFlow.unanswered(f, state.answers).toSet()
    items(f.fields, key = { "q-" + it.id }) { q ->
        if (q.answer == null) QuestionCard(q, onWeb = true)
        else AnswerField(q, state.answers[q.id].orEmpty(), enabled = !busy, missing = q.id in missing) { model.answer(q.id, it) }
    }
}

@Composable
private fun QuestionCard(q: FormField, onWeb: Boolean) = FamilyCard {
    Text(isolate(q.label), style = MaterialTheme.typography.titleSmall)
    q.helpText?.takeIf { it.isNotBlank() }?.let { FamilyMuted(isolate(it)) }
    FamilyMuted(stringResource(if (q.required) R.string.forms_required else R.string.forms_optional))
    if (onWeb) FamilyMuted(stringResource(R.string.forms_question_on_web))
}

/** One answer, typed by the person. Starts empty; the app never fills it in and never keeps it after the page. */
@Composable
private fun AnswerField(q: FormField, value: String, enabled: Boolean, missing: Boolean, onChange: (String) -> Unit) {
    val kind = q.answer ?: return
    val need = stringResource(if (q.required) R.string.forms_required else R.string.forms_optional)
    OutlinedTextField(
        value = value, onValueChange = onChange, enabled = enabled, isError = missing,
        // The person's own text takes its direction from its first letter; digits alone (a phone number) read left to right.
        textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.ContentOrLtr),
        singleLine = !kind.multiline, minLines = if (kind.multiline) LONG_ANSWER_LINES else 1,
        label = { Text(isolate(q.label)) },
        supportingText = { Text(q.helpText?.takeIf { it.isNotBlank() }?.let { isolate(it) + "\n" + need } ?: need) },
        keyboardOptions = KeyboardOptions(
            // No autocorrect, so the keyboard is not asked to learn health or contact details (D-120).
            capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = false, keyboardType = KeyboardType.Text,
            imeAction = if (kind.multiline) ImeAction.Default else ImeAction.Next,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

private fun LazyListScope.signPart(f: FormDetail, state: FormsState, model: FormsModel, withdrawOnly: Boolean) {
    if (withdrawOnly) item { Notice(stringResource(R.string.forms_withdraw_only), NoticeTone.INFO) }
    item { NameField(state, model) }
    item { ConsentTick(state.consent, enabled = state.sign != SlipFlow.State.Sending) { model.agree(it) } }
    item { FamilyMuted(stringResource(R.string.forms_step_up_notice)) }
    if (SlipFlow.unanswered(f, state.answers).isNotEmpty()) item { FamilyMuted(stringResource(R.string.forms_answers_missing)) }
    (state.sign as? SlipFlow.State.Refused)?.let { r -> item { Notice(slipProblem(r.problem, onPage = true), NoticeTone.ERROR) } }
    item {
        val ready = SlipFlow.signature(f, state.decisions, state.typedName, state.consent, state.answers) != null
        val sending = state.sign == SlipFlow.State.Sending
        PrimaryButton(stringResource(if (sending) R.string.events_sending else R.string.forms_sign), { model.sign() }, enabled = ready && !sending)
    }
}

/** The typed signature. Starts empty for every slip; the app never fills it in. */
@Composable
private fun NameField(state: FormsState, model: FormsModel) {
    OutlinedTextField(
        value = state.typedName, onValueChange = { model.typeName(it) }, singleLine = true,
        enabled = state.sign != SlipFlow.State.Sending,
        label = { Text(stringResource(R.string.forms_name_label)) },
        supportingText = { Text(stringResource(R.string.forms_name_help)) },
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false, keyboardType = KeyboardType.Text, imeAction = ImeAction.Done,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ConsentTick(checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(StarSpace.sm),
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Text(stringResource(R.string.forms_consent_tick), style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChildDecision(c: SlipChild, withdrawOnly: Boolean, chosen: SlipDecision?, canChoose: Boolean, model: FormsModel) = FamilyCard {
    Text(isolate(c.name), style = MaterialTheme.typography.titleMedium)
    FamilyMuted(
        when (c.mine?.decision) {
            SlipDecision.GRANTED -> stringResource(R.string.forms_state_granted)
            SlipDecision.DECLINED -> stringResource(R.string.forms_state_declined)
            null -> stringResource(R.string.forms_state_none)
        }
    )
    if (canChoose) {
        FlowRow(Modifier.chipGroup(), horizontalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
            val choices = if (withdrawOnly) listOf(SlipDecision.DECLINED) else SlipDecision.entries
            for (d in choices) {
                StarChip(decisionText(d, withdrawOnly), selected = chosen == d, onClick = { model.choose(c.id, d) })
            }
        }
    }
}

@Composable
private fun decisionText(d: SlipDecision, withdrawOnly: Boolean): String = stringResource(
    when {
        withdrawOnly -> R.string.forms_withdraw
        d == SlipDecision.GRANTED -> R.string.forms_give
        else -> R.string.forms_refuse
    }
)

@Composable
private fun slipProblem(p: SlipFlow.Problem, onPage: Boolean = false): String = when (p) {
    SlipFlow.Problem.WrongCode -> stringResource(R.string.account_code_wrong)
    SlipFlow.Problem.NoAuthenticator -> stringResource(R.string.account_two_step_off)
    SlipFlow.Problem.StepUpNotAccepted -> stringResource(R.string.step_up_not_accepted)
    SlipFlow.Problem.Changed -> stringResource(R.string.forms_changed)
    // A 422 on the slip (a missing or refused answer, name or consent) shows the app's own words, never the server's
    // (D-098); on the code prompt it keeps the general text.
    is SlipFlow.Problem.Error -> if (onPage && p.error is ApiError.Invalid) stringResource(R.string.forms_slip_refused) else familyProblem(p.error)
}

/** The step-up prompt before a slip is signed. The code is kept on this page only and never saved. */
@Composable
private fun SlipStepUp(padding: PaddingValues, model: ShellModel, s: SlipFlow.State.StepUp) {
    val cancel = { model.forms.cancelStepUp() }
    BackHandler(onBack = cancel)
    var code by remember { mutableStateOf("") }
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(StarSpace.lg),
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        item { QuietButton(stringResource(R.string.cd_back), cancel) }
        item { Text(stringResource(R.string.step_up_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() }) }
        item { Text(stringResource(R.string.step_up_body), style = MaterialTheme.typography.bodyLarge) }
        item {
            // An authenticator code or a recovery code, so letters, digits and dashes are accepted.
            val keep = { c: Char -> c.isLetterOrDigit() || c == '-' }
            OutlinedTextField(
                value = code, onValueChange = { code = it.filter(keep).take(STEP_UP_CODE_MAX) }, singleLine = true,
                label = { Text(stringResource(R.string.step_up_code_label)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        s.problem?.let { p -> item { Notice(slipProblem(p), NoticeTone.ERROR) } }
        item {
            PrimaryButton(stringResource(R.string.step_up_confirm), { model.forms.confirmStepUp(code) }, enabled = !s.busy && code.length >= STEP_UP_CODE_MIN)
        }
    }
}

private const val STEP_UP_CODE_MAX = 32
private const val LONG_ANSWER_LINES = 3
private const val STEP_UP_CODE_MIN = 6
