package com.starucation.app.ui.screens

import com.starucation.core.state.FormsState
import com.starucation.core.state.FormsModel
import com.starucation.app.ui.components.PrivateTextInput
import com.starucation.app.ui.ownDirection
import com.starucation.app.ui.standalone
import com.starucation.app.ui.theme.StarColors
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.RadioButton
import androidx.compose.material3.rememberDatePickerState
import com.starucation.app.ui.components.StarDatePicker
import com.starucation.app.ui.components.StarDatePickerDialog
import com.starucation.core.data.AnswerKind
import com.starucation.core.forms.AnswerInput
import com.starucation.core.forms.AnswerProblem
import com.starucation.core.model.CalendarDate
import java.util.Locale
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import com.starucation.app.R
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SectionTitle
import com.starucation.app.ui.isolate
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.theme.MinTouchTarget
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.data.FormDetail
import com.starucation.core.data.FormField
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.forms.SlipAnswers
import com.starucation.core.forms.SlipFlow

/**
 * The slip's questions in the form's order (D-120): one answer for each question the app answers, starting from the
 * guardian's earlier answer, and the others (`FILE`, `SIGNATURE`, or a type the app does not know: optional, or the
 * slip would be signed on the website) read only with a pointer to the website.
 */
internal fun LazyListScope.slipQuestions(f: FormDetail, state: FormsState, model: FormsModel) {
    if (f.fields.isEmpty()) return
    item { SectionTitle(stringResource(R.string.forms_questions)) }
    val busy = state.sign == SlipFlow.State.Sending
    // A missing answer is marked once the name is typed (the person is ready to sign); a wrong one at once.
    val problems = SlipAnswers.check(f, state.answers).filter { (_, p) -> p != AnswerProblem.MISSING || state.typedName.isNotBlank() }
    items(f.fields, key = { "q-" + it.id }) { q ->
        if (q.answer == null) QuestionCard(q, onWeb = true)
        else AnswerQuestion(Asked(q, state.answers[q.id], problems[q.id]), enabled = !busy, model)
    }
}

/** One question as the page asks it: the field, what the person has given, and what is wrong with it, if anything. */
private class Asked(val q: FormField, val input: AnswerInput?, val problem: AnswerProblem?)

@Composable
internal fun QuestionCard(q: FormField, onWeb: Boolean) = FamilyCard {
    Text(standalone(q.label), style = MaterialTheme.typography.titleSmall.ownDirection())
    q.helpText?.takeIf { it.isNotBlank() }?.let { FamilyMuted(standalone(it), ownDirection = true) }
    FamilyMuted(stringResource(if (q.required) R.string.forms_required else R.string.forms_optional))
    if (onWeb) FamilyMuted(stringResource(R.string.forms_question_on_web))
}

@Composable
private fun AnswerQuestion(a: Asked, enabled: Boolean, model: FormsModel) {
    when (a.q.answer) {
        AnswerKind.SHORT, AnswerKind.LONG, AnswerKind.NUMBER -> AnswerText(a, enabled) { model.answer(a.q.id, it) }
        AnswerKind.DATE -> AnswerDay(a, enabled) { model.answer(a.q.id, it) }
        AnswerKind.ONE -> AnswerOptions(a, enabled, many = false) { option -> model.answer(a.q.id, if (picked(a.input, option)) "" else option) }
        AnswerKind.MANY -> AnswerOptions(a, enabled, many = true) { model.toggle(a.q.id, it) }
        null -> Unit
    }
}

/** The help text, whether the question is required, and the problem: the line under every answer. */
@Composable
private fun underLine(a: Asked): String {
    val need = stringResource(if (a.q.required) R.string.forms_required else R.string.forms_optional)
    val parts = listOfNotNull(a.q.helpText?.takeIf { it.isNotBlank() }?.let { isolate(it) }, need, a.problem?.let { answerProblemText(it) })
    return parts.joinToString("\n")
}

/** Typed text or a number. The person's own text, never kept after the page. */
@Composable
private fun AnswerText(a: Asked, enabled: Boolean, onChange: (String) -> Unit) {
    val kind = a.q.answer ?: return
    val long = kind == AnswerKind.LONG
    val text = (a.input as? AnswerInput.Typed)?.text.orEmpty()
    // Health or contact details: never to the clipboard, and the keyboard is asked not to learn them (MASVS-GAP-3).
    PrivateTextInput(text, onChange) { guarded, privateField ->
        OutlinedTextField(
            value = text, onValueChange = guarded, enabled = enabled, isError = a.problem != null,
            // The person's own text takes its direction from its first letter; digits alone (a phone number) read left to right.
            textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.ContentOrLtr),
            singleLine = !long, minLines = if (long) LONG_ANSWER_LINES else 1,
            label = { Text(isolate(a.q.label)) },
            supportingText = { Text(underLine(a)) },
            keyboardOptions = KeyboardOptions(
                // No autocorrect, so the keyboard is not asked to learn health or contact details (D-120).
                capitalization = if (kind == AnswerKind.NUMBER) KeyboardCapitalization.None else KeyboardCapitalization.Sentences,
                autoCorrectEnabled = false,
                keyboardType = if (kind == AnswerKind.NUMBER) KeyboardType.Decimal else KeyboardType.Text,
                imeAction = if (long) ImeAction.Default else ImeAction.Next,
            ),
            modifier = privateField then Modifier.fillMaxWidth(),
        )
    }
}

