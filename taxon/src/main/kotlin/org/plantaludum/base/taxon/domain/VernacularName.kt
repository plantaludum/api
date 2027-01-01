package org.plantaludum.base.taxon.domain

import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import org.plantaludum.common.types.NonEmptyString
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.toNonEmptyString

/**
 * A common (vernacular) name of a taxon in one language (ISO 639-3, `und` when the source gives
 * none). A taxon may have several names per language; at most one of them is preferred.
 */
internal data class VernacularName(
    val name: NonEmptyString,
    val language: String,
    val preferred: Boolean,
) {
    companion object {
        /** ISO 639-3 code of French, the language of the name given when a taxon is registered. */
        const val FRENCH = "fra"

        /** Language code of a name whose source gives no language. */
        const val UNDETERMINED = "und"

        /**
         * Builds a validated name. Blank (not merely empty) text is rejected: `"  "` would be
         * served as a name, while only a null value says that a taxon has no name.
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
