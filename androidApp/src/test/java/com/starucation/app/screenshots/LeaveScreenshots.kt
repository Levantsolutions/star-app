package com.starucation.app.screenshots

import android.app.Application
import android.content.res.Configuration
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.starucation.app.ui.screens.LeaveAccess
import com.starucation.app.ui.screens.LeaveContent
import com.starucation.app.ui.screens.LeaveFormState
import com.starucation.app.ui.screens.LeaveModel
import com.starucation.app.ui.screens.LeaveTab
import com.starucation.app.ui.screens.OfficeAccess
import com.starucation.app.ui.screens.OfficeNoticesContent
import com.starucation.app.ui.screens.StaffNoticesModel
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.app.withLatinDigits
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.data.AbsenceReason
import com.starucation.core.data.LeaveAction
import com.starucation.core.data.LeaveCalendar
import com.starucation.core.data.LeaveData
import com.starucation.core.data.LeaveDay
import com.starucation.core.data.LeaveEntry
import com.starucation.core.data.LeaveRequest
import com.starucation.core.data.LeaveStatus
import com.starucation.core.data.LeaveType
import com.starucation.core.data.NewLeave
import com.starucation.core.data.NoticeKind
import com.starucation.core.data.NoticeStatus
import com.starucation.core.data.StaffNotice
import com.starucation.core.data.StaffNoticeAction
import com.starucation.core.data.StaffNotices
import com.starucation.core.data.StaffNoticesData
import com.starucation.core.format.plusDays
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Leave and the office's family notices in real mode (wiring step 7b): a person's own requests, a manager's team, the
 * month's calendar, a new request, a request's page with its decision, the step-up prompt, and the office's notices
 * list and one notice's page. Made-up staff names and made-up pupils ("Child One", "Child Two"). English and Arabic,
 * light and dark, and at 200% text.
 */
abstract class LeaveScreenshots(private val lang: String) {
    @get:Rule
    val compose = createComposeRule()

    private val arabic = lang == "ar"

    private fun shot(name: String, dark: Boolean, fontScale: Float, content: @Composable () -> Unit) {
        compose.setContent {
            AsTheAppDoes(fontScale) {
                StarTheme(StarThemeName.CLASSIC, familyFace = false, arabic = arabic, dark = dark) {
                    Box(Modifier.fillMaxSize().background(StarColors.canvas)) { content() }
                }
            }
        }
        compose.waitForIdle()
        val suffix = (if (fontScale > 1f) "_text200" else "") + (if (dark) "_dark" else "")
        compose.onRoot().captureRoboImage("src/test/screenshots/${name}${suffix}_$lang.png")
    }

    /** Arabic shows Western digits, as in the app. */
    @Composable
    private fun AsTheAppDoes(fontScale: Float, content: @Composable () -> Unit) {
        val base = LocalContext.current
        val current = LocalConfiguration.current
        val density = LocalDensity.current
        val config = remember { Configuration(current).apply { setLocale(withLatinDigits(locales[0])); this.fontScale = fontScale } }
        val context = remember { base.createConfigurationContext(config) }
        val registry = checkNotNull(LocalActivityResultRegistryOwner.current)
        CompositionLocalProvider(
            LocalActivityResultRegistryOwner provides registry,
            LocalContext provides context, LocalConfiguration provides config,
            LocalDensity provides Density(density.density, fontScale),
        ) { content() }
    }

    private fun leaveScreen(name: String, role: Role, dark: Boolean, fontScale: Float, form: LeaveFormState? = null, prepare: (LeaveModel) -> Unit = {}) =
        shot(name, dark, fontScale) {
            val model = remember {
                LeaveModel(ShotLeave(), CoroutineScope(Dispatchers.Unconfined), { 0L }, { TODAY }) { }.also(prepare)
            }
            LeaveContent(PaddingValues(0.dp), model, LeaveAccess(role, canWrite = true), TODAY, form)
        }

    private fun noticesScreen(name: String, dark: Boolean, fontScale: Float, prepare: (StaffNoticesModel) -> Unit = {}) =
        shot(name, dark, fontScale) {
            val model = remember {
                StaffNoticesModel(ShotNotices(), { StepUpAnswer.WrongCode }, CoroutineScope(Dispatchers.Unconfined), { 0L }) { }.also(prepare)
            }
            OfficeNoticesContent(PaddingValues(0.dp), model, OfficeAccess(Role.STAFF, listed = true, canWrite = true), TODAY)
        }

