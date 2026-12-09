package com.starucation.app.ui.components

import androidx.compose.ui.unit.Constraints
import com.starucation.app.ui.theme.StarLightColors
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.starucation.app.ui.theme.LocalReduceMotion
import com.starucation.app.ui.theme.LocalStarPalette
import com.starucation.app.ui.theme.MinTouchTarget
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarRadius
import com.starucation.app.ui.theme.StarSpace
import com.starucation.app.ui.theme.StarTags
import com.starucation.app.ui.theme.TagColors
import com.starucation.core.capability.Module

/*
 * The STARUCATION kit beyond the basic controls: tiles, chips, segmented choices, avatars, the "Needs you today"
 * card, status badges, empty states and the confirmation tick. Flat brand colours only, no gradients; every text
 * colour on a coloured fill is the dark member of its brand pair, so it passes WCAG AA.
 */

/** A tile's flat accent: [strong] for icons and text (dark enough for AA on [soft]), [soft] for the tile itself. */
data class TileAccent(val strong: Color, val soft: Color) {
    constructor(tag: TagColors) : this(tag.text, tag.soft)
}

object TileAccents {
    // Tiles keep their bright light-theme pairs in both themes (the pastel tile, the deep icon disc with a white
    // icon), so each feature's colour stays the same in dark. Getters, because StarTags follows light or dark.
    private fun bright(tag: TagColors) = if (StarColors.dark) TileAccent(tag.soft, tag.text) else TileAccent(tag)
    val blue: TileAccent get() = bright(StarTags.blue)
    val violet: TileAccent get() = bright(StarTags.violet)
    val teal: TileAccent get() = bright(StarTags.teal)
    val rose: TileAccent get() = bright(StarTags.rose)
    val emerald: TileAccent get() = bright(StarTags.emerald)
    val cyan: TileAccent get() = bright(StarTags.cyan)
    val amber: TileAccent get() = bright(StarTags.amber)
    val fuchsia: TileAccent get() = bright(StarTags.fuchsia)
    val coral: TileAccent get() = TileAccent(StarLightColors.coral, StarLightColors.coralSurface)
    val sun: TileAccent get() = TileAccent(StarLightColors.warning, StarLightColors.sunSurface)

    /** Each feature keeps its own colour everywhere: its tile, its icon in lists. */
    fun of(m: Module): TileAccent = when (m) {
        Module.HOMEWORK -> blue
        Module.TIMETABLE -> violet
        Module.MESSAGES, Module.CHAT -> teal
        Module.SIGNATURES, Module.SEND_FOR_SIGNATURE, Module.FORMS -> rose
        Module.FEES, Module.EXPENSES -> emerald
        Module.ATTENDANCE, Module.CLASSES -> cyan
        Module.CALENDAR -> amber
        Module.ANNOUNCEMENTS, Module.NOTIFICATIONS -> fuchsia
        Module.GRADES, Module.REPORTS -> coral
        Module.DOCUMENTS, Module.POLICIES -> sun
        else -> blue
    }

    /** A child's own colour, by their place in the family list. */
    fun child(index: Int): TileAccent = StarTags.all[Math.floorMod(index, StarTags.all.size)].let { bright(it) }
}

/** Tiles are at least 56dp in both directions, bigger than the 48dp minimum. */
val TileMinTouch = 56.dp

/**
 * A home tile: big icon, short label, a count where something is waiting. [calm] tiles (staff screens) are white
 * with a coloured icon; family tiles are filled with the feature's soft colour.
 */
@Composable
fun StarTile(
    label: String, icon: ImageVector, accent: TileAccent, onClick: () -> Unit, modifier: Modifier = Modifier,
    count: Int = 0, countDescription: String? = null, calm: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(if (calm) StarRadius.xxl else StarRadius.xxxl)
    val spoken = if (countDescription != null && count > 0) "$label, $countDescription" else label
    Box(
        modifier.heightIn(min = if (calm) 100.dp else 112.dp).widthIn(min = TileMinTouch)
            .pressFeedback(interaction)
            .then(if (calm) Modifier.starCard(shape) else Modifier.background(accent.soft, shape))
            .clip(shape)
            .clickable(interaction, ripple(color = accent.strong), role = Role.Button, onClick = onClick)
            .clearAndSetSemantics { contentDescription = spoken; role = Role.Button }
            .padding(StarSpace.lg),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(StarSpace.md)) {
            val disc = if (calm) 40.dp else 44.dp
            Box(
                Modifier.size(disc).background(if (calm) accent.soft else accent.strong, RoundedCornerShape(StarRadius.xl)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon, contentDescription = null, tint = if (calm) accent.strong else StarColors.onDark,
                    modifier = Modifier.size(24.dp),
                )
            }
            WordSafeText(label, MaterialTheme.typography.titleLarge, if (calm) StarColors.ink else accent.strong, maxLines = 3)
        }
        if (count > 0) {
            CountBadge(count, accent, filled = !calm, modifier = Modifier.align(Alignment.TopEnd))
        }
    }
}

