package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import org.plantaludum.base.user.application.mappers.toDtoOut
import org.plantaludum.base.user.application.port.`in`.BlockedUsersRetrievedEvent
import org.plantaludum.base.user.application.port.`in`.GetBlockedUsersQuery
import org.plantaludum.base.user.application.port.out.FindBlockPort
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

internal class GetBlockedUsersUseCase(
    private val findBlockPort: FindBlockPort,
) {

    private val useCase = useCase<GetBlockedUsersRequest> {
        startWith { request -> Either.Right(GetBlockedState(request.blockerId)) }
        then(LoadBlockedStep("load-blocked", findBlockPort))
    }

    suspend fun execute(query: GetBlockedUsersQuery): Either<ApplicationError, BlockedUsersRetrievedEvent> =
        useCase.executeProjected(
            GetBlockedUsersRequest(query.blockerId),
            projector = { result ->
                result.requireState<BlockedUsersRetrievedState>("load-blocked").fold(
                    { Either.Left(it) },
                    { state -> Either.Right(state.event) },
                )
            },
        ).toApplicationUseCaseEither(::mapUserSocialDomainError)

    private class LoadBlockedStep(
        override val id: String,
        private val findBlockPort: FindBlockPort,
    ) : UseCaseWorkflow<GetBlockedState, BlockedUsersRetrievedState>() {

        override suspend fun executeWorkflow(
            input: GetBlockedState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<BlockedUsersRetrievedState>> =
            findBlockPort.findByBlocker(input.blockerId)
                .toUseCaseEither()
                .map { blocks ->
                    WorkflowResult(
                        state = BlockedUsersRetrievedState(BlockedUsersRetrievedEvent(blocks.map { it.toDtoOut() })),
                        context = context,
                    )
                }
    }
}

private data class GetBlockedUsersRequest(val blockerId: String) : UseCaseCommand

private data class GetBlockedState(val blockerId: String) : WorkflowState

private data class BlockedUsersRetrievedState(val event: BlockedUsersRetrievedEvent) : WorkflowState