    private fun mineShot(dark: Boolean = false, fontScale: Float = 1f) = leaveScreen("real_leave_mine", Role.TEACHER, dark, fontScale)
    @Test fun mine() = mineShot()
    @Test fun mineDark() = mineShot(dark = true)
    @Test fun mineText200() = mineShot(fontScale = 2f)

    private fun teamShot(dark: Boolean = false, fontScale: Float = 1f) =
        leaveScreen("real_leave_team", Role.PRINCIPAL, dark, fontScale) { it.enter(Role.PRINCIPAL); it.show(LeaveTab.TEAM) }
    @Test fun team() = teamShot()
    @Test fun teamDark() = teamShot(dark = true)
    @Test fun teamText200() = teamShot(fontScale = 2f)

    private fun calendarShot(dark: Boolean = false, fontScale: Float = 1f) =
        leaveScreen("real_leave_calendar", Role.PRINCIPAL, dark, fontScale) { it.enter(Role.PRINCIPAL); it.show(LeaveTab.CALENDAR) }
    @Test fun calendar() = calendarShot()
    @Test fun calendarDark() = calendarShot(dark = true)
    @Test fun calendarText200() = calendarShot(fontScale = 2f)

    private fun newShot(dark: Boolean = false, fontScale: Float = 1f) = leaveScreen(
        "real_leave_new", Role.TEACHER, dark, fontScale,
        form = LeaveFormState(LeaveType.ANNUAL, TODAY.plusDays(8), TODAY.plusDays(10), "A family wedding."),
    )
    @Test fun newRequest() = newShot()
    @Test fun newRequestDark() = newShot(dark = true)
    @Test fun newRequestText200() = newShot(fontScale = 2f)

    private fun decideShot(dark: Boolean = false, fontScale: Float = 1f) =
        leaveScreen("real_leave_decide", Role.PRINCIPAL, dark, fontScale) { it.enter(Role.PRINCIPAL); it.open(TEAM_WAITING) }
    @Test fun decide() = decideShot()
    @Test fun decideDark() = decideShot(dark = true)
    @Test fun decideText200() = decideShot(fontScale = 2f)

    /** The manager tapped Approve; the platform asked for a fresh code first. */
    private fun stepUpShot(dark: Boolean = false, fontScale: Float = 1f) =
        leaveScreen("real_leave_step_up", Role.PRINCIPAL, dark, fontScale) {
            it.enter(Role.PRINCIPAL); it.open(TEAM_WAITING); it.act(LeaveAction.APPROVE, null)
        }
    @Test fun stepUp() = stepUpShot()
    @Test fun stepUpDark() = stepUpShot(dark = true)
    @Test fun stepUpText200() = stepUpShot(fontScale = 2f)

    private fun noticesShot(dark: Boolean = false, fontScale: Float = 1f) = noticesScreen("real_notices_list", dark, fontScale)
    @Test fun notices() = noticesShot()
    @Test fun noticesDark() = noticesShot(dark = true)
    @Test fun noticesText200() = noticesShot(fontScale = 2f)

    private fun noticePageShot(dark: Boolean = false, fontScale: Float = 1f) = noticesScreen("real_notice_page", dark, fontScale) { it.open(PICKUP) }
    @Test fun noticePage() = noticePageShot()
    @Test fun noticePageDark() = noticePageShot(dark = true)
    @Test fun noticePageText200() = noticePageShot(fontScale = 2f)
}

/** Made-up requests for the shots. A new request is never sent; a decision asks for step-up. */
private class ShotLeave : LeaveData {
    private val mine = listOf(
        request("leave-1", LeaveType.ANNUAL, TODAY.plusDays(20), TODAY.plusDays(24), 50, LeaveStatus.PENDING, canCancel = true),
        request("leave-2", LeaveType.SICK, TODAY.plusDays(-30), TODAY.plusDays(-30), 10, LeaveStatus.APPROVED, decidedBy = "Jordan Lee"),
        request("leave-3", LeaveType.STUDY, TODAY.plusDays(-60), TODAY.plusDays(-59), 15, LeaveStatus.REJECTED, decidedBy = "Jordan Lee"),
    )
    private val team = listOf(
        request(TEAM_WAITING, LeaveType.RELIGIOUS, TODAY.plusDays(5), TODAY.plusDays(6), 20, LeaveStatus.PENDING, employee = "Sam Taylor", canDecide = true),
        request("leave-team-2", LeaveType.ANNUAL, TODAY.plusDays(12), TODAY.plusDays(16), 50, LeaveStatus.APPROVED, employee = "Riley Chen", decidedBy = "Jordan Lee"),
    )

    override suspend fun leave(): ApiResult<List<LeaveRequest>> = ApiResult.Ok(mine)
    override suspend fun teamLeave(): ApiResult<List<LeaveRequest>> = ApiResult.Ok(team)

