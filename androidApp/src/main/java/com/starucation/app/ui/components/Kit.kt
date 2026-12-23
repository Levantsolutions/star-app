package com.starucation.app.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.layout.offset
import com.starucation.app.ui.theme.StarAccents
import com.starucation.app.ui.theme.AccentColors
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import com.starucation.app.R
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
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
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.text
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
import com.starucation.core.capability.Module

/*
 * The STARUCATION kit beyond the basic controls: tiles, chips, segmented choices, avatars, the "Needs you today"
 * card, status badges, empty states and the confirmation tick. Flat brand colours only, no gradients; every text
 * colour on a coloured fill is the dark member of its brand pair, so it passes WCAG AA.
 */

/**
 * A feature's colour, from the shared tile palette (StarAccents): [solid] fills a bright family tile in both themes,
 * with white icon and label; [strong] writes icons and text on [soft] (icon discs, staff tiles, lists).
 */
data class TileAccent(val solid: Color, val strong: Color, val soft: Color) {
    constructor(a: AccentColors) : this(a.solid, a.strong, a.soft)
}

object TileAccents {
    val blue: TileAccent get() = TileAccent(StarAccents.blue)
    val green: TileAccent get() = TileAccent(StarAccents.green)
    val teal: TileAccent get() = TileAccent(StarAccents.teal)
    val purple: TileAccent get() = TileAccent(StarAccents.purple)
    val pink: TileAccent get() = TileAccent(StarAccents.pink)
    val sky: TileAccent get() = TileAccent(StarAccents.sky)
    val red: TileAccent get() = TileAccent(StarAccents.red)
    val olive: TileAccent get() = TileAccent(StarAccents.olive)
    val slate: TileAccent get() = TileAccent(StarAccents.slate)

    /** The one warm tile (owner, Step C: warm colours only as small accents). */
    val orange: TileAccent get() = TileAccent(StarAccents.orange)

    /**
     * Each feature keeps its own colour everywhere: its tile, its icon in lists. Each colour is its own family (owner,
     * Step B2): related features share one (documents to sign, forms and policies; timetable and calendar; fees and
     * expenses; approvals and leave; attendance and classes), unrelated features never do. No tile is the main action
     * blue, so a tile never looks like the screen's button; blue stays for children's chips. The home's tile order
     * keeps related tiles apart, so two touching tiles never share a family.
     */
    fun of(m: Module): TileAccent = when (m) {
        Module.HOMEWORK -> purple
        Module.TIMETABLE, Module.CALENDAR, Module.EVENTS -> sky
        Module.MESSAGES, Module.CHAT -> teal
        Module.SIGNATURES, Module.SEND_FOR_SIGNATURE, Module.FORMS, Module.POLICIES, Module.DOCUMENTS -> pink
        Module.FEES, Module.EXPENSES -> green
        Module.ATTENDANCE, Module.CLASSES -> olive
        Module.ANNOUNCEMENTS, Module.NOTIFICATIONS -> orange
        Module.GRADES, Module.REPORTS -> red
        else -> slate
    }

    /** A child's own colour, by their place in the family list (never the warm one). */
    fun child(index: Int): TileAccent = childColours[Math.floorMod(index, childColours.size)]

    private val childColours: List<TileAccent> get() = listOf(blue, green, purple, teal, pink, sky, red, olive)
}

/** How much white the icon disc of a bright tile shows over the tile's colour. */
internal const val DISC_ON_SOLID = 0.22f

/** Tiles are at least 56dp in both directions, bigger than the 48dp minimum. */
val TileMinTouch = 56.dp

/**
 * A home tile: big icon, short label, a count where something is waiting. [calm] tiles (staff screens) are white
 * with a coloured icon; family tiles are filled with the feature's bright solid colour, white icon and label.
 */
