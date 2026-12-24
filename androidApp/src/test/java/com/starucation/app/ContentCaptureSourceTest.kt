package com.starucation.app

import org.junit.Test
import java.io.File
import kotlin.test.assertTrue

/**
 * D-248 S8 (the liaison's ruling): the app turns content capture off in MainActivity.onCreate, after the activity is
 * created and before anything is drawn. Robolectric has no content capture service to observe (its manager is null),
 * so the call is pinned in the source.
 */
class ContentCaptureSourceTest {
    @Test
    fun mainActivityTurnsContentCaptureOffBeforeItDraws() {
        val src = listOf("androidApp/src/main", "src/main").map(::File).first { it.exists() }
            .resolve("java/com/starucation/app/MainActivity.kt").readText()
        val create = src.indexOf("override fun onCreate(")
        val superCall = src.indexOf("super.onCreate(", create)
        val off = src.indexOf("getSystemService(ContentCaptureManager::class.java)?.setContentCaptureEnabled(false)", create)
        val draw = src.indexOf("setContent {", create)
        assertTrue(create >= 0 && superCall > create, "MainActivity.onCreate calls super.onCreate")
        assertTrue(off > superCall && off < draw, "content capture is turned off after super.onCreate and before setContent")
        assertTrue("Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q" in src.substring(superCall, off), "on Android 10 and later")
    }
}
