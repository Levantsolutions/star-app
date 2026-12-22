package com.starucation.core.update

import com.starucation.core.capability.KillSwitches
import com.starucation.core.capability.Module
import com.starucation.core.json.JsonShapeException
import com.starucation.core.json.arrOrEmpty
import com.starucation.core.json.int
import com.starucation.core.json.long
import com.starucation.core.json.obj
import com.starucation.core.json.objOrNull
import com.starucation.core.json.objects
import com.starucation.core.json.parseObject
import com.starucation.core.json.str
import com.starucation.core.json.strOrNull
import com.starucation.core.model.CalendarDate
import com.starucation.core.format.toEpochDay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * The signed app config.
 * Data only, never code: it switches, words and shows things the build already has.
 *
 * Wire answer of `GET /api/public/app-config`: `{ payload, sig, kid }`, where `payload` is the
 * base64url of the bundle's canonical JSON (RFC 8785) and `sig` an Ed25519 signature over those
 * bytes. The app parses only the verified bytes and never re-serialises them.
 */
data class SignedConfig(val payload: ByteArray, val sig: ByteArray, val kid: String) {
    override fun equals(other: Any?) = other is SignedConfig && kid == other.kid &&
        payload.contentEquals(other.payload) && sig.contentEquals(other.sig)
    override fun hashCode() = payload.contentHashCode() * 31 + kid.hashCode()

    companion object {
        /** `sig` encoding is not stated in the design; base64url is assumed, plain base64 is also read. Unverified. */
        @OptIn(ExperimentalEncodingApi::class)
        fun parse(text: String): SignedConfig {
            val j = parseObject(text)
            fun decode(name: String): ByteArray {
                val v = j.str(name).trimEnd('=')
                return try { Base64.UrlSafe.decode(v.replace('+', '-').replace('/', '_') + padding(v)) }
                catch (ignored: IllegalArgumentException) { throw JsonShapeException("$name is not base64") }
            }
            return SignedConfig(decode("payload"), decode("sig"), j.str("kid"))
        }

        private fun padding(v: String) = "=".repeat((4 - v.length % 4) % 4)
    }
}

data class Notice(val id: String, val severity: String, val from: String, val until: String, val text: Map<String, String>)

data class DemoRef(val version: String, val sha256: String, val path: String)

data class AppVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion) = compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch })
    override fun toString() = "$major.$minor.$patch"

    companion object {
        /**
         * "x.y.z", or a test build's "x.y.z-dev.N": the part after the first "-" is a build label and does not
         * count, so a test build of 0.1.0 is 0.1.0 for the minimum-version check.
         */
        fun parse(text: String): AppVersion {
            val n = text.trim().substringBefore('-').split('.').map {
                it.toIntOrNull()?.takeIf { v -> v >= 0 } ?: throw JsonShapeException("version is not x.y.z")
            }
            if (n.size != 3) throw JsonShapeException("version is not x.y.z")
            return AppVersion(n[0], n[1], n[2])
        }
    }
}

