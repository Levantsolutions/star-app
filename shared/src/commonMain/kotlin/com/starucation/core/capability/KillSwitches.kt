package com.starucation.core.capability

/**
 * The features the signed app config switches off (`kill: { <key>: false }`, PLANNED-STEPS "Feature keys"). The keys
 * are the platform's feature keys, as in the capability answer: switching off `signing`, `inbox`, `fees.checkout`,
 * `family`, `notices`, `pupil`, `teacher.*` or `account.*` takes that key out of the answer, so every screen gate and
 * every data call that reads the answer obeys it (SEC-1). An app area name (`signatures`, `messages`) is still honoured
 * too, as before. A switch can only hide; it never grants anything.
 */
class KillSwitches(keys: Set<String>, areas: Set<Module> = emptySet()) {
    val keys: Set<String> = keys.toSet()

    /** App areas switched off as a whole (demo mode and tests name areas, not keys). */
    val areas: Set<Module> = areas.toSet()

    /** [answer] without the switched-off keys, and the areas they alone opened; the answer itself is not changed. */
    fun apply(answer: CapabilityAnswer, wired: Set<String> = PlatformFeatures.WIRED): CapabilityAnswer {
        if (keys.isEmpty() && areas.isEmpty()) return answer
        // A platform key acts only as that key ("approvals" must not close fee reviews, which `events.fees` opens);
        // any other word is read as an app area name, as before, and also takes out the keys that open that area, so
        // the data calls obey it as the screens do.
        val direct = areas + keys.filter { it !in PlatformFeatures.KEYS }.mapNotNull { Module.fromKey(it) }
        val dropped = keys + PlatformFeatures.MODULES.filterValues { opened -> opened.any { it in direct } }.keys
        val remaining = answer.featureKeys - dropped
        val rebuilt = if (answer.featureKeys.isEmpty()) {
            // The answer before the capability call (contract v1 only): no keys to recompute from.
            val mapped = dropped.flatMap { PlatformFeatures.MODULES[it].orEmpty() }.toSet()
            answer.features - mapped
        } else {
            PlatformFeatures.modules(remaining, wired)
        }
        // Never more than the answer gave: each area keeps only what both the answer and the rebuilt view allow.
        val features = answer.features.mapNotNull { (module, given) ->
            if (module in direct) return@mapNotNull null
            if (module == Module.TODAY) return@mapNotNull module to given
            val now = rebuilt[module] ?: return@mapNotNull null
            module to Access(given.read && now.read, given.write && now.write)
        }.toMap()
        return answer.copy(features = features, featureKeys = remaining)
    }

    override fun equals(other: Any?): Boolean = other is KillSwitches && other.keys == keys && other.areas == areas
    override fun hashCode(): Int = keys.hashCode() * 31 + areas.hashCode()
    override fun toString(): String = "KillSwitches($keys, $areas)"

    companion object {
        val NONE = KillSwitches(emptySet())

        /** For areas named by the app (demo mode, tests). */
        fun of(vararg modules: Module): KillSwitches = KillSwitches(emptySet(), modules.toSet())
    }
}
