package com.starucation.app

import com.starucation.core.demo.DemoDataset

/**
 * The children's names a check must never hear out of context (D-197, D-198), built from the bundled demo dataset, so a
 * new demo pupil or child is covered on its own (the liaison): every child's and pupil's full name, and each given
 * name of at least three letters, plus [extra] (the screenshot fixtures' made-up children). Matched as whole words.
 */
internal fun childNamePattern(data: DemoDataset, extra: List<String> = emptyList()): Regex {
    val names = (data.children.map { it.name } + data.pupils.map { it.name } + extra)
        .flatMap { listOf(it.trim()) + listOfNotNull(it.trim().split(' ').first().takeIf { g -> g.length >= MIN_GIVEN }) }
        .filter { it.isNotBlank() }.distinct().sortedByDescending { it.length }
    check(names.isNotEmpty()) { "the demo dataset holds no children's names" }
    return Regex("""(?<!\p{L})(""" + names.joinToString("|") { Regex.escape(it) } + """)(?!\p{L})""")
}

/** The bundled demo dataset, read as the tests read it. */
internal fun bundledDemo(): DemoDataset =
    DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map { java.io.File(it) }.first { it.exists() }.readText())

private const val MIN_GIVEN = 3
