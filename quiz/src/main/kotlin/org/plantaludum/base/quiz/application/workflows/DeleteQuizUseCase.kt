package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import org.plantaludum.base.quiz.application.port.`in`.DeleteQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.QuizDeletedEvent
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.application.port.out.QuizEventPort
import org.plantaludum.base.user.application.port.`in`.FriendshipApi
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

internal class DeleteQuizUseCase(
  private val findQuizPort: FindQuizPort,
  private val quizEventPort: QuizEventPort,
  private val friendshipApi: FriendshipApi,
) {

  private val useCase = useCase<DeleteQuizRequest> {
    startWith { request -> Either.Right(DeleteQuizState(request.quizId, request.callerId)) }
    then(LoadOwnQuizStep("load-own-quiz", DeleteQuizState::class, findQuizPort, friendshipApi))
    then(PersistQuizDeletedStep("persist-quiz-deleted", quizEventPort))
  }

  suspend fun execute(command: DeleteQuizCommand): Either<ApplicationError, QuizDeletedEvent> =
    useCase.executeProjected(
      DeleteQuizRequest(command.quizId, command.callerId),
      projector = { result ->
        result.requireState<QuizDeletedState>("persist-quiz-deleted").fold(
          { Either.Left(it) },
          { state -> Either.Right(state.event) },
        )
      },
    ).toApplicationUseCaseEither(::mapQuizDomainError)

  private class PersistQuizDeletedStep(
    override val id: String,
    private val quizEventPort: QuizEventPort,
  ) : UseCaseWorkflow<OwnQuizLoadedState<DeleteQuizState>, QuizDeletedState>() {

    override suspend fun executeWorkflow(
      input: OwnQuizLoadedState<DeleteQuizState>,
      context: WorkflowContext,
    ): Either<UseCaseError, WorkflowResult<QuizDeletedState>> =
      quizEventPort.handle(QuizDeletedEvent(input.quiz.id.value))
        .toUseCaseEither(::missingQuizToNotFound)
        .map { event -> WorkflowResult(state = QuizDeletedState(event), context = context) }
  }
}

private data class DeleteQuizRequest(
  val quizId: String,
  val callerId: String,
) : UseCaseCommand

private data class DeleteQuizState(
  override val quizId: String,
  override val callerId: String,
) : OwnQuizRequest

private data class QuizDeletedState(
  val event: QuizDeletedEvent,
) : WorkflowState
