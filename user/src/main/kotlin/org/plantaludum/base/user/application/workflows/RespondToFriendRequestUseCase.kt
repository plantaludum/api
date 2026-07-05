package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.user.application.mappers.toDtoOut
import org.plantaludum.base.user.application.port.`in`.FriendRequestRespondedEvent
import org.plantaludum.base.user.application.port.`in`.RespondToFriendRequestCommand
import org.plantaludum.base.user.application.port.out.FindFriendshipPort
import org.plantaludum.base.user.application.port.out.FriendshipEventPort
import org.plantaludum.base.user.domain.PendingFriendship
import org.plantaludum.base.user.domain.RespondedFriendship
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.toApplicationUseCaseEither
import org.plantaludum.common.usecase.Command as UseCaseCommand
import org.plantaludum.common.usecase.Workflow as UseCaseWorkflow
import org.plantaludum.common.usecase.WorkflowContext
import org.plantaludum.common.usecase.WorkflowResult
import org.plantaludum.common.usecase.WorkflowState
import org.plantaludum.common.usecase.toUseCaseEither
import org.plantaludum.common.usecase.useCase
import io.liquidsoftware.workflow.WorkflowError as UseCaseError
import java.time.LocalDateTime

internal class RespondToFriendRequestUseCase(
    private val findFriendshipPort: FindFriendshipPort,
    private val friendshipEventPort: FriendshipEventPort,
) {

    private val useCase = useCase<RespondToFriendRequestRequest> {
        startWith { request ->
            Either.Right(RespondState(request.responderId, request.friendshipId, request.accept))
        }
        then(ApplyResponseStep("apply-friend-response", findFriendshipPort))
        then(PersistResponseStep("persist-friend-response", friendshipEventPort))
    }

    suspend fun execute(command: RespondToFriendRequestCommand): Either<ApplicationError, FriendRequestRespondedEvent> =
        useCase.executeProjected(
            RespondToFriendRequestRequest(command.responderId, command.friendshipId, command.accept),
            projector = { result ->
                result.requireState<ResponsePersistedState>("persist-friend-response").fold(
                    { Either.Left(it) },
                    { state -> Either.Right(state.event) },
                )
            },
        ).toApplicationUseCaseEither(::mapUserSocialDomainError)

    private class ApplyResponseStep(
        override val id: String,
        private val findFriendshipPort: FindFriendshipPort,
    ) : UseCaseWorkflow<RespondState, ResponseAppliedState>() {

        override suspend fun executeWorkflow(
            input: RespondState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<ResponseAppliedState>> = either {
            val friendship = findFriendshipPort.findById(input.friendshipId).toUseCaseEither().bind()
                ?: raise(UseCaseError.DomainError(FRIENDSHIP_NOT_FOUND_CODE, "No friend request found for id ${input.friendshipId}"))

            val pending = friendship as? PendingFriendship
                ?: raise(UseCaseError.DomainError(FRIEND_REQUEST_NOT_PENDING_CODE, "This friend request has already been responded to"))

            val isMember = input.responderId == pending.pair.lower.value || input.responderId == pending.pair.upper.value
            val isRequester = input.responderId == pending.requestedBy.value
            if (!isMember || isRequester) {
                raise(UseCaseError.DomainError(FRIENDSHIP_ACCESS_DENIED_CODE, "Only the recipient may respond to this friend request"))
            }

            val now = LocalDateTime.now()
            val responded = if (input.accept) pending.accept(now) else pending.decline(now)
            WorkflowResult(state = ResponseAppliedState(responded), context = context)
        }
    }

    private class PersistResponseStep(
        override val id: String,
        private val friendshipEventPort: FriendshipEventPort,
    ) : UseCaseWorkflow<ResponseAppliedState, ResponsePersistedState>() {

        override suspend fun executeWorkflow(
            input: ResponseAppliedState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<ResponsePersistedState>> =
            friendshipEventPort.handle(FriendRequestRespondedEvent(input.friendship.toDtoOut()))
                .toUseCaseEither()
                .map { event -> WorkflowResult(state = ResponsePersistedState(event), context = context) }
    }
}

private data class RespondToFriendRequestRequest(
    val responderId: String,
    val friendshipId: String,
    val accept: Boolean,
) : UseCaseCommand

private data class RespondState(
    val responderId: String,
    val friendshipId: String,
    val accept: Boolean,
) : WorkflowState

private data class ResponseAppliedState(
    val friendship: RespondedFriendship,
) : WorkflowState

private data class ResponsePersistedState(
    val event: FriendRequestRespondedEvent,
) : WorkflowState
