package com.starucation.core.demo

import com.starucation.core.model.Role
import com.starucation.core.state.MINIMAL_DEMO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** I9b1 (D-346): the picker's rows are the dataset's schools, and each school's roles in Android's order. */
class DemoPickerRowsTest {
    private val data = DemoDataset.parse(MINIMAL_DEMO)

    @Test
    fun theSchoolsAreTheDatasetsInItsOrder() {
        assertEquals(listOf("river", "lycee", "arabic"), data.pickerSchools().map { it.id })
        assertEquals(listOf("en", "fr", "ar"), data.pickerSchools().map { it.languageTag })
    }

    @Test
    fun eachSchoolHasEveryRoleOnceInRoleOrder() {
        for (school in data.pickerSchools()) {
            val roles = data.pickerRoles(school.id)
            assertEquals(Role.entries.toList(), roles.map { it.role })
            assertTrue(roles.all { r -> data.personas.single { it.id == r.personaId }.schoolId == school.id })
        }
        assertEquals("arabic-guardian", data.pickerRoles("arabic").single { it.role == Role.GUARDIAN }.personaId)
    }

    @Test
    fun everyRoleHasItsOwnNameKey() {
        val keys = Role.entries.map { it.nameKey() }
        assertEquals(Role.entries.size, keys.toSet().size)
        assertTrue(keys.all { it.startsWith("role_") })
        assertEquals("role_vice_principal", Role.VICE_PRINCIPAL.nameKey())
    }

    @Test
    fun anUnknownSchoolHasNoRows() {
        assertTrue(data.pickerRoles("nowhere").isEmpty())
        assertNull(data.pickerSchool("nowhere"))
        assertEquals("ar", data.pickerSchool("arabic")?.languageTag)
    }
}
