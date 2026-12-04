package com.starucation.core.host

/**
 * The only hosts the app ever talks to (owner decision of 2026-12-03; the platform's
 * MOBILE-API-2 decision 5a). There are no per-school addresses: every school shares one
 * host per environment, and the school is known only after sign-in, from the session.
 *
 * The app never takes a host from the person, a link, an invitation, a QR code or an API
 * answer. The host is fixed at build time:
 * - release builds: [PRODUCTION], always;
 * - Dev builds only: the Dev host, supplied as build configuration by the owner and never
 *   written in this repository (docs/PROMPT.md 2.1 and 5.1).
 */
class ApiHost private constructor(val origin: String) {
    override fun equals(other: Any?) = other is ApiHost && other.origin == origin
    override fun hashCode() = origin.hashCode()
    override fun toString() = "ApiHost($origin)"

    companion object {
        const val PRODUCTION = "https://app.starucation.com"

        val production: ApiHost = ApiHost(PRODUCTION)

        /**
         * A Dev build with no valid Dev host goes nowhere rather than to production: `.invalid` is
         * reserved (RFC 2606) and never resolves, so every call fails as offline.
         */
        const val UNCONFIGURED_DEV = "https://dev-host-not-set.invalid"

        /**
         * The host for this build: production for release builds; for Dev builds, [devOrigin] when it is a
         * plain `https://host` origin (no path, query, user info or port), else [UNCONFIGURED_DEV].
         */
        fun forBuild(devBuild: Boolean, devOrigin: String): ApiHost {
            if (!devBuild) return production
            return ApiHost(parseOrigin(devOrigin) ?: UNCONFIGURED_DEV)
        }

        private val ORIGIN = Regex("^https://([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$")

        internal fun parseOrigin(text: String): String? {
            if (text.any { it.code > 0x7E }) return null // ASCII only: no look-alike or case-folding tricks
            val t = text.trim().lowercase()
            return t.takeIf { ORIGIN.matches(it) }
        }
    }
}
