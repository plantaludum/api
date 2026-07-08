package org.plantaludum.base.server.seeder

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table
import org.springframework.data.repository.CrudRepository
import org.springframework.stereotype.Repository
import java.time.LocalDateTime

/**
 * Bookkeeping row per applied seeder. [id] is the assigned seeder identity ("module:name"), never
 * DB-generated, so writers use `JdbcAggregateOperations.insert` rather than `save` (whose
 * insert-vs-update guess is ambiguous once the id is set).
 */
@Table("seeder_history")
data class SeederHistoryEntity(
    @Id val id: String,
    val type: String,
    val appliedAt: LocalDateTime,
)

@Repository
interface SeederHistoryRepository : CrudRepository<SeederHistoryEntity, String>