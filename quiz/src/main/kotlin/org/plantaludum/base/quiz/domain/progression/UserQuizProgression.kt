package org.plantaludum.base.quiz.domain.progression

import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.user.UserId
import java.time.LocalDateTime

/**
 * Aggregated play stats for one `(userId, quizId)` couple. Only COMPLETED games feed it (see
 * RecordUserQuizGameUseCase). [recordCompletion] returns the updated snapshot, keeping the aggregate
 * immutable.
 */
internal data class UserQuizProgression private constructor(
    val id: UserQuizProgressionId,
    val userId: UserId,
    val quizId: QuizId,
    val bestScore: Long,
    val timesPlayed: Long,
    val lastPlayedAt: LocalDateTime,
) {
    /** Fold a newly completed game into these stats. */
    fun recordCompletion(score: Long, at: LocalDateTime): UserQuizProgression = UserQuizProgression(
        id = id,
        userId = userId,
        quizId = quizId,
        bestScore = maxOf(bestScore, score),
        timesPlayed = timesPlayed + 1,
        lastPlayedAt = at,
    )

    companion object {
        fun of(
            id: UserQuizProgressionId,
            userId: UserId,
            quizId: QuizId,
            bestScore: Long,
            timesPlayed: Long,
            lastPlayedAt: LocalDateTime,
        ): UserQuizProgression = UserQuizProgression(id, userId, quizId, bestScore, timesPlayed, lastPlayedAt)

        /** The progression after a user's very first completion of a quiz. */
        fun firstCompletion(userId: UserId, quizId: QuizId, score: Long, at: LocalDateTime): UserQuizProgression =
            UserQuizProgression(UserQuizProgressionId.generate(), userId, quizId, score, 1, at)
    }
}
