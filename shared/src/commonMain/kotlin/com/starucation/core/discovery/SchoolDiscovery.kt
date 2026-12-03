package com.starucation.core.discovery

/**
 * A school's own web address, which is also its API base (section 5.1).
 * Only ever built from discovery, never typed into a field the session trusts later:
 * the session keeps the address that was confirmed with the platform.
 */
class SchoolAddress private constructor(val origin: String) {
    val host: String get() = origin.removePrefix("https://").substringBefore(':')

    override fun equals(other: Any?) = other is SchoolAddress && other.origin == origin
    override fun hashCode() = origin.hashCode()
    override fun toString() = "SchoolAddress($origin)"

    companion object {
        private val HOST_LABEL = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$")

        /**
         * Normalises what a person typed or a link carried into `https://host[:port]`.
         * Returns null for anything unsafe: other schemes, user info, IP-literal
         * tricks, paths with credentials, or hosts that are not proper names.
         *
         * [allowLocalHosts] is for debug builds against a local platform only.
         */
        fun parse(input: String, allowLocalHosts: Boolean = false): SchoolAddress? {
            var text = input.trim()
            if (text.isEmpty() || text.length > 253 + 16) return null
            // ASCII only: Unicode look-alikes (and case-folding tricks such as the Kelvin sign) are refused.
            if (text.any { it.isWhitespace() || it.code < 0x20 || it.code > 0x7E }) return null
            val lower = text.lowercase()
            when {
                lower.startsWith("https://") -> text = text.substring(8)
                lower.startsWith("http://") -> return null
                "://" in lower -> return null
            }
            val authority = text.substringBefore('/').substringBefore('?').substringBefore('#')
            if ('@' in authority || authority.isEmpty()) return null
            val host = authority.substringBefore(':').lowercase().trimEnd('.')
            val port = authority.substringAfter(':', "").takeIf { ':' in authority }
            val portNumber = port?.let {
                if (!it.all(Char::isDigit) || it.startsWith('0')) return null
                it.toIntOrNull()?.takeIf { p -> p in 1..65535 } ?: return null
            }
            val isLocal = host == "localhost" || host.endsWith(".localhost") || host.endsWith(".test")
            if (isLocal && !allowLocalHosts) return null
            val labels = host.split('.')
            if (!isLocal && labels.size < 2) return null
            if (labels.any { !HOST_LABEL.matches(it) }) return null
            if (labels.last().all { it.isDigit() }) return null // IPv4 literal
            val origin = "https://" + host + (portNumber?.takeIf { it != 443 }?.let { ":$it" } ?: "")
            return SchoolAddress(origin)
        }
    }
}

/** Where a school address came from, in the order section 8 tries them. */
enum class DiscoverySource { INVITATION_LINK, SIGN_IN_ID, SHORT_CODE, TYPED_ADDRESS }

/** The part after `@` in a sign-in ID, when there is one. It is only a candidate until the platform confirms it. */
fun signInIdDomain(signInId: String): String? {
    val at = signInId.trim().lastIndexOf('@')
    if (at <= 0 || at == signInId.trim().length - 1) return null
    return signInId.trim().substring(at + 1).lowercase()
}

/**
 * Reads a school address out of an invitation app link on starucation.com.
 *
 * PROPOSED FORMAT, pending the platform (docs/APIS-NEEDED.md #5):
 * `https://starucation.com/app/join?school=<https address>`. The link is a
 * verified App Link / Universal Link, so only links on that host are read.
 * The address it carries is still confirmed with the platform before the
 * password field is shown.
 */
fun schoolFromInvitationLink(link: String, allowLocalHosts: Boolean = false): SchoolAddress? {
    val trimmed = link.trim()
    if (!trimmed.startsWith("https://starucation.com/app/join?")) return null
    val query = trimmed.substringAfter('?').substringBefore('#')
    val raw = query.split('&').firstOrNull { it.startsWith("school=") }?.substringAfter('=') ?: return null
    val decoded = percentDecode(raw) ?: return null
    return SchoolAddress.parse(decoded, allowLocalHosts)
}

private fun percentDecode(value: String): String? {
    val out = ArrayList<Byte>(value.length)
    var i = 0
    while (i < value.length) {
        val c = value[i]
        when {
            c == '%' -> {
                if (i + 2 >= value.length) return null
                val b = value.substring(i + 1, i + 3).toIntOrNull(16) ?: return null
                out.add(b.toByte()); i += 3
            }
            c == '+' -> { out.add(' '.code.toByte()); i++ }
            else -> { out.addAll(c.toString().encodeToByteArray().toList()); i++ }
        }
    }
    return out.toByteArray().decodeToString()
}