@Composable
fun StarTile(
    label: String, icon: ImageVector, accent: TileAccent, onClick: () -> Unit, modifier: Modifier = Modifier,
    count: Int = 0, countDescription: String? = null, calm: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(if (calm) StarRadius.xxl else StarRadius.xxxl)
    val spoken = if (countDescription != null && count > 0) "$label, $countDescription" else label
    val labelStyle = MaterialTheme.typography.titleLarge
    // Every tile is exactly this tall, so a one-line label and a two-line one give the same tile, and a longer label
    // shrinks to fit two lines rather than grow the tile. Two lines are measured with the real fonts (Arabic letters
    // stand taller than the style's line height). Family tiles: padding, the icon row, a gap and two lines. Staff
    // tiles are shorter (owner, Step B2): the icon beside two lines of label, so more of them fit above the fold.
    val measurer = rememberTextMeasurer()
    // Labels are the app's own words, in the app's language: Arabic letters in Arabic, Latin letters otherwise.
    val sample = if (LocalLayoutDirection.current == LayoutDirection.Rtl) ARABIC_TWO_LINES else LATIN_TWO_LINES
    val twoLines = remember(labelStyle, measurer, sample) { measurer.measure(sample, labelStyle).size.height }
    BoxWithConstraints(modifier) {
        // Staff tiles put the icon beside the label while the label has room for its words; on a narrow tile (Extra
        // large, long words) they stack like family tiles, so no word is ever broken or cut.
        val beside = calm && maxWidth - StarSpace.md * 2 - STAFF_DISC - StarSpace.md >= STAFF_LABEL_MIN
        // Added up in whole pixels, part by part as the layout rounds them: a sum in dp can come out a pixel short on
        // phones whose density is not a whole number (420 dpi, or any display size but Default), and the label then
        // loses its second line ("Documents to s…").
        val height = with(LocalDensity.current) {
            val px = if (beside) StarSpace.sm.roundToPx() * 2 + maxOf(STAFF_DISC.roundToPx(), twoLines)
            else StarSpace.lg.roundToPx() * 2 + TILE_DISC.roundToPx() + StarSpace.md.roundToPx() + twoLines
            px.toDp()
        }
        Box(
            Modifier.fillMaxWidth().height(height)
                .pressFeedback(interaction)
                .then(if (calm) Modifier.starCard(shape) else Modifier.background(accent.solid, shape))
                .clip(shape)
                .clickable(interaction, ripple(color = if (calm) accent.strong else StarColors.onSolid), role = Role.Button, onClick = onClick)
                .clearAndSetSemantics { contentDescription = spoken; role = Role.Button }
                .padding(if (beside) PaddingValues(horizontal = StarSpace.md, vertical = StarSpace.sm) else PaddingValues(StarSpace.lg)),
        ) {
            if (beside) {
                // Staff: the icon at the start with the count on its corner, the label beside it; the same in every tile.
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(StarSpace.md)) {
                    Box(Modifier.size(STAFF_DISC)) {
                        Box(
                            Modifier.fillMaxSize().background(accent.soft, RoundedCornerShape(StarRadius.lg)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(icon, contentDescription = null, tint = accent.strong, modifier = Modifier.size(22.dp))
                        }
                        if (count > 0) CountBadge(count, Modifier.align(Alignment.TopEnd).offset(x = BADGE_NUDGE, y = -BADGE_NUDGE))
                    }
                    WordSafeText(label, labelStyle, StarColors.ink, Modifier.weight(1f), maxLines = 2)
                }
            } else {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(StarSpace.md)) {
                    // The icon at the start and the count at the end of one row, the same place in every tile.
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            // Family: a light ring of white on the tile's own colour; staff: the soft tint.
                            Modifier.size(TILE_DISC)
                                .background(if (calm) accent.soft else StarColors.onSolid.copy(alpha = DISC_ON_SOLID), RoundedCornerShape(StarRadius.xl)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(icon, contentDescription = null, tint = if (calm) accent.strong else StarColors.onSolid, modifier = Modifier.size(24.dp))
                        }
                        Spacer(Modifier.weight(1f))
                        if (count > 0) CountBadge(count, onTile = if (calm) null else accent)
                    }
                    WordSafeText(label, labelStyle, if (calm) StarColors.ink else StarColors.onSolid, maxLines = 2)
                }
            }
        }
    }
}

/** The narrowest a staff tile's label may be beside its icon; narrower tiles stack. */
private val STAFF_LABEL_MIN = 96.dp

/** The icon disc of a staff tile, beside its label. */
private val STAFF_DISC = 40.dp

/** How far a staff tile's count sits out from the icon's corner. */
private val BADGE_NUDGE = 6.dp

/** The icon disc of a family tile. */
private val TILE_DISC = 44.dp

/** Two lines of the tallest letters a label can have, in Latin and in Arabic script. */
private const val LATIN_TWO_LINES = "\u00C9g\nAg"
private const val ARABIC_TWO_LINES = "\u0623\u0645\u0640\u062c\n\u0625\u0645\u0640\u062c"

