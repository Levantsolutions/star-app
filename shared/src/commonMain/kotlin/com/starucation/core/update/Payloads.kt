package com.starucation.core.update

import com.starucation.core.capability.Module
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arrOrEmpty
import com.starucation.core.json.obj
import com.starucation.core.json.objOrNull
import com.starucation.core.json.objects
import com.starucation.core.json.parseObject
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import com.starucation.core.json.strings
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Semantic version, compared numerically. Pre-release tags are not used for this app. */
data class AppVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion) = compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch })
    override fun toString() = "$major.$minor.$patch"

    companion object {
        fun parse(text: String): AppVersion {
            val parts = text.trim().split('.')
            if (parts.size != 3) throw JsonShapeException("version is not x.y.z")
            val n = parts.map { it.toIntOrNull()?.takeIf { v -> v >= 0 } ?: throw JsonShapeException("version is not x.y.z") }
            return AppVersion(n[0], n[1], n[2])
        }
    }
}

data class MaintenanceNotice(val startsAt: String, val endsAt: String, val modules: Set<Module>)

/** Payload of the app-config bundle. Unknown optional fields are ignored. */
data class AppConfig(
    val minAppVersion: AppVersion,
    val contractVersions: Set<String>,
    val killSwitches: Set<Module>,
    val notices: List<MaintenanceNotice>,
) {
    companion object {
        fun parse(payload: String): AppConfig {
            val json = parseObject(payload)
            return AppConfig(
                minAppVersion = AppVersion.parse(json.str("minAppVersion")),
                contractVersions = json.arrOrEmpty("contractVersions").strings().toSet(),
                killSwitches = json.arrOrEmpty("killSwitches").strings().mapNotNull(Module::fromKey).toSet(),
                notices = json.arrOrEmpty("maintenance").objects().map {
                    MaintenanceNotice(
                        startsAt = it.str("startsAt"),
                        endsAt = it.str("endsAt"),
                        modules = it.arrOrEmpty("modules").strings().mapNotNull(Module::fromKey).toSet(),
                    )
                },
            )
        }
    }
}

/**
 * Wording bundle: `{"en":{"key":"text",...},"ar":{...}}`. Every value is plain
 * text; it is shown as text and never as HTML or markup. Keys the app does not
 * know are ignored; keys the bundle lacks fall back to the bundled catalogue.
 */
data class StringsBundle(val catalogues: Map<String, Map<String, String>>) {
    fun lookup(locale: String, key: String): String? = catalogues[locale]?.get(key)

    companion object {
        private val KEY = Regex("^[a-z][a-z0-9_.]{0,127}$")
        private val LOCALE = Regex("^[a-z]{2}(-[A-Z]{2})?$")
        const val MAX_VALUE_LENGTH = 4000

        fun parse(payload: String): StringsBundle {
            val json = parseObject(payload)
            val out = LinkedHashMap<String, Map<String, String>>()
            for ((locale, value) in json) {
                if (!LOCALE.matches(locale)) throw JsonShapeException("bad locale")
                val obj = value as? JsonObject ?: throw JsonShapeException("catalogue is not an object")
                out[locale] = obj.mapValues { (key, v) ->
                    if (!KEY.matches(key)) throw JsonShapeException("bad key")
                    val p = v as? JsonPrimitive ?: throw JsonShapeException("value is not text")
                    if (!p.isString || p.content.length > MAX_VALUE_LENGTH) throw JsonShapeException("value is not text")
                    p.content
                }
            }
            if ("en" !in out) throw JsonShapeException("English catalogue missing")
            return StringsBundle(out)
        }
    }
}

/**
 * Brand bundle: theme accents only, inside the token schema the app knows
 * (section 9.1). Only the four theme tokens may change; values must be
 * `#RRGGBB`. Unknown themes and keys are ignored. Contrast is checked on the
 * platform before signing; the app also rejects any theme whose brand colour
 * fails 4.5:1 against the on-dark text, as a second line.
 */
data class BrandBundle(val themes: Map<String, ThemeAccent>) {
    companion object {
        private val HEX = Regex("^#[0-9A-Fa-f]{6}$")
        val KNOWN_THEMES = setOf("classic", "ocean", "plum", "graphite")

        fun parse(payload: String, onDark: String = "#F8F9FA"): BrandBundle {
            val json = parseObject(payload)
            val themes = json.obj("themes")
            val out = LinkedHashMap<String, ThemeAccent>()
            for (name in KNOWN_THEMES) {
                val t = themes.objOrNull(name) ?: continue
                val accent = ThemeAccent(
                    brand = hex(t, "brand"),
                    brandHover = hex(t, "brandHover"),
                    brandSoft = hex(t, "brandSoft"),
                    onDarkMuted = hex(t, "onDarkMuted"),
                )
                if (contrastRatio(accent.brand, onDark) < 4.5) throw JsonShapeException("theme fails contrast")
                if (contrastRatio(accent.brand, accent.onDarkMuted) < 4.5) throw JsonShapeException("theme fails contrast")
                out[name] = accent
            }
            if ("classic" !in out) throw JsonShapeException("classic theme missing")
            return BrandBundle(out)
        }

        private fun hex(obj: JsonObject, name: String): String {
            val v = obj.strOrNull(name) ?: throw JsonShapeException("missing $name")
            if (!HEX.matches(v)) throw JsonShapeException("$name is not #RRGGBB")
            return v.uppercase()
        }
    }
}

data class ThemeAccent(val brand: String, val brandHover: String, val brandSoft: String, val onDarkMuted: String)

/** WCAG 2.x contrast ratio between two `#RRGGBB` colours. */
fun contrastRatio(a: String, b: String): Double {
    val la = relativeLuminance(a)
    val lb = relativeLuminance(b)
    val (hi, lo) = if (la >= lb) la to lb else lb to la
    return (hi + 0.05) / (lo + 0.05)
}

fun relativeLuminance(hex: String): Double {
    val v = hex.removePrefix("#").toInt(16)
    fun channel(c: Int): Double {
        val s = c / 255.0
        return if (s <= 0.04045) s / 12.92 else pow((s + 0.055) / 1.055, 2.4)
    }
    return 0.2126 * channel((v shr 16) and 0xFF) + 0.7152 * channel((v shr 8) and 0xFF) + 0.0722 * channel(v and 0xFF)
}

private fun pow(base: Double, exp: Double): Double = kotlin.math.exp(exp * kotlin.math.ln(base))
