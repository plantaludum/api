package org.plantaludum.base.quiz.domain.game

import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import arrow.core.raise.ensure
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.user.UserId
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors
import java.time.LocalDateTime

/**
 * A finished game session, recorded immutably in a terminal [status]. Field-level invariants
 * (non-negative score/duration, coherent timestamps) live here; cross-aggregate invariants
 * (errors reference species that belong to the quiz, error count within bounds) are checked in
 * the workflow, where the owning [org.plantaludum.base.quiz.domain.Quiz] is available.
 */
internal data class UserQuizGame private constructor(
    val id: UserQuizGameId,
    val userId: UserId,
    val quizId: QuizId,
    val status: GameStatus,
    val score: Long,
    val durationSeconds: Long,
    val startedAt: LocalDateTime,
    val finishedAt: LocalDateTime,
    val errors: List<UserQuizGameError>,
) {
    companion object {
        context(raise: Raise<ValidationErrors>)
        fun of(
            id: UserQuizGameId,
            userId: UserId,
            quizId: QuizId,
            status: GameStatus,
            score: Long,
            durationSeconds: Long,
            startedAt: LocalDateTime,
            finishedAt: LocalDateTime,
            errors: List<UserQuizGameError>,
        ): UserQuizGame {
            raise.ensure(score >= 0) {
                nonEmptyListOf(ValidationError("A game score cannot be negative (got $score)"))
            }
            raise.ensure(durationSeconds >= 0) {
                nonEmptyListOf(ValidationError("A game duration cannot be negative (got $durationSeconds)"))
            }
            raise.ensure(!finishedAt.isBefore(startedAt)) {
                nonEmptyListOf(ValidationError("A game cannot finish before it started ($finishedAt < $startedAt)"))
            }
            return UserQuizGame(id, userId, quizId, status, score, durationSeconds, startedAt, finishedAt, errors)
        }
    }
}
