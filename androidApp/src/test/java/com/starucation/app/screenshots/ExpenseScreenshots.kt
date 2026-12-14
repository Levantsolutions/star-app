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
import com.starucation.app.ui.screens.ExpenseAccess
import com.starucation.app.ui.screens.ExpensesContent
import com.starucation.app.ui.screens.ExpensesModel
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.app.withLatinDigits
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.data.ClaimDecision
import com.starucation.core.data.ClaimReceipt
import com.starucation.core.data.ClaimStep
import com.starucation.core.data.ExpenseCategory
import com.starucation.core.data.ExpenseClaim
import com.starucation.core.data.ExpenseClaims
import com.starucation.core.data.ExpenseStatus
import com.starucation.core.data.ExpensesData
import com.starucation.core.data.NewExpenseClaim
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptLimits
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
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
 * Expense claims in real mode (wiring step 7a): a claim sent back for changes, an approver's queue, the approver's
 * claim page with its decision, and the step-up prompt before a decision is sent. The demo has no approver's queue, so
 * these draw from made-up claims here: made-up staff names, no pupil, no receipt contents. English and Arabic, light
 * and dark, and at 200% text, where the cards and buttons reflow.
 */
abstract class ExpenseScreenshots(private val lang: String) {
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
        compose.onRoot().captureRoboImage("src/test/screenshots/real_expenses_${name}${suffix}_$lang.png")
    }

    /** Arabic shows Western digits, as in the app; the activity's result registry is handed on for the file picker. */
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

    private fun screen(name: String, role: Role, dark: Boolean, fontScale: Float, focus: String?, prepare: (ExpensesModel) -> Unit = {}) =
        shot(name, dark, fontScale) {
            val model = remember {
                ExpensesModel(ShotExpenses(), CoroutineScope(Dispatchers.Unconfined), { 0L }) { }.also(prepare)
            }
            ExpensesContent(PaddingValues(0.dp), model, ExpenseAccess(role, canWrite = true, camera = false), TODAY, focus)
        }

    private fun sentBackShot(dark: Boolean = false, fontScale: Float = 1f) = screen("sent_back", Role.TEACHER, dark, fontScale, SENT_BACK)
    @Test fun sentBack() = sentBackShot()
    @Test fun sentBackDark() = sentBackShot(dark = true)
    @Test fun sentBackText200() = sentBackShot(fontScale = 2f)

    private fun queueShot(dark: Boolean = false, fontScale: Float = 1f) = screen("queue", Role.PRINCIPAL, dark, fontScale, null) { it.showQueue(true) }
    @Test fun queue() = queueShot()
    @Test fun queueDark() = queueShot(dark = true)
    @Test fun queueText200() = queueShot(fontScale = 2f)

    private fun decideShot(dark: Boolean = false, fontScale: Float = 1f) = screen("decide", Role.PRINCIPAL, dark, fontScale, WAITING)
    @Test fun decide() = decideShot()
    @Test fun decideDark() = decideShot(dark = true)
    @Test fun decideText200() = decideShot(fontScale = 2f)

    /** The approver tapped Approve; the platform asked for a fresh code first. */
    private fun stepUpShot(dark: Boolean = false, fontScale: Float = 1f) =
        screen("step_up", Role.PRINCIPAL, dark, fontScale, null) { it.open(WAITING); it.decide(ClaimDecision.APPROVED, null) }
    @Test fun stepUp() = stepUpShot()
    @Test fun stepUpDark() = stepUpShot(dark = true)
    @Test fun stepUpText200() = stepUpShot(fontScale = 2f)
}

/** Made-up claims for the shots. Writes are never reached, except a decision, which asks for step-up. */
private class ShotExpenses : ExpensesData {
    private val materials = ExpenseCategory("k-mat", "Materials")
    private val travel = ExpenseCategory("k-trv", "Travel")

