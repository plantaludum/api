package org.plantaludum.base.taxon.domain

import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors

/**
 * A taxon rank in its stored form: the ColDP rank, trimmed and lowercased (`species`, `genus`,
 * `unranked`, `section botany`...). Ranks outside the Linnaean list are kept verbatim instead of
 * being refused, because the referential uses them for accepted taxa.
 */
@JvmInline
internal value class Rank private constructor(val value: String) {
    val isSpecies: Boolean get() = value == SPECIES

    companion object {
        const val SPECIES = "species"
        const val MAX_LENGTH = 64

        context(raise: Raise<ValidationErrors>)
        fun of(raw: String): Rank {
            val normalized = raw.trim().lowercase()
            if (normalized.isEmpty() || normalized.length > MAX_LENGTH) {
                raise.raise(nonEmptyListOf(ValidationError("A taxon rank must have 1 to $MAX_LENGTH characters, got '$raw'")))
            }
            return Rank(normalized)
        }
    }
}
