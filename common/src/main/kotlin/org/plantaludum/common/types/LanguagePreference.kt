package org.plantaludum.common.types

import java.util.Locale

/**
 * The languages a reader wants vernacular names in, as ISO 639-3 codes, best first.
 *
 * English is always present: it is the fallback of every reader. It is appended at the end unless
 * the reader asks for it, in which case it keeps the rank the reader gave it, so that `en, fr` is
 * served English names first. `und` (no language) is never part of a preference.
 */
@ConsistentCopyVisibility
data class LanguagePreference private constructor(
    val languages: List<String>,
    /**
     * The codes the reader asked for, best first: [languages] without the English fallback when
     * the reader did not name English. Empty when the reader asked for nothing usable.
     */
    val requested: List<String>,
) {

    companion object {
        /** Most languages a reader can ask for, English excluded. It bounds the search queries. */
        const val MAX_REQUESTED_LANGUAGES = 3

        private const val ENGLISH = "eng"
        private const val UNDETERMINED = "und"
        private val ISO_639_3 = Regex("[a-z]{3}")

        /**
         * Codes that the referential stores differently from what clients send, or that have a
         * close second choice in the stored data. Keys are primary subtags or ISO 639-3 codes.
         */
        private val EQUIVALENCES: Map<String, List<String>> = buildMap {
            listOf("nb", "nob").forEach { put(it, listOf("nob", "nor")) }
            listOf("nn", "nno").forEach { put(it, listOf("nno", "nor")) }
            listOf("no", "nor").forEach { put(it, listOf("nor", "nob")) }
            listOf("zh", "zho", "cmn").forEach { put(it, listOf("zho")) }
            put("yue", listOf("yue", "zho"))
            put("zsm", listOf("zsm", "msa"))
            listOf("ms", "msa").forEach { put(it, listOf("msa", "zsm")) }
        }

        val DEFAULT: LanguagePreference = of()

        /** Builds a preference from ISO 639-3 codes. Malformed codes and `und` are left out. */
        fun of(vararg iso3: String): LanguagePreference = normalized(iso3.asList())

        /**
         * Reads an `Accept-Language` header (BCP 47 weighted list). The function accepts any input:
         * a header that cannot be parsed gives [DEFAULT], and an unknown language is ignored,
         * because a bad header must never fail a read. Region and script are ignored.
         */
        fun fromAcceptLanguage(header: String?): LanguagePreference {
            if (header.isNullOrBlank()) return DEFAULT
            val ranges = runCatching { rangesOf(header) }.getOrElse { return DEFAULT }
            return normalized(
                ranges.filter { it.weight > 0.0 }.flatMap { codesFor(it.range.substringBefore('-')) },
            )
        }

        // Each element is parsed alone and only its first range is kept, because the JDK adds IANA
        // aliases after it: `nn` also gives `no-nyn`, which would add Bokmål to a Nynorsk reader.
        private fun rangesOf(header: String): List<Locale.LanguageRange> =
            header.split(',')
                .filter { it.isNotBlank() }
                .map { Locale.LanguageRange.parse(it).first() }
                .sortedByDescending { it.weight }

        // The table is read before the JDK so that a code such as `cmn` or `zsm`, which the JDK
        // cannot convert, is never dropped.
        private fun codesFor(subtag: String): List<String> {
            EQUIVALENCES[subtag]?.let { return it }
            val iso3 = runCatching { Locale.forLanguageTag(subtag).isO3Language }.getOrDefault("")
            return EQUIVALENCES[iso3] ?: listOf(iso3)
        }

        private fun normalized(codes: List<String>): LanguagePreference {
            val usable = codes.filter { ISO_639_3.matches(it) && it != UNDETERMINED }.distinct()
            val kept = usable.filter { it != ENGLISH }.take(MAX_REQUESTED_LANGUAGES).toSet() + ENGLISH
            val ordered = usable.filter { it in kept }
            return LanguagePreference(
                languages = if (ENGLISH in ordered) ordered else ordered + ENGLISH,
                requested = ordered,
            )
        }
    }
}