/**
 * Text that never breaks inside a word and is never cut short: when a single word is wider than the space, or the
 * whole text needs more than [maxLines] lines (a long label, or 200% text), the size steps down until it fits,
 * to at most [minScale] of the style's size (60% unless a caller, such as the school name, asks to go further).
 * When even that is not enough (German's long words, "Hausaufgaben", at 200% text), a word too wide for a line is
 * hyphenated between syllables ("Hausauf-gaben") on up to two lines, at the largest size that then fits; TalkBack
 * still reads the word whole. A [minScale] of 1 never shrinks: words wrap, and a word too wide is hyphenated.
 */
@Composable
fun WordSafeText(
    text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE,
    minScale: Float = MIN_TEXT_SCALE, textAlign: TextAlign? = null,
) {
    // The readable minimum (D-160): someone who made the phone's text larger never gets a label smaller than it is at
    // the phone's standard text size; it is hyphenated instead. At standard text or smaller, [minScale] as before.
    val fontScale = LocalDensity.current.fontScale
    val floor = readableFloor(minScale, fontScale)
    BoxWithConstraints(modifier) {
        val measurer = rememberTextMeasurer()
        val width = constraints.maxWidth
        val fitted = remember(text, style, width, measurer, floor) {
            val words = text.split(' ').filter { it.isNotEmpty() }
            fun fits(s: TextStyle) = words.all { measurer.measure(it, s, maxLines = 1, softWrap = false).size.width <= width } &&
                (maxLines == Int.MAX_VALUE || !measurer.measure(text, s, maxLines = maxLines, constraints = Constraints(maxWidth = width)).hasVisualOverflow)
            var scale = 1f
            while (scale > floor && !fits(style.scaled(scale))) scale -= TEXT_SCALE_STEP
            val smallest = style.scaled(scale.coerceAtLeast(floor))
            if (fits(smallest)) FittedText(text, smallest, maxLines) else hyphenated(words, style, width, maxLines, floor, measurer)
                ?: FittedText(text, smallest, maxLines)
        }
        val watcher = LocalTextFitWatcher.current
        val shown = @Composable {
            Text(
                fitted.text, style = fitted.style, color = color, maxLines = fitted.maxLines, overflow = TextOverflow.Ellipsis,
                textAlign = textAlign, onTextLayout = { watcher?.invoke(it) },
            )
        }
        if (fitted.text == text) shown() else Box(Modifier.clearAndSetSemantics { this.text = AnnotatedString(text) }) { shown() }
    }
}

/**
 * For tests only: told how each [WordSafeText] was laid out, including text TalkBack does not read on its own (a tile
 * reads its label as one, so the label's layout is not in the semantics tree). Null in the app.
 */
val LocalTextFitWatcher = staticCompositionLocalOf<((TextLayoutResult) -> Unit)?> { null }

private const val MIN_TEXT_SCALE = 0.6f

/**
 * The smallest share of a style's size [WordSafeText] may draw at (D-160): [minScale], but never below the size the text
 * has at the phone's standard text size once the phone's text is larger ([fontScale] above 1), so a fit never undoes
 * the person's choice. With the phone's text at 200% the floor stays [minScale] (60% of 200% is above standard); the
 * bottom bar, which follows the phone's text only to 130%, keeps its labels at standard size or larger.
 */
internal fun readableFloor(minScale: Float, fontScale: Float): Float =
    if (fontScale > 1f) maxOf(minScale, minOf(1f, 1f / fontScale)) else minScale
private val SEGMENT_STACK_BELOW = 80.dp
internal const val TEXT_SCALE_STEP = 0.05f

internal fun TextStyle.scaled(f: Float): TextStyle =
    if (f >= 1f) this else copy(fontSize = fontSize * f, lineHeight = if (lineHeight.isSp) lineHeight * f else lineHeight)

/**
 * A waiting count (never a score or reward), 99+ above 99. One badge shape and size everywhere, readable on whatever
 * it sits on (owner, Step B2): on a bright tile [onTile] it is white with the number in the tile's colour; on staff
 * tiles and the header it is the main action blue with a white number and a ring in the colour behind it. Its size
 * does not grow with the phone's text size, so it never pushes a label or an icon out of place.
 */
