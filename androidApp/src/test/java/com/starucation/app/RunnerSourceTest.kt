package com.starucation.app

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every Robolectric test runs with StarTestRunner (D-162), which delivers Compose state written at a test's end before
 * Robolectric drops it; a test with Robolectric's own runner could leave Compose stalled for every later test (D-158).
 */
class RunnerSourceTest {
    private val root = listOf(File("src/test/java"), File("androidApp/src/test/java")).first { it.isDirectory }

    @Test
    fun noTestUsesRobolectricsOwnRunner() {
        val files = root.walkTopDown().filter { it.extension == "kt" && it.name !in setOf("StarTestRunner.kt", "RunnerSourceTest.kt") }.toList()
        assertTrue(files.size > 40, "the test sources were found")
        val robolectrics = Regex("""@RunWith\(\s*[\w.]*RobolectricTestRunner::class""")
        val direct = files.filter { robolectrics.containsMatchIn(it.readText()) }.map { it.name }
        assertEquals(emptyList(), direct, "use @RunWith(StarTestRunner::class)")
    }
}
