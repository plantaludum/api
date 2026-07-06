package org.plantaludum.base.quiz.application.workflows.like

import org.plantaludum.base.quiz.application.workflows.mapQuizDomainError

import arrow.core.Either
import org.plantaludum.base.quiz.application.mappers.toDtoOut
import org.plantaludum.base.quiz.application.port.`in`.GetLikedQuizzesQuery
import org.plantaludum.base.quiz.application.port.`in`.LikedQuizzesRetrievedEvent
import org.plantaludum.base.quiz.application.port.out.like.FindUserQuizLikePort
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

internal class GetLikedQuizzesUseCase(
    private val findUserQuizLikePort: FindUserQuizLikePort,
) {

    private val useCase = useCase<GetLikedQuizzesRequest> {
        startWith { request -> Either.Right(GetLikedState(request.userId)) }
        then(LoadLikedStep("load-liked", findUserQuizLikePort))
    }

    suspend fun execute(query: GetLikedQuizzesQuery): Either<ApplicationError, LikedQuizzesRetrievedEvent> =
        useCase.executeProjected(
            GetLikedQuizzesRequest(query.userId),
            projector = { result ->
                result.requireState<LikedQuizzesRetrievedState>("load-liked").fold(
                    { Either.Left(it) },
                    { state -> Either.Right(state.event) },
                )
            },
        ).toApplicationUseCaseEither(::mapQuizDomainError)

    private class LoadLikedStep(
        override val id: String,
        private val findUserQuizLikePort: FindUserQuizLikePort,
    ) : UseCaseWorkflow<GetLikedState, LikedQuizzesRetrievedState>() {

        override suspend fun executeWorkflow(
            input: GetLikedState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<LikedQuizzesRetrievedState>> =
            findUserQuizLikePort.findByUser(input.userId)
                .toUseCaseEither()
                .map { likes ->
                    WorkflowResult(
                        state = LikedQuizzesRetrievedState(LikedQuizzesRetrievedEvent(likes.map { it.toDtoOut() })),
                        context = context,
                    )
                }
    }
}

private data class GetLikedQuizzesRequest(val userId: String) : UseCaseCommand

private data class GetLikedState(val userId: String) : WorkflowState

private data class LikedQuizzesRetrievedState(val event: LikedQuizzesRetrievedEvent) : WorkflowState
