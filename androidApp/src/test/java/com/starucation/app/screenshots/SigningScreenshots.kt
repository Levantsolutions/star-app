package com.starucation.app.screenshots

import com.starucation.app.StarTestRunner
import android.app.Application
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.starucation.app.SigningFixtures
import com.starucation.app.platform.SignPages
import com.starucation.app.ui.screens.SigningContent
import com.starucation.app.ui.screens.SigningModel
import com.starucation.app.ui.screens.SigningView
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarLightColors
import com.starucation.app.ui.theme.StarTheme
import com.starucation.app.ui.theme.StarThemeName
import com.starucation.app.withLatinDigits
import com.starucation.core.api.StepUpAnswer
import com.starucation.core.data.SignValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Signing in real mode (wiring step 8c-2, D-097): the list, one envelope's page with its document, the part to fill in
 * with the consent ticked, and the step-up prompt after Sign. Made-up envelopes and demo names only; the signature is
 * typed ("Parent One"), never drawn. The document is a blank page with grey lines. English and Arabic, light and dark,
 * and at 200% text.
 */
abstract class SigningScreenshots(private val lang: String) {
    @get:Rule
    val compose = createComposeRule()

    private val arabic = lang == "ar"

    private fun shot(name: String, dark: Boolean, fontScale: Float, prepare: (SigningModel) -> Unit, scrollTo: String?) {
        compose.setContent {
            AsTheAppDoes(fontScale) {
                StarTheme(StarThemeName.CLASSIC, familyFace = false, arabic = arabic, dark = dark) {
                    Box(Modifier.fillMaxSize().background(StarColors.canvas)) {
                        val signing = remember {
                            SigningModel(SigningFixtures.Fake(), { StepUpAnswer.WrongCode }, CoroutineScope(Dispatchers.Unconfined), { 0L }) { }
                                .also {
                                    runBlocking { it.refreshList() }
                                    prepare(it)
                                }
                        }
                        SigningContent(PaddingValues(0.dp), signing, SigningView(reads = true, zone = ZONE), focus = null) { FakePages }
                    }
                }
            }
        }
        compose.waitForIdle()
        if (scrollTo != null) {
            compose.onNode(hasScrollToKeyAction()).performScrollToKey(scrollTo)
            compose.waitForIdle()
        }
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

    /** Opened, both pages drawn and shown, the name typed and the consent ticked: Sign is on. */
    private fun filled(m: SigningModel) {
        m.open(SigningFixtures.ID)
        m.rendered(2)
        m.pageShown(1)
        m.pageShown(2)
        m.setValue("sig", SignValue.Typed("Parent One"))
        m.agree(true)
    }

    private fun listShot(dark: Boolean = false, fontScale: Float = 1f) = shot("real_signing_list", dark, fontScale, {}, null)
    @Test fun list() = listShot()
    @Test fun listDark() = listShot(dark = true)
    @Test fun listText200() = listShot(fontScale = 2f)

    private fun pageShot(dark: Boolean = false, fontScale: Float = 1f) =
        shot("real_signing_page", dark, fontScale, { it.open(SigningFixtures.ID) }, null)
    @Test fun page() = pageShot()
    @Test fun pageDark() = pageShot(dark = true)
    @Test fun pageText200() = pageShot(fontScale = 2f)

    private fun fillShot(dark: Boolean = false, fontScale: Float = 1f) = shot("real_signing_fill", dark, fontScale, ::filled, "consent")
    @Test fun fill() = fillShot()
    @Test fun fillDark() = fillShot(dark = true)
    @Test fun fillText200() = fillShot(fontScale = 2f)

    /** The person tapped Sign; the platform asked for a fresh code first. */
    private fun stepUpShot(dark: Boolean = false, fontScale: Float = 1f) = shot("real_signing_step_up", dark, fontScale, {
        filled(it)
        it.sign()
    }, null)
    @Test fun stepUp() = stepUpShot()
    @Test fun stepUpDark() = stepUpShot(dark = true)
    @Test fun stepUpText200() = stepUpShot(fontScale = 2f)
}

/** Two blank A4-shaped pages with grey lines in place of text. Nothing real is drawn. Also drawn by RealScreens. */
internal object FakePages : SignPages {
    override val count = 2
    override fun aspect(index: Int) = 1.414f
    override suspend fun render(index: Int, widthPx: Int): Bitmap {
        val height = (widthPx * aspect(index)).toInt()
        val bitmap = Bitmap.createBitmap(widthPx, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(StarLightColors.surface.toArgb())
        val paint = Paint().apply { color = StarLightColors.line.toArgb() }
        val margin = widthPx / 10f
        var y = height / 10f
        var line = 0
        while (y < height * 0.6f) {
            val end = if (line % 4 == 3) widthPx * 0.55f else widthPx - margin
            canvas.drawRect(margin, y, end, y + height / 120f, paint)
            y += height / 30f
            line++
        }
        return bitmap
    }
    override fun close() = Unit
}

private const val ZONE = "America/Toronto"

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "en-w412dp-h915dp-xhdpi")
class EnglishSigningScreenshots : SigningScreenshots("en")

@RunWith(StarTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "ar-w412dp-h915dp-xhdpi")
class ArabicSigningScreenshots : SigningScreenshots("ar")
