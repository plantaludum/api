package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.user.application.port.`in`.UnblockUserCommand
import org.plantaludum.base.user.application.port.`in`.UserUnblockedEvent
import org.plantaludum.base.user.application.port.out.BlockEventPort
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

internal class UnblockUserUseCase(
    private val findBlockPort: FindBlockPort,
    private val blockEventPort: BlockEventPort,
) {

    private val useCase = useCase<UnblockUserRequest> {
        startWith { request -> Either.Right(UnblockState(request.blockerId, request.blockedId)) }
        then(CheckBlockExistsStep("check-block-exists", findBlockPort))
        then(PersistUnblockStep("persist-unblock", blockEventPort))
    }

    suspend fun execute(command: UnblockUserCommand): Either<ApplicationError, UserUnblockedEvent> =
        useCase.executeProjected(
            UnblockUserRequest(command.blockerId, command.blockedId),
            projector = { result ->
                result.requireState<UnblockedState>("persist-unblock").fold(
                    { Either.Left(it) },
                    { state -> Either.Right(state.event) },
                )
            },
        ).toApplicationUseCaseEither(::mapUserSocialDomainError)

    private class CheckBlockExistsStep(
        override val id: String,
        private val findBlockPort: FindBlockPort,
    ) : UseCaseWorkflow<UnblockState, UnblockableState>() {

        override suspend fun executeWorkflow(
            input: UnblockState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<UnblockableState>> = either {
            findBlockPort.findByBlockerAndBlocked(input.blockerId, input.blockedId).toUseCaseEither().bind()
                ?: raise(UseCaseError.DomainError(BLOCK_NOT_FOUND_CODE, "No block found for these users"))
            WorkflowResult(state = UnblockableState(input.blockerId, input.blockedId), context = context)
        }
    }

    private class PersistUnblockStep(
        override val id: String,
        private val blockEventPort: BlockEventPort,
    ) : UseCaseWorkflow<UnblockableState, UnblockedState>() {

        override suspend fun executeWorkflow(
            input: UnblockableState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<UnblockedState>> =
            blockEventPort.handle(UserUnblockedEvent(input.blockerId, input.blockedId))
                .toUseCaseEither()
                .map { event -> WorkflowResult(state = UnblockedState(event), context = context) }
    }
}

private data class UnblockUserRequest(val blockerId: String, val blockedId: String) : UseCaseCommand

private data class UnblockState(val blockerId: String, val blockedId: String) : WorkflowState

private data class UnblockableState(val blockerId: String, val blockedId: String) : WorkflowState

private data class UnblockedState(val event: UserUnblockedEvent) : WorkflowState
