package org.plantaludum.base.quiz.adapter.out.persistence.game

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.MappedCollection
import org.springframework.data.relational.core.mapping.Table
import java.time.LocalDateTime

/**
 * [id] is the assigned game id (UUID string), never DB-generated — so the persistence adapter
 * uses an explicit `insert()`. [errors] is the aggregate's child collection, mirroring
 * QuizEntity → quiz_species.
 */
@Table("quiz_game")
internal data class UserQuizGameEntity(
    @Id val id: String,
    val userId: String,
    val quizId: String,
    val status: String,
    val score: Long,
    val durationSeconds: Long,
    val startedAt: LocalDateTime,
    val finishedAt: LocalDateTime,
    @MappedCollection(idColumn = "game_id")
    val errors: Set<UserQuizGameErrorRecord> = emptySet(),
)

@Table("quiz_game_error")
internal data class UserQuizGameErrorRecord(
    @Id val id: Long? = null,
    val correctTaxonId: String,
    val answeredTaxonId: String,
)
