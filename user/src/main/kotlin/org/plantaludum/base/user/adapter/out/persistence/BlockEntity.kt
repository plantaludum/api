package org.plantaludum.base.user.adapter.out.persistence

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table
import java.time.LocalDateTime

/** [id] is the assigned block id (UUID string). `(blocker, blocked)` is unique. */
@Table("user_block")
internal data class BlockEntity(
    @Id val id: String,
    val blocker: String,
    val blocked: String,
    val createdAt: LocalDateTime,
)
