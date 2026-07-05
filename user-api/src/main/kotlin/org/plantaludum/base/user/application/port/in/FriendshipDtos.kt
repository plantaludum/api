package org.plantaludum.base.user.application.port.`in`

import java.time.LocalDateTime

/** Lifecycle of a friendship, mirroring the domain's FriendshipStatus. */
enum class FriendshipStatusDto {
    PENDING,
    ACCEPTED,
    DECLINED,
}

// In
data class SendFriendRequestDtoIn(val targetUserId: String)

data class RespondToFriendRequestDtoIn(val accept: Boolean)

// Out
/**
 * [userA]/[userB] are the canonical `lower`/`upper` of the pair; a consumer derives "the other
 * user" relative to whoever it queried for. [requestedBy] preserves who initiated the request.
 * [respondedAt] is set only once the request has been accepted or declined.
 */
data class FriendshipDtoOut(
    val id: String,
    val userA: String,
    val userB: String,
    val requestedBy: String,
    val status: FriendshipStatusDto,
    val createdAt: LocalDateTime,
    val respondedAt: LocalDateTime?,
)