    private val sentBack = ExpenseClaim(
        id = SENT_BACK, title = "Glue sticks for the art club", amount = cad(1299), category = materials.name,
        incurred = CalendarDate(2026, 12, 1), status = ExpenseStatus.ADJUSTMENT_REQUESTED, number = 14,
        description = "For the Thursday art club.", mine = true,
        adjustmentNote = "Please add the second page of the receipt.",
        receipts = listOf(ClaimReceipt("d-1", cad(1299), null)), receiptsAmount = cad(1299),
        steps = listOf(ClaimStep(1, "Head of department", "ADJUSTMENT_REQUESTED", CalendarDate(2026, 12, 3), "Please add the second page of the receipt.", "Jordan Lee")),
        submitted = CalendarDate(2026, 12, 2), categoryId = materials.id,
    )
    private val waiting = ExpenseClaim(
        id = WAITING, title = "Poster board for the science fair", amount = cad(4550), category = materials.name,
        incurred = CalendarDate(2026, 12, 4), status = ExpenseStatus.IN_REVIEW, number = 15, mine = false, claimant = "Sam Taylor",
        receipts = listOf(ClaimReceipt("d-2", cad(3000), null), ClaimReceipt("d-3", cad(1550), null)), receiptsAmount = cad(4550),
        steps = listOf(
            ClaimStep(1, "Head of department", "APPROVED", CalendarDate(2026, 12, 5), null, "Jordan Lee"),
            ClaimStep(2, "Principal", "PENDING", null, null, null),
        ),
        currentStep = "step-2", submitted = CalendarDate(2026, 12, 4), categoryId = materials.id,
    )
    private val bus = ExpenseClaim(
        id = "claim-bus", title = "Bus tickets for the museum visit", amount = cad(8800), category = travel.name,
        incurred = CalendarDate(2026, 12, 3), status = ExpenseStatus.SUBMITTED, number = 16, mine = false, claimant = "Riley Chen",
        currentStep = "step-1",
    )

    override suspend fun expenses(): ApiResult<ExpenseClaims> =
        ApiResult.Ok(ExpenseClaims(listOf(sentBack), listOf(materials, travel), "CAD", canApprove = true, mineCount = 1, queueCount = 2))

    override suspend fun expenseQueue(): ApiResult<ExpenseClaims> =
        ApiResult.Ok(ExpenseClaims(listOf(waiting, bus), listOf(materials, travel), "CAD", canApprove = true, mineCount = 1, queueCount = 2))

    override suspend fun expenseClaim(id: String): ApiResult<ExpenseClaim> =
        listOf(sentBack, waiting, bus).firstOrNull { it.id == id }?.let { ApiResult.Ok(it) } ?: ApiResult.Failed(ApiError.NotFound)

    override fun receiptLimits(): ReceiptLimits = ReceiptLimits.CONTRACT
    override suspend fun uploadReceipt(file: ReceiptFile): ApiResult<String> = ApiResult.Failed(ApiError.Unexpected)
    override suspend fun createClaim(claim: NewExpenseClaim, receiptIds: List<String>): ApiResult<ExpenseClaim> = ApiResult.Failed(ApiError.Unexpected)
    override suspend fun replaceReceipts(id: String, receiptIds: List<String>): ApiResult<ExpenseClaim> = ApiResult.Failed(ApiError.Unexpected)
    override suspend fun submitClaim(id: String): ApiResult<ExpenseClaim> = ApiResult.Failed(ApiError.Unexpected)
    override suspend fun decideClaim(id: String, decision: ClaimDecision, comment: String?): ApiResult<ExpenseClaim> =
        ApiResult.Failed(ApiError.StepUpRequired)
    override suspend fun confirmClaimStepUp(code: String): StepUpAnswer = StepUpAnswer.WrongCode

    private fun cad(minor: Long) = Money(minor, "CAD")
}

private const val SENT_BACK = "claim-sent-back"
private const val WAITING = "claim-waiting"
private val TODAY = CalendarDate(2026, 12, 7)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishExpenseScreenshots : ExpenseScreenshots("en")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicExpenseScreenshots : ExpenseScreenshots("ar")
