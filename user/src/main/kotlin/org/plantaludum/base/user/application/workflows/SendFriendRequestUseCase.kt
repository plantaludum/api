package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.user.UserId
import org.plantaludum.base.user.application.mappers.toDtoOut
import org.plantaludum.base.user.application.port.`in`.FriendRequestSentEvent
import org.plantaludum.base.user.application.port.`in`.SendFriendRequestCommand
import org.plantaludum.base.user.application.port.out.FindFriendshipPort
import org.plantaludum.base.user.application.port.out.FriendshipEventPort
import org.plantaludum.base.user.domain.FriendshipId
import org.plantaludum.base.user.domain.FriendshipStatus
import org.plantaludum.base.user.domain.PendingFriendship
import org.plantaludum.base.user.domain.RespondedFriendship
import org.plantaludum.base.user.domain.UserPair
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

internal class SendFriendRequestUseCase(
    private val findFriendshipPort: FindFriendshipPort,
    private val friendshipEventPort: FriendshipEventPort,
) {

    private val useCase = useCase<SendFriendRequestRequest> {
        startWith { request -> Either.Right(SendFriendRequestState(request.requesterId, request.targetUserId)) }
        then(BuildFriendRequestStep("build-friend-request", findFriendshipPort))
        then(PersistFriendRequestStep("persist-friend-request", friendshipEventPort))
    }

    suspend fun execute(command: SendFriendRequestCommand): Either<ApplicationError, FriendRequestSentEvent> =
        useCase.executeProjected(
            SendFriendRequestRequest(command.requesterId, command.targetUserId),
            projector = { result ->
                result.requireState<FriendRequestSentState>("persist-friend-request").fold(
                    { Either.Left(it) },
                    { state -> Either.Right(state.event) },
                )
            },
        ).toApplicationUseCaseEither(::mapUserSocialDomainError)

    private class BuildFriendRequestStep(
        override val id: String,
        private val findFriendshipPort: FindFriendshipPort,
    ) : UseCaseWorkflow<SendFriendRequestState, FriendRequestBuiltState>() {

        override suspend fun executeWorkflow(
            input: SendFriendRequestState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<FriendRequestBuiltState>> = either {
            val now = LocalDateTime.now()
            val pair = buildPair(input.requesterId, input.targetUserId).bind()
            val requester = requesterId(input.requesterId).bind()
            val existing = findFriendshipPort.findByPair(pair.lower.value, pair.upper.value).toUseCaseEither().bind()
            val pending = when (existing) {
                null -> buildPending(FriendshipId.generate(), pair, requester, now).bind()
                is PendingFriendship -> raise(
                    UseCaseError.DomainError(FRIENDSHIP_ALREADY_EXISTS_CODE, "A pending friend request already exists")
                )
                is RespondedFriendship -> when (existing.status) {
                    FriendshipStatus.ACCEPTED -> raise(
                        UseCaseError.DomainError(FRIENDSHIP_ALREADY_EXISTS_CODE, "These users are already friends")
                    )
                    // A declined friendship is re-opened as a fresh pending request, reusing its id
                    // so the unique-pair constraint still holds.
                    FriendshipStatus.DECLINED -> buildPending(existing.id, pair, requester, now).bind()
                    FriendshipStatus.PENDING -> raise(
                        UseCaseError.DomainError(FRIENDSHIP_ALREADY_EXISTS_CODE, "A pending friend request already exists")
                    )
                }
            }
            WorkflowResult(state = FriendRequestBuiltState(pending), context = context)
        }

        private fun buildPair(requesterId: String, targetId: String): Either<UseCaseError, UserPair> =
            either<ValidationErrors, UserPair> { UserPair.of(UserId.of(requesterId), UserId.of(targetId)) }
                .mapLeft { UseCaseError.ValidationError(it.toErrString()) }

        private fun requesterId(value: String): Either<UseCaseError, UserId> =
            either<ValidationErrors, UserId> { UserId.of(value) }
                .mapLeft { UseCaseError.ValidationError(it.toErrString()) }

        private fun buildPending(
            id: FriendshipId,
            pair: UserPair,
            requester: UserId,
            now: LocalDateTime,
        ): Either<UseCaseError, PendingFriendship> =
            either<ValidationErrors, PendingFriendship> { PendingFriendship.of(id, pair, requester, now) }
                .mapLeft { UseCaseError.ValidationError(it.toErrString()) }
    }

    private class PersistFriendRequestStep(
        override val id: String,
        private val friendshipEventPort: FriendshipEventPort,
    ) : UseCaseWorkflow<FriendRequestBuiltState, FriendRequestSentState>() {

        override suspend fun executeWorkflow(
            input: FriendRequestBuiltState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<FriendRequestSentState>> =
            friendshipEventPort.handle(FriendRequestSentEvent(input.friendship.toDtoOut()))
                .toUseCaseEither()
                .map { event -> WorkflowResult(state = FriendRequestSentState(event), context = context) }
    }
}

private data class SendFriendRequestRequest(
    val requesterId: String,
    val targetUserId: String,
) : UseCaseCommand

private data class SendFriendRequestState(
    val requesterId: String,
    val targetUserId: String,
) : WorkflowState

private data class FriendRequestBuiltState(
    val friendship: PendingFriendship,
) : WorkflowState

private data class FriendRequestSentState(
    val event: FriendRequestSentEvent,
) : WorkflowState
