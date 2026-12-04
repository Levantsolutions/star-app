package com.starucation.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.theme.LocalStarPalette
import com.starucation.app.ui.theme.MinTouchTarget
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarRadius
import com.starucation.app.ui.theme.StarSpace

/** The one primary action on a screen: amber, 18sp bold label (AAA as large text on the amber token). */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = MinTouchTarget),
        shape = RoundedCornerShape(StarRadius.md),
        colors = ButtonDefaults.buttonColors(
            containerColor = StarColors.amberCta,
            contentColor = StarColors.onDark,
            disabledContainerColor = StarColors.surfaceMuted,
            disabledContentColor = StarColors.textMuted,
        ),
        border = BorderStroke(2.dp, StarColors.ink),
    ) { Text(text, style = MaterialTheme.typography.labelLarge, color = if (enabled) StarColors.onDark else StarColors.textMuted) }
}

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = MinTouchTarget),
        shape = RoundedCornerShape(StarRadius.md),
        border = BorderStroke(2.dp, StarColors.ink),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = StarColors.surface, contentColor = StarColors.ink),
    ) { Text(text, style = MaterialTheme.typography.titleSmall, color = StarColors.ink) }
}

@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(onClick = onClick, modifier = modifier.heightIn(min = MinTouchTarget)) {
        Text(text, style = MaterialTheme.typography.titleSmall, color = LocalStarPalette.current.accent.brand)
    }
}

/** A full screen with a scrolling column, used by onboarding and simple states. */
@Composable
fun FormScreen(title: String, onBack: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().background(StarColors.canvas).imePadding().verticalScroll(rememberScrollState())
            .padding(horizontal = StarSpace.xl, vertical = StarSpace.xl),
        verticalArrangement = Arrangement.spacedBy(StarSpace.lg),
    ) {
        if (onBack != null) QuietButton(stringResource(R.string.cd_back), onBack)
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        content()
    }
}

enum class NoticeTone { INFO, SUCCESS, WARNING, ERROR }

/** Banner with icon-free text and a coloured edge; colour is never the only signal (the text says it). */
@Composable
fun Notice(text: String, tone: NoticeTone, modifier: Modifier = Modifier) {
    val (fg, bg) = when (tone) {
        NoticeTone.INFO -> LocalStarPalette.current.accent.brand to LocalStarPalette.current.accent.brandSoft
        NoticeTone.SUCCESS -> StarColors.emerald to StarColors.emeraldSurface
        NoticeTone.WARNING -> StarColors.warning to StarColors.warningSurface
        NoticeTone.ERROR -> StarColors.error to StarColors.errorSurface
    }
    Row(
        modifier.fillMaxWidth().background(bg, RoundedCornerShape(StarRadius.md)).border(2.dp, fg, RoundedCornerShape(StarRadius.md))
            .padding(StarSpace.md).semantics { liveRegion = LiveRegionMode.Polite },
    ) { Text(text, style = MaterialTheme.typography.bodyMedium, color = StarColors.ink) }
}

/** A tappable card row on Today and in lists. 48dp minimum, whole row is the target. */
@Composable
fun ActionRow(title: String, detail: String?, label: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().heightIn(min = 64.dp).background(StarColors.surface, RoundedCornerShape(StarRadius.lg))
            .border(1.dp, StarColors.line, RoundedCornerShape(StarRadius.lg)).clickable(onClick = onClick)
            .padding(horizontal = StarSpace.lg, vertical = StarSpace.md),
        verticalArrangement = Arrangement.Center,
    ) {
        if (label != null) Text(label, style = MaterialTheme.typography.labelMedium, color = StarColors.emerald)
        Text(title, style = MaterialTheme.typography.titleSmall)
        if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = StarSpace.md).semantics { heading() })
}

@Composable
fun CenteredMessage(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(StarSpace.xxl), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = StarColors.textMuted, textAlign = TextAlign.Center)
    }
}

/** Grey placeholder blocks while content loads: skeletons, not spinners (section 3.7). */
@Composable
fun Skeleton(lines: Int = 3) {
    Column(verticalArrangement = Arrangement.spacedBy(StarSpace.md)) {
        repeat(lines) {
            Box(Modifier.fillMaxWidth().height(64.dp).background(StarColors.surfaceMuted, RoundedCornerShape(StarRadius.lg)))
        }
    }
}

/**
 * The adopted STARUCATION mark, drawn from the brand kit's own paths: light tile,
 * 4px emerald edge, emerald star, open folio in the brand colour. Never redrawn or recoloured.
 */
@Composable
fun StarMark(size: androidx.compose.ui.unit.Dp = 48.dp, modifier: Modifier = Modifier) {
    val star = PathParser().parsePathString(
        "M32 4L36.06 16.42L49.12 16.44L38.56 24.13L42.58 36.56L32 28.9L21.42 36.56L25.44 24.13L14.88 16.44L27.94 16.42Z",
    ).toPath()
    val folio = PathParser().parsePathString("M12 40L30 49V59L12 50V40ZM52 40L34 49V59L52 50V40Z").toPath()
    val blue = LocalStarPalette.current.accent.brand
    Canvas(modifier.size(size)) {
        val k = this.size.minDimension / 64f
        scale(k, k, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawRoundRect(StarColors.canvas, topLeft = androidx.compose.ui.geometry.Offset(2f, 2f),
                size = androidx.compose.ui.geometry.Size(60f, 60f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(14f))
            drawRoundRect(StarColors.emerald, topLeft = androidx.compose.ui.geometry.Offset(2f, 2f),
                size = androidx.compose.ui.geometry.Size(60f, 60f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(14f), style = Stroke(4f))
            translate(9.6f, 9.6f) {
                scale(0.7f, 0.7f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
                    drawPath(star, StarColors.emerald)
                    drawPath(folio, blue)
                }
            }
        }
    }
}

/** Mark plus "STARUCATION" and "Powered by LDS". Artwork: always left to right, never mirrored. */
@Composable
fun BrandLockup(onBlue: Boolean, modifier: Modifier = Modifier) {
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr,
    ) {
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(StarSpace.md)) {
            StarMark(40.dp)
            Column {
                Text(stringResource(R.string.app_name), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium,
                    color = if (onBlue) StarColors.onDark else StarColors.ink)
                Text(stringResource(R.string.powered_by), style = MaterialTheme.typography.labelSmall,
                    color = if (onBlue) StarColors.ldsOnBlue else StarColors.emerald)
            }
        }
    }
}

@Composable
fun VerticalGap(size: androidx.compose.ui.unit.Dp = StarSpace.lg) = Spacer(Modifier.height(size))

