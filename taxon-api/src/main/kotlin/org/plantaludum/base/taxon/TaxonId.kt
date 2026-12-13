package org.plantaludum.base.taxon

import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import org.plantaludum.common.types.SimpleType
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors

/**
 * A taxon id of the Catalogue of Life (for example `3W7ZK` for *Bellis perennis*). It is an opaque
 * string: never convert it to a number, because GBIF backbone keys are numeric and a numeric id
 * would be read as one of them.
 *
 * The accepted characters are those of the COL ids (uppercase letters, digits, `-`). A wider id
 * from another checklist is rejected here first, which makes the change explicit.
 */
class TaxonId private constructor(override val value: String) : SimpleType<String>() {

    override fun equals(other: Any?): Boolean = other is TaxonId && other.value == value

    override fun hashCode(): Int = value.hashCode()

    companion object {
        const val MAX_LENGTH = 32
        private val FORMAT = Regex("^[0-9A-Z-]+$")

        fun isValid(value: String): Boolean = value.length <= MAX_LENGTH && FORMAT.matches(value)

        context(raise: Raise<ValidationErrors>)
        fun of(value: String): TaxonId {
            if (!isValid(value)) {
                raise.raise(
                    nonEmptyListOf(
                        ValidationError("'$value' is not a valid taxon id (1 to $MAX_LENGTH characters among 0-9, A-Z and '-')"),
                    ),
                )
            }
            return TaxonId(value)
        }
    }
}