    override suspend fun leaveCalendar(year: Int, month: Int): ApiResult<LeaveCalendar> {
        val first = CalendarDate(TODAY.year, TODAY.month, 1)
        val last = CalendarDate(TODAY.year, TODAY.month, DAYS_IN_DECEMBER)
        val entries = listOf(
            LeaveEntry("e-1", "Sam Taylor", "Science", LeaveType.RELIGIOUS, LeaveStatus.PENDING, TODAY.plusDays(5), TODAY.plusDays(6), 20),
            LeaveEntry("e-2", "Riley Chen", "Mathematics", LeaveType.ANNUAL, LeaveStatus.APPROVED, TODAY.plusDays(12), TODAY.plusDays(16), 50),
        )
        return ApiResult.Ok(LeaveCalendar(TODAY.year, TODAY.month, first, last, wholeSchool = true, days = emptyList<LeaveDay>(), entries = entries))
    }

    override suspend fun requestLeave(request: NewLeave): ApiResult<LeaveRequest> = ApiResult.Failed(ApiError.Unexpected)
    override suspend fun actOnLeave(id: String, action: LeaveAction, comment: String?): ApiResult<LeaveRequest> =
        ApiResult.Failed(ApiError.StepUpRequired)
    override suspend fun confirmApprovalStepUp(code: String): StepUpAnswer = StepUpAnswer.WrongCode

    @Suppress("LongParameterList") // A made-up request with only the fields a shot needs.
    private fun request(
        id: String,
        type: LeaveType,
        start: CalendarDate,
        end: CalendarDate,
        tenths: Int,
        status: LeaveStatus,
        employee: String = "Alex Morgan",
        canDecide: Boolean = false,
        canCancel: Boolean = false,
        decidedBy: String? = null,
    ) = LeaveRequest(
        id = id, type = type, start = start, end = end, daysTenths = tenths,
        reason = if (canDecide) "A religious holiday with family." else null, status = status,
        decided = decidedBy?.let { start.plusDays(-3) }, comment = null, created = start.plusDays(-10),
        canDecide = canDecide, canCancel = canCancel, employee = employee, department = "Science", decidedBy = decidedBy,
    )
}

/** Made-up family notices: two pupils, an absence and a pickup change. Actions ask for step-up. */
private class ShotNotices : StaffNoticesData {
    private val absence = notice(ABSENCE, NoticeKind.ABSENCE, "Child One", TODAY, TODAY.plusDays(1)).copy(reason = AbsenceReason.ILLNESS)
    private val pickup = notice(PICKUP, NoticeKind.PICKUP, "Child Two", TODAY.plusDays(2), TODAY.plusDays(2)).copy(
        collectorName = "Casey Brook", collectorRelation = "GRANDPARENT", note = "Collecting after the music lesson.",
    )
    private val seen = notice("n-3", NoticeKind.ABSENCE, "Child One", TODAY.plusDays(6), TODAY.plusDays(6)).copy(
        status = NoticeStatus.ACKNOWLEDGED, reason = AbsenceReason.APPOINTMENT, acknowledged = TODAY, acknowledgedBy = "Jordan Lee",
    )

    override suspend fun staffNotices(from: CalendarDate, to: CalendarDate): ApiResult<StaffNotices> =
        ApiResult.Ok(StaffNotices(TODAY, from, to, listOf(absence, pickup, seen)))

    override suspend fun actOnStaffNotice(kind: NoticeKind, id: String, action: StaffNoticeAction): ApiResult<Unit> =
        ApiResult.Failed(ApiError.StepUpRequired)

    private fun notice(id: String, kind: NoticeKind, pupil: String, first: CalendarDate, last: CalendarDate) = StaffNotice(
        id = id, kind = kind, status = NoticeStatus.OPEN, firstDay = first, lastDay = last, reason = null,
        collectorName = null, collectorRelation = null, note = null, acknowledged = null, cancelled = null,
        created = TODAY.plusDays(-1), authorGrants = true, studentId = "s-$id", studentName = pupil,
        reportedBy = "Morgan Avery", reportedByRelation = "PARENT", acknowledgedBy = null,
    )
}

private const val TEAM_WAITING = "leave-team-1"
private const val ABSENCE = "n-1"
private const val PICKUP = "n-2"
private const val DAYS_IN_DECEMBER = 31
private val TODAY = CalendarDate(2026, 12, 14)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishLeaveScreenshots : LeaveScreenshots("en")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicLeaveScreenshots : LeaveScreenshots("ar")
