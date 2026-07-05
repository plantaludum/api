package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import org.plantaludum.base.user.application.mappers.toDtoOut
import org.plantaludum.base.user.application.port.`in`.FriendsRetrievedEvent
import org.plantaludum.base.user.application.port.`in`.GetFriendsQuery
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

internal class GetFriendsUseCase(
    private val findFriendshipPort: FindFriendshipPort,
) {

    private val useCase = useCase<GetFriendsRequest> {
        startWith { request -> Either.Right(GetFriendsState(request.userId)) }
        then(LoadFriendsStep("load-friends", findFriendshipPort))
    }

    suspend fun execute(query: GetFriendsQuery): Either<ApplicationError, FriendsRetrievedEvent> =
        useCase.executeProjected(
            GetFriendsRequest(query.userId),
            projector = { result ->
                result.requireState<FriendsRetrievedState>("load-friends").fold(
                    { Either.Left(it) },
                    { state -> Either.Right(state.event) },
                )
            },
        ).toApplicationUseCaseEither(::mapUserSocialDomainError)

    private class LoadFriendsStep(
        override val id: String,
        private val findFriendshipPort: FindFriendshipPort,
    ) : UseCaseWorkflow<GetFriendsState, FriendsRetrievedState>() {

        override suspend fun executeWorkflow(
            input: GetFriendsState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<FriendsRetrievedState>> =
            findFriendshipPort.findAcceptedForUser(input.userId)
                .toUseCaseEither()
                .map { friendships ->
                    WorkflowResult(
                        state = FriendsRetrievedState(FriendsRetrievedEvent(friendships.map { it.toDtoOut() })),
                        context = context,
                    )
                }
    }
}

private data class GetFriendsRequest(val userId: String) : UseCaseCommand

private data class GetFriendsState(val userId: String) : WorkflowState

private data class FriendsRetrievedState(val event: FriendsRetrievedEvent) : WorkflowState
