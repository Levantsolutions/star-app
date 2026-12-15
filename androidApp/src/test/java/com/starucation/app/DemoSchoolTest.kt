package com.starucation.app

import com.starucation.app.ui.AppLanguage
import com.starucation.app.ui.Screen
import com.starucation.app.ui.demoLanguage
import com.starucation.app.ui.demoSchool
import com.starucation.core.demo.DemoDataset
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The demo screens that follow a school's language (D-107): the role picker for its school, and the demo itself. */
class DemoSchoolTest {
    private val data: DemoDataset by lazy {
        DemoDataset.parse(listOf("../shared/demo/demo-v1.json", "shared/demo/demo-v1.json").map(::File).first { it.exists() }.readText())
    }

    @Test
    fun theRoleStepBelongsToItsSchoolAndTheListToNone() {
        assertNull(Screen.DemoPicker().demoSchool(data), "the school list keeps the app's language")
        assertEquals("arabic", Screen.DemoPicker("arabic").demoSchool(data))
        assertNull(Screen.Welcome.demoSchool(data))
    }

    @Test
    fun eachSchoolsRoleStepShowsItsLanguageUnlessOneWasChosen() {
        val shown = AppLanguage.EN
        fun on(school: String, chosen: AppLanguage? = null) =
            demoLanguage(chosen, shown, data.school(Screen.DemoPicker(school).demoSchool(data)!!).language)
        assertEquals(AppLanguage.AR, on("arabic"))
        assertEquals(AppLanguage.FR, on("lycee"))
        assertNull(on("river"), "already in English")
        assertNull(on("arabic", chosen = AppLanguage.DE), "the choice under More > Language wins")
    }
}