/** The bundle, `v: 1`. Unknown optional fields are ignored; required ones are checked. */
data class AppConfig(
    val env: String,
    val kid: String,
    val epoch: Long,
    val seq: Long,
    val issuedAtMillis: Long,
    val expiresAtMillis: Long,
    val minAppVersionAndroid: AppVersion,
    val minAppVersionIos: AppVersion,
    val contractVersion: String,
    val strings: Map<String, Map<String, String>>,
    /** `--star-*` token values. The app accepts only `#RRGGBB` values. */
    val brand: Map<String, String>,
    val demo: DemoRef?,
    val notices: List<Notice>,
    /** Features switched off by the platform, by its feature keys (SEC-1). A switch can only hide; it never turns anything on. */
    val killSwitches: KillSwitches,
) {
    companion object {
        const val TYP = "starucation.app-config"
        const val MAX_STRING = 500
        const val MAX_NOTICE = 1000
        const val MAX_NOTICES = 20
        private val HEX = Regex("^#[0-9A-Fa-f]{6}$")
        private val DEMO_PATH = Regex("^/[A-Za-z0-9._/-]{1,200}$")
        private val SHA256 = Regex("^[0-9a-f]{64}$")

        fun parse(text: String): AppConfig {
            val j = parseObject(text)
            if (j.int("v") != 1) throw JsonShapeException("unknown bundle version")
            if (j.str("typ") != TYP) throw JsonShapeException("not an app config")
            val min = j.obj("minAppVersion")
            val strings = (j.objOrNull("strings") ?: JsonObject(emptyMap())).mapValues { (_, catalogue) ->
                (catalogue as? JsonObject ?: throw JsonShapeException("strings catalogue")).mapValues { (_, v) -> text(v, MAX_STRING) }
            }
            val brand = (j.objOrNull("brand") ?: JsonObject(emptyMap())).mapNotNull { (k, v) ->
                val value = (v as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return@mapNotNull null
                if (!HEX.matches(value)) throw JsonShapeException("brand value is not #RRGGBB")
                k to value.uppercase()
            }.toMap()
            val demo = j.objOrNull("demo")?.let {
                val ref = DemoRef(it.str("version"), it.str("sha256").lowercase(), it.str("path"))
                // Same host only: a relative path, no "..", no "//".
                if (!DEMO_PATH.matches(ref.path) || ".." in ref.path || "//" in ref.path) throw JsonShapeException("demo path")
                if (!SHA256.matches(ref.sha256)) throw JsonShapeException("demo hash")
                ref
            }
            val notices = j.arrOrEmpty("notices").objects().map {
                Notice(it.str("id"), it.str("severity"), it.str("from"), it.str("until"),
                    it.obj("text").mapValues { (_, v) -> text(v, MAX_NOTICE) })
            }
            if (notices.size > MAX_NOTICES) throw JsonShapeException("too many notices")
            val kill = KillSwitches(
                (j.objOrNull("kill") ?: JsonObject(emptyMap())).mapNotNull { (k, v) ->
                    // `false` (or "false") switches a feature off; any other value is ignored. A switch only hides.
                    k.takeIf { (v as? JsonPrimitive)?.content == "false" }
                }.toSet(),
            )
            return AppConfig(
                env = j.str("env"), kid = j.str("kid"), epoch = j.long("epoch"), seq = j.long("seq"),
                issuedAtMillis = isoInstantMillis(j.str("issuedAt")), expiresAtMillis = isoInstantMillis(j.str("expiresAt")),
                minAppVersionAndroid = AppVersion.parse(min.str("android")), minAppVersionIos = AppVersion.parse(min.str("ios")),
                contractVersion = j.str("contractVersion"), strings = strings, brand = brand, demo = demo,
                notices = notices, killSwitches = kill,
            )
        }

        private fun text(v: kotlinx.serialization.json.JsonElement, max: Int): String {
            val p = v as? JsonPrimitive ?: throw JsonShapeException("not text")
            if (!p.isString || p.content.length > max) throw JsonShapeException("not text or too long")
            return p.content
        }
    }
}

/** Parses `YYYY-MM-DDTHH:MM:SS[.fff]Z` (UTC) to epoch milliseconds. Offsets other than Z are refused. */
fun isoInstantMillis(text: String): Long {
    val m = Regex("""^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2})(\.\d{1,9})?Z$""").matchEntire(text)
        ?: throw JsonShapeException("not a UTC instant")
    val g = m.groupValues
    val days = try { CalendarDate(g[1].toInt(), g[2].toInt(), g[3].toInt()).toEpochDay() } catch (ignored: IllegalArgumentException) {
        throw JsonShapeException("not a date")
    }
    val (h, mi, s) = Triple(g[4].toInt(), g[5].toInt(), g[6].toInt())
    if (h > 23 || mi > 59 || s > 60) throw JsonShapeException("not a time")
    val millis = g[7].removePrefix(".").padEnd(3, '0').take(3).ifEmpty { "0" }.toInt()
    return ((days * 24 + h) * 60 + mi) * 60_000L + s * 1000L + millis
}
