package org.plantaludum.base.quiz.domain.progression

import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.user.UserId
import java.time.Instant

/**
 * Aggregated play stats for one `(userId, quizId)` couple. Only COMPLETED games feed it:
 * [timesPlayed] counts them and [lastPlayedAt] is the latest of their end times. The persistence
 * adapter updates both in the transaction that records the game, with one atomic statement, so
 * that two games recorded at the same time are both counted.
 */
internal data class UserQuizProgression(
    val id: UserQuizProgressionId,
    val userId: UserId,
    val quizId: QuizId,
    val timesPlayed: Long,
    val lastPlayedAt: Instant,
)
