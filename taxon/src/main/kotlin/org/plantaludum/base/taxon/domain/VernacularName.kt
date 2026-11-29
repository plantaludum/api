package org.plantaludum.base.taxon.domain

import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import org.plantaludum.common.types.NonEmptyString
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.toNonEmptyString

/**
 * A common (vernacular) name of a taxon in one language, optionally flagged by its source as the
 * preferred one. EXP-01 keeps at most one name per taxon and per language (the persistence key is
 * `(taxon_id, language)`), so a taxon carries a short, ordered [Taxon.vernacularNames] list rather
 * than a free-form history.
 */
internal data class VernacularName(
    val name: NonEmptyString,
    val language: String,
    val preferred: Boolean,
) {
    companion object {
        /** ISO 639-3 code of French, the only language EXP-01 ingests and exposes. */
        const val FRENCH = "fra"

        /**
         * Builds a validated name. Blank (not merely empty) text is rejected: `"  "` would render
         * as an invisible label once the mobile falls back only when the value is null.
         */
        context(raise: Raise<ValidationErrors>)
        fun of(name: String, language: String = FRENCH, preferred: Boolean = false): VernacularName {
            if (name.isBlank()) raise.raise(nonEmptyListOf(ValidationError("A vernacular name must not be blank")))
            if (language.isBlank()) {
                raise.raise(nonEmptyListOf(ValidationError("A vernacular name language must not be blank")))
            }
            return VernacularName(name.toNonEmptyString(), language, preferred)
        }
    }
}
