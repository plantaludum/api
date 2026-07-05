package org.plantaludum.base.user.adapter.out.persistence

import arrow.core.Either
import arrow.core.nonEmptyListOf
import arrow.core.raise.Raise
import arrow.core.raise.either
import org.plantaludum.base.user.UserId
import org.plantaludum.base.user.application.port.`in`.FriendRemovedEvent
import org.plantaludum.base.user.application.port.`in`.FriendRequestCancelledEvent
import org.plantaludum.base.user.application.port.`in`.FriendRequestRespondedEvent
import org.plantaludum.base.user.application.port.`in`.FriendRequestSentEvent
import org.plantaludum.base.user.application.port.`in`.FriendsRetrievedEvent
import org.plantaludum.base.user.application.port.`in`.FriendshipDtoOut
import org.plantaludum.base.user.application.port.`in`.FriendshipEvent
import org.plantaludum.base.user.application.port.`in`.FriendshipStatusRetrievedEvent
import org.plantaludum.base.user.application.port.`in`.PendingFriendRequestsRetrievedEvent
import org.plantaludum.base.user.application.port.out.FindFriendshipPort
import org.plantaludum.base.user.application.port.out.FriendshipEventPort
import org.plantaludum.base.user.domain.Friendship
import org.plantaludum.base.user.domain.FriendshipId
import org.plantaludum.base.user.domain.FriendshipStatus
import org.plantaludum.base.user.domain.PendingFriendship
import org.plantaludum.base.user.domain.RespondedFriendship
import org.plantaludum.base.user.domain.UserPair
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.types.ValidationError
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import org.plantaludum.common.workflow.WorkflowValidationError
import org.springframework.data.jdbc.core.JdbcAggregateOperations

internal class FriendshipPersistenceAdapter(
    private val friendshipRepository: FriendshipRepository,
    private val jdbcAggregateOperations: JdbcAggregateOperations,
) : FindFriendshipPort, FriendshipEventPort {

    override suspend fun findById(id: String): Either<WorkflowError, Friendship?> = withContextIO {
        either {
            val entity = workflowBoundary { friendshipRepository.findById(id).orElse(null) } ?: return@either null
            entity.toDomain().bind()
        }
    }

    override suspend fun findByPair(lowerUserId: String, upperUserId: String): Either<WorkflowError, Friendship?> = withContextIO {
        either {
            val entity = workflowBoundary { friendshipRepository.findByLowerUserIdAndUpperUserId(lowerUserId, upperUserId) }
                ?: return@either null
            entity.toDomain().bind()
        }
    }

    override suspend fun findAcceptedForUser(userId: String): Either<WorkflowError, List<Friendship>> = withContextIO {
        either { findByMemberAndStatus(userId, FriendshipStatus.ACCEPTED).map { it.toDomain().bind() } }
    }

    override suspend fun findPendingForUser(userId: String): Either<WorkflowError, List<Friendship>> = withContextIO {
        either { findByMemberAndStatus(userId, FriendshipStatus.PENDING).map { it.toDomain().bind() } }
    }

    context(_: Raise<WorkflowError>)
    private suspend fun findByMemberAndStatus(userId: String, status: FriendshipStatus): List<FriendshipEntity> =
        workflowBoundary {
            friendshipRepository.findByLowerUserIdAndStatusOrUpperUserIdAndStatus(userId, status.name, userId, status.name)
        }

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T : FriendshipEvent> handle(event: T): Either<WorkflowError, T> = withContextIO {
        either {
            when (event) {
                is FriendRequestSentEvent -> {
                    val entity = event.friendship.toEntity()
                    // Sent covers both a brand-new request and re-opening a declined one (same id):
                    // insert when the row is new, update when it already exists.
                    workflowBoundary {
                        if (friendshipRepository.existsById(entity.id)) jdbcAggregateOperations.update(entity)
                        else jdbcAggregateOperations.insert(entity)
                    }
                    event
                }
                is FriendRequestRespondedEvent -> {
                    workflowBoundary { jdbcAggregateOperations.update(event.friendship.toEntity()) }
                    event
                }
                is FriendRequestCancelledEvent -> {
                    workflowBoundary { friendshipRepository.deleteById(event.friendshipId) }
                    event
                }
                is FriendRemovedEvent -> {
                    workflowBoundary { friendshipRepository.deleteById(event.friendshipId) }
                    event
                }
                is FriendsRetrievedEvent,
                is PendingFriendRequestsRetrievedEvent,
                is FriendshipStatusRetrievedEvent ->
                    raise(ServerError("${event::class.simpleName} is not a persistable event"))
            }
        }
    }

    private fun FriendshipEntity.toDomain(): Either<WorkflowError, Friendship> =
        either<ValidationErrors, Friendship> {
            val fid = FriendshipId.of(id)
            val pair = UserPair.of(UserId.of(lowerUserId), UserId.of(upperUserId))
            val requester = UserId.of(requestedBy)
            when (val parsed = FriendshipStatus.valueOf(status)) {
                FriendshipStatus.PENDING -> PendingFriendship.of(fid, pair, requester, createdAt)
                FriendshipStatus.ACCEPTED, FriendshipStatus.DECLINED -> {
                    val at = respondedAt ?: raise(nonEmptyListOf(ValidationError("Responded friendship $id has no respondedAt")))
                    RespondedFriendship.of(fid, pair, requester, createdAt, parsed, at)
                }
            }
        }.mapLeft { WorkflowValidationError(it) }

    private fun FriendshipDtoOut.toEntity(): FriendshipEntity = FriendshipEntity(
        id = id,
        lowerUserId = userA,
        upperUserId = userB,
        requestedBy = requestedBy,
        status = status.name,
        createdAt = createdAt,
        respondedAt = respondedAt,
    )
}
