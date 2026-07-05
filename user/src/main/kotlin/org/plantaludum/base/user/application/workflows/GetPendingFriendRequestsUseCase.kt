package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import org.plantaludum.base.user.application.mappers.toDtoOut
import org.plantaludum.base.user.application.port.`in`.GetPendingFriendRequestsQuery
import org.plantaludum.base.user.application.port.`in`.PendingFriendRequestsRetrievedEvent
import org.plantaludum.base.user.application.port.out.FindFriendshipPort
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

internal class GetPendingFriendRequestsUseCase(
    private val findFriendshipPort: FindFriendshipPort,
) {

    private val useCase = useCase<GetPendingRequest> {
        startWith { request -> Either.Right(GetPendingState(request.userId)) }
        then(LoadPendingStep("load-pending", findFriendshipPort))
    }

    suspend fun execute(query: GetPendingFriendRequestsQuery): Either<ApplicationError, PendingFriendRequestsRetrievedEvent> =
        useCase.executeProjected(
            GetPendingRequest(query.userId),
            projector = { result ->
                result.requireState<PendingRetrievedState>("load-pending").fold(
                    { Either.Left(it) },
                    { state -> Either.Right(state.event) },
                )
            },
        ).toApplicationUseCaseEither(::mapUserSocialDomainError)

    private class LoadPendingStep(
        override val id: String,
        private val findFriendshipPort: FindFriendshipPort,
    ) : UseCaseWorkflow<GetPendingState, PendingRetrievedState>() {

        override suspend fun executeWorkflow(
            input: GetPendingState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<PendingRetrievedState>> =
            findFriendshipPort.findPendingForUser(input.userId)
                .toUseCaseEither()
                .map { requests ->
                    WorkflowResult(
                        state = PendingRetrievedState(PendingFriendRequestsRetrievedEvent(requests.map { it.toDtoOut() })),
                        context = context,
                    )
                }
    }
}

private data class GetPendingRequest(val userId: String) : UseCaseCommand

private data class GetPendingState(val userId: String) : WorkflowState

private data class PendingRetrievedState(val event: PendingFriendRequestsRetrievedEvent) : WorkflowState
