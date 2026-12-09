package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import org.plantaludum.base.user.application.port.`in`.FriendshipApi
import org.plantaludum.base.user.application.port.`in`.FriendshipStatusDto
import org.plantaludum.base.user.application.port.`in`.GetFriendsQuery
import org.plantaludum.base.quiz.domain.Quiz
import org.plantaludum.base.quiz.domain.QuizVisibility
import org.plantaludum.base.quiz.domain.UserRegisteredQuiz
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

/**
 * The friends of [callerId] that matter to decide who sees [quiz]. Friends only matter for a
 * FRIEND quiz of another author, so the friendship lookup runs only then; every other case
 * returns an empty set without a call.
 *
 * A failed lookup is returned as an error, never as an empty set: "no friends" would hide an
 * outage, and the callers must not widen authorization by falling back to "visible".
 */
internal suspend fun friendIdsNeededFor(
  friendshipApi: FriendshipApi,
  quiz: Quiz,
  callerId: String?,
): Either<ApplicationError, Set<String>> {
  val needsFriends = callerId != null &&
    quiz is UserRegisteredQuiz &&
    quiz.visibility == QuizVisibility.FRIEND &&
    quiz.author.value != callerId
  if (!needsFriends) return Either.Right(emptySet())
  return acceptedFriendIds(friendshipApi, callerId)
}
