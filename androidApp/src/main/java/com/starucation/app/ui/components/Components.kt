package com.starucation.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.starucation.app.R
import com.starucation.app.ui.monthNames
import com.starucation.app.ui.ownDirection
import com.starucation.app.ui.theme.LocalFamilyFace
import com.starucation.app.ui.theme.LocalStarPalette
import com.starucation.app.ui.theme.MinTouchTarget
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarLightColors
import com.starucation.app.ui.theme.StarRadius
import com.starucation.app.ui.theme.StarSpace
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.app.ui.theme.StarThemes
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.model.CalendarDate
import java.time.Instant
import java.time.ZoneId

/*
 * The shared look, after the platform's web kit (components/ui): white cards with a hairline edge and a soft shadow,
 * 8dp controls, one blue call to action per screen, quieter outline and text actions, soft banners.
 * Family and student screens (LocalFamilyFace) get roomier rows; staff and finance screens are denser.
 */

/** Card corner: 20dp, generous and friendly. */
val CardShape = RoundedCornerShape(StarRadius.xxl)
private val ControlShape = RoundedCornerShape(StarRadius.xl)

/** White card with the hairline edge and the web kit's soft card shadow. */
fun Modifier.starCard(shape: Shape = CardShape): Modifier = this
    .shadow(elevation = 3.dp, shape = shape, ambientColor = StarColors.ink.copy(alpha = 0.04f), spotColor = StarColors.ink.copy(alpha = 0.14f))
    .background(StarColors.surface, shape)
    .border(1.dp, StarColors.line, shape)

/** Inner padding of a card: roomier on family screens, tighter on staff screens. */
@Composable
fun cardPadding(): PaddingValues =
    if (LocalFamilyFace.current) PaddingValues(horizontal = StarSpace.lg, vertical = 14.dp) else PaddingValues(horizontal = 14.dp, vertical = StarSpace.md)

/** The label of secondary and quiet actions: 15sp semibold, smaller than the call to action. */
@Composable
private fun actionLabel(): TextStyle = MaterialTheme.typography.labelMedium.copy(fontSize = 15.sp, lineHeight = 20.sp)

/**
 * The one primary action on a screen: the main action blue, 52dp tall, bold label (white on it passes AA in both
 * themes). [brand] is the brand orange, kept for one button only: Sign in on the welcome screen (owner, Step C).
 */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, brand: Boolean = false) {
    val interaction = remember { MutableInteractionSource() }
    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp).pressFeedback(interaction),
        shape = ControlShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (brand) StarColors.brandOrange else StarColors.action,
            contentColor = StarColors.onSolid,
            disabledContainerColor = StarColors.surfaceMuted,
            disabledContentColor = StarColors.textMuted,
        ),
        elevation = null,
        contentPadding = PaddingValues(horizontal = StarSpace.xl, vertical = StarSpace.md),
    ) {
        // Wraps between words, and hyphenates a word too long for the button ("Unterschreiben" at 200% text); never shrinks.
        WordSafeText(
            text, MaterialTheme.typography.labelLarge, if (enabled) StarColors.onSolid else StarColors.textMuted, minScale = 1f, textAlign = TextAlign.Center,
        )
    }
}

/** A second choice beside the primary one: white with a soft grey edge and ink text; never filled, never black. */
@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    OutlinedButton(
        onClick = onClick,
        interactionSource = interaction,
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp).pressFeedback(interaction),
        shape = ControlShape,
        border = BorderStroke(1.5.dp, StarColors.divider.copy(alpha = 0.6f)),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = StarColors.surface, contentColor = StarColors.ink),
        contentPadding = PaddingValues(horizontal = StarSpace.lg, vertical = StarSpace.md),
    ) { Text(text, style = actionLabel(), color = StarColors.ink, textAlign = TextAlign.Center) }
}

/** The quietest action: accent text, no box. When not [enabled], screen readers hear it as unavailable (A11Y-7). */
@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    TextButton(onClick = onClick, modifier = modifier.heightIn(min = MinTouchTarget), enabled = enabled, shape = ControlShape) {
        Text(text, style = actionLabel(), color = if (enabled) LocalStarPalette.current.accent.brand else StarColors.textMuted)
    }
}

/** Back, as a quiet action with the arrow pointing the reading direction. */
@Composable
internal fun BackButton(onBack: () -> Unit) {
    TextButton(
        onClick = onBack, modifier = Modifier.heightIn(min = MinTouchTarget), shape = ControlShape,
        contentPadding = PaddingValues(start = StarSpace.xs, end = StarSpace.md),
    ) {
        Icon(StarIcons.back, contentDescription = null, tint = StarColors.textMuted, modifier = Modifier.size(20.dp))
        Spacer(Modifier.size(StarSpace.sm))
        Text(stringResource(R.string.cd_back), style = actionLabel(), color = StarColors.textMuted)
    }
}

