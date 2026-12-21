package org.plantaludum.base.quiz.domain.game

import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import arrow.core.raise.ensure
import arrow.core.raise.ensureNotNull
import org.plantaludum.base.taxon.TaxonId
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors

internal enum class GameErrorReason {
    WRONG_ANSWER,
    SKIPPED,
    TIME_UP,
}

/**
 * A question that the player did not find, on the species [correctTaxonId]. Only a wrong answer
 * carries the taxon the player answered, so a skipped question with an answer cannot be built.
 */
internal sealed interface UserQuizGameError {
    val correctTaxonId: TaxonId

    data class WrongAnswer internal constructor(
        override val correctTaxonId: TaxonId,
        val answeredTaxonId: TaxonId,
    ) : UserQuizGameError

    data class Skipped internal constructor(override val correctTaxonId: TaxonId) : UserQuizGameError

    data class TimeUp internal constructor(override val correctTaxonId: TaxonId) : UserQuizGameError

    companion object {
        context(raise: Raise<ValidationErrors>)
        fun of(correctTaxonId: String, reason: GameErrorReason, answeredTaxonId: String?): UserQuizGameError {
            val correct = TaxonId.of(correctTaxonId)
            return when (reason) {
                GameErrorReason.WRONG_ANSWER -> {
                    val answered = raise.ensureNotNull(answeredTaxonId) {
                        nonEmptyListOf(ValidationError("A wrong answer on $correctTaxonId needs the taxon the player answered"))
                    }
                    raise.ensure(correctTaxonId != answered) {
                        nonEmptyListOf(
                            ValidationError("A wrong answer cannot have the same correct and answered taxa ($correctTaxonId)"),
                        )
                    }
                    WrongAnswer(correct, TaxonId.of(answered))
                }
                GameErrorReason.SKIPPED -> {
                    raise.ensureNoAnswer(correctTaxonId, reason, answeredTaxonId)
                    Skipped(correct)
                }
                GameErrorReason.TIME_UP -> {
                    raise.ensureNoAnswer(correctTaxonId, reason, answeredTaxonId)
                    TimeUp(correct)
                }
            }
        }

        private fun Raise<ValidationErrors>.ensureNoAnswer(
            correctTaxonId: String,
            reason: GameErrorReason,
            answeredTaxonId: String?,
        ) {
            ensure(answeredTaxonId == null) {
                nonEmptyListOf(ValidationError("A $reason mistake on $correctTaxonId cannot have an answered taxon"))
            }
        }
    }
}

internal val UserQuizGameError.reason: GameErrorReason
    get() = when (this) {
        is UserQuizGameError.WrongAnswer -> GameErrorReason.WRONG_ANSWER
        is UserQuizGameError.Skipped -> GameErrorReason.SKIPPED
        is UserQuizGameError.TimeUp -> GameErrorReason.TIME_UP
    }

internal val UserQuizGameError.answeredTaxonId: TaxonId?
    get() = when (this) {
        is UserQuizGameError.WrongAnswer -> answeredTaxonId
        is UserQuizGameError.Skipped, is UserQuizGameError.TimeUp -> null
    }

/** Each plant played gives at most this many questions, so a species has at most this many mistakes. */
internal const val QUESTIONS_PER_PLANT = 2

context(raise: Raise<ValidationErrors>)
internal fun List<UserQuizGameError>.ensureWithinQuestionsPerPlant() {
    val overLimit = groupingBy { it.correctTaxonId.value }.eachCount().filterValues { it > QUESTIONS_PER_PLANT }
    raise.ensure(overLimit.isEmpty()) {
        nonEmptyListOf(
            ValidationError("A game has at most $QUESTIONS_PER_PLANT mistakes per species (too many on ${overLimit.keys.joinToString()})"),
        )
    }
}
