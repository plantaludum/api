package org.plantaludum.base.quiz.adapter.out.persistence.progression

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table
import java.time.LocalDateTime

/** [id] is the assigned progression id (UUID string). `(userId, quizId)` is unique. */
@Table("quiz_progression")
internal data class UserQuizProgressionEntity(
    @Id val id: String,
    val userId: String,
    val quizId: String,
    val bestScore: Long,
    val timesPlayed: Long,
    val lastPlayedAt: LocalDateTime,
)
