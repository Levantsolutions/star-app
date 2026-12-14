package com.starucation.app.screenshots

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.ui.components.ActionRow
import com.starucation.app.ui.components.AllDonePicture
import com.starucation.app.ui.components.BrandLockup
import com.starucation.app.ui.components.DoneTick
import com.starucation.app.ui.components.EmptyState
import com.starucation.app.ui.components.NeedItem
import com.starucation.app.ui.components.NeedsYouCard
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PersonChip
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SecondaryButton
import com.starucation.app.ui.components.SectionTitle
import com.starucation.app.ui.components.Segment
import com.starucation.app.ui.components.SegmentTone
import com.starucation.app.ui.components.SegmentedChoice
import com.starucation.app.ui.components.StarChip
import com.starucation.app.ui.components.StarIcons
import com.starucation.app.ui.components.StarTile
import com.starucation.app.ui.components.StatusBadge
import com.starucation.app.ui.components.TileAccents
import com.starucation.app.ui.components.WelcomePicture
import com.starucation.app.ui.screens.moduleName
import com.starucation.app.ui.screens.themeName
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.core.capability.Module

/*
 * The design system on its own, for the owner's review before it is applied to screens. Test code only: the words
 * that the app does not have yet (greeting, "Needs you today") are sample text here.
 */

private data class Sample(val greeting: String, val needs: String, val sign: String, val pay: String, val action: String, val kids: List<String>)

private fun sample(arabic: Boolean) = if (arabic) {
    Sample(
        "صباح الخير، كلوي", "بحاجة إليك اليوم", "توقيع: موافقة رحلة المتحف", "دفع: رسوم الفصل الثاني", "توقيع الآن",
        listOf("آفا", "ليو"),
    )
} else {
    Sample("Good morning, Chloe", "Needs you today", "Sign: Museum trip consent", "Pay: Term 2 tuition", "Sign now", listOf("Ava", "Leo"))
}

@Composable
private fun Page(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(StarColors.canvas).padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) { content() }
}

@Composable
private fun TileGrid(modules: List<Pair<Module, Int>>, calm: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        modules.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { (m, count) ->
                    StarTile(
                        moduleName(m), StarIcons.module(m), TileAccents.of(m), onClick = {}, modifier = Modifier.weight(1f),
                        count = count, calm = calm,
                    )
                }
            }
        }
    }
}

/** Family home pieces: greeting, child switcher, "Needs you today", bright tiles. */
@Composable
fun KitFamilyHome(arabic: Boolean) {
    val s = sample(arabic)
    Page {
        Text(s.greeting, style = MaterialTheme.typography.headlineMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            s.kids.forEachIndexed { i, name -> PersonChip(name, TileAccents.child(i), selected = i == 0, onClick = {}) }
        }
        NeedsYouCard(
            s.needs,
            listOf(NeedItem(StarIcons.module(Module.SIGNATURES), s.sign, null) {}, NeedItem(StarIcons.module(Module.FEES), s.pay, "QAR 6,500.00") {}),
            s.action, onAction = {},
        )
        TileGrid(listOf(Module.HOMEWORK to 3, Module.TIMETABLE to 0, Module.MESSAGES to 1, Module.SIGNATURES to 2), calm = false)
    }
}

/** More family tiles, so every feature colour is visible. */
@Composable
fun KitFamilyTiles() {
    Page {
        TileGrid(
            listOf(
                Module.FEES to 1, Module.ATTENDANCE to 0, Module.CALENDAR to 0, Module.ANNOUNCEMENTS to 4,
                Module.GRADES to 0, Module.DOCUMENTS to 0,
            ),
            calm = false,
        )
    }
}

/** Staff home pieces: calmer white tiles and denser rows. */
@Composable
fun KitStaffHome(arabic: Boolean) {
    val rows = if (arabic) {
        listOf("مستلزمات نادي العلوم", "إجازة تدريب، يوم واحد")
    } else {
        listOf("Science club supplies", "Training leave, one day")
    }
    Page {
        Text(stringResource(R.string.today_title), style = MaterialTheme.typography.headlineSmall)
        TileGrid(listOf(Module.ATTENDANCE to 1, Module.CLASSES to 0, Module.APPROVALS to 3, Module.MESSAGES to 2), calm = true)
        SectionTitle(moduleName(Module.APPROVALS))
        val icon = StarIcons.module(Module.APPROVALS)
        ActionRow(rows[0], "QAR 357.50", null, onClick = {}, icon = icon, accent = TileAccents.of(Module.APPROVALS))
        ActionRow(rows[1], null, null, onClick = {}, icon = icon, accent = TileAccents.of(Module.APPROVALS))
    }
}

