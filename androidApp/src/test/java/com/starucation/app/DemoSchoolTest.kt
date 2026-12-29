package com.starucation.app

import com.starucation.app.ui.AppLanguage
import com.starucation.core.state.Screen
import com.starucation.app.ui.demoLanguage
import com.starucation.core.state.demoSchool
import com.starucation.core.demo.DemoDataset
import com.starucation.core.demo.DemoProgress
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.demo.DemoSource
import com.starucation.core.model.CalendarDate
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
    fun theDemoBelongsToItsRolesSchoolSoSwitchRoleOpensThatSchool() {
        fun demo(personaId: String) =
            Screen.Demo(personaId, DemoSource(data, DemoProgress(Memory), personaId, today = { CalendarDate(2026, 12, 7) }, nowIso = { "" }))
        assertEquals("arabic", demo("arabic-guardian").demoSchool(data))
        assertEquals("lycee", demo("lycee-tch-3").demoSchool(data))
    }

    private object Memory : DemoProgressStore {
        override fun load(): String? = null
        override fun save(json: String) = Unit
        override fun clear() = Unit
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
