package org.plantaludum.base.taxon.domain

import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import arrow.core.raise.ensure
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors

/** A taxon name search term: trimmed and at least [MIN_LENGTH] characters long. */
@JvmInline
internal value class TaxonSearchTerm private constructor(val value: String) {
    companion object {
        const val MIN_LENGTH = 2

        context(raise: Raise<ValidationErrors>)
        fun of(raw: String): TaxonSearchTerm {
            val term = raw.trim()
            raise.ensure(term.length >= MIN_LENGTH) {
                nonEmptyListOf(ValidationError("The search term must have at least $MIN_LENGTH characters, got ${term.length}"))
            }
            return TaxonSearchTerm(term)
        }
    }
}