/**
 * Text that never breaks inside a word and is never cut short: when a single word is wider than the space, or the
 * whole text needs more than [maxLines] lines (a long label, or 200% text), the size steps down until it fits,
 * to at most [minScale] of the style's size (60% unless a caller, such as the school name, asks to go further).
 */
@Composable
fun WordSafeText(
    text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE,
    minScale: Float = MIN_TEXT_SCALE,
) {
    BoxWithConstraints(modifier) {
        val measurer = rememberTextMeasurer()
        val width = constraints.maxWidth
        val fitted = remember(text, style, width, measurer) {
            val words = text.split(' ').filter { it.isNotEmpty() }
            fun fits(s: TextStyle) = words.all { measurer.measure(it, s, maxLines = 1, softWrap = false).size.width <= width } &&
                (maxLines == Int.MAX_VALUE || !measurer.measure(text, s, maxLines = maxLines, constraints = Constraints(maxWidth = width)).hasVisualOverflow)
            var scale = 1f
            while (scale > minScale && !fits(style.scaled(scale))) scale -= TEXT_SCALE_STEP
            style.scaled(scale.coerceAtLeast(minScale))
        }
        Text(text, style = fitted, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

private const val MIN_TEXT_SCALE = 0.6f
private val SEGMENT_STACK_BELOW = 80.dp
private const val TEXT_SCALE_STEP = 0.05f

private fun TextStyle.scaled(f: Float): TextStyle =
    if (f >= 1f) this else copy(fontSize = fontSize * f, lineHeight = if (lineHeight.isSp) lineHeight * f else lineHeight)

/** A waiting count (never a score or reward). 99+ above 99. */
@Composable
fun CountBadge(count: Int, accent: TileAccent, filled: Boolean = true, modifier: Modifier = Modifier) {
    Box(
        modifier.heightIn(min = 26.dp).widthIn(min = 26.dp)
            .background(if (filled) accent.strong else accent.soft, RoundedCornerShape(StarRadius.pill))
            .padding(horizontal = StarSpace.sm),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (count > 99) "99+" else count.toString(), style = MaterialTheme.typography.labelSmall,
            color = if (filled) StarColors.onDark else accent.strong,
        )
    }
}

/** A selectable chip: selected states are chips, with a tick so colour is not the only signal. */
@Composable
fun StarChip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, leading: (@Composable () -> Unit)? = null) {
    val accent = LocalStarPalette.current.accent
    val shape = RoundedCornerShape(StarRadius.pill)
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier.heightIn(min = MinTouchTarget).pressFeedback(interaction)
            .background(if (selected) accent.brandSoft else StarColors.surface, shape)
            .border(if (selected) BorderStroke(2.dp, accent.brand) else BorderStroke(1.dp, StarColors.divider), shape)
            .clip(shape)
            .selectable(selected, interaction, ripple(), role = Role.RadioButton, onClick = onClick)
            .padding(start = if (leading != null) 6.dp else StarSpace.lg, end = StarSpace.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(StarSpace.sm),
    ) {
        leading?.invoke()
        if (selected && leading == null) Icon(StarIcons.check, contentDescription = null, tint = accent.brand, modifier = Modifier.size(18.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = if (selected) accent.brand else StarColors.ink, maxLines = 1)
    }
}

/** A person's initial on their own colour. Decorative: the name is always written next to it. */
@Composable
fun InitialAvatar(name: String, accent: TileAccent, size: Dp = 36.dp) {
    val initial = name.trim().firstOrNull { it.isLetter() }?.uppercase() ?: "?"
    Box(Modifier.size(size).background(accent.strong, CircleShape).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        Text(initial, style = MaterialTheme.typography.labelMedium, color = StarColors.onDark)
    }
}

/** One child in the child switcher: their avatar and name in their colour; the chosen one is outlined and ticked. */
@Composable
fun PersonChip(name: String, accent: TileAccent, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(StarRadius.pill)
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier.heightIn(min = 52.dp).pressFeedback(interaction)
            .background(if (selected) accent.soft else StarColors.surface, shape)
            .border(if (selected) BorderStroke(2.dp, accent.strong) else BorderStroke(1.dp, StarColors.line), shape)
            .clip(shape)
            .selectable(selected, interaction, ripple(color = accent.strong), role = Role.RadioButton, onClick = onClick)
            .padding(start = 6.dp, end = StarSpace.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(StarSpace.sm),
    ) {
        InitialAvatar(name, accent, 40.dp)
        Text(name, style = MaterialTheme.typography.labelMedium, color = if (selected) accent.strong else StarColors.ink, maxLines = 1)
        if (selected) Icon(StarIcons.check, contentDescription = null, tint = accent.strong, modifier = Modifier.size(18.dp))
    }
}

/** Tone of a segment when chosen. */
enum class SegmentTone { ACCENT, GOOD, BAD, CAUTION }

/** [description] is what TalkBack says for the segment, when the label alone is not enough ("Adam: Present"). */
data class Segment(val label: String, val icon: ImageVector? = null, val tone: SegmentTone = SegmentTone.ACCENT, val description: String? = null)

/** Large segmented choice (attendance marks and the like): 56dp tall, the chosen segment filled. */
@Composable
fun SegmentedChoice(segments: List<Segment>, selected: Int?, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val accent = LocalStarPalette.current.accent
    Row(modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
        segments.forEachIndexed { i, seg ->
            val on = i == selected
            // Deep fills with white text and tick in both themes (never a dark tick on a light fill).
            val fill = when (seg.tone) {
                SegmentTone.ACCENT -> LocalStarPalette.current.fill
                SegmentTone.GOOD -> StarLightColors.emerald
                SegmentTone.BAD -> StarLightColors.error
                SegmentTone.CAUTION -> StarLightColors.warning
            }
            val shape = RoundedCornerShape(StarRadius.xl)
            val interaction = remember { MutableInteractionSource() }
            // In dark a light edge sets the deep chosen fill apart from the dark card around it.
            val chosenEdge = if (StarColors.dark) StarColors.onDark.copy(alpha = 0.7f) else fill
            Box(
                Modifier.weight(1f).heightIn(min = TileMinTouch).pressFeedback(interaction)
                    .background(if (on) fill else StarColors.surface, shape)
                    .border(if (on) BorderStroke(2.dp, chosenEdge) else BorderStroke(1.dp, StarColors.divider), shape)
                    .clip(shape)
                    .selectable(on, interaction, ripple(), role = Role.RadioButton, onClick = { onSelect(i) })
                    .then(if (seg.description != null) Modifier.semantics { contentDescription = seg.description } else Modifier)
                    .padding(horizontal = StarSpace.sm, vertical = StarSpace.sm),
                contentAlignment = Alignment.Center,
            ) {
                val ink = if (on) StarColors.onDark else StarColors.ink
                val shown = if (on) StarIcons.check else seg.icon
                BoxWithConstraints(contentAlignment = Alignment.Center) {
                    // A narrow segment (four in a row at Extra large, long French or German words) puts the tick above
                    // the label, so the label keeps the whole width and is never cut ("Très grande", "Sehr groß").
                    val stacked = shown != null && maxWidth < SEGMENT_STACK_BELOW
                    val icon: @Composable () -> Unit = {
                        if (shown != null) Icon(shown, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
                    }
                    if (stacked) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            icon()
                            WordSafeText(seg.label, MaterialTheme.typography.labelMedium, ink, maxLines = 2)
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                            if (shown != null) {
                                icon()
                                Spacer(Modifier.size(6.dp))
                            }
                            WordSafeText(seg.label, MaterialTheme.typography.labelMedium, ink, maxLines = 2)
                        }
                    }
                }
            }
        }
    }
}

/** One line in "Needs you today": opens the screen where it is done. */
data class NeedItem(val icon: ImageVector, val text: String, val detail: String?, val onClick: () -> Unit)

/**
 * "Needs you today": what is waiting for this person, each line one tap from home, and the screen's single amber
 * action for the first of them.
 */
@Composable
fun NeedsYouCard(
    title: String, items: List<NeedItem>, actionLabel: String?, onAction: () -> Unit, modifier: Modifier = Modifier, footer: String? = null,
) {
    val shape = RoundedCornerShape(StarRadius.xxxl)
    Column(
        modifier.fillMaxWidth().background(StarColors.amberSurface, shape).border(1.dp, StarColors.sunBorder.copy(alpha = 0.55f), shape)
            .padding(horizontal = StarSpace.lg, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(StarSpace.xs),
    ) {
        Text(
            title, style = MaterialTheme.typography.titleMedium, color = StarColors.amberActive,
            modifier = Modifier.padding(horizontal = StarSpace.xs).semantics { heading() },
        )
        items.forEach { item ->
            val interaction = remember { MutableInteractionSource() }
            Row(
                Modifier.fillMaxWidth().heightIn(min = TileMinTouch).pressFeedback(interaction).clip(RoundedCornerShape(StarRadius.lg))
                    .clickable(interaction, ripple(color = StarColors.amberActive), onClick = item.onClick)
                    .padding(horizontal = StarSpace.xs, vertical = StarSpace.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(StarSpace.md),
            ) {
                Box(Modifier.size(40.dp).background(StarColors.surface, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(item.icon, contentDescription = null, tint = StarColors.amberActive, modifier = Modifier.size(22.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(item.text, style = MaterialTheme.typography.titleSmall)
                    if (item.detail != null) Text(item.detail, style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
                }
                Icon(StarIcons.forward, contentDescription = null, tint = StarColors.amberActive, modifier = Modifier.size(20.dp))
            }
        }
        if (footer != null) {
            Text(footer, style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted, modifier = Modifier.padding(horizontal = StarSpace.xs))
        }
        if (actionLabel != null) PrimaryButton(actionLabel, onAction, Modifier.padding(top = StarSpace.sm))
    }
}

/** A small status pill ("Signed", "Approved"): tone colour on its soft fill, with an icon so colour is not alone. */
@Composable
fun StatusBadge(text: String, tone: NoticeTone, modifier: Modifier = Modifier) {
    val look = noticeLook(tone)
    Row(
        modifier.background(look.bg, RoundedCornerShape(StarRadius.pill)).border(1.dp, look.edge.copy(alpha = 0.35f), RoundedCornerShape(StarRadius.pill))
            .padding(horizontal = StarSpace.md, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(look.icon, contentDescription = null, tint = look.fg, modifier = Modifier.size(16.dp))
        Text(text, style = MaterialTheme.typography.labelSmall.copy(fontSize = MaterialTheme.typography.labelMedium.fontSize), color = look.fg)
    }
}

/** An empty state: a small drawn picture, a plain title and an optional line of help. */
@Composable
fun EmptyState(title: String, body: String? = null, modifier: Modifier = Modifier, picture: @Composable () -> Unit = { NothingWaitingPicture() }) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = StarSpace.xl, vertical = StarSpace.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        picture()
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (body != null) Text(body, style = MaterialTheme.typography.bodyMedium, color = StarColors.textMuted, textAlign = TextAlign.Center)
    }
}

/** After signing or paying: a calm card with the tick that draws itself, and the words that say what happened. */
@Composable
fun Confirmation(text: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(StarRadius.xxl)
    Row(
        modifier.fillMaxWidth().background(StarColors.emeraldSurface, shape).border(1.dp, StarColors.emeraldBorder.copy(alpha = 0.35f), shape)
            .padding(horizontal = StarSpace.lg, vertical = StarSpace.md)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        DoneTick(40.dp)
        Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
    }
}

/** The gentle confirmation after signing or paying: a tick that draws itself once (instantly with reduced motion). */
@Composable
fun DoneTick(size: Dp = 72.dp, modifier: Modifier = Modifier) {
    val reduce = LocalReduceMotion.current
    val progress = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(reduce) { if (!reduce) progress.animateTo(1f, starTweenSpec(520)) }
    Canvas(modifier.size(size).clearAndSetSemantics { }) {
        val r = this.size.minDimension / 2f
        drawCircle(StarColors.emeraldSurface, r)
        drawCircle(StarColors.emerald, r - 2.dp.toPx(), style = Stroke(3.dp.toPx()))
        val tick = Path().apply {
            moveTo(r * 0.55f, r * 1.02f)
            lineTo(r * 0.88f, r * 1.34f)
            lineTo(r * 1.46f, r * 0.70f)
        }
        val measure = PathMeasure().apply { setPath(tick, false) }
        val part = Path()
        measure.getSegment(0f, measure.length * progress.value, part, true)
        drawPath(part, StarColors.emerald, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

private fun starTweenSpec(millis: Int) = tween<Float>(millis)
