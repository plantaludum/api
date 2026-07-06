package org.plantaludum.base.quiz.application.workflows.progression

import org.plantaludum.base.quiz.application.workflows.mapQuizDomainError

import arrow.core.Either
import org.plantaludum.base.quiz.application.mappers.toDtoOut
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizProgressionQuery
import org.plantaludum.base.quiz.application.port.`in`.UserQuizProgressionListRetrievedEvent
import org.plantaludum.base.quiz.application.port.out.progression.FindUserQuizProgressionPort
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

internal class GetUserQuizProgressionUseCase(
    private val findUserQuizProgressionPort: FindUserQuizProgressionPort,
) {

    private val useCase = useCase<GetProgressionRequest> {
        startWith { request -> Either.Right(GetProgressionState(request.userId, request.quizId)) }
        then(LoadProgressionStep("load-progression", findUserQuizProgressionPort))
    }

    suspend fun execute(query: GetUserQuizProgressionQuery): Either<ApplicationError, UserQuizProgressionListRetrievedEvent> =
        useCase.executeProjected(
            GetProgressionRequest(query.userId, query.quizId),
            projector = { result ->
                result.requireState<ProgressionRetrievedState>("load-progression").fold(
                    { Either.Left(it) },
                    { state -> Either.Right(state.event) },
                )
            },
        ).toApplicationUseCaseEither(::mapQuizDomainError)

    private class LoadProgressionStep(
        override val id: String,
        private val findUserQuizProgressionPort: FindUserQuizProgressionPort,
    ) : UseCaseWorkflow<GetProgressionState, ProgressionRetrievedState>() {

        override suspend fun executeWorkflow(
            input: GetProgressionState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<ProgressionRetrievedState>> {
            val progressions = if (input.quizId != null) {
                findUserQuizProgressionPort.findByUserAndQuiz(input.userId, input.quizId).toUseCaseEither().map { listOfNotNull(it) }
            } else {
                findUserQuizProgressionPort.findByUser(input.userId).toUseCaseEither()
            }
            return progressions.map { list ->
                WorkflowResult(
                    state = ProgressionRetrievedState(UserQuizProgressionListRetrievedEvent(list.map { it.toDtoOut() })),
                    context = context,
                )
            }
        }
    }
}

private data class GetProgressionRequest(val userId: String, val quizId: String?) : UseCaseCommand

private data class GetProgressionState(val userId: String, val quizId: String?) : WorkflowState

private data class ProgressionRetrievedState(val event: UserQuizProgressionListRetrievedEvent) : WorkflowState
