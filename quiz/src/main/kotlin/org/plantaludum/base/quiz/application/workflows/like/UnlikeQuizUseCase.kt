package org.plantaludum.base.quiz.application.workflows.like

import org.plantaludum.base.quiz.application.workflows.mapQuizDomainError
import org.plantaludum.base.quiz.application.workflows.QUIZ_LIKE_NOT_FOUND_CODE

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.quiz.application.port.`in`.QuizUnlikedEvent
import org.plantaludum.base.quiz.application.port.`in`.UnlikeQuizCommand
import org.plantaludum.base.quiz.application.port.out.like.FindUserQuizLikePort
import org.plantaludum.base.quiz.application.port.out.like.UserQuizLikeEventPort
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

internal class UnlikeQuizUseCase(
    private val findUserQuizLikePort: FindUserQuizLikePort,
    private val quizLikeEventPort: UserQuizLikeEventPort,
) {

    private val useCase = useCase<UnlikeQuizRequest> {
        startWith { request -> Either.Right(UnlikeState(request.userId, request.quizId)) }
        then(CheckLikeExistsStep("check-like-exists", findUserQuizLikePort))
        then(PersistUnlikeStep("persist-unlike", quizLikeEventPort))
    }

    suspend fun execute(command: UnlikeQuizCommand): Either<ApplicationError, QuizUnlikedEvent> =
        useCase.executeProjected(
            UnlikeQuizRequest(command.userId, command.quizId),
            projector = { result ->
                result.requireState<UnlikedState>("persist-unlike").fold(
                    { Either.Left(it) },
                    { state -> Either.Right(state.event) },
                )
            },
        ).toApplicationUseCaseEither(::mapQuizDomainError)

    private class CheckLikeExistsStep(
        override val id: String,
        private val findUserQuizLikePort: FindUserQuizLikePort,
    ) : UseCaseWorkflow<UnlikeState, UnlikeableState>() {

        override suspend fun executeWorkflow(
            input: UnlikeState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<UnlikeableState>> = either {
            findUserQuizLikePort.findByUserAndQuiz(input.userId, input.quizId).toUseCaseEither().bind()
                ?: raise(UseCaseError.DomainError(QUIZ_LIKE_NOT_FOUND_CODE, "This quiz is not liked"))
            WorkflowResult(state = UnlikeableState(input.userId, input.quizId), context = context)
        }
    }

    private class PersistUnlikeStep(
        override val id: String,
        private val quizLikeEventPort: UserQuizLikeEventPort,
    ) : UseCaseWorkflow<UnlikeableState, UnlikedState>() {

        override suspend fun executeWorkflow(
            input: UnlikeableState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<UnlikedState>> =
            quizLikeEventPort.handle(QuizUnlikedEvent(input.userId, input.quizId))
                .toUseCaseEither()
                .map { event -> WorkflowResult(state = UnlikedState(event), context = context) }
    }
}

private data class UnlikeQuizRequest(val userId: String, val quizId: String) : UseCaseCommand

private data class UnlikeState(val userId: String, val quizId: String) : WorkflowState

private data class UnlikeableState(val userId: String, val quizId: String) : WorkflowState

private data class UnlikedState(val event: QuizUnlikedEvent) : WorkflowState
