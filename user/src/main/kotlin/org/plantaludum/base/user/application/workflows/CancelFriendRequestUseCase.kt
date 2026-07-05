package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.user.application.port.`in`.CancelFriendRequestCommand
import org.plantaludum.base.user.application.port.`in`.FriendRequestCancelledEvent
import org.plantaludum.base.user.application.port.out.FindFriendshipPort
import org.plantaludum.base.user.application.port.out.FriendshipEventPort
import org.plantaludum.base.user.domain.PendingFriendship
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

internal class CancelFriendRequestUseCase(
    private val findFriendshipPort: FindFriendshipPort,
    private val friendshipEventPort: FriendshipEventPort,
) {

    private val useCase = useCase<CancelFriendRequestRequest> {
        startWith { request -> Either.Right(CancelState(request.requesterId, request.friendshipId)) }
        then(CheckCancellableStep("check-cancellable", findFriendshipPort))
        then(PersistCancelStep("persist-cancel", friendshipEventPort))
    }

    suspend fun execute(command: CancelFriendRequestCommand): Either<ApplicationError, FriendRequestCancelledEvent> =
        useCase.executeProjected(
            CancelFriendRequestRequest(command.requesterId, command.friendshipId),
            projector = { result ->
                result.requireState<CancelledState>("persist-cancel").fold(
                    { Either.Left(it) },
                    { state -> Either.Right(state.event) },
                )
            },
        ).toApplicationUseCaseEither(::mapUserSocialDomainError)

    private class CheckCancellableStep(
        override val id: String,
        private val findFriendshipPort: FindFriendshipPort,
    ) : UseCaseWorkflow<CancelState, CancellableState>() {

        override suspend fun executeWorkflow(
            input: CancelState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<CancellableState>> = either {
            val friendship = findFriendshipPort.findById(input.friendshipId).toUseCaseEither().bind()
                ?: raise(UseCaseError.DomainError(FRIENDSHIP_NOT_FOUND_CODE, "No friend request found for id ${input.friendshipId}"))

            val pending = friendship as? PendingFriendship
                ?: raise(UseCaseError.DomainError(FRIEND_REQUEST_NOT_PENDING_CODE, "Only a pending friend request can be cancelled"))

            if (input.requesterId != pending.requestedBy.value) {
                raise(UseCaseError.DomainError(FRIENDSHIP_ACCESS_DENIED_CODE, "Only the requester may cancel this friend request"))
            }
            WorkflowResult(state = CancellableState(pending.id.value), context = context)
        }
    }

    private class PersistCancelStep(
        override val id: String,
        private val friendshipEventPort: FriendshipEventPort,
    ) : UseCaseWorkflow<CancellableState, CancelledState>() {

        override suspend fun executeWorkflow(
            input: CancellableState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<CancelledState>> =
            friendshipEventPort.handle(FriendRequestCancelledEvent(input.friendshipId))
                .toUseCaseEither()
                .map { event -> WorkflowResult(state = CancelledState(event), context = context) }
    }
}

private data class CancelFriendRequestRequest(
    val requesterId: String,
    val friendshipId: String,
) : UseCaseCommand

private data class CancelState(
    val requesterId: String,
    val friendshipId: String,
) : WorkflowState

private data class CancellableState(
    val friendshipId: String,
) : WorkflowState

private data class CancelledState(
    val event: FriendRequestCancelledEvent,
) : WorkflowState
