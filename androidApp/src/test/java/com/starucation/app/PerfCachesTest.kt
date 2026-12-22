package com.starucation.app

import android.app.Application
import android.graphics.Bitmap
import com.starucation.app.ui.screens.previewOf
import com.starucation.app.update.FileConfigStore
import com.starucation.core.update.ConfigVersion
import com.starucation.core.update.StoredConfig
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** B6 (PERF-5, PERF-7): the config store reads its files once and follows every change; the photo preview is small. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PerfCachesTest {
    private val app = RuntimeEnvironment.getApplication()

    private fun fresh(): FileConfigStore {
        File(app.filesDir, "config").deleteRecursively()
        return FileConfigStore(app)
    }

    private fun bundle(seq: Long) = StoredConfig(ConfigVersion(1, seq), "{\"seq\":$seq}", null)

    @Test
    fun theStoredBundleIsReadOnceAndFollowsCommitAndRollback() {
        val store = fresh()
        assertNull(store.current())
        store.commit(bundle(1))
        val first = store.current()
        assertEquals(ConfigVersion(1, 1), first?.version)
        // Read again without a change: the same kept copy, no new read.
        assertSame(first, store.current())
        store.commit(bundle(2))
        val second = store.current()
        assertNotSame(first, second)
        assertEquals(ConfigVersion(1, 2), second?.version)
        assertEquals(ConfigVersion(1, 2), store.rollback())
        assertEquals(ConfigVersion(1, 1), store.current()?.version)
        // A second store on the same files (the next start) reads what the first one wrote.
        assertEquals(ConfigVersion(1, 1), FileConfigStore(app).current()?.version)
    }

    @Test
    fun theStateIsKeptAndFollowsEveryChange() {
        val store = fresh()
        val before = store.state
        assertSame(before, store.state)
        store.updateState { it.copy(failedStarts = 2, blocked = setOf(ConfigVersion(1, 9))) }
        assertEquals(2, store.state.failedStarts)
        assertEquals(setOf(ConfigVersion(1, 9)), store.state.blocked)
        assertEquals(2, FileConfigStore(app).state.failedStarts)
    }

    @Test
    fun thePreviewIsDecodedSmallNotAtFullSize() {
        val photo = Bitmap.createBitmap(2048, 1536, Bitmap.Config.ARGB_8888)
        val bytes = ByteArrayOutputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 80, it); it.toByteArray() }
        val preview = previewOf(bytes)!!
        val longest = maxOf(preview.width, preview.height)
        assertTrue(longest in 512..1024, "longest side $longest")
        // A small photo is not made smaller.
        val small = Bitmap.createBitmap(600, 400, Bitmap.Config.ARGB_8888)
        val smallBytes = ByteArrayOutputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 80, it); it.toByteArray() }
        assertEquals(600, previewOf(smallBytes)!!.width)
    }
}