/**
 * The widest a screen's content grows (D-159): on a tablet, or a phone on its side, a screen is centred at this width so
 * lines, fields and buttons stay readable. Phones in portrait (up to about 430 dp) are never narrowed.
 */
val ReadableWidth = 640.dp

/** A full screen with a scrolling column, used by onboarding and simple states. */
@Composable
fun FormScreen(title: String, onBack: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    Column(
        // Edge to edge: the content keeps clear of the status bar, a camera cutout, the gesture bar and the keyboard.
        // The whole width scrolls; on a wide screen the content is centred at a readable width (D-159).
        Modifier.fillMaxSize().background(StarColors.canvas).windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.widthIn(max = ReadableWidth).fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = StarSpace.lg, bottom = StarSpace.xl),
            verticalArrangement = Arrangement.spacedBy(StarSpace.lg),
        ) {
            // The system Back (and the predictive back gesture) does what the on-screen Back does; with no Back button,
            // the system Back is left to the activity.
            BackHandler(enabled = onBack != null) { onBack?.invoke() }
            if (onBack != null) BackButton(onBack)
            Text(
                title, style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(top = if (onBack == null) StarSpace.sm else 0.dp).semantics { heading() },
            )
            content()
        }
    }
}

enum class NoticeTone { INFO, SUCCESS, WARNING, ERROR }

internal data class NoticeLook(val icon: ImageVector, val fg: Color, val bg: Color, val edge: Color)

@Composable
internal fun noticeLook(tone: NoticeTone): NoticeLook {
    val accent = LocalStarPalette.current.accent
    return when (tone) {
        NoticeTone.INFO -> NoticeLook(StarIcons.info, accent.brand, accent.brandSoft, accent.brand)
        NoticeTone.SUCCESS -> NoticeLook(StarIcons.done, StarColors.emerald, StarColors.emeraldSurface, StarColors.emeraldBorder)
        NoticeTone.WARNING -> NoticeLook(StarIcons.warning, StarColors.warning, StarColors.warningSurface, StarColors.warningBorder)
        NoticeTone.ERROR -> NoticeLook(StarIcons.error, StarColors.error, StarColors.errorSurface, StarColors.errorBorder)
    }
}

/** Soft banner with a tone icon and a faint edge; the words always carry the meaning, never colour alone. */
@Composable
fun Notice(text: String, tone: NoticeTone, modifier: Modifier = Modifier, ownDirection: Boolean = false) {
    val look = noticeLook(tone)
    val shape = RoundedCornerShape(StarRadius.xl)
    Row(
        modifier.fillMaxWidth().background(look.bg, shape).border(1.dp, look.edge.copy(alpha = 0.35f), shape)
            .padding(horizontal = StarSpace.lg, vertical = 14.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        Icon(look.icon, contentDescription = null, tint = look.fg, modifier = Modifier.padding(top = 2.dp).size(20.dp))
        val style = MaterialTheme.typography.bodyMedium.let { if (ownDirection) it.ownDirection() else it }
        Text(text, style = style, color = StarColors.ink, modifier = Modifier.weight(1f))
    }
}

/** A tappable card row on Today and in lists. 48dp minimum, the whole card is the target. */
@Composable
fun ActionRow(
    title: String, detail: String?, label: String?, onClick: (() -> Unit)?, modifier: Modifier = Modifier,
    icon: ImageVector? = null, accent: TileAccent? = null,
) {
    val friendly = LocalFamilyFace.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier.fillMaxWidth().heightIn(min = if (friendly) 76.dp else 60.dp).pressFeedback(interaction).starCard().clip(CardShape)
            .then(if (onClick != null) Modifier.clickable(interaction, ripple(), role = Role.Button, onClick = onClick) else Modifier)
            .padding(cardPadding()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(StarSpace.md),
    ) {
        if (icon != null) {
            val a = accent ?: TileAccents.blue
            Box(Modifier.size(if (friendly) 44.dp else 36.dp).background(a.soft, RoundedCornerShape(StarRadius.lg)), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = a.strong, modifier = Modifier.size(if (friendly) 24.dp else 20.dp))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (label != null) Text(label, style = MaterialTheme.typography.labelSmall, color = StarColors.emerald)
            // Full width, so a message in the other direction starts at its own side.
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.fillMaxWidth())
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
        }
        if (onClick != null) Icon(StarIcons.forward, contentDescription = null, tint = StarColors.textFaint, modifier = Modifier.size(20.dp))
    }
}

/** A whole card that opens something: TalkBack calls it a button. */
fun Modifier.cardClick(onClick: () -> Unit): Modifier = clickable(role = Role.Button, onClick = onClick)

