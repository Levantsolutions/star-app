package com.starucation.app

import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * D-248 S8 (the liaison's ruling): the app turns content capture off in MainActivity.onCreate, after the activity is
 * created and before anything is drawn. Robolectric has no content capture service to observe (its manager is null),
 * so the call is pinned in the source: comments taken out (a comment is no code), the guard and the call matched as
 * whole lines (D-248 review T3: a substring let a condition, another receiver or a later SDK guard through), and the
 * guard unconditional, straight after super.onCreate.
 */
class ContentCaptureSourceTest {
    @Test
    fun mainActivityTurnsContentCaptureOffBeforeItDraws() {
        val code = KotlinSource.withoutComments(
            listOf("androidApp/src/main", "src/main").map(::File).first { it.exists() }
                .resolve("java/com/starucation/app/MainActivity.kt").readText(),
        )
        val create = code.indexOf("override fun onCreate(savedInstanceState: Bundle?) {")
        assertTrue(create >= 0, "MainActivity overrides onCreate")
        val body = code.substring(create, KotlinSource.closing(code, code.indexOf('{', create)) + 1)
        // The body's code lines, trimmed, in order (blank lines, and the lines comments left blank, dropped).
        val lines = body.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val superCall = lines.indexOf("super.onCreate(savedInstanceState)")
        assertTrue(superCall > 0, "onCreate calls super.onCreate: $lines")
        // Exactly these three lines, straight after super.onCreate: no condition of its own beyond Android 10, no other
        // receiver (applicationContext's manager is a separate one), and the guard at Q itself.
        assertEquals(
            listOf(
                "if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {",
                "getSystemService(ContentCaptureManager::class.java)?.setContentCaptureEnabled(false)",
                "}",
            ),
            lines.subList(superCall + 1, minOf(lines.size, superCall + 4)),
            "content capture is turned off, on Android 10 and later, straight after super.onCreate",
        )
        // At the body's own level: nothing opened before super.onCreate wraps the guard.
        val before = lines.subList(1, superCall + 1).joinToString("\n")
        assertEquals(before.count { it == '{' }, before.count { it == '}' }, "super.onCreate and the guard are at onCreate's own level")
        assertTrue(lines.indexOf("setContent { Root() }") > superCall + 3, "before anything is drawn")
    }
}
