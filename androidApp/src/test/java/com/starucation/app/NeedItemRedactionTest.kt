package com.starucation.app

import com.starucation.app.ui.components.NeedItem
import com.starucation.app.ui.components.StarIcons
import com.starucation.core.capability.Module
import org.junit.Assert.assertFalse
import org.junit.Test

/** D-170: a "Needs you today" line can name a child, so the line never prints its words. */
class NeedItemRedactionTest {
    @Test
    fun aNeedsYouLineNeverPrintsItsWords() {
        val item = NeedItem(StarIcons.module(Module.FORMS), "Sign: Ava's trip consent", "Due for Ava Hughes") {}
        assertFalse(item.toString(), "Ava" in item.toString())
    }
}
