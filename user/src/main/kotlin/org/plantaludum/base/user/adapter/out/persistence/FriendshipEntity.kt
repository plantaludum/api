package org.plantaludum.base.user.adapter.out.persistence

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table
import java.time.LocalDateTime

/**
 * [id] is the assigned friendship id (UUID string), never DB-generated. [lowerUserId]/[upperUserId]
 * hold the canonical [org.plantaludum.base.user.domain.UserPair] and carry a unique constraint so a
 * pair can never be duplicated. [respondedAt] is null while the request is still `PENDING`.
 */
@Table("user_friendship")
internal data class FriendshipEntity(
    @Id val id: String,
    val lowerUserId: String,
    val upperUserId: String,
    val requestedBy: String,
    val status: String,
    val createdAt: LocalDateTime,
    val respondedAt: LocalDateTime?,
)