/** A screen's title, announced by TalkBack as a heading so readers can jump between screens' parts. */
@Composable
fun ScreenTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.headlineSmall, modifier = modifier.semantics { heading() })
}

@Composable
fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = StarSpace.sm).semantics { heading() })
}

/** An empty or waiting state: centred, muted, never louder than the content it stands in for. */
@Composable
fun CenteredMessage(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(horizontal = StarSpace.xl, vertical = StarSpace.xxl), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = StarColors.textMuted, textAlign = TextAlign.Center)
    }
}

/** Grey placeholder cards while content loads: skeletons, not spinners (section 3.7). */
@Composable
fun Skeleton(lines: Int = 3) {
    val height = if (LocalFamilyFace.current) 72.dp else 60.dp
    Column(verticalArrangement = Arrangement.spacedBy(StarSpace.md)) {
        repeat(lines) {
            Box(Modifier.fillMaxWidth().height(height).background(StarColors.surfaceMuted, CardShape))
        }
    }
}

/**
 * The adopted STARUCATION mark, drawn from the brand kit's own paths: light tile, 4px emerald edge, emerald star and
 * the open folio in the fixed brand blue. Never redrawn, recoloured or themed.
 */
@Composable
fun StarMark(size: Dp = 48.dp, modifier: Modifier = Modifier) {
    val star = PathParser().parsePathString(
        "M32 4L36.06 16.42L49.12 16.44L38.56 24.13L42.58 36.56L32 28.9L21.42 36.56L25.44 24.13L14.88 16.44L27.94 16.42Z",
    ).toPath()
    val folio = PathParser().parsePathString("M12 40L30 49V59L12 50V40ZM52 40L34 49V59L52 50V40Z").toPath()
    val blue = StarThemes.accents.getValue(StarThemeName.CLASSIC).brand
    Canvas(modifier.size(size)) {
        val k = this.size.minDimension / 64f
        scale(k, k, pivot = Offset.Zero) {
            // The mark keeps its own colours in light and dark: light tile, emerald edge and star, brand-blue folio.
            drawRoundRect(StarLightColors.canvas, topLeft = Offset(2f, 2f), size = Size(60f, 60f), cornerRadius = CornerRadius(14f))
            drawRoundRect(
                StarLightColors.emerald, topLeft = Offset(2f, 2f), size = Size(60f, 60f), cornerRadius = CornerRadius(14f), style = Stroke(4f),
            )
            translate(9.6f, 9.6f) {
                scale(0.7f, 0.7f, pivot = Offset.Zero) {
                    drawPath(star, StarLightColors.emerald)
                    drawPath(folio, blue)
                }
            }
        }
    }
}

/**
 * Mark plus the product name and "Powered by LDS". The name is STARUCATION in Latin script and ستاريوكيشن in
 * Arabic (D-055); the mark itself is never mirrored, recoloured or redrawn.
 */
@Composable
fun BrandLockup(onBlue: Boolean, modifier: Modifier = Modifier) {
    val arabic = LocalLayoutDirection.current == LayoutDirection.Rtl
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(StarSpace.md)) {
        StarMark(40.dp)
        Column {
            Text(
                stringResource(R.string.brand_wordmark),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = if (arabic) 0.sp else 2.2.sp),
                color = if (onBlue) StarColors.onDark else StarColors.ink,
            )
            // "Powered by LDS" stays in Latin script, left to right, in both languages.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Text(
                    stringResource(R.string.powered_by),
                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.6.sp),
                    color = if (onBlue) StarColors.ldsOnBlue else StarColors.emerald,
                )
            }
        }
    }
}

/**
 * The phone is offline and the screen shows the saved copy (prompt section 18): says so, and how old it is.
 * The date reads like every other date in the app ("7 Dec 2026", the month as a word, Western digits) and the time
 * like the timetable's ("08:15"), joined with the language's own comma, so the offline line never looks different
 * from the rest of the screen. Signing, paying and approving still need a connection; their screens say so.
 */
@Composable
fun OfflineNote(savedAtMillis: Long, modifier: Modifier = Modifier, zone: ZoneId = ZoneId.systemDefault()) {
    val months = monthNames()
    val saved = Instant.ofEpochMilli(savedAtMillis).atZone(zone)
    val date = formatCalendarDate(CalendarDate(saved.year, saved.monthValue, saved.dayOfMonth), months)
    val time = "%02d:%02d".format(java.util.Locale.ROOT, saved.hour, saved.minute)
    val whenSaved = stringResource(R.string.offline_date_time, date, time)
    Notice(stringResource(R.string.offline_last_updated, whenSaved), NoticeTone.INFO, modifier)
}

@Composable
fun VerticalGap(size: Dp = StarSpace.lg) = Spacer(Modifier.height(size))
