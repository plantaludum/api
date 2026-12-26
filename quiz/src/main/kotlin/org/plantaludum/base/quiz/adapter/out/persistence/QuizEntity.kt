package org.plantaludum.base.quiz.adapter.out.persistence

import org.springframework.data.annotation.Id
import org.springframework.data.annotation.ReadOnlyProperty
import org.springframework.data.relational.core.mapping.MappedCollection
import org.springframework.data.relational.core.mapping.Table
import java.time.Instant
import java.time.LocalDateTime

/**
 * [id] is the assigned quiz id (UUID string), never DB-generated — so the persistence adapter
 * uses an explicit `insert()` rather than `save()`, whose insert-vs-update guess is ambiguous
 * once the id is set up front. [type] discriminates the sealed domain Quiz variant; [author] is
 * set only for USER_REGISTERED quizzes and [assignedTo] only for SYSTEM_GENERATED ones.
 *
 * [speciesChangedAt] is read only, because the quiz DTO the entity is built from does not carry it:
 * writing the entity would erase the stored time. The adapter sets the column with its own statement.
 */
@Table("quiz")
internal data class QuizEntity(
    @Id val id: String,
    val name: String,
    val type: String,
    val visibility: String,
    val author: String?,
    val assignedTo: String?,
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime,
    val language: String? = null,
    @ReadOnlyProperty val speciesChangedAt: Instant? = null,
    @MappedCollection(idColumn = "quiz_id")
    val species: Set<QuizSpeciesRecord> = emptySet(),
)

@Table("quiz_species")
internal data class QuizSpeciesRecord(
    @Id val id: Long? = null,
    val taxonId: String,
    @MappedCollection(idColumn = "quiz_species_id")
    val observations: Set<QuizSpeciesObservationRecord> = emptySet(),
)

@Table("quiz_species_observation")
internal data class QuizSpeciesObservationRecord(
    val observationId: Long,
)
