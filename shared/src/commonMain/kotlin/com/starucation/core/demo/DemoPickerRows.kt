package com.starucation.core.demo

import com.starucation.core.model.Role

/** One school on the demo picker's list (I9b1, D-346): demo data only, as Android's picker shows it (Demo.kt:79). */
class DemoSchoolRow(val id: String, val name: String, val languageTag: String)

/** One role on a school's role step: the role and its demo persona (Demo.kt:82-85). */
class DemoRoleRow(val role: Role, val personaId: String, val name: String)

/** The picker's school list, in the dataset's order. */
fun DemoDataset.pickerSchools(): List<DemoSchoolRow> = schools.map { DemoSchoolRow(it.id, it.name, it.language) }

/** [schoolId]'s role step: every role in `Role.entries` order, each with its persona; a school the dataset lacks has none. */
fun DemoDataset.pickerRoles(schoolId: String): List<DemoRoleRow> {
    val people = personasOf(schoolId)
    return Role.entries.mapNotNull { role -> people.firstOrNull { it.role == role }?.let { DemoRoleRow(role, it.id, it.name) } }
}

/** [schoolId]'s name and language, or null for a school the dataset lacks. */
fun DemoDataset.pickerSchool(schoolId: String): DemoSchoolRow? =
    schools.firstOrNull { it.id == schoolId }?.let { DemoSchoolRow(it.id, it.name, it.language) }
