package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.user.UserId
import org.plantaludum.base.user.application.mappers.toDtoOut
import org.plantaludum.base.user.application.port.`in`.BlockUserCommand
import org.plantaludum.base.user.application.port.`in`.UserBlockedEvent
import org.plantaludum.base.user.application.port.out.BlockEventPort
import org.plantaludum.base.user.application.port.out.FindBlockPort
import org.plantaludum.base.user.domain.Block
import org.plantaludum.base.user.domain.BlockId
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.toApplicationUseCaseEither
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.toErrString
import org.plantaludum.common.usecase.Command as UseCaseCommand
import org.plantaludum.common.usecase.Workflow as UseCaseWorkflow
import org.plantaludum.common.usecase.WorkflowContext
import org.plantaludum.common.usecase.WorkflowResult
import org.plantaludum.common.usecase.WorkflowState
import org.plantaludum.common.usecase.toUseCaseEither
import org.plantaludum.common.usecase.useCase
import io.liquidsoftware.workflow.WorkflowError as UseCaseError
import java.time.LocalDateTime

internal class BlockUserUseCase(
    private val findBlockPort: FindBlockPort,
    private val blockEventPort: BlockEventPort,
) {

    private val useCase = useCase<BlockUserRequest> {
        startWith { request -> Either.Right(BlockState(request.blockerId, request.blockedId)) }
        then(BuildBlockStep("build-block", findBlockPort))
        then(PersistBlockStep("persist-block", blockEventPort))
    }

    suspend fun execute(command: BlockUserCommand): Either<ApplicationError, UserBlockedEvent> =
        useCase.executeProjected(
            BlockUserRequest(command.blockerId, command.blockedId),
            projector = { result ->
                result.requireState<BlockedState>("persist-block").fold(
                    { Either.Left(it) },
                    { state -> Either.Right(state.event) },
                )
            },
        ).toApplicationUseCaseEither(::mapUserSocialDomainError)

    private class BuildBlockStep(
        override val id: String,
        private val findBlockPort: FindBlockPort,
    ) : UseCaseWorkflow<BlockState, BlockBuiltState>() {

        override suspend fun executeWorkflow(
            input: BlockState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<BlockBuiltState>> = either {
            val existing = findBlockPort.findByBlockerAndBlocked(input.blockerId, input.blockedId).toUseCaseEither().bind()
            if (existing != null) {
                raise(UseCaseError.DomainError(ALREADY_BLOCKED_CODE, "This user is already blocked"))
            }
            val block = buildBlock(input.blockerId, input.blockedId).bind()
            WorkflowResult(state = BlockBuiltState(block), context = context)
        }

        private fun buildBlock(blockerId: String, blockedId: String): Either<UseCaseError, Block> =
            either<ValidationErrors, Block> {
                Block.of(BlockId.generate(), UserId.of(blockerId), UserId.of(blockedId), LocalDateTime.now())
            }.mapLeft { UseCaseError.ValidationError(it.toErrString()) }
    }

    private class PersistBlockStep(
        override val id: String,
        private val blockEventPort: BlockEventPort,
    ) : UseCaseWorkflow<BlockBuiltState, BlockedState>() {

        override suspend fun executeWorkflow(
            input: BlockBuiltState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<BlockedState>> =
            blockEventPort.handle(UserBlockedEvent(input.block.toDtoOut()))
                .toUseCaseEither()
                .map { event -> WorkflowResult(state = BlockedState(event), context = context) }
    }
}

private data class BlockUserRequest(val blockerId: String, val blockedId: String) : UseCaseCommand

private data class BlockState(val blockerId: String, val blockedId: String) : WorkflowState

private data class BlockBuiltState(val block: Block) : WorkflowState

private data class BlockedState(val event: UserBlockedEvent) : WorkflowState
