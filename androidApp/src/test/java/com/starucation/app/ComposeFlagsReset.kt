package com.starucation.app

import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import com.starucation.app.ui.components.TextPrivacy
import java.lang.reflect.Field
import java.lang.reflect.Modifier

/**
 * D-245: Compose's foundation flags as the app runs them, set again before and after every Robolectric test by
 * StarTestRunner, so no test reads what an earlier class left. The flags are static and the sandbox is shared by every
 * class in the test JVM, whose order follows the file system: a class whose application is the real StarApplication
 * (ShellSecureWindowTest's) turns smart selection off for every later class, and a test that changes a flag and fails
 * would leave it changed. Each boolean flag goes back to its value at the sandbox's first test (the library's own, as
 * the app sets none of them but smart selection; in 1.11.4 the new text menu is on), then the app's own setting is
 * applied (TextPrivacy: smart selection off, D-228).
 */
@OptIn(ExperimentalFoundationApi::class)
internal object ComposeFlags {
    private val flags: List<Field> = ComposeFoundationFlags::class.java.declaredFields
        .filter { Modifier.isStatic(it.modifiers) && !Modifier.isFinal(it.modifiers) && it.type == Boolean::class.javaPrimitiveType }

    // Read once per sandbox, at its first test, before any test body has run.
    private val defaults: Map<Field, Boolean> = flags.associateWith { it.getBoolean(null) }

    /** Each flag's value at the sandbox's first test, by name (ComposeFlagsResetTest checks every one). */
    val firstTestValues: Map<String, Boolean> get() = defaults.mapKeys { it.key.name }

    /** The flags this reset covers (at least the two the app and its tests touch). */
    val names: Set<String> get() = flags.map { it.name }.toSet()

    fun asTheAppRunsThem() {
        for ((field, value) in defaults) field.setBoolean(null, value)
        TextPrivacy.apply()
    }
}

/** Called by StarTestRunner inside each test's sandbox. */
internal fun resetComposeFlags() = ComposeFlags.asTheAppRunsThem()
