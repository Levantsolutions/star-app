package com.starucation.app.ui.screens

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.starucation.app.R
import com.starucation.app.platform.AndroidScratchFiles
import com.starucation.app.platform.PhotoPrep
import com.starucation.app.ui.components.Notice
import com.starucation.app.ui.components.NoticeTone
import com.starucation.app.ui.components.QuietButton
import com.starucation.app.ui.components.SecondaryButton
import com.starucation.app.ui.theme.StarColors
import com.starucation.app.ui.theme.StarSpace
import com.starucation.core.expenses.ReceiptFile
import com.starucation.core.expenses.ReceiptLimits
import com.starucation.core.expenses.ReceiptType
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Why a picked file was not taken. The person is told about "that file", never by its name. */
internal enum class ReceiptRefusal { TYPE, SIZE, UNREADABLE, COUNT, TOTAL }

/** What the files are for: a claim's receipts, or a message's attachments (step 10a). Only the words differ. */
internal enum class FileUse { RECEIPTS, ATTACHMENTS }

internal sealed interface PickedReceipt {
    class Taken(val file: ReceiptFile) : PickedReceipt
    class Refused(val why: ReceiptRefusal) : PickedReceipt
}

/**
 * Reads one picked file into memory, in the order the liaison approved for step 7a:
 * 1. the type from the file's own first bytes (never its name or the type the picker reports), against the types taken;
 * 2. every image goes through [PhotoPrep] (D-112): decoded and re-encoded, so its location and other metadata never
 *    leave the phone. A JPEG, PNG or WebP stays its own type; a HEIC or HEIF photo becomes a JPEG. A PDF is kept as
 *    sent, and the field says so before it goes up;
 * 3. the size of the bytes that will actually be sent.
 * Nothing is written to disk: the bytes stay in memory until sent or dropped.
 */
