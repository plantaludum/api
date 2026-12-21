package org.plantaludum.base.quiz.domain.game

import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import arrow.core.raise.ensure
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.user.UserId
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors
import java.time.Instant

/**
 * A finished game session, recorded immutably in a terminal [status]. A game has no score: it
 * carries its [questionCount] and its [rightAnswerCount], and [errors] lists the questions not
 * found, in the order of the game.
 *
 * The invariants that need only the game live here. Those that need the quiz (the species of the
 * mistakes and the number of plants played) are checked in the workflow with
 * [GameSettings.ensureFits], where the owning [org.plantaludum.base.quiz.domain.Quiz] is available.
 */
internal data class UserQuizGame private constructor(
    val id: UserQuizGameId,
    val userId: UserId,
    val quizId: QuizId,
    val status: GameStatus,
    val settings: GameSettings,
    val questionCount: Int,
    val rightAnswerCount: Int,
    val durationSeconds: Long,
    val startedAt: Instant,
    val finishedAt: Instant,
    val errors: List<UserQuizGameError>,
) {
    companion object {
        context(raise: Raise<ValidationErrors>)
        fun of(
            id: UserQuizGameId,
            userId: UserId,
            quizId: QuizId,
            status: GameStatus,
            settings: GameSettings,
            questionCount: Int,
            rightAnswerCount: Int,
            durationSeconds: Long,
            startedAt: Instant,
            finishedAt: Instant,
            errors: List<UserQuizGameError>,
        ): UserQuizGame {
            raise.ensure(questionCount >= 1) {
                nonEmptyListOf(ValidationError("A game has at least one question (got $questionCount)"))
            }
            val maxQuestions = QUESTIONS_PER_PLANT * settings.plantCount
            raise.ensure(questionCount <= maxQuestions) {
                nonEmptyListOf(
                    ValidationError(
                        "A game of ${settings.plantCount} plants has at most $maxQuestions questions (got $questionCount)",
                    ),
                )
            }
            raise.ensure(rightAnswerCount >= 0) {
                nonEmptyListOf(ValidationError("A number of right answers cannot be negative (got $rightAnswerCount)"))
            }
            val answered = rightAnswerCount + errors.size
            when (status) {
                GameStatus.COMPLETED -> raise.ensure(answered == questionCount) {
                    nonEmptyListOf(
                        ValidationError(
                            "A completed game of $questionCount questions needs as many right answers and mistakes " +
                                "(got $rightAnswerCount and ${errors.size})",
                        ),
                    )
                }
                GameStatus.ABANDONED -> raise.ensure(answered <= questionCount) {
                    nonEmptyListOf(
                        ValidationError(
                            "An abandoned game of $questionCount questions cannot have more right answers and mistakes " +
                                "(got $rightAnswerCount and ${errors.size})",
                        ),
                    )
                }
            }
            raise.ensure(durationSeconds >= 0) {
                nonEmptyListOf(ValidationError("A game duration cannot be negative (got $durationSeconds)"))
            }
            raise.ensure(!finishedAt.isBefore(startedAt)) {
                nonEmptyListOf(ValidationError("A game cannot finish before it started ($finishedAt < $startedAt)"))
            }
            return UserQuizGame(
                id, userId, quizId, status, settings, questionCount, rightAnswerCount, durationSeconds, startedAt, finishedAt, errors,
            )
        }
    }
}
