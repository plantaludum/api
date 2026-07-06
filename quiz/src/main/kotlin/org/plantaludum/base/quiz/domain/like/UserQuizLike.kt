package org.plantaludum.base.quiz.domain.like

import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.user.UserId
import java.time.LocalDateTime

/**
 * A user's like on a quiz. Plain immutable aggregate with no lifecycle (mirrors the User
 * context's Block). Uniqueness of `(userId, quizId)` is enforced at the workflow and DB level,
 * not here.
 */
internal data class UserQuizLike(
    val id: UserQuizLikeId,
    val userId: UserId,
    val quizId: QuizId,
    val likedAt: LocalDateTime,
)
