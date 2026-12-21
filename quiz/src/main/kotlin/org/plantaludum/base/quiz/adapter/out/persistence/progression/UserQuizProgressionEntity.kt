package org.plantaludum.base.quiz.adapter.out.persistence.progression

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table
import java.time.Instant

/** [id] is the assigned progression id (UUID string). `(userId, quizId)` is unique. */
@Table("quiz_progression")
internal data class UserQuizProgressionEntity(
    @Id val id: String,
    val userId: String,
    val quizId: String,
    val timesPlayed: Long,
    val lastPlayedAt: Instant,
)