/** A day, chosen in the app's date picker and sent as `yyyy-MM-dd`. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AnswerDay(a: Asked, enabled: Boolean, onDay: (String) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    val chosen = (a.input as? AnswerInput.Typed)?.text?.let(::dayOf)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(StarSpace.xs)) {
        QuestionTitle(a)
        Text(
            chosen?.let { formatCalendarDate(it, monthNames()) } ?: stringResource(R.string.forms_no_day),
            style = MaterialTheme.typography.bodyLarge,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
            // While the slip is being sent the buttons are not offered at all (the kit's button has no disabled state).
            // Each button names its question, so two date questions never sound alike to TalkBack.
            val choose = stringResource(R.string.forms_choose_day)
            val clear = stringResource(R.string.forms_clear_answer)
            val chooseFor = stringResource(R.string.forms_choose_day_for, isolate(a.q.label))
            val clearFor = stringResource(R.string.forms_clear_answer_for, isolate(a.q.label))
            if (enabled) QuietButton(choose, { picking = true }, Modifier.semantics { contentDescription = chooseFor })
            if (enabled && chosen != null && !a.q.required) {
                QuietButton(clear, { onDay("") }, Modifier.semantics { contentDescription = clearFor })
            }
        }
    }
    if (!picking) return
    val picker = rememberDatePickerState(initialSelectedDateMillis = chosen?.utcMillis())
    StarDatePickerDialog(
        onDismissRequest = { picking = false },
        confirmButton = {
            QuietButton(stringResource(R.string.notices_pick_day), {
                picker.selectedDateMillis?.let { onDay(calendarDateOf(it).let { d -> "%04d-%02d-%02d".format(Locale.ROOT, d.year, d.month, d.day) }) }
                picking = false
            })
        },
        dismissButton = { QuietButton(stringResource(R.string.cancel), { picking = false }) },
    ) {
        StarDatePicker(picker)
    }
}

/** `CHOICE` and `DROPDOWN` as radio rows, `CHECKBOX` as tick rows: each option its own TalkBack stop and touch target. */
@Composable
private fun AnswerOptions(a: Asked, enabled: Boolean, many: Boolean, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(StarSpace.xs)) {
        QuestionTitle(a)
        for (option in a.q.options) {
            val on = picked(a.input, option)
            // Ticks are toggleable (TalkBack says "checked"), radios selectable (it says "selected").
            val pick = if (many) {
                Modifier.toggleable(value = on, enabled = enabled, role = Role.Checkbox, onValueChange = { onPick(option) })
            } else {
                Modifier.selectable(selected = on, enabled = enabled, role = Role.RadioButton, onClick = { onPick(option) })
            }
            Row(
                Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).then(pick),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(StarSpace.sm),
            ) {
                if (many) Checkbox(checked = on, onCheckedChange = null, enabled = enabled)
                else RadioButton(selected = on, onClick = null, enabled = enabled)
                Text(standalone(option), style = MaterialTheme.typography.bodyLarge.ownDirection())
            }
        }
    }
}

/** The question's label, then its help, need and problem; a problem is also announced to TalkBack as an error. */
@Composable
private fun QuestionTitle(a: Asked) {
    Text(standalone(a.q.label), style = MaterialTheme.typography.titleSmall.ownDirection())
    val problem = a.problem?.let { answerProblemText(it) }
    Text(
        underLine(a), style = MaterialTheme.typography.bodySmall, color = if (problem != null) StarColors.error else StarColors.textMuted,
        modifier = if (problem != null) Modifier.semantics { error(problem) } else Modifier,
    )
}

private fun picked(input: AnswerInput?, option: String): Boolean = when (input) {
    is AnswerInput.Typed -> input.text == option
    is AnswerInput.Picked -> option in input.options
    null -> false
}

/** A `yyyy-MM-dd` day, or null when it is not one. */
private fun dayOf(text: String): CalendarDate? =
    if (!SlipAnswers.isDay(text)) null else text.split('-').map { it.toInt() }.let { (y, m, d) -> CalendarDate(y, m, d) }

@Composable
private fun answerProblemText(p: AnswerProblem): String = stringResource(
    when (p) {
        AnswerProblem.MISSING -> R.string.forms_answer_missing
        AnswerProblem.TOO_LONG -> R.string.forms_answer_too_long
        AnswerProblem.NOT_A_NUMBER -> R.string.forms_answer_number
        AnswerProblem.NOT_A_DATE -> R.string.forms_answer_day
        AnswerProblem.NOT_AN_OPTION -> R.string.forms_answer_option
    },
)

private const val LONG_ANSWER_LINES = 3
