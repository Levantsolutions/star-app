package com.starucation.app.ui.screens

import android.os.PowerManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat

/**
 * The safeguarding concern being written (journey 14.7), so the words survive a short interruption (a call, a glance
 * at another app) and nothing longer.
 *
 * Held only in this process's memory: never on disk, in preferences, a database, the saved-instance-state bundle or
 * any view-state restore, so it ends with the process. It is cleared:
 * - when the screen turns off (the phone locks): by the screen-off broadcast ([watchScreenOff]); on leaving, if the
 *   screen is already off; and on coming back, if the phone slept meanwhile. The last two matter from Android 14,
 *   which holds the broadcast back while the app is in the background, until it returns;
 * - when the person signs out or the demo ends;
 * - when more than [AWAY_LIMIT_MS] pass away from the concern screen, whether they come back or not;
 * - at once after a successful send, and on "Clear what I wrote".
 *
 * [unsure] lives and ends with the words: once a send may have reached the school, leaving and coming back never
 * brings back a plain "send" for the same words (STATE-8, D-126).
 */
object ConcernDraft {
    const val AWAY_LIMIT_MS = 5 * 60 * 1000L
    private const val SLEEP_MARGIN_MS = 1000L

    /** Time that keeps counting while the phone sleeps. Tests replace it. */
    var clock: () -> Long = { SystemClock.elapsedRealtime() }

    /** Time that stops while the phone sleeps; [clock] running ahead of it means the screen was off. Tests replace it. */
    var awakeClock: () -> Long = { SystemClock.uptimeMillis() }

    /** Whether the screen is on now. Tests replace it. */
    var screenOn: () -> Boolean = { power?.isInteractive != false }
    private var power: PowerManager? = null

    var text by mutableStateOf("")
        private set

    /** Changes on every clear, so the screen makes a fresh field and no keyboard undo can bring words back. */
    var generation by mutableIntStateOf(0)
        private set

    private var leftAt: Long? = null
    private var leftAtAwake = 0L
    private val main = Handler(Looper.getMainLooper())
    private val expire = Runnable { clear() }
    private var watching: Any? = null // the application, compared only

    /** A send of these words had no clear answer, so they may have reached the school (STATE-8, D-126). */
    var unsure by mutableStateOf(false)
        private set

    fun update(value: String) { text = value }

    /** Only words still held can be unsure: a send stopped after the words expired marks nothing. */
    fun markUnsure() { if (text.isNotEmpty()) unsure = true }

    /** The person left the concern screen or the app: the words stay for [AWAY_LIMIT_MS] at most. */
    fun left() {
        if (text.isEmpty()) return
        if (!screenOn()) return clear()
        // The first leaving counts: a later one (the screen closing in the background) never extends the 5 minutes.
        if (leftAt != null) return
        leftAt = clock()
        leftAtAwake = awakeClock()
        main.removeCallbacks(expire)
        main.postDelayed(expire, AWAY_LIMIT_MS)
    }

    /**
     * The person is back on the concern screen: the words are kept only if they were away 5 minutes or less and the
     * phone did not sleep meanwhile. Returns whether any words are left.
     */
    fun returned(): Boolean {
        main.removeCallbacks(expire)
        val since = leftAt ?: return text.isNotEmpty()
        leftAt = null
        val away = clock() - since
        val slept = away - (awakeClock() - leftAtAwake) > SLEEP_MARGIN_MS
        if (away > AWAY_LIMIT_MS || slept) clear()
        return text.isNotEmpty()
    }

    fun clear() {
        main.removeCallbacks(expire)
        leftAt = null
        if (text.isNotEmpty()) generation++
        text = ""
        unsure = false
    }

    /** Clears the draft whenever the screen turns off. Called once from the application; safe to call again. */
    fun watchScreenOff(context: Context) {
        val app = context.applicationContext
        power = app.getSystemService(PowerManager::class.java)
        // Once per application (there is one in the app; tests make a new one each time, D-158).
        if (watching === app) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_SCREEN_OFF) clear()
            }
        }
        ContextCompat.registerReceiver(
            app, receiver, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        // Marked only once registered: a registration that threw is tried again on the next call, never skipped.
        watching = app
    }
}
