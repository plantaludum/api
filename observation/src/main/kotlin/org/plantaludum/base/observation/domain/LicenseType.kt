package org.plantaludum.base.observation.domain

internal enum class LicenseType {
    CC0,
    CC_BY,
    CC_BY_NC,
    CC_BY_SA,
    CC_BY_NC_SA,
    NO_DERIVATIVES,
    ALL_RIGHTS_RESERVED,
    UNKNOWN,
    ;

    companion object {
        private val PARENTHESIZED = Regex("""\(([^()]*)\)\s*$""")

        /**
         * Reads a licence written as free text: a Creative Commons URL, a label such as
         * `CC BY-NC 4.0` or `CC_BY_4_0`, or a credit with the licence in trailing parentheses
         * (`Susan Brown (cc-by-sa)`, the form Pl@ntNet media use). The parentheses are read first,
         * so that a name that happens to contain `by` cannot decide the licence. Null when the
         * text names no known licence, so that a caller can fall back to another source.
         */
        fun parse(raw: String?): LicenseType? {
            val text = raw?.trim()?.ifBlank { null } ?: return null
            PARENTHESIZED.find(text)?.groupValues?.get(1)?.let(::match)?.let { return it }
            return match(text)
        }

        private fun match(text: String): LicenseType? {
            val normalized = text.trim().lowercase().replace('_', '-').replace(' ', '-')
            return when {
                ND_TOKEN.containsMatchIn(normalized) || NO_DERIVATIVES_LABEL.containsMatchIn(normalized) -> NO_DERIVATIVES
                "publicdomain" in normalized || "cc0" in normalized -> CC0
                "by-nc-sa" in normalized -> CC_BY_NC_SA
                "by-nc" in normalized -> CC_BY_NC
                "by-sa" in normalized -> CC_BY_SA
                "licenses/by" in normalized || "cc-by" in normalized -> CC_BY
                "copyright" in normalized || "all-rights-reserved" in normalized -> ALL_RIGHTS_RESERVED
                else -> null
            }
        }

        private val ND_TOKEN = Regex("(?<![a-z0-9])nd(?![a-z0-9])")
        private val NO_DERIVATIVES_LABEL = Regex("no-*deriv")
    }
}
