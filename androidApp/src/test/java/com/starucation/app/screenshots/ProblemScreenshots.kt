package com.starucation.app.screenshots

import android.app.Application
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import com.starucation.app.R
import com.starucation.app.ui.screens.ConcernDraft
import com.starucation.app.ui.screens.ConcernView
import com.starucation.app.ui.screens.Load
import com.starucation.app.ui.screens.ShellModel
import com.starucation.app.ui.screens.Tab
import com.starucation.core.api.ApiError
import com.starucation.core.api.ApiResult
import com.starucation.core.capability.Module
import com.starucation.core.data.SchoolDataSource
import com.starucation.core.data.SignRequest
import com.starucation.core.model.Role
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What a screen shows when something went wrong (STATE-3 to STATE-8), on the guardian's Signatures: the load problem
 * with "Try again", the note above data kept after a passing failure, and the line for an action that failed; and the
 * safeguarding concern's "may have reached the school" warning. English and Arabic, light, dark and at 200% text.
 */
abstract class ProblemScreenshots(lang: String) : ShotBase(lang) {
    private val signatures = Tab.Feature(Module.SIGNATURES)

    private fun signaturesShot(name: String, wrap: (SchoolDataSource) -> SchoolDataSource, dark: Boolean, fontScale: Float, prepare: (ShellModel) -> Unit = {}) {
        val suffix = (if (fontScale > 1f) "_text200" else "") + (if (dark) "_dark" else "")
        demo(Role.GUARDIAN, signatures, "signatures_$name$suffix", fontScale = fontScale, dark = dark, wrap = wrap, prepare = prepare)
    }

    /** No network on the first load: nothing to keep, so the problem and "Try again". */
    private fun loadProblemShot(dark: Boolean = false, fontScale: Float = 1f) = signaturesShot("load_problem", ::neverLoads, dark, fontScale)
    @Test fun loadProblem() = loadProblemShot()
    @Test fun loadProblemDark() = loadProblemShot(dark = true)
    @Test fun loadProblemText200() = loadProblemShot(fontScale = 2f)

    /** Loaded once, then the screen's own refresh could not reach the service: the list stays, with the note above it. */
    private fun keptShot(dark: Boolean = false, fontScale: Float = 1f) =
        signaturesShot("kept", ::loadsOnce, dark, fontScale) { runBlocking { it.refreshSignRequests() } }
    @Test fun kept() = keptShot()
    @Test fun keptDark() = keptShot(dark = true)
    @Test fun keptText200() = keptShot(fontScale = 2f)

    /** "Sign" tapped with no network: the list stays and the action's own problem shows above it. */
    private fun actionFailedShot(dark: Boolean = false, fontScale: Float = 1f) =
        signaturesShot("action_failed", ::signingFails, dark, fontScale) { model ->
            runBlocking { model.refreshSignRequests() }
            val open = (model.state.value.signRequests as Load.Ready<List<SignRequest>>).value.first { !it.signed }
            model.sign(open.id)
        }
    @Test fun actionFailed() = actionFailedShot()
    @Test fun actionFailedDark() = actionFailedShot(dark = true)
    @Test fun actionFailedText200() = actionFailedShot(fontScale = 2f)

    /**
     * A send with no clear answer: the warning and "I have checked: send it again" (STATE-8, D-126). Never any concern
     * text in a screenshot, so the words are emptied after the send is marked unsure; the mark stays with the draft.
     */
    private fun concernUnsureShot(name: String, dark: Boolean = false, fontScale: Float = 1f) {
        ConcernDraft.update("x")
        ConcernDraft.markUnsure()
        ConcernDraft.update("")
        try {
            // Scrolled to the button, so the warning above it shows at 200% text too.
            concernShot(name, ConcernView.FORM, dark = dark, fontScale = fontScale) {
                compose.onNode(hasText(context().getString(R.string.concern_send_checked)) and hasClickAction()).performScrollTo()
            }
        } finally {
            ConcernDraft.clear()
            com.starucation.app.settleComposeState()
        }
    }
    @Test fun concernUnsure() = concernUnsureShot("concern_unsure")
    @Test fun concernUnsureDark() = concernUnsureShot("concern_unsure_dark", dark = true)
    @Test fun concernUnsureText200() = concernUnsureShot("concern_unsure_text200", fontScale = 2f)
}

private fun neverLoads(inner: SchoolDataSource): SchoolDataSource = object : SchoolDataSource by inner {
    override suspend fun documentsToSign(): ApiResult<List<SignRequest>> = ApiResult.Failed(ApiError.Offline)
}

private fun loadsOnce(inner: SchoolDataSource): SchoolDataSource = object : SchoolDataSource by inner {
    private var loaded = false
    override suspend fun documentsToSign(): ApiResult<List<SignRequest>> =
        if (loaded) ApiResult.Failed(ApiError.ServiceUnreachable) else inner.documentsToSign().also { loaded = true }
}

private fun signingFails(inner: SchoolDataSource): SchoolDataSource = object : SchoolDataSource by inner {
    override suspend fun sign(id: String): ApiResult<Unit> = ApiResult.Failed(ApiError.Offline)
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishProblemScreenshots : ProblemScreenshots("en")

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicProblemScreenshots : ProblemScreenshots("ar")
