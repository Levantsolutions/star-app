package com.starucation.app.ui.screens

import com.starucation.core.state.Load
import com.starucation.core.state.SigningModel
import com.starucation.core.state.SigningScreenState
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SecondaryButton
import com.starucation.app.ui.components.StatusBadge
import com.starucation.app.ui.components.cardPadding
import com.starucation.app.ui.components.starCard
import com.starucation.app.ui.isolate
import com.starucation.app.ui.theme.MinTouchTarget
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarLightColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.data.SignField
import com.starucation.core.data.SignFieldType
import com.starucation.core.data.SignValue
import com.starucation.core.data.SigningRules
import com.starucation.core.data.SigningSession
import com.starucation.core.data.StrokePoint

private const val PAD_STROKE_DP = 3

/**
 * The person's own part of an envelope on their turn: each field to fill in, the school's date, the fields already
 * answered, the consent tick and Sign. Sign stays off until every page has been shown and every required field holds a
 * valid value (SigningRules.canSign), and the tick is on.
 */
internal fun LazyListScope.fillSection(state: SigningScreenState, session: SigningSession, signing: SigningModel) {
    val enabled = !state.sending
    item(key = "fill-head") {
        Text(stringResource(R.string.signing_your_part), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
    }
    items(SigningRules.toFill(session), key = { "field-${it.id}" }) { f -> FieldEditor(f, state.values[f.id], enabled, signing) }
    if (session.fields.any { !it.answered && it.type == SignFieldType.DATE }) {
        item(key = "date") { SigningMuted(stringResource(R.string.signing_date_value, signingDay(session.today, null) ?: session.today)) }
    }
    items(session.fields.filter { it.answered }, key = { "answered-${it.id}" }) { f -> AnsweredField(f) }
    item(key = "consent") { SignConsent(state.consent, enabled, signing::agree) }
    item(key = "sign") {
        val can = signing.canSign(state)
        Column(verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
            PrimaryButton(stringResource(R.string.sign_button), signing::sign, modifier = Modifier.fillMaxWidth(), enabled = can)
            if (!can && !state.sending) SigningMuted(stringResource(R.string.signing_how))
        }
    }
}

@Composable
private fun fieldName(f: SignField): String = f.label?.takeIf { it.isNotBlank() }?.let { isolate(it) } ?: stringResource(
    when (f.type) {
        SignFieldType.SIGNATURE -> R.string.signing_field_signature
        SignFieldType.INITIALS -> R.string.signing_field_initials
        SignFieldType.DATE -> R.string.signing_field_date
        SignFieldType.TEXT -> R.string.signing_field_text
        SignFieldType.CHECKBOX -> R.string.signing_field_checkbox
        SignFieldType.OTHER -> R.string.signing_field_other
    },
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FieldHead(f: SignField) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(StarSpace.sm), verticalArrangement = Arrangement.spacedBy(StarSpace.xs)) {
        Text(stringResource(R.string.signing_field_on_page, fieldName(f), f.page), style = MaterialTheme.typography.titleSmall)
        if (f.required) StatusBadge(stringResource(R.string.signing_required), NoticeTone.INFO)
    }
}

@Composable
private fun FieldEditor(f: SignField, value: SignValue?, enabled: Boolean, signing: SigningModel) {
    Column(Modifier.fillMaxWidth().starCard().padding(cardPadding()), verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
        FieldHead(f)
        when (f.type) {
            SignFieldType.SIGNATURE, SignFieldType.INITIALS -> SignatureEditor(f, value, enabled, signing)
            SignFieldType.TEXT -> LabelledField(
                stringResource(R.string.signing_text_label), (value as? SignValue.Text)?.text.orEmpty(),
                { if (enabled) signing.setValue(f.id, SignValue.Text(it)) }, "", isError = false,
                KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), singleLine = false,
            )
            SignFieldType.CHECKBOX -> TickRow(fieldName(f), value == SignValue.Checked, enabled) { signing.setValue(f.id, if (it) SignValue.Checked else null) }
            SignFieldType.DATE -> Unit
            SignFieldType.OTHER -> Notice(stringResource(R.string.signing_other_field), NoticeTone.INFO)
        }
    }
}

/** A signature or initials: typed, or drawn on the pad. A drawn one is never shown back here, only said to be there. */
@Composable
private fun SignatureEditor(f: SignField, value: SignValue?, enabled: Boolean, signing: SigningModel) {
    if (value is SignValue.Drawn) {
        SigningMuted(stringResource(R.string.signing_drawn))
        Row(horizontalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
            QuietButton(stringResource(R.string.signing_draw_again), { if (enabled) signing.startDrawing(f.id) })
            QuietButton(stringResource(R.string.signing_remove), { if (enabled) signing.setValue(f.id, null) })
        }
        return
    }
    val initials = f.type == SignFieldType.INITIALS
    LabelledField(
        stringResource(if (initials) R.string.signing_type_initials else R.string.signing_type_name),
        (value as? SignValue.Typed)?.text.orEmpty(),
        { if (enabled) signing.setValue(f.id, SignValue.Typed(it)) },
        "", isError = false,
        KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false, imeAction = ImeAction.Done),
    )
    QuietButton(stringResource(R.string.signing_draw), { if (enabled) signing.startDrawing(f.id) })
}

