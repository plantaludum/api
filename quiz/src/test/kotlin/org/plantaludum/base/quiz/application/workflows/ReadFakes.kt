package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import org.plantaludum.base.user.application.port.`in`.AreFriendsQuery
import org.plantaludum.base.user.application.port.`in`.CancelFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.FriendshipApi
import org.plantaludum.base.user.application.port.`in`.FriendshipDtoOut
import org.plantaludum.base.user.application.port.`in`.FriendshipStatusDto
import org.plantaludum.base.user.application.port.`in`.FriendsRetrievedEvent
import org.plantaludum.base.user.application.port.`in`.GetFriendsQuery
import org.plantaludum.base.user.application.port.`in`.GetPendingFriendRequestsQuery
import org.plantaludum.base.user.application.port.`in`.RemoveFriendCommand
import org.plantaludum.base.user.application.port.`in`.RespondToFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.SendFriendRequestCommand
import org.plantaludum.common.application.error.ApplicationError
import java.time.LocalDateTime

/** Friendship port for the read use cases: only getFriends is used, and its calls are counted. */
internal class ReadFakeFriendshipApi(
    private val acceptedFriendsOf: Map<String, Set<String>> = emptyMap(),
    private val failing: Boolean = false,
) : FriendshipApi {
    var getFriendsCalls = 0
    override suspend fun getFriends(query: GetFriendsQuery): Either<ApplicationError, FriendsRetrievedEvent> {
        getFriendsCalls++
        if (failing) return Either.Left(ApplicationError.Unexpected(message = "user module down"))
        val friendships = acceptedFriendsOf[query.userId].orEmpty().map { other ->
            FriendshipDtoOut(
                id = "f-$other", userA = query.userId, userB = other, requestedBy = query.userId,
                status = FriendshipStatusDto.ACCEPTED, createdAt = LocalDateTime.now(), respondedAt = null,
            )
        }
        return Either.Right(FriendsRetrievedEvent(friendships))
    }
    override suspend fun sendFriendRequest(command: SendFriendRequestCommand) = TODO()
    override suspend fun respondToFriendRequest(command: RespondToFriendRequestCommand) = TODO()
    override suspend fun cancelFriendRequest(command: CancelFriendRequestCommand) = TODO()
    override suspend fun removeFriend(command: RemoveFriendCommand) = TODO()
    override suspend fun getPendingFriendRequests(query: GetPendingFriendRequestsQuery) = TODO()
    override suspend fun areFriends(query: AreFriendsQuery) = TODO()
}
