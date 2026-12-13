package org.plantaludum.base.quiz.domain.game

import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import arrow.core.raise.ensure
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors

/**
 * A single wrong answer within a recorded game: the species that was being asked
 * ([correctTaxonId]) and the taxon the player answered instead ([answeredTaxonId]). The two
 * cannot be equal — an "error" you answered correctly is nonsense.
 */
internal data class UserQuizGameError private constructor(
    val correctTaxonId: TaxonId,
    val answeredTaxonId: TaxonId,
) {
    companion object {
        context(raise: Raise<ValidationErrors>)
        fun of(correctTaxonId: String, answeredTaxonId: String): UserQuizGameError {
            raise.ensure(correctTaxonId != answeredTaxonId) {
                nonEmptyListOf(ValidationError("A game error's correct and answered taxa cannot be the same ($correctTaxonId)"))
            }
            return UserQuizGameError(TaxonId.of(correctTaxonId), TaxonId.of(answeredTaxonId))
        }
    }
}