@Composable
private fun AnsweredField(f: SignField) {
    Column(Modifier.fillMaxWidth().starCard().padding(cardPadding()), verticalArrangement = Arrangement.spacedBy(StarSpace.xs)) {
        FieldHead(f)
        val shown = f.shown?.takeIf { it.isNotBlank() }
        SigningMuted(if (shown != null) stringResource(R.string.signing_answered, isolate(shown)) else stringResource(R.string.signing_answered_plain))
    }
}

@Composable
private fun TickRow(text: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(StarSpace.sm),
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SignConsent(checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) =
    TickRow(stringResource(R.string.signing_consent), checked, enabled, onChange)

/**
 * The pad for a drawn signature or initials, full page. Strokes are points in the pad's own pixels with the time in
 * milliseconds from the first touch, at most SigningRules.MAX_POINTS. They stay in memory: "Use this" hands them to
 * the model, and Cancel or Back drops them.
 */
@Composable
internal fun SigningPad(padding: PaddingValues, signing: SigningModel, state: SigningScreenState) {
    val fieldId = state.drawing ?: return
    val session = (state.session as? Load.Ready)?.value
    val field = session?.let { s -> SigningRules.toFill(s).firstOrNull { it.id == fieldId } }
    BackHandler { signing.stopDrawing() }
    val strokes = remember(fieldId) { mutableStateListOf<List<StrokePoint>>() }
    var current by remember(fieldId) { mutableStateOf<List<StrokePoint>>(emptyList()) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var start by remember(fieldId) { mutableStateOf(-1L) }
    val full = strokes.sumOf { it.size } + current.size >= SigningRules.MAX_POINTS
    val title = stringResource(if (field?.type == SignFieldType.INITIALS) R.string.signing_pad_initials else R.string.signing_pad_title)
    fun add(at: Offset, time: Long) {
        if (strokes.sumOf { it.size } + current.size >= SigningRules.MAX_POINTS) return
        if (start < 0) start = time
        val x = at.x.coerceIn(0f, size.width.toFloat()).toDouble()
        val y = at.y.coerceIn(0f, size.height.toFloat()).toDouble()
        current = current + StrokePoint(x, y, (time - start).coerceAtLeast(0))
    }
    fun finish() {
        if (current.isNotEmpty()) strokes.add(current)
        current = emptyList()
    }
    Column(Modifier.padding(padding).fillMaxSize().padding(StarSpace.lg), verticalArrangement = Arrangement.spacedBy(StarSpace.md)) {
        SigningHeading(title)
        SigningMuted(stringResource(R.string.signing_pad_hint))
        val description = stringResource(R.string.signing_pad_area)
        Box(
            Modifier.fillMaxWidth().weight(1f).border(1.dp, StarColors.line).background(StarLightColors.surface)
                .semantics { contentDescription = description }
                .onSizeChanged { size = it }
                .pointerInput(fieldId) {
                    detectDragGestures(
                        // Touch times are on the uptime clock, so the first point uses it too.
                        onDragStart = { add(it, SystemClock.uptimeMillis()) },
                        onDrag = { change, _ -> add(change.position, change.uptimeMillis) },
                        onDragEnd = { finish() },
                        onDragCancel = { finish() },
                    )
                }
                .drawBehind {
                    val ink = Stroke(width = PAD_STROKE_DP.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    (strokes + listOf(current)).filter { it.size >= 2 }.forEach { line ->
                        val path = Path()
                        path.moveTo(line[0].x.toFloat(), line[0].y.toFloat())
                        line.drop(1).forEach { path.lineTo(it.x.toFloat(), it.y.toFloat()) }
                        drawPath(path, StarLightColors.ink, style = ink)
                    }
                },
        )
        if (full) Notice(stringResource(R.string.signing_pad_full), NoticeTone.WARNING)
        Row(horizontalArrangement = Arrangement.spacedBy(StarSpace.sm), verticalAlignment = Alignment.CenterVertically) {
            SecondaryButton(stringResource(R.string.signing_pad_clear), { strokes.clear(); current = emptyList(); start = -1L })
            QuietButton(stringResource(R.string.cancel), signing::stopDrawing)
        }
        PrimaryButton(
            stringResource(R.string.signing_pad_use),
            {
                val kept = strokes.filter { it.size >= 2 }
                signing.setValue(fieldId, SignValue.Drawn(size.width.toDouble(), size.height.toDouble(), kept))
                signing.stopDrawing()
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = strokes.any { it.size >= 2 } && size.width > 0 && size.height > 0,
        )
    }
}
