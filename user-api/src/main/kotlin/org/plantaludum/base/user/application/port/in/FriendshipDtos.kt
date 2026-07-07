package org.plantaludum.base.user.application.port.`in`

import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDateTime

/** Lifecycle of a friendship, mirroring the domain's FriendshipStatus. */
@Schema(description = "Lifecycle state of a friendship.")
enum class FriendshipStatusDto {
    PENDING,
    ACCEPTED,
    DECLINED,
}

// In
@Schema(description = "Request body to send a friend request.")
data class SendFriendRequestDtoIn(
    @get:Schema(description = "Id of the user the request is sent to.", example = "3f8b1c2d-1e2a-4c3b-9d4e-5f6a7b8c9d0e")
    val targetUserId: String,
)

@Schema(description = "Request body to accept or decline a received friend request.")
data class RespondToFriendRequestDtoIn(
    @get:Schema(description = "`true` to accept the request, `false` to decline it.", example = "true")
    val accept: Boolean,
)

// Out
/**
 * [userA]/[userB] are the canonical `lower`/`upper` of the pair; a consumer derives "the other
 * user" relative to whoever it queried for. [requestedBy] preserves who initiated the request.
 * [respondedAt] is set only once the request has been accepted or declined.
 */
@Schema(description = "A friendship between two users, in any lifecycle state.")
data class FriendshipDtoOut(
    @get:Schema(description = "Unique friendship id.", example = "8a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d")
    val id: String,
    @get:Schema(description = "Canonical lower user id of the pair.")
    val userA: String,
    @get:Schema(description = "Canonical upper user id of the pair.")
    val userB: String,
    @get:Schema(description = "Id of the user who initiated the request.")
    val requestedBy: String,
    val status: FriendshipStatusDto,
    @get:Schema(description = "When the request was created.")
    val createdAt: LocalDateTime,
    @get:Schema(description = "When the request was accepted or declined; null while still pending.", nullable = true)
    val respondedAt: LocalDateTime?,
)

@Schema(description = "Whether the authenticated user and another user are accepted friends.")
data class AreFriendsDtoOut(
    @get:Schema(description = "`true` if the two users are accepted friends.", example = "true")
    val areFriends: Boolean,
)