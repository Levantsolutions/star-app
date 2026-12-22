package com.starucation.app.ui.screens

import com.starucation.app.ui.theme.StarColors
import androidx.compose.foundation.border
import com.starucation.app.ui.theme.StarRadius
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import android.content.ActivityNotFoundException
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.starucation.app.R
import com.starucation.app.platform.AndroidScratchFiles
import com.starucation.app.platform.PhotoPrep
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.PrimaryButton
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SecondaryButton
import com.starucation.app.ui.theme.StarSpace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Take or choose one photo, see it, then send or cancel. The photo is made clean (re-encoded, no
 * metadata) and held only in memory: never in the gallery, never in the cache, never in saved state
 * (plain remember, not rememberSaveable). The camera's file is deleted as soon as it is read or the
 * capture is cancelled, and any leftover when this leaves the screen. Callers put this on a
 * [com.starucation.app.ui.components.SecureWindow] screen. [initialPhoto] is for screenshot tests only: a clean,
 * made-up picture shown as if just taken; the app itself always starts with no photo.
 */
@Composable
fun PhotoPicker(
    sendLabel: String,
    onSend: (ByteArray, (Boolean) -> Unit) -> Unit,
    onCancel: () -> Unit,
    initialPhoto: ByteArray? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val files = remember { AndroidScratchFiles(context.applicationContext) }
    val scratch = remember { AndroidScratchFiles.scratch(context) }
    var capture by remember { mutableStateOf<String?>(null) }
    var photo by remember { mutableStateOf(initialPhoto) }
    var preview by remember { mutableStateOf(initialPhoto?.let { previewOf(it)?.asImageBitmap() }) }
    var failed by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }

    fun clear() { photo = null; preview = null }

    fun load(uri: Uri, afterRead: () -> Unit) {
        scope.launch {
            val clean = try { withContext(Dispatchers.Default) { PhotoPrep.prepare(context, uri) } } finally { afterRead() }
            failed = clean == null
            photo = clean
            // Decoded off the main thread and only as large as the preview needs (PERF-7).
            preview = clean?.let { withContext(Dispatchers.Default) { previewOf(it) }?.asImageBitmap() }
        }
    }

    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val name = capture ?: return@rememberLauncherForActivityResult
        capture = null
        if (taken) load(files.uriFor(name)) { scratch.done(name) } else scratch.done(name)
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) load(uri) { }
    }
    // Leaving the screen drops the photo and deletes any file the camera left.
    DisposableEffect(Unit) { onDispose { clear(); scratch.sweep() } }

    Column(verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
        if (failed) Notice(stringResource(R.string.photo_unreadable), NoticeTone.ERROR)
        val image = preview
        if (image == null) {
            PrimaryButton(stringResource(R.string.photo_take), {
                val name = scratch.newCapture()
                capture = name
                try { takePicture.launch(files.uriFor(name)) } catch (ignored: ActivityNotFoundException) {
                    scratch.done(name); capture = null; failed = true
                }
            })
            SecondaryButton(stringResource(R.string.photo_choose), {
                pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            })
            QuietButton(stringResource(R.string.cancel), { clear(); onCancel() })
        } else {
            Image(
                image, contentDescription = stringResource(R.string.photo_preview), contentScale = ContentScale.Fit,
                // A thin edge, so a white receipt or page still shows where the photo ends.
                modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).clip(RoundedCornerShape(StarRadius.xl))
                    .border(1.dp, StarColors.divider, RoundedCornerShape(StarRadius.xl)),
            )
            PrimaryButton(sendLabel, {
                val bytes = photo ?: return@PrimaryButton
                sending = true
                onSend(bytes) { sent -> sending = false; if (sent) clear() }
            }, enabled = !sending)
            SecondaryButton(stringResource(R.string.photo_retake), { clear() })
            QuietButton(stringResource(R.string.cancel), { clear(); onCancel() })
        }
    }
}

/** The longest side of the preview's decoded picture: about 320 dp on the densest phones, never the full photo. */
private const val PREVIEW_MAX_PX = 1024

/** Decodes [bytes] for the preview at a power-of-two reduction so its longest side is at most [PREVIEW_MAX_PX]. */
internal fun previewOf(bytes: ByteArray): android.graphics.Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PREVIEW_MAX_PX) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}
