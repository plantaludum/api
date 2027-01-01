package org.plantaludum.base.taxon.domain

import org.plantaludum.common.types.LanguagePreference
import java.util.Locale

/**
 * The names of a taxon in one language. [language] is the code a reader is given: the two-letter
 * ISO 639-1 code when the language has one, else the stored ISO 639-3 code.
 */
internal data class VernacularNameGroup(
    val language: String,
    val names: List<VernacularName>,
)

/**
 * All the names grouped by language: first the languages of [preference] in its order, which ends
 * with English when the reader did not rank it, then the other languages by the code given to the
 * reader. Within a group, the preferred name, then alphabetical order with accents folded. Names
 * of undetermined language are left out.
 */
internal fun List<VernacularName>.groupedFor(preference: LanguagePreference): List<VernacularNameGroup> {
    val rank = preference.languages.withIndex().associate { (index, language) -> language to index }
    return filter { it.language != VernacularName.UNDETERMINED }
        .groupBy { it.language }
        .entries
        .sortedWith(
            compareBy<Map.Entry<String, List<VernacularName>>> { rank[it.key] ?: Int.MAX_VALUE }
                .thenBy { readerLanguageCode(it.key) },
        )
        .map { (language, names) -> VernacularNameGroup(readerLanguageCode(language), names.sortedWith(PREFERRED_THEN_ALPHABETICAL)) }
}

/** The two-letter code of [iso3] when ISO 639-1 has one, else [iso3] itself. */
internal fun readerLanguageCode(iso3: String): String = TWO_LETTER_CODES[iso3] ?: iso3

// The JDK lists withdrawn two-letter codes too (`iw`, `in`, `ji`). `Locale.getLanguage` gives the
// current code of each, so two codes of one language give the same entry.
private val TWO_LETTER_CODES: Map<String, String> =
    Locale.getISOLanguages().mapNotNull { code ->
        val locale = Locale.forLanguageTag(code)
        runCatching { locale.isO3Language }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { it to locale.language }
    }.toMap()
