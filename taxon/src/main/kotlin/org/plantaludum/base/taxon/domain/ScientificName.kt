package org.plantaludum.base.taxon.domain

import arrow.core.raise.Raise
import arrow.core.raise.context.bind
import org.plantaludum.common.types.NonEmptyString
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.ensure
import org.plantaludum.common.types.toNonEmptyString
import org.valiktor.validate

internal data class ScientificName(
    val full: NonEmptyString,
    val canonical: NonEmptyString,
    val authorship: String?
) {
    companion object {
        context(_: Raise<ValidationErrors>)
        fun of(full: String, canonical: String, authorship: String?): ScientificName = ensure {
            validate(
                ScientificName(
                    full.toNonEmptyString(),
                    canonical.toNonEmptyString(),
                    authorship,
                )
            ) {
            }
        }.bind()
    }
}