@Composable
fun CountBadge(count: Int, modifier: Modifier = Modifier, onTile: TileAccent? = null, ring: Color = StarColors.surface) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, 1f)) {
        Box(
            modifier.heightIn(min = BADGE_SIZE).widthIn(min = BADGE_SIZE)
                .then(if (onTile == null) Modifier.border(2.dp, ring, RoundedCornerShape(StarRadius.pill)) else Modifier)
                .background(if (onTile == null) StarColors.action else StarColors.onSolid, RoundedCornerShape(StarRadius.pill))
                .padding(horizontal = 6.dp)
                .clearAndSetSemantics { },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (count > 99) stringResource(R.string.badge_overflow) else count.toString(),
                style = MaterialTheme.typography.labelSmall, color = onTile?.solid ?: StarColors.onSolid, maxLines = 1,
            )
        }
    }
}

private val BADGE_SIZE = 22.dp

/** A selectable chip: selected states are chips, with a tick so colour is not the only signal. */
@Composable
fun StarChip(
    text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
) {
    val accent = LocalStarPalette.current.accent
    val shape = RoundedCornerShape(StarRadius.pill)
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier.heightIn(min = MinTouchTarget).then(if (enabled) Modifier.pressFeedback(interaction) else Modifier)
            .background(if (selected) accent.brandSoft else StarColors.surface, shape)
            .border(if (selected) BorderStroke(2.dp, accent.brand) else BorderStroke(1.dp, StarColors.textFaint), shape)
            .clip(shape)
            .selectable(selected, interaction, ripple(), enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(start = if (leading != null) 6.dp else StarSpace.lg, end = StarSpace.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(StarSpace.sm),
    ) {
        leading?.invoke()
        if (selected && leading == null) Icon(StarIcons.check, contentDescription = null, tint = accent.brand, modifier = Modifier.size(18.dp))
        // While it cannot be chosen the label is muted, so it does not look tappable.
        Text(text, style = MaterialTheme.typography.labelMedium, color = if (!enabled) StarColors.textMuted else if (selected) accent.brand else StarColors.ink)
    }
}

/** A chip row inside a card that merges its text: its own node, so the group is not folded into the card. */
fun Modifier.chipGroup(): Modifier = selectableGroup().semantics(mergeDescendants = true) {}

/** A person's initial on their own colour. Decorative: the name is always written next to it. */
@Composable
fun InitialAvatar(name: String, accent: TileAccent, size: Dp = 36.dp) {
    val initial = name.trim().firstOrNull { it.isLetter() }?.uppercase() ?: "?"
    Box(Modifier.size(size).background(accent.solid, CircleShape).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        Text(initial, style = MaterialTheme.typography.labelMedium, color = StarColors.onSolid)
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
            .border(if (selected) BorderStroke(2.dp, accent.strong) else BorderStroke(1.dp, StarColors.textFaint), shape)
            .clip(shape)
            .selectable(selected, interaction, ripple(color = accent.strong), role = Role.RadioButton, onClick = onClick)
            .padding(start = 6.dp, end = StarSpace.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(StarSpace.sm),
    ) {
        InitialAvatar(name, accent, 40.dp)
        Text(name, style = MaterialTheme.typography.labelMedium, color = if (selected) accent.strong else StarColors.ink)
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
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // Side by side while every label fits its segment on two lines (stepping down in size as [WordSafeText] does);
        // otherwise (four segments at Extra large with 200% text, long French words) one segment per row, so no label
        // is cut or broken.
        val measurer = rememberTextMeasurer()
        val style = MaterialTheme.typography.labelMedium.scaled(MIN_TEXT_SCALE)
        val gaps = StarSpace.sm * (segments.size - 1)
        // The label's width inside a segment: beside the tick (20dp and a 6dp gap) unless the segment is narrow enough
        // to put the tick above it, as [SegmentBox] does.
        val segment = (maxWidth - gaps) / segments.size - StarSpace.sm * 2
        val inner = with(LocalDensity.current) { (if (segment < SEGMENT_STACK_BELOW) segment else segment - 26.dp).roundToPx() }
        val across = remember(segments, style, inner, measurer) {
            segments.all { seg ->
                seg.label.split(' ').all { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width <= inner } &&
                    !measurer.measure(seg.label, style, maxLines = 2, constraints = Constraints(maxWidth = inner.coerceAtLeast(0))).hasVisualOverflow
            }
        }
        if (across) {
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
                segments.forEachIndexed { i, seg -> SegmentBox(seg, i == selected, { onSelect(i) }, Modifier.weight(1f)) }
            }
        } else {
            Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
                segments.forEachIndexed { i, seg -> SegmentBox(seg, i == selected, { onSelect(i) }, Modifier.fillMaxWidth()) }
            }
        }
    }
}

