package org.plantaludum.base.user.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.AuthorizationApplicationError
import org.plantaludum.common.application.error.ConflictApplicationError
import org.plantaludum.common.application.error.NotFoundApplicationError
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Command
import org.plantaludum.common.usecase.Query

// Commands
data class SendFriendRequestCommand(
    val requesterId: String,
    val targetUserId: String,
) : Command

data class RespondToFriendRequestCommand(
    val responderId: String,
    val friendshipId: String,
    val accept: Boolean,
) : Command

data class CancelFriendRequestCommand(
    val requesterId: String,
    val friendshipId: String,
) : Command

data class RemoveFriendCommand(
    val userId: String,
    val friendshipId: String,
) : Command

// Queries
data class GetFriendsQuery(val userId: String) : Query

data class GetPendingFriendRequestsQuery(val userId: String) : Query

data class AreFriendsQuery(val userId: String, val otherUserId: String) : Query

// Events
sealed interface FriendshipEvent

data class FriendRequestSentEvent(val friendship: FriendshipDtoOut) : AppEvent(), FriendshipEvent

data class FriendRequestRespondedEvent(val friendship: FriendshipDtoOut) : AppEvent(), FriendshipEvent

data class FriendRequestCancelledEvent(val friendshipId: String) : AppEvent(), FriendshipEvent

data class FriendRemovedEvent(val friendshipId: String) : AppEvent(), FriendshipEvent

data class FriendsRetrievedEvent(val friends: List<FriendshipDtoOut>) : AppEvent(), FriendshipEvent

data class PendingFriendRequestsRetrievedEvent(val requests: List<FriendshipDtoOut>) : AppEvent(), FriendshipEvent

data class FriendshipStatusRetrievedEvent(val areFriends: Boolean) : AppEvent(), FriendshipEvent

// Errors
sealed interface FriendshipError : ApplicationError

data class FriendshipNotFoundError(override val message: String) : FriendshipError, NotFoundApplicationError {
    override val code = "FRIENDSHIP_NOT_FOUND"
    override val metadata: Map<String, String> = emptyMap()
}

data class FriendshipAlreadyExistsError(override val message: String) : FriendshipError, ConflictApplicationError {
    override val code = "FRIENDSHIP_ALREADY_EXISTS"
    override val metadata: Map<String, String> = emptyMap()
}

/** The caller may not act on this friendship (e.g. responding to a request they sent, or
 *  cancelling/removing a friendship they are not the relevant party of). */
data class FriendshipAccessDeniedError(override val message: String) : FriendshipError, AuthorizationApplicationError {
    override val code = "FRIENDSHIP_ACCESS_DENIED"
    override val metadata: Map<String, String> = emptyMap()
}

data class FriendRequestNotPendingError(override val message: String) : FriendshipError, ConflictApplicationError {
    override val code = "FRIEND_REQUEST_NOT_PENDING"
    override val metadata: Map<String, String> = emptyMap()
}

data class FriendshipNotAcceptedError(override val message: String) : FriendshipError, ConflictApplicationError {
    override val code = "FRIENDSHIP_NOT_ACCEPTED"
    override val metadata: Map<String, String> = emptyMap()
}

interface FriendshipApi {
    suspend fun sendFriendRequest(command: SendFriendRequestCommand): Either<ApplicationError, FriendRequestSentEvent>
    suspend fun respondToFriendRequest(command: RespondToFriendRequestCommand): Either<ApplicationError, FriendRequestRespondedEvent>
    suspend fun cancelFriendRequest(command: CancelFriendRequestCommand): Either<ApplicationError, FriendRequestCancelledEvent>
    suspend fun removeFriend(command: RemoveFriendCommand): Either<ApplicationError, FriendRemovedEvent>
    suspend fun getFriends(query: GetFriendsQuery): Either<ApplicationError, FriendsRetrievedEvent>
    suspend fun getPendingFriendRequests(query: GetPendingFriendRequestsQuery): Either<ApplicationError, PendingFriendRequestsRetrievedEvent>
    suspend fun areFriends(query: AreFriendsQuery): Either<ApplicationError, FriendshipStatusRetrievedEvent>
}
