package com.starucation.app.ui.screens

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
 * - when the screen turns off (the phone locks), see [watchScreenOff];
 * - when the person signs out or the demo ends;
 * - when more than [AWAY_LIMIT_MS] pass away from the concern screen, whether they come back or not;
 * - at once after a successful send, and on "Clear what I wrote".
 */
object ConcernDraft {
    const val AWAY_LIMIT_MS = 5 * 60 * 1000L

    /** Time that keeps counting while the phone sleeps. Tests replace it. */
    var clock: () -> Long = { SystemClock.elapsedRealtime() }

    var text by mutableStateOf("")
        private set

    /** Changes on every clear, so the screen makes a fresh field and no keyboard undo can bring words back. */
    var generation by mutableIntStateOf(0)
        private set

    private var leftAt: Long? = null
    private val main = Handler(Looper.getMainLooper())
    private val expire = Runnable { clear() }
    private var watching = false

    fun update(value: String) { text = value }

    /** The person left the concern screen or the app: the words stay for [AWAY_LIMIT_MS] at most. */
    fun left() {
        if (text.isEmpty()) return
        leftAt = clock()
        main.removeCallbacks(expire)
        main.postDelayed(expire, AWAY_LIMIT_MS)
    }

    /** The person is back on the concern screen: the words are kept only if they were away 5 minutes or less. */
    fun returned() {
        main.removeCallbacks(expire)
        val since = leftAt ?: return
        leftAt = null
        if (clock() - since > AWAY_LIMIT_MS) clear()
    }

    fun clear() {
        main.removeCallbacks(expire)
        leftAt = null
        if (text.isNotEmpty()) generation++
        text = ""
    }

    /** Clears the draft whenever the screen turns off. Called once from the application; safe to call again. */
    fun watchScreenOff(context: Context) {
        if (watching) return
        watching = true
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_SCREEN_OFF) clear()
            }
        }
        ContextCompat.registerReceiver(
            context.applicationContext, receiver, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }
}
