package org.plantaludum.base.quiz.application.workflows.game

import org.plantaludum.base.quiz.application.workflows.mapQuizDomainError

import arrow.core.Either
import org.plantaludum.base.quiz.application.mappers.toDtoOut
import org.plantaludum.base.quiz.application.port.`in`.GetUserQuizGameHistoryQuery
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameHistoryRetrievedEvent
import org.plantaludum.base.quiz.application.port.out.game.FindUserQuizGamePort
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

internal class GetUserQuizGameHistoryUseCase(
    private val findUserQuizGamePort: FindUserQuizGamePort,
) {

    private val useCase = useCase<GetGameHistoryRequest> {
        startWith { request -> Either.Right(GetGameHistoryState(request.userId, request.quizId)) }
        then(LoadGameHistoryStep("load-game-history", findUserQuizGamePort))
    }

    suspend fun execute(query: GetUserQuizGameHistoryQuery): Either<ApplicationError, UserQuizGameHistoryRetrievedEvent> =
        useCase.executeProjected(
            GetGameHistoryRequest(query.userId, query.quizId),
            projector = { result ->
                result.requireState<GameHistoryRetrievedState>("load-game-history").fold(
                    { Either.Left(it) },
                    { state -> Either.Right(state.event) },
                )
            },
        ).toApplicationUseCaseEither(::mapQuizDomainError)

    private class LoadGameHistoryStep(
        override val id: String,
        private val findUserQuizGamePort: FindUserQuizGamePort,
    ) : UseCaseWorkflow<GetGameHistoryState, GameHistoryRetrievedState>() {

        override suspend fun executeWorkflow(
            input: GetGameHistoryState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<GameHistoryRetrievedState>> {
            val games = if (input.quizId != null) {
                findUserQuizGamePort.findByUserAndQuiz(input.userId, input.quizId)
            } else {
                findUserQuizGamePort.findByUser(input.userId)
            }
            return games.toUseCaseEither().map { list ->
                WorkflowResult(
                    state = GameHistoryRetrievedState(UserQuizGameHistoryRetrievedEvent(list.map { it.toDtoOut() })),
                    context = context,
                )
            }
        }
    }
}

private data class GetGameHistoryRequest(val userId: String, val quizId: String?) : UseCaseCommand

private data class GetGameHistoryState(val userId: String, val quizId: String?) : WorkflowState

private data class GameHistoryRetrievedState(val event: UserQuizGameHistoryRetrievedEvent) : WorkflowState
