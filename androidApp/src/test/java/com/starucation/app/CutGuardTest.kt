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

    private fun endOfEvent() = shadowOf(Looper.getMainLooper()).idle()

    private val seen = mutableListOf<String>()

    private fun change(new: String) = guard.pass(text, new) { text = it; seen += it }

    @Test
    fun aCutThatDeletesFirstAndCopiesAfterDeletesNothing() {
        // Compose 1.11: the delete, then the copy, in one event. The app never sees the deleted text.
        change("")
        guard.arm()
        endOfEvent()
        assertEquals(words, text)
        assertEquals(emptyList(), seen, "the deleted text never reached the app")
    }

    @Test
    fun aCutThatCopiesFirstAndDeletesAfterDeletesNothing() {
        // Compose 1.8: the copy, then the delete, in one event.
        guard.arm()
        change("")
        endOfEvent()
        assertEquals(words, text)
        assertEquals(emptyList(), seen)
    }

    @Test
    fun aDeletionReachesTheAppAtTheEndOfItsEventAheadOfAnyQueuedInput() {
        change("words")
        assertEquals(words, text, "held to the end of its event")
        var queued: String? = null
        android.os.Handler(Looper.getMainLooper()).post { queued = text } // input already waiting in the queue
        endOfEvent()
        assertEquals("words", text)
        assertEquals("words", queued, "the deletion came first")
        guard.arm() // a Copy in a later event
        endOfEvent()
        assertEquals("words", text, "an earlier event's deletion stays")
        change("words!")
        assertEquals("words!", text, "typing goes through at once")
    }

    @Test
    fun aLaterChangeInTheSameEventReplacesAHeldDeletion() {
        // A keyboard's replace (delete, then type), or two deletions, in one event: the last change is the field's text.
        change("words")
        change("words?")
        endOfEvent()
        assertEquals("words?", text)
        assertEquals(listOf("words?"), seen)
        change("word")
        change("wor")
        endOfEvent()
        assertEquals(listOf("words?", "wor"), seen)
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
