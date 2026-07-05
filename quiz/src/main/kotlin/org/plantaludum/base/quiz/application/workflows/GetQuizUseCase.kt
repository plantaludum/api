package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import arrow.core.flatMap
import org.plantaludum.base.quiz.application.mappers.toDtoOut
import org.plantaludum.base.quiz.application.port.`in`.GetQuizWithIdQuery
import org.plantaludum.base.quiz.application.port.`in`.QuizRetrievedEvent
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.domain.Quiz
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

internal class GetQuizUseCase(
  private val findQuizPort: FindQuizPort,
) {

  private val useCase = useCase<GetQuizRequest> {
    startWith { request -> Either.Right(GetQuizState(request.quizId)) }
    then(LoadQuizStep("load-quiz", findQuizPort))
    then(BuildQuizRetrievedStep("emit-quiz-retrieved"))
  }

  suspend fun execute(query: GetQuizWithIdQuery): Either<ApplicationError, QuizRetrievedEvent> =
    useCase.executeProjected(
      GetQuizRequest(query.quizId),
      projector = { result ->
        result.requireState<QuizRetrievedState>("emit-quiz-retrieved").fold(
          { Either.Left(it) },
          { state -> Either.Right(state.event) },
        )
      },
    ).toApplicationUseCaseEither(::mapQuizDomainError)

  private class LoadQuizStep(
    override val id: String,
    private val findQuizPort: FindQuizPort,
  ) : UseCaseWorkflow<GetQuizState, QuizLoadedState>() {

    override suspend fun executeWorkflow(
      input: GetQuizState,
      context: WorkflowContext,
    ): Either<UseCaseError, WorkflowResult<QuizLoadedState>> =
      findQuizPort.findById(input.quizId)
        .toUseCaseEither()
        .flatMap { quiz ->
          if (quiz == null) {
            Either.Left(UseCaseError.DomainError(QUIZ_NOT_FOUND_CODE, "No quiz found for id ${input.quizId}"))
          } else {
            Either.Right(WorkflowResult(state = QuizLoadedState(quiz), context = context))
          }
        }
  }

  private class BuildQuizRetrievedStep(
    override val id: String,
  ) : UseCaseWorkflow<QuizLoadedState, QuizRetrievedState>() {

    override suspend fun executeWorkflow(
      input: QuizLoadedState,
      context: WorkflowContext,
    ): Either<UseCaseError, WorkflowResult<QuizRetrievedState>> =
      Either.Right(
        WorkflowResult(
          state = QuizRetrievedState(QuizRetrievedEvent(input.quiz.toDtoOut())),
          context = context,
        )
      )
  }
}

private data class GetQuizRequest(
  val quizId: String,
) : UseCaseCommand

private data class GetQuizState(
  val quizId: String,
) : WorkflowState

private data class QuizLoadedState(
  val quiz: Quiz,
) : WorkflowState

private data class QuizRetrievedState(
  val event: QuizRetrievedEvent,
) : WorkflowState
