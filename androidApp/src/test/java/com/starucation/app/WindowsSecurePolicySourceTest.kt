package com.starucation.app

import org.junit.Test
import java.io.File
import kotlin.test.assertEquals

/**
 * D-248 S10: every dialog, sheet and popup leaves Compose's secure policy at its default, Inherit (or sets SecureOn),
 * so over the signed-in shell it is secure and assist gets only its root (WindowsInheritSecureTest shows the kit's
 * windows do). A window that sets SecureOff anywhere in the app's code fails here.
 */
class WindowsSecurePolicySourceTest {
    @Test
    fun noWindowTurnsItsSecureFlagOff() {
        val main = listOf("androidApp/src/main", "src/main").map(::File).first { it.exists() }
        val off = main.walk().filter { it.extension == "kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line -> if ("SecureOff" in line) "${f.name}:${i + 1}" else null }
        }.toList()
        assertEquals(emptyList(), off, "a window with its secure flag off")
    }
}