/** Controls: buttons, chips, the attendance choice, badges and banners. */
@Composable
fun KitControls() {
    Page {
        PrimaryButton(stringResource(R.string.fees_pay), onClick = {})
        SecondaryButton(stringResource(R.string.attendance_rest_present), onClick = {})
        QuietButton(stringResource(R.string.demo_reset), onClick = {})
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StarChip(themeName(StarThemeName.CLASSIC), selected = true, onClick = {})
            StarChip(themeName(StarThemeName.OCEAN), selected = false, onClick = {})
            StarChip(themeName(StarThemeName.PLUM), selected = false, onClick = {})
        }
        SegmentedChoice(
            listOf(
                Segment(stringResource(R.string.attendance_present), tone = SegmentTone.GOOD),
                Segment(stringResource(R.string.attendance_absent), tone = SegmentTone.BAD),
                Segment(stringResource(R.string.attendance_late), tone = SegmentTone.CAUTION),
            ),
            selected = 0, onSelect = {},
        )
        SegmentedChoice(
            listOf(
                Segment(stringResource(R.string.attendance_present), tone = SegmentTone.GOOD),
                Segment(stringResource(R.string.attendance_absent), tone = SegmentTone.BAD),
                Segment(stringResource(R.string.attendance_late), tone = SegmentTone.CAUTION),
                Segment(stringResource(R.string.attendance_excused), tone = SegmentTone.ACCENT),
            ),
            selected = 3, onSelect = {},
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusBadge(stringResource(R.string.sign_signed), NoticeTone.SUCCESS)
            StatusBadge(stringResource(R.string.approvals_approved), NoticeTone.INFO)
        }
        Notice(stringResource(R.string.attendance_saved), NoticeTone.SUCCESS)
        Notice(stringResource(R.string.attendance_nothing_changed), NoticeTone.WARNING)
    }
}

/** Drawn pictures and the confirmation tick. */
@Composable
fun KitPictures() {
    Page {
        BrandLockup(onBlue = false)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { WelcomePicture() }
        EmptyState(stringResource(R.string.classes_none))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            AllDonePicture()
            DoneTick()
        }
    }
}

/** One launcher icon as a home screen draws it: the 108 dp layers cut to the visible 72 dp by the launcher's mask. */
@Composable
private fun HomeIcon(shape: Shape, themed: Boolean = false) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(72.dp).clip(shape).background(if (themed) StarColors.actionSoft else StarColors.surface), contentAlignment = Alignment.Center) {
            if (!themed) Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.requiredSize(108.dp))
            Image(
                painterResource(if (themed) R.drawable.ic_launcher_monochrome else R.drawable.ic_launcher_foreground), null,
                Modifier.requiredSize(108.dp), colorFilter = if (themed) ColorFilter.tint(StarColors.actionInk) else null,
            )
        }
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.labelSmall, color = StarColors.ink, textAlign = TextAlign.Center)
    }
}

/**
 * The app icon (Step D) on a home screen: circle, rounded square and square masks, and the themed (monochrome) icon.
 * Below, the full 108 dp foreground with the 66 dp safe zone drawn round it, to show the star and folio sit inside.
 */
@Composable
fun KitLauncherIcon() {
    // A light home screen's wallpaper (light grey) or a dark one (deep navy); the icon's own tile is the mark's light colour.
    val wallpaper = if (StarColors.dark) StarColors.canvas else StarColors.line
    Column(
        Modifier.fillMaxSize().background(wallpaper).padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            HomeIcon(CircleShape)
            HomeIcon(RoundedCornerShape(percent = 30))
            HomeIcon(RoundedCornerShape(percent = 12))
            HomeIcon(CircleShape, themed = true)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            Box(Modifier.size(216.dp), contentAlignment = Alignment.Center) {
                Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.fillMaxSize())
                Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.fillMaxSize())
                val ring = StarColors.divider
                Canvas(Modifier.fillMaxSize()) { drawCircle(ring, radius = size.minDimension * 33f / 108f, style = Stroke(2.dp.toPx())) }
            }
        }
    }
}
