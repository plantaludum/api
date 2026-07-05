package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.user.application.port.`in`.FriendRemovedEvent
import org.plantaludum.base.user.application.port.`in`.RemoveFriendCommand
import org.plantaludum.base.user.application.port.out.FindFriendshipPort
import org.plantaludum.base.user.application.port.out.FriendshipEventPort
import org.plantaludum.base.user.domain.FriendshipStatus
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

internal class RemoveFriendUseCase(
    private val findFriendshipPort: FindFriendshipPort,
    private val friendshipEventPort: FriendshipEventPort,
) {

    private val useCase = useCase<RemoveFriendRequest> {
        startWith { request -> Either.Right(RemoveState(request.userId, request.friendshipId)) }
        then(CheckRemovableStep("check-removable", findFriendshipPort))
        then(PersistRemoveStep("persist-remove", friendshipEventPort))
    }

    suspend fun execute(command: RemoveFriendCommand): Either<ApplicationError, FriendRemovedEvent> =
        useCase.executeProjected(
            RemoveFriendRequest(command.userId, command.friendshipId),
            projector = { result ->
                result.requireState<FriendRemovedState>("persist-remove").fold(
                    { Either.Left(it) },
                    { state -> Either.Right(state.event) },
                )
            },
        ).toApplicationUseCaseEither(::mapUserSocialDomainError)

    private class CheckRemovableStep(
        override val id: String,
        private val findFriendshipPort: FindFriendshipPort,
    ) : UseCaseWorkflow<RemoveState, RemovableState>() {

        override suspend fun executeWorkflow(
            input: RemoveState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<RemovableState>> = either {
            val friendship = findFriendshipPort.findById(input.friendshipId).toUseCaseEither().bind()
                ?: raise(UseCaseError.DomainError(FRIENDSHIP_NOT_FOUND_CODE, "No friendship found for id ${input.friendshipId}"))

            val accepted = friendship as? RespondedFriendship
            if (accepted == null || accepted.status != FriendshipStatus.ACCEPTED) {
                raise(UseCaseError.DomainError(FRIENDSHIP_NOT_ACCEPTED_CODE, "Only an accepted friendship can be removed"))
            }
            val isMember = input.userId == accepted.pair.lower.value || input.userId == accepted.pair.upper.value
            if (!isMember) {
                raise(UseCaseError.DomainError(FRIENDSHIP_ACCESS_DENIED_CODE, "Only a participant may remove this friendship"))
            }
            WorkflowResult(state = RemovableState(accepted.id.value), context = context)
        }
    }

    private class PersistRemoveStep(
        override val id: String,
        private val friendshipEventPort: FriendshipEventPort,
    ) : UseCaseWorkflow<RemovableState, FriendRemovedState>() {

        override suspend fun executeWorkflow(
            input: RemovableState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<FriendRemovedState>> =
            friendshipEventPort.handle(FriendRemovedEvent(input.friendshipId))
                .toUseCaseEither()
                .map { event -> WorkflowResult(state = FriendRemovedState(event), context = context) }
    }
}

private data class RemoveFriendRequest(
    val userId: String,
    val friendshipId: String,
) : UseCaseCommand

private data class RemoveState(
    val userId: String,
    val friendshipId: String,
) : WorkflowState

private data class RemovableState(
    val friendshipId: String,
) : WorkflowState

private data class FriendRemovedState(
    val event: FriendRemovedEvent,
) : WorkflowState
