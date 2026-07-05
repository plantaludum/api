package org.plantaludum.base.user.application.mappers

import org.plantaludum.base.user.application.port.`in`.FriendshipDtoOut
import org.plantaludum.base.user.application.port.`in`.FriendshipStatusDto
import org.plantaludum.base.user.domain.Friendship
import org.plantaludum.base.user.domain.FriendshipStatus
import org.plantaludum.base.user.domain.RespondedFriendship

internal fun Friendship.toDtoOut(): FriendshipDtoOut = FriendshipDtoOut(
    id = id.value,
    userA = pair.lower.value,
    userB = pair.upper.value,
    requestedBy = requestedBy.value,
    status = when (status) {
        FriendshipStatus.PENDING -> FriendshipStatusDto.PENDING
        FriendshipStatus.ACCEPTED -> FriendshipStatusDto.ACCEPTED
        FriendshipStatus.DECLINED -> FriendshipStatusDto.DECLINED
    },
    createdAt = createdAt,
    respondedAt = (this as? RespondedFriendship)?.respondedAt,
)
