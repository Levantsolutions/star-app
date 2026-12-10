package com.starucation.app.ui

import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.starucation.app.ui.theme.DisplaySize
import java.security.MessageDigest

/**
 * The key a person's display size is kept under on this phone: a hash of who they are ("user:<id>", "demo:<persona>"
 * or "device"), so no id is stored in the clear.
 */
fun displaySizeKey(who: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(who.toByteArray())
    return "displaySize." + digest.take(DISPLAY_KEY_BYTES).joinToString("") { "%02x".format(it) }
}

/** The display size kept under [key], and the way to change it: the change shows at once and is kept on this phone. */
@Composable
fun rememberDisplaySize(prefs: SharedPreferences, key: String): Pair<DisplaySize, (DisplaySize) -> Unit> {
    var size by remember(key) {
        mutableStateOf(prefs.getString(key, null)?.let { n -> DisplaySize.entries.firstOrNull { it.name == n } } ?: DisplaySize.DEFAULT)
    }
    return size to { d: DisplaySize -> size = d; prefs.edit().putString(key, d.name).apply() }
}

private const val DISPLAY_KEY_BYTES = 12