internal fun readReceipt(context: Context, uri: Uri, limits: ReceiptLimits): PickedReceipt {
    val resolver = context.contentResolver
    return try {
        val head = resolver.openInputStream(uri)?.use { readUpTo(it, HEAD_BYTES) } ?: return PickedReceipt.Refused(ReceiptRefusal.UNREADABLE)
        val intake = limits.intake(head, HEIF_DECODES) ?: return PickedReceipt.Refused(ReceiptRefusal.TYPE)
        var type = when (intake) {
            ReceiptLimits.Intake.Document -> ReceiptType.PDF
            is ReceiptLimits.Intake.Image -> intake.sendAs
        }
        var bytes = when (intake) {
            is ReceiptLimits.Intake.Image -> PhotoPrep.prepare(context, uri, intake.sendAs)
            ReceiptLimits.Intake.Document -> {
                // One byte past the limit is enough to know the file is too large, without reading all of it.
                val cap = (limits.maxBytes + 1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                resolver.openInputStream(uri)?.use { readUpTo(it, cap) }
            }
        } ?: return PickedReceipt.Refused(ReceiptRefusal.UNREADABLE)
        // A PNG photo kept lossless can be too large even at 2,048 px; it then goes up as a JPEG, re-encoded the same way.
        if (type == ReceiptType.PNG && !limits.fits(bytes) && ReceiptType.JPEG in limits.types) {
            PhotoPrep.prepare(context, uri, ReceiptType.JPEG)?.let { bytes = it; type = ReceiptType.JPEG }
        }
        if (!limits.fits(bytes)) return PickedReceipt.Refused(ReceiptRefusal.SIZE)
        val file = ReceiptFile(bytes, type)
        if (limits.sendable(file)) PickedReceipt.Taken(file) else PickedReceipt.Refused(ReceiptRefusal.UNREADABLE)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (ignored: Exception) {
        // A file the provider will not open, or one that went away: said as "could not be read", never with its name.
        PickedReceipt.Refused(ReceiptRefusal.UNREADABLE)
    }
}

/** HEIC and HEIF decode from Android 9 on; Android 8.x neither offers nor takes them. */
private val HEIF_DECODES = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

private fun readUpTo(input: InputStream, limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(BUFFER_BYTES)
    while (out.size() < limit) {
        val n = input.read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}

/** The receipt's kind as people know it; the same in every language. */
internal fun ReceiptType.label(): String = when (this) {
    ReceiptType.PDF -> "PDF"
    ReceiptType.JPEG -> "JPEG"
    ReceiptType.PNG -> "PNG"
    ReceiptType.WEBP -> "WebP"
}

/**
 * The receipts of a claim being made or changed, or a message's attachments ([use]): one row each ("Receipt 1 · PDF",
 * never a file name) with Remove, then "Choose a file" through the system's document picker, which needs no
 * permission. The camera is offered only in the demo ([camera]). [held] lives in the caller's plain state, so nothing of
 * it is saved or outlives the screen.
 */
@Composable
internal fun ReceiptsField(
    held: List<ReceiptFile>, onChange: (List<ReceiptFile>) -> Unit, limits: ReceiptLimits, camera: Boolean, enabled: Boolean,
    use: FileUse = FileUse.RECEIPTS,
    onReading: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refusal by remember { mutableStateOf<ReceiptRefusal?>(null) }
    var reading by remember { mutableStateOf(false) }
    val current by rememberUpdatedState(held)
    val change by rememberUpdatedState(onChange)
    val readingNow by rememberUpdatedState(onReading)

    fun take(uri: Uri, afterRead: () -> Unit) {
        reading = true
        readingNow(true)
        scope.launch {
            // The caller hears when the read ends, even when it is cancelled (the field left the screen), so a send
            // never waits on a read that will not finish.
            val picked = try { withContext(Dispatchers.IO) { readReceipt(context, uri, limits) } } finally {
                afterRead(); reading = false; readingNow(false)
            }
            when {
                picked is PickedReceipt.Refused -> refusal = picked.why
                !limits.roomFor(current.size) -> refusal = ReceiptRefusal.COUNT
                picked is PickedReceipt.Taken && !limits.fitsTogether(current + picked.file) -> refusal = ReceiptRefusal.TOTAL
                picked is PickedReceipt.Taken -> { refusal = null; change(current + picked.file) }
            }
        }
    }

    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) take(uri) { } }
    // The demo's camera: the shot goes to the app's scratch folder and is deleted as soon as it is read.
    val files = remember { AndroidScratchFiles(context.applicationContext) }
    val scratch = remember { AndroidScratchFiles.scratch(context) }
    var capture by remember { mutableStateOf<String?>(null) }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val name = capture ?: return@rememberLauncherForActivityResult
        capture = null
        if (taken) take(files.uriFor(name)) { scratch.done(name) } else scratch.done(name)
    }
    DisposableEffect(Unit) { onDispose { scratch.sweep() } }

    Column(verticalArrangement = Arrangement.spacedBy(StarSpace.sm)) {
        held.forEachIndexed { i, file ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                val row = if (use == FileUse.ATTACHMENTS) R.string.inbox_attachment_row else R.string.expenses_receipt_row
                Text(stringResource(row, i + 1, file.type.label()), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                val name = stringResource(if (use == FileUse.ATTACHMENTS) R.string.cd_remove_attachment else R.string.cd_remove_receipt, i + 1)
                QuietButton(stringResource(R.string.expenses_remove_receipt), {
                    if (enabled) { refusal = null; change(current.filterIndexed { j, _ -> j != i }) }
                }, modifier = Modifier.semantics { contentDescription = name }, enabled = enabled)
            }
        }
        // A PDF goes up as it is (D-112): a scan may carry details, so the person hears it before sending.
        if (held.any { it.type == ReceiptType.PDF }) Notice(stringResource(R.string.files_pdf_as_is), NoticeTone.INFO)
        refusal?.let { Notice(refusalText(it, use), NoticeTone.ERROR) }
        if (limits.roomFor(held.size)) {
            SecondaryButton(stringResource(if (use == FileUse.ATTACHMENTS) R.string.inbox_attach_file else R.string.expenses_choose_file), {
                if (enabled && !reading) {
                    try {
                        choose.launch(limits.mimeTypes(HEIF_DECODES).toTypedArray())
                    } catch (ignored: ActivityNotFoundException) {
                        refusal = ReceiptRefusal.UNREADABLE
                    }
                }
            })
            if (camera) {
                SecondaryButton(stringResource(R.string.photo_take), {
                    if (enabled && !reading) {
                        val name = scratch.newCapture()
                        capture = name
                        try { takePicture.launch(files.uriFor(name)) } catch (ignored: ActivityNotFoundException) {
                            scratch.done(name); capture = null; refusal = ReceiptRefusal.UNREADABLE
                        }
                    }
                })
            }
        } else {
            Text(stringResource(countText(use)), style = MaterialTheme.typography.bodySmall, color = StarColors.textMuted)
        }
    }
}

@Composable
private fun refusalText(why: ReceiptRefusal, use: FileUse): String = stringResource(
    when (why) {
        ReceiptRefusal.TYPE -> R.string.expenses_file_type
        ReceiptRefusal.SIZE -> R.string.expenses_file_size
        ReceiptRefusal.UNREADABLE -> R.string.expenses_file_unreadable
        ReceiptRefusal.COUNT -> countText(use)
        ReceiptRefusal.TOTAL -> R.string.inbox_files_total
    }
)

private fun countText(use: FileUse): Int = if (use == FileUse.ATTACHMENTS) R.string.inbox_files_count else R.string.expenses_file_count

private const val HEAD_BYTES = 16
private const val BUFFER_BYTES = 16 * 1024
