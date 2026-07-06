package org.plantaludum.base.quiz.adapter.out.persistence.like

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table
import java.time.LocalDateTime

/** [id] is the assigned like id (UUID string). `(userId, quizId)` is unique. */
@Table("quiz_like")
internal data class UserQuizLikeEntity(
    @Id val id: String,
    val userId: String,
    val quizId: String,
    val likedAt: LocalDateTime,
)
