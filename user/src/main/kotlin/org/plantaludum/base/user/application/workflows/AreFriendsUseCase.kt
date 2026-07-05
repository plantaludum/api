package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.user.UserId
import org.plantaludum.base.user.application.port.`in`.AreFriendsQuery
import org.plantaludum.base.user.application.port.`in`.FriendshipStatusRetrievedEvent
import org.plantaludum.base.user.application.port.out.FindFriendshipPort
import org.plantaludum.base.user.domain.FriendshipStatus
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

internal class AreFriendsUseCase(
    private val findFriendshipPort: FindFriendshipPort,
) {

    private val useCase = useCase<AreFriendsRequest> {
        startWith { request -> Either.Right(AreFriendsState(request.userId, request.otherUserId)) }
        then(CheckFriendshipStep("check-friendship", findFriendshipPort))
    }

    suspend fun execute(query: AreFriendsQuery): Either<ApplicationError, FriendshipStatusRetrievedEvent> =
        useCase.executeProjected(
            AreFriendsRequest(query.userId, query.otherUserId),
            projector = { result ->
                result.requireState<FriendshipStatusState>("check-friendship").fold(
                    { Either.Left(it) },
                    { state -> Either.Right(state.event) },
                )
            },
        ).toApplicationUseCaseEither(::mapUserSocialDomainError)

    private class CheckFriendshipStep(
        override val id: String,
        private val findFriendshipPort: FindFriendshipPort,
    ) : UseCaseWorkflow<AreFriendsState, FriendshipStatusState>() {

        override suspend fun executeWorkflow(
            input: AreFriendsState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<FriendshipStatusState>> = either {
            // A user is never their own friend; short-circuit rather than raising on the self-pair.
            if (input.userId == input.otherUserId) {
                return@either WorkflowResult(
                    state = FriendshipStatusState(FriendshipStatusRetrievedEvent(false)),
                    context = context,
                )
            }
            val pair = buildPair(input.userId, input.otherUserId).bind()
            val existing = findFriendshipPort.findByPair(pair.lower.value, pair.upper.value).toUseCaseEither().bind()
            val areFriends = existing is RespondedFriendship && existing.status == FriendshipStatus.ACCEPTED
            WorkflowResult(state = FriendshipStatusState(FriendshipStatusRetrievedEvent(areFriends)), context = context)
        }

        private fun buildPair(userId: String, otherUserId: String): Either<UseCaseError, UserPair> =
            either<ValidationErrors, UserPair> { UserPair.of(UserId.of(userId), UserId.of(otherUserId)) }
                .mapLeft { UseCaseError.ValidationError(it.toErrString()) }
    }
}

private data class AreFriendsRequest(val userId: String, val otherUserId: String) : UseCaseCommand

private data class AreFriendsState(val userId: String, val otherUserId: String) : WorkflowState

private data class FriendshipStatusState(val event: FriendshipStatusRetrievedEvent) : WorkflowState
