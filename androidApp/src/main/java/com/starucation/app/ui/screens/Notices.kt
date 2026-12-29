package com.starucation.app.ui.screens

import com.starucation.core.state.NoticesState
import com.starucation.core.state.NoticesModel
import com.starucation.core.state.Load
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.starucation.app.R
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SectionTitle
import com.starucation.app.ui.isolate
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.api.ApiError
import com.starucation.core.capability.CapabilityEngine
import com.starucation.core.capability.PlatformFeatures
import com.starucation.core.data.AbsenceReason
import com.starucation.core.data.CollectorRelation
import com.starucation.core.data.FamilyNotice
import com.starucation.core.data.NoticeKind
import com.starucation.core.data.NoticeStatus
import com.starucation.core.format.MonthNames
import com.starucation.core.format.formatCalendarDate
import com.starucation.core.model.CalendarDate

/**
 * One child's absence notices and pickup changes (wiring step 3d-3a), on home and on the child page. Hidden when the
 * platform does not serve notices to the app. The words say what the school has, never when it will read a notice.
 * A collector's name and a note are the platform's plain text. The child page ([showEmpty]) also offers a new notice
 * (step 3d-3b) when the account may write notices.
 */
internal fun LazyListScope.familyNotices(
    state: NoticesState,
    childId: String,
    canWrite: Boolean,
    showEmpty: Boolean,
    months: MonthNames,
    model: NoticesModel,
) {
    when (val l = state.list) {
        Load.Loading -> Unit
        // On Home too (STATE-12): pending absence and pickup notices never vanish without a word.
        is Load.Failed -> if (l.error != ApiError.NotOpenToApp) {
            item { SectionTitle(stringResource(R.string.notices_title)) }
            item { LoadProblem(l.error) { model.refresh() } }
        }
        is Load.Ready -> {
            val mine = l.value.notices.filter { it.studentId == childId }
            if (mine.isEmpty() && !showEmpty) return
            item { SectionTitle(stringResource(R.string.notices_title)) }
            if (mine.isEmpty()) item { FamilyMuted(stringResource(R.string.notices_none)) }
            items(mine, key = { "notice:${it.id}" }) { n -> NoticeCard(n, state, canWrite, months, model) }
            if (showEmpty && canWrite) noticeWriting(state, childId, months, model)
        }
    }
}

/** Notices can be sent and cancelled in the demo (whose answer lists no feature keys), or when the answer lists `notices` for writing. */
internal fun canWriteNotices(isDemo: Boolean, engine: CapabilityEngine): Boolean =
    isDemo || engine.canWriteFeature(PlatformFeatures.NOTICES)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoticeCard(n: FamilyNotice, state: NoticesState, canCancel: Boolean, months: MonthNames, model: NoticesModel) = FamilyCard {
    Text(noticeTitle(n, months), style = MaterialTheme.typography.titleSmall)
    val detail = when (n.kind) {
        NoticeKind.ABSENCE -> n.reason?.let { reasonText(it) }
        NoticeKind.PICKUP -> listOfNotNull(n.collectorName?.let { isolate(it) }, n.collectorRelation?.let { relationText(it) })
            .joinToString(" · ").ifEmpty { null }
    }
    detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    n.note?.let { FamilyMuted(stringResource(R.string.notices_note, isolate(it))) }
    FamilyMuted(statusText(n.status))
    val problem = state.problem?.takeIf { it.first == n.id }?.second
    if (problem != null) Notice(cancelProblem(problem), NoticeTone.ERROR)
    if (!canCancel || !n.cancellable || n.status != NoticeStatus.OPEN) return@FamilyCard
    when {
        state.cancelling == n.id -> FamilyMuted(stringResource(R.string.notices_cancelling))
        state.asking == n.id -> {
            Text(stringResource(R.string.notices_cancel_ask), style = MaterialTheme.typography.bodyMedium)
            // Wraps at large text sizes rather than clipping either button.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(StarSpace.sm), verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
                PrimaryButton(stringResource(R.string.notices_cancel_yes), { model.cancel(n.id) })
                QuietButton(stringResource(R.string.notices_keep), model::keep)
            }
        }
        else -> QuietButton(stringResource(R.string.notices_cancel), { model.ask(n.id) })
    }
}

@Composable
private fun noticeTitle(n: FamilyNotice, months: MonthNames): String {
    val first = day(n.firstDay, months)
    val last = day(n.lastDay, months)
    return when {
        n.kind == NoticeKind.PICKUP -> stringResource(R.string.notices_pickup_on, first)
        first == last -> stringResource(R.string.notices_absent_on, first)
        else -> stringResource(R.string.notices_absent_from_to, first, last)
    }
}

/** A day the contract gives as YYYY-MM-DD; shown as the platform wrote it if it is not one. */
private fun day(iso: String, months: MonthNames): String =
    runCatching { formatCalendarDate(CalendarDate.parse(iso), months) }.getOrDefault(iso)

@Composable
private fun statusText(s: NoticeStatus): String = stringResource(
    when (s) {
        NoticeStatus.OPEN -> R.string.notices_status_open
        NoticeStatus.ACKNOWLEDGED -> R.string.notices_status_seen
        NoticeStatus.CANCELLED -> R.string.notices_status_cancelled
    },
)

@Composable
internal fun reasonText(r: AbsenceReason): String = stringResource(
    when (r) {
        AbsenceReason.ILLNESS -> R.string.notices_reason_illness
        AbsenceReason.APPOINTMENT -> R.string.notices_reason_appointment
        AbsenceReason.FAMILY -> R.string.notices_reason_family
        AbsenceReason.OBSERVANCE -> R.string.notices_reason_observance
        AbsenceReason.OTHER -> R.string.notices_reason_other
    },
)

@Composable
internal fun relationText(r: CollectorRelation): String = stringResource(
    when (r) {
        CollectorRelation.PARENT -> R.string.notices_relation_parent
        CollectorRelation.GRANDPARENT -> R.string.notices_relation_grandparent
        CollectorRelation.RELATIVE -> R.string.notices_relation_relative
        CollectorRelation.FAMILY_FRIEND -> R.string.notices_relation_family_friend
        CollectorRelation.CARER -> R.string.notices_relation_carer
        CollectorRelation.DRIVER -> R.string.notices_relation_driver
        CollectorRelation.OTHER -> R.string.notices_relation_other
    },
)

@Composable
private fun cancelProblem(e: ApiError): String = when (e) {
    is ApiError.Conflict, ApiError.NotFound -> stringResource(R.string.notices_cancel_too_late)
    else -> problemText(e)
}
