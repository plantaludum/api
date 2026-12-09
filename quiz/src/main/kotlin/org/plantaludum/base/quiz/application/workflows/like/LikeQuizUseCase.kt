package org.plantaludum.base.quiz.application.workflows.like

import org.plantaludum.base.quiz.application.workflows.mapQuizDomainError
import org.plantaludum.base.quiz.application.workflows.QUIZ_ALREADY_LIKED_CODE
import org.plantaludum.base.quiz.application.workflows.QUIZ_NOT_FOUND_CODE
import org.plantaludum.base.quiz.application.workflows.acceptedFriendIds

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.quiz.application.mappers.toDtoOut
import org.plantaludum.base.quiz.application.port.`in`.LikeQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.UserQuizLikedEvent
import org.plantaludum.base.quiz.application.port.out.like.FindUserQuizLikePort
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.application.port.out.like.UserQuizLikeEventPort
import org.plantaludum.base.quiz.domain.Quiz
import org.plantaludum.base.quiz.domain.QuizVisibility
import org.plantaludum.base.quiz.domain.UserRegisteredQuiz
import org.plantaludum.base.quiz.domain.isVisibleTo
import org.plantaludum.base.quiz.domain.like.UserQuizLike
import org.plantaludum.base.quiz.domain.like.UserQuizLikeId
import org.plantaludum.base.user.UserId
import org.plantaludum.base.user.application.port.`in`.FriendshipApi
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

internal class LikeQuizUseCase(
    private val findQuizPort: FindQuizPort,
    private val findUserQuizLikePort: FindUserQuizLikePort,
    private val quizLikeEventPort: UserQuizLikeEventPort,
    private val friendshipApi: FriendshipApi,
) {

    private val useCase = useCase<LikeQuizRequest> {
        startWith { request -> Either.Right(LikeState(request.userId, request.quizId)) }
        then(BuildLikeStep("build-like", findQuizPort, findUserQuizLikePort, friendshipApi))
        then(PersistLikeStep("persist-like", quizLikeEventPort))
    }

    suspend fun execute(command: LikeQuizCommand): Either<ApplicationError, UserQuizLikedEvent> =
        useCase.executeProjected(
            LikeQuizRequest(command.userId, command.quizId),
            projector = { result ->
                result.requireState<LikedState>("persist-like").fold(
                    { Either.Left(it) },
                    { state -> Either.Right(state.event) },
                )
            },
        ).toApplicationUseCaseEither(::mapQuizDomainError)

    private class BuildLikeStep(
        override val id: String,
        private val findQuizPort: FindQuizPort,
        private val findUserQuizLikePort: FindUserQuizLikePort,
        private val friendshipApi: FriendshipApi,
    ) : UseCaseWorkflow<LikeState, LikeBuiltState>() {

        override suspend fun executeWorkflow(
            input: LikeState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<LikeBuiltState>> = either {
            val notFound = UseCaseError.DomainError(QUIZ_NOT_FOUND_CODE, "No quiz found for id ${input.quizId}")
            val quiz = findQuizPort.findById(input.quizId).toUseCaseEither().bind() ?: raise(notFound)

            // Checked before visibility so that a repeated like stays a 409, even on a quiz that
            // has become invisible since: clients treat that 409 as a successful toggle.
            val existing = findUserQuizLikePort.findByUserAndQuiz(input.userId, input.quizId).toUseCaseEither().bind()
            if (existing != null) {
                raise(UseCaseError.DomainError(QUIZ_ALREADY_LIKED_CODE, "This quiz is already liked"))
            }
            // An invisible quiz gets the same error as an unknown id, so that its existence is not revealed.
            if (!quiz.isVisibleTo(input.userId, friendIdsNeededFor(quiz, input.userId).bind())) raise(notFound)
            val like = buildLike(input.userId, input.quizId).bind()
            WorkflowResult(state = LikeBuiltState(like), context = context)
        }

        /**
         * Friends only matter for a FRIEND quiz of another author, so the friendship lookup runs
         * only then. A failed lookup fails the like: falling back to "no friends" would hide an
         * outage, and falling back to "visible" would widen authorization.
         */
        private suspend fun friendIdsNeededFor(quiz: Quiz, userId: String): Either<UseCaseError, Set<String>> {
            val needsFriends = quiz is UserRegisteredQuiz &&
                quiz.visibility == QuizVisibility.FRIEND &&
                quiz.author.value != userId
            if (!needsFriends) return Either.Right(emptySet())
            return acceptedFriendIds(friendshipApi, userId)
                .mapLeft { UseCaseError.ExecutionError("Could not resolve the friends of $userId: ${it.message}") }
        }

        private fun buildLike(userId: String, quizId: String): Either<UseCaseError, UserQuizLike> =
            either<ValidationErrors, UserQuizLike> {
                UserQuizLike(UserQuizLikeId.generate(), UserId.of(userId), QuizId.of(quizId), LocalDateTime.now())
            }.mapLeft { UseCaseError.ValidationError(it.toErrString()) }
    }

    private class PersistLikeStep(
        override val id: String,
        private val quizLikeEventPort: UserQuizLikeEventPort,
    ) : UseCaseWorkflow<LikeBuiltState, LikedState>() {

        override suspend fun executeWorkflow(
            input: LikeBuiltState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<LikedState>> =
            quizLikeEventPort.handle(UserQuizLikedEvent(input.like.toDtoOut()))
                .toUseCaseEither()
                .map { event -> WorkflowResult(state = LikedState(event), context = context) }
    }
}

private data class LikeQuizRequest(val userId: String, val quizId: String) : UseCaseCommand

private data class LikeState(val userId: String, val quizId: String) : WorkflowState

private data class LikeBuiltState(val like: UserQuizLike) : WorkflowState

private data class LikedState(val event: UserQuizLikedEvent) : WorkflowState