/** One segment of [SegmentedChoice]. */
@Composable
private fun SegmentBox(seg: Segment, on: Boolean, onClick: () -> Unit, modifier: Modifier) {
    // Deep fills with white text and tick in both themes (never a dark tick on a light fill).
    val fill = when (seg.tone) {
        SegmentTone.ACCENT -> LocalStarPalette.current.fill
        SegmentTone.GOOD -> StarAccents.green.solid
        SegmentTone.BAD -> StarAccents.red.solid
        SegmentTone.CAUTION -> StarAccents.orange.solid
    }
    val shape = RoundedCornerShape(StarRadius.xl)
    val interaction = remember { MutableInteractionSource() }
    // In dark a light edge sets the deep chosen fill apart from the dark card around it.
    val chosenEdge = if (StarColors.dark) StarColors.onDark.copy(alpha = 0.7f) else fill
    Box(
        modifier.heightIn(min = TileMinTouch).pressFeedback(interaction)
            .background(if (on) fill else StarColors.surface, shape)
            .border(if (on) BorderStroke(2.dp, chosenEdge) else BorderStroke(1.dp, StarColors.textFaint), shape)
            .clip(shape)
            .selectable(on, interaction, ripple(), role = Role.RadioButton, onClick = onClick)
            .then(if (seg.description != null) Modifier.semantics { contentDescription = seg.description } else Modifier)
            .padding(horizontal = StarSpace.sm, vertical = StarSpace.sm),
        contentAlignment = Alignment.Center,
    ) {
        val ink = if (on) StarColors.onSolid else StarColors.ink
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

/** One line in "Needs you today": opens the screen where it is done. */
data class NeedItem(val icon: ImageVector, val text: String, val detail: String?, val onClick: () -> Unit) {
    /** Kept out of logs and crash text (SEC-8, D-170): the line can name a child. */
    override fun toString() = "NeedItem"
}

/**
 * "Needs you today": what is waiting for this person, each line one tap from home, and the screen's single blue
 * action for the first of them. A soft blue card (owner, Step C: no orange or yellow).
 */
@Composable
fun NeedsYouCard(
    title: String, items: List<NeedItem>, actionLabel: String?, onAction: () -> Unit, modifier: Modifier = Modifier, footer: String? = null,
) {
    val shape = RoundedCornerShape(StarRadius.xxxl)
    Column(
        modifier.fillMaxWidth().background(StarColors.actionSoft, shape).border(1.dp, StarColors.actionBorder, shape)
            .padding(horizontal = StarSpace.lg, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(StarSpace.xs),
    ) {
        Text(
            title, style = MaterialTheme.typography.titleMedium, color = StarColors.actionInk,
            modifier = Modifier.padding(horizontal = StarSpace.xs).semantics { heading() },
        )
        items.forEach { item ->
            val interaction = remember { MutableInteractionSource() }
            Row(
                Modifier.fillMaxWidth().heightIn(min = TileMinTouch).pressFeedback(interaction).clip(RoundedCornerShape(StarRadius.lg))
                    .clickable(interaction, ripple(color = StarColors.actionInk), role = Role.Button, onClick = item.onClick)
                    .padding(horizontal = StarSpace.xs, vertical = StarSpace.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(StarSpace.md),
            ) {
                Box(Modifier.size(40.dp).background(StarColors.surface, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(item.icon, contentDescription = null, tint = StarColors.actionInk, modifier = Modifier.size(22.dp))
                }
                Column(Modifier.weight(1f)) {
                    // Long German words ("Unterschreiben") hyphenate at 200% text rather than shrink or break anywhere.
                    WordSafeText(item.text, MaterialTheme.typography.titleSmall, LocalContentColor.current, minScale = 1f)
                    if (item.detail != null) Text(item.detail, style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
                }
                Icon(StarIcons.forward, contentDescription = null, tint = StarColors.actionInk, modifier = Modifier.size(20.dp))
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
