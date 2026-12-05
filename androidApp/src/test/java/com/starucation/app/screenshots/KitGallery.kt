package com.starucation.app.screenshots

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
        SecondaryButton(stringResource(R.string.attendance_all_present), onClick = {})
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
            ),
            selected = 2, onSelect = {},
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusBadge(stringResource(R.string.sign_signed), NoticeTone.SUCCESS)
            StatusBadge(stringResource(R.string.approvals_approved), NoticeTone.INFO)
        }
        Notice(stringResource(R.string.attendance_saved), NoticeTone.SUCCESS)
        Notice(stringResource(R.string.attendance_mark_one_first), NoticeTone.WARNING)
    }
}

/** Drawn pictures and the confirmation tick. */
@Composable
fun KitPictures() {
    Page {
        BrandLockup(onBlue = false)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { WelcomePicture() }
        EmptyState(stringResource(R.string.attendance_none))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            AllDonePicture()
            DoneTick()
        }
    }
}
