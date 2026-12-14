package com.starucation.app.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.toArgb
import com.starucation.app.ui.theme.StarLightColors
import java.io.Closeable
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The pages of a document to sign, drawn one at a time (wiring step 8c-2, D-097). [count] is the number of pages,
 * [aspect] a page's height over its width, and [render] draws one page (from 0) [widthPx] wide on white paper.
 */
interface SignPages : Closeable {
    val count: Int
    fun aspect(index: Int): Float
    suspend fun render(index: Int, widthPx: Int): Bitmap?
}

/**
 * Opens a document's bytes for drawing without leaving it on disk. On API 30 and above the bytes go into an anonymous
 * memory file (memfd_create): nothing touches storage. On API 26 to 29, PdfRenderer needs a seekable file, so the bytes
 * go into a file with a random name in `cache/sign-view/`, which is deleted as soon as the renderer holds it open (and in
 * `finally` if anything fails), and the whole folder is emptied at every app start and sign-out ([sweep]). Cache is never
 * backed up or transferred (data_extraction_rules.xml, allowBackup=false), and the file is never given to another app:
 * no FileProvider path covers it, and there is no share or "open with".
 */
object SignView {
    /** The folder for API 26 to 29 only. */
    const val DIR = "sign-view"

    /** Opens [bytes]; null when the document cannot be drawn (not a PDF, protected, or damaged). */
    suspend fun open(context: Context, bytes: ByteArray): SignPages? = withContext(Dispatchers.IO) {
        var fd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        try {
            fd = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) inMemory(bytes) else viaCache(context, bytes)
            renderer = PdfRenderer(fd)
            RendererPages(renderer)
        } catch (ignored: Exception) {
            // The renderer owns the descriptor once made; before that, the descriptor is closed here.
            runCatching { renderer?.close() ?: fd?.close() }
            null
        }
    }

    /** Empties `cache/sign-view/`. Called at app start and on sign-out; harmless when it does not exist. */
    fun sweep(context: Context) {
        File(context.cacheDir, DIR).deleteRecursively()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun inMemory(bytes: ByteArray): ParcelFileDescriptor {
        val fd: FileDescriptor = Os.memfd_create("sign-view", 0)
        try {
            FileOutputStream(fd).write(bytes)
            Os.lseek(fd, 0, OsConstants.SEEK_SET)
            return ParcelFileDescriptor.dup(fd)
        } finally {
            Os.close(fd)
        }
    }

    private fun viaCache(context: Context, bytes: ByteArray): ParcelFileDescriptor {
        val dir = File(context.cacheDir, DIR).apply { mkdirs() }
        // A random name: never the document's title, file name or id.
        val file = File(dir, UUID.randomUUID().toString())
        try {
            FileOutputStream(file).use { it.write(bytes) }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        } finally {
            // The open descriptor keeps the bytes readable; the name is gone at once.
            file.delete()
        }
    }
}

/** PdfRenderer draws one page at a time, so every use goes through one lock on one thread. */
@OptIn(ExperimentalCoroutinesApi::class)
private class RendererPages(private val renderer: PdfRenderer) : SignPages {
    private val lock = Mutex()
    private val one = Dispatchers.IO.limitedParallelism(1)
    private val closer = CoroutineScope(SupervisorJob())
    @Volatile private var closed = false
    private val aspects: FloatArray = FloatArray(renderer.pageCount) { i ->
        renderer.openPage(i).use { p -> if (p.width > 0) p.height.toFloat() / p.width else 1f }
    }

    override val count: Int = renderer.pageCount

    override fun aspect(index: Int): Float = aspects.getOrElse(index) { 1f }

    override suspend fun render(index: Int, widthPx: Int): Bitmap? {
        val caller = currentCoroutineContext().job
        return withContext(one) { lock.withLock { draw(index, widthPx, caller) } }
    }

    /** Draws one page; a page whose caller has gone is recycled at once rather than left for the collector. */
    private fun draw(index: Int, widthPx: Int, caller: Job): Bitmap? {
        if (closed || index !in 0 until count || widthPx <= 0 || !caller.isActive) return null
        val width = widthPx.coerceAtMost(MAX_WIDTH_PX)
        val height = (width * aspect(index)).toInt().coerceIn(1, MAX_HEIGHT_PX)
        val bitmap = runCatching { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return null
        val drawn = runCatching {
            Canvas(bitmap).drawColor(PAPER)
            renderer.openPage(index).use { it.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
        }.isSuccess
        if (drawn && caller.isActive) return bitmap
        bitmap.recycle()
        return null
    }

    override fun close() {
        // Closed on the renderer's own thread under the lock, after any page being drawn; never blocks the caller.
        closed = true
        closer.launch(one) { lock.withLock { runCatching { renderer.close() } } }
    }

    private companion object {
        const val MAX_WIDTH_PX = 1600
        const val MAX_HEIGHT_PX = 4000
        /** Paper is the light theme's surface token in either theme, as the web shows a document. */
        val PAPER: Int = StarLightColors.surface.toArgb()
    }
}
