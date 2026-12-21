package org.plantaludum.base.quiz.domain.game

import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import arrow.core.raise.ensure
import org.plantaludum.base.quiz.domain.MIN_SPECIES
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors

internal enum class GameLevel {
    DISCOVERY,
    INTERMEDIATE,
    EXPERT,
    CUSTOM,
}

internal enum class GameNames {
    BOTH,
    COMMON,
    SCIENTIFIC,
}

internal const val MIN_PHOTOS_PER_QUESTION = 1
internal const val MAX_PHOTOS_PER_QUESTION = 3

/**
 * The settings a game was played with. [plantCount] is the number of plants really played, which
 * can be lower than the number of species of the quiz. [timeLimitSeconds] is null for a game
 * without a time limit.
 */
internal data class GameSettings private constructor(
    val level: GameLevel,
    val plantCount: Int,
    val photosPerQuestion: Int,
    val names: GameNames,
    val timeLimitSeconds: Int?,
) {
    /** A game cannot play more plants than its quiz has species. */
    context(raise: Raise<ValidationErrors>)
    fun ensureFits(quizSpeciesCount: Int) {
        raise.ensure(plantCount <= quizSpeciesCount) {
            nonEmptyListOf(
                ValidationError("A game cannot play more plants ($plantCount) than the quiz has species ($quizSpeciesCount)"),
            )
        }
    }

    companion object {
        context(raise: Raise<ValidationErrors>)
        fun of(
            level: GameLevel,
            plantCount: Int,
            photosPerQuestion: Int,
            names: GameNames,
            timeLimitSeconds: Int?,
        ): GameSettings {
            raise.ensure(plantCount >= MIN_SPECIES) {
                nonEmptyListOf(ValidationError("A game plays at least $MIN_SPECIES plants (got $plantCount)"))
            }
            raise.ensure(photosPerQuestion in MIN_PHOTOS_PER_QUESTION..MAX_PHOTOS_PER_QUESTION) {
                nonEmptyListOf(
                    ValidationError(
                        "A question shows $MIN_PHOTOS_PER_QUESTION to $MAX_PHOTOS_PER_QUESTION photos (got $photosPerQuestion)",
                    ),
                )
            }
            raise.ensure(timeLimitSeconds == null || timeLimitSeconds > 0) {
                nonEmptyListOf(ValidationError("A time limit must be positive (got $timeLimitSeconds)"))
            }
            return GameSettings(level, plantCount, photosPerQuestion, names, timeLimitSeconds)
        }
    }
}
