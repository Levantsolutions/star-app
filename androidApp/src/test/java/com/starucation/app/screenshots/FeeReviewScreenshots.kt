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
import com.starucation.app.ui.screens.FeeAccess
import com.starucation.app.ui.screens.FeeReviewsModel
import com.starucation.app.ui.screens.OfficeAccess
import com.starucation.app.ui.screens.RealApprovalsContent
import com.starucation.app.ui.screens.RealApprovalsView
import com.starucation.app.ui.screens.StaffNoticesModel
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.app.withLatinDigits
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.data.FeeDecision
import com.starucation.core.data.FeeReviewEvent
import com.starucation.core.data.FeeReviewFee
import com.starucation.core.data.FeeReviews
import com.starucation.core.data.FeeReviewsData
import com.starucation.core.data.NoticeKind
import com.starucation.core.data.StaffNoticeAction
import com.starucation.core.data.StaffNotices
import com.starucation.core.data.StaffNoticesData
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Role
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Event fee reviews in real mode (wiring step 7c, D-093): the approvals screen's fee section, one event's page, the
 * question before a reject, and the step-up prompt. A principal with `events.fees` and no family notices. Made-up
 * events with no pupils. English and Arabic, light and dark, and at 200% text.
 */
abstract class FeeReviewScreenshots(private val lang: String) {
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

    private fun feesScreen(name: String, dark: Boolean, fontScale: Float, prepare: (FeeReviewsModel) -> Unit = {}) =
        shot(name, dark, fontScale) {
            val scope = CoroutineScope(Dispatchers.Unconfined)
            val notices = remember { StaffNoticesModel(NoNotices, { StepUpAnswer.WrongCode }, scope, { 0L }) { } }
            val fees = remember {
                FeeReviewsModel(ShotFees(), { StepUpAnswer.WrongCode }, scope, { 0L }) { }.also {
                    runBlocking { it.refresh() }
                    prepare(it)
                }
            }
            val view = RealApprovalsView(
                notices = OfficeAccess(Role.PRINCIPAL, listed = false, canWrite = false),
                fees = FeeAccess(Role.PRINCIPAL, listed = true, canWrite = true),
                today = TODAY,
                zone = ZONE,
            )
            RealApprovalsContent(PaddingValues(0.dp), notices, fees, view)
        }

    private fun listShot(dark: Boolean = false, fontScale: Float = 1f) = feesScreen("real_fee_reviews_list", dark, fontScale)
    @Test fun list() = listShot()
    @Test fun listDark() = listShot(dark = true)
    @Test fun listText200() = listShot(fontScale = 2f)

    private fun pageShot(dark: Boolean = false, fontScale: Float = 1f) = feesScreen("real_fee_review_page", dark, fontScale) { it.open(TRIP) }
    @Test fun page() = pageShot()
    @Test fun pageDark() = pageShot(dark = true)
    @Test fun pageText200() = pageShot(fontScale = 2f)

    /** The principal wrote why and tapped Reject; the app asks once before sending. */
    private fun rejectShot(dark: Boolean = false, fontScale: Float = 1f) = feesScreen("real_fee_review_reject", dark, fontScale) {
        it.open(TRIP)
        it.editNote("The coach quote is out of date.")
        it.askReject()
    }
    @Test fun reject() = rejectShot()
    @Test fun rejectDark() = rejectShot(dark = true)
    @Test fun rejectText200() = rejectShot(fontScale = 2f)

    /** The principal tapped Approve; the platform asked for a fresh code first. */
    private fun stepUpShot(dark: Boolean = false, fontScale: Float = 1f) = feesScreen("real_fee_review_step_up", dark, fontScale) {
        it.open(TRIP)
        it.review(FeeDecision.APPROVE)
    }
    @Test fun stepUp() = stepUpShot()
    @Test fun stepUpDark() = stepUpShot(dark = true)
    @Test fun stepUpText200() = stepUpShot(fontScale = 2f)
}

/** Made-up events waiting for a fee review: a class trip with a raised fee, and a new club still held. Reviews ask for step-up. */
private class ShotFees : FeeReviewsData {
    private val trip = FeeReviewEvent(
        id = TRIP, title = "Science museum trip", place = "City science museum", startsAt = "2027-01-15T14:00:00Z",
        endsAt = "2027-01-15T19:00:00Z", audience = "CLASS", className = "Grade 5A", groupName = null, capacity = 30,
        fee = FeeReviewFee(amountMinor = 1500, currency = "CAD", dueOn = "2027-01-08", proposedMinor = 2500, held = false),
    )
    private val club = FeeReviewEvent(
        id = "fee-2", title = "Winter chess club", place = "Library", startsAt = "2027-01-20T20:30:00Z",
        endsAt = "2027-01-20T21:30:00Z", audience = "SCHOOL", className = null, groupName = null, capacity = null,
        fee = FeeReviewFee(amountMinor = null, currency = "CAD", dueOn = null, proposedMinor = 1000, held = true),
    )

    override suspend fun feeReviews(): ApiResult<FeeReviews> = ApiResult.Ok(FeeReviews(listOf(trip, club), truncated = true))
    override suspend fun reviewFee(id: String, decision: FeeDecision, note: String?): ApiResult<FeeDecision> =
        ApiResult.Failed(ApiError.StepUpRequired)
}

/** This principal has no family notices section; the model is never asked. */
private object NoNotices : StaffNoticesData {
    override suspend fun staffNotices(from: CalendarDate, to: CalendarDate): ApiResult<StaffNotices> = ApiResult.Failed(ApiError.Forbidden(null))
    override suspend fun actOnStaffNotice(kind: NoticeKind, id: String, action: StaffNoticeAction): ApiResult<Unit> =
        ApiResult.Failed(ApiError.Forbidden(null))
}

private const val TRIP = "fee-1"
private const val ZONE = "America/Toronto"
private val TODAY = CalendarDate(2026, 12, 14)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishFeeReviewScreenshots : FeeReviewScreenshots("en")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicFeeReviewScreenshots : FeeReviewScreenshots("ar")
