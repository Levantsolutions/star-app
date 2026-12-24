package com.starucation.app

import android.app.Application
import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * D-245: StarTestRunner sets Compose's foundation flags as the app runs them before every test, so a test that leaves a
 * flag changed (here on purpose, as a failing test would) changes nothing for the next. The methods run by name.
 */
@OptIn(ExperimentalFoundationApi::class)
@RunWith(StarTestRunner::class)
@Config(sdk = [36], application = Application::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class ComposeFlagsResetTest {
    @Test
    fun a_aTestLeavesTheFlagsChanged() {
        ComposeFoundationFlags.isSmartSelectionEnabled = true
        ComposeFoundationFlags.isNewContextMenuEnabled = false
        ComposeFoundationFlags.isInheritedTextStyleEnabled = !ComposeFoundationFlags.isInheritedTextStyleEnabled
    }

    @Test
    fun b_theNextTestFindsThemAsTheAppRunsThem() {
        assertEquals(false, ComposeFoundationFlags.isSmartSelectionEnabled, "smart selection off, as the app sets it")
        assertTrue(ComposeFlags.names.containsAll(setOf("isSmartSelectionEnabled", "isNewContextMenuEnabled")), "${ComposeFlags.names}")
        // Every other flag at its value at the sandbox's first test, read from the flags themselves.
        for ((name, value) in ComposeFlags.firstTestValues - "isSmartSelectionEnabled") {
            val now = ComposeFoundationFlags::class.java.getDeclaredField(name).getBoolean(null)
            assertEquals(value, now, name)
        }
    }
}
