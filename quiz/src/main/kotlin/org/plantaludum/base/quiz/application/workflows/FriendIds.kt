package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import org.plantaludum.base.user.application.port.`in`.FriendshipApi
import org.plantaludum.base.user.application.port.`in`.FriendshipStatusDto
import org.plantaludum.base.user.application.port.`in`.GetFriendsQuery
import org.plantaludum.common.application.error.ApplicationError

/**
 * Ids of the users who share an ACCEPTED friendship with [callerId]; empty for an anonymous caller.
 * Search and like share this definition so that a FRIEND quiz is visible to the same people in both.
 */
internal suspend fun acceptedFriendIds(
  friendshipApi: FriendshipApi,
  callerId: String?,
): Either<ApplicationError, Set<String>> {
  if (callerId == null) return Either.Right(emptySet())
  return friendshipApi.getFriends(GetFriendsQuery(callerId)).map { event ->
    event.friends
      .filter { it.status == FriendshipStatusDto.ACCEPTED }
      .map { if (it.userA == callerId) it.userB else it.userA }
      .toSet()
  }
}
