package com.starucation.app

import android.app.Application
import android.os.Looper
import com.starucation.app.ui.components.CutGuard
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** The private fields' Cut guard (D-140, D-228): a refused cut deletes nothing, in either order of its two halves. */
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
class CutGuardTest {
    private val words = "words that must stay"
    private var text = words
    private val guard = CutGuard()

    private fun change(new: String) = guard.pass(text, new) { text = it }

    private fun endOfEvent() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun aCutThatDeletesFirstAndCopiesAfterDeletesNothing() {
        // Compose 1.11: the delete, then the copy, in one event.
        change("")
        guard.arm()
        assertEquals(words, text)
        endOfEvent()
        assertEquals(words, text)
    }

    @Test
    fun aCutThatCopiesFirstAndDeletesAfterDeletesNothing() {
        // Compose 1.8: the copy, then the delete, in one event.
        guard.arm()
        change("")
        assertEquals(words, text)
    }

    @Test
    fun typingAndDeletingAreNeverHeldUp() {
        change("$words!")
        assertEquals("$words!", text)
        change(words)
        assertEquals(words, text, "a deletion is applied at once")
        endOfEvent()
        guard.arm() // a Copy in a later event
        assertEquals(words, text, "an earlier event's deletion stays")
        endOfEvent()
        change("words")
        assertEquals("words", text, "once disarmed, deleting works again")
    }

    @Test
    fun noCodeReadsTheOldClipboardThePrivateFieldsNoLongerCover() {
        // D-228: Compose 1.11 copies only through LocalClipboard, which the private fields replace; the deprecated
        // LocalClipboardManager is no longer covered by them, so nothing may use it.
        val users = listOf("src/main", "androidApp/src/main").map { java.io.File(it) }.first { it.exists() }
            .walkTopDown().filter { it.extension == "kt" && "LocalClipboardManager" in it.readText() }.map { it.name }.toList()
        assertEquals(emptyList(), users)
    }
}
