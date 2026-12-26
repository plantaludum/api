package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.application.port.out.QuizMissing
import org.plantaludum.base.quiz.domain.UserRegisteredQuiz
import org.plantaludum.base.quiz.domain.isOwnedBy
import org.plantaludum.base.quiz.domain.isReadableBy
import org.plantaludum.base.user.application.port.`in`.FriendshipApi
import org.plantaludum.common.usecase.Workflow as UseCaseWorkflow
import org.plantaludum.common.usecase.WorkflowContext
import org.plantaludum.common.usecase.WorkflowResult
import org.plantaludum.common.usecase.WorkflowState
import org.plantaludum.common.usecase.toUseCaseEither
import org.plantaludum.common.workflow.WorkflowError as PortError
import io.liquidsoftware.workflow.WorkflowError as UseCaseError
import kotlin.reflect.KClass

/** The state of a request to change a quiz, before the quiz is loaded. */
internal interface OwnQuizRequest : WorkflowState {
  val quizId: String
  val callerId: String
}

internal data class OwnQuizLoadedState<R : OwnQuizRequest>(
  val request: R,
  val quiz: UserRegisteredQuiz,
) : WorkflowState

/**
 * Loads the quiz to change and checks that the caller may change it. The read rule comes first: a
 * quiz the caller cannot read gets the error of an unknown id, so that "forbidden" is only ever
 * said of a quiz whose existence the caller already knows.
 *
 * [inputClass] is given because the workflow library cannot infer it from a type parameter: without
 * it, every run fails with an execution error.
 */
internal class LoadOwnQuizStep<R : OwnQuizRequest>(
  override val id: String,
  override val inputClass: KClass<R>,
  private val findQuizPort: FindQuizPort,
  private val friendshipApi: FriendshipApi,
) : UseCaseWorkflow<R, OwnQuizLoadedState<R>>() {

  override suspend fun executeWorkflow(
    input: R,
    context: WorkflowContext,
  ): Either<UseCaseError, WorkflowResult<OwnQuizLoadedState<R>>> = either {
    val quiz = findQuizPort.findById(input.quizId).toUseCaseEither().bind() ?: raise(quizNotFound(input.quizId))
    val friendIds = friendIdsNeededFor(friendshipApi, quiz, input.callerId)
      .mapLeft { UseCaseError.ExecutionError("Could not resolve the friends of ${input.callerId}: ${it.message}") }
      .bind()
    if (!quiz.isReadableBy(input.callerId, friendIds)) raise(quizNotFound(input.quizId))
    if (quiz !is UserRegisteredQuiz || !quiz.isOwnedBy(input.callerId)) {
      raise(UseCaseError.DomainError(QUIZ_NOT_OWNED_CODE, "Only the author of quiz ${input.quizId} can change it"))
    }
    WorkflowResult(state = OwnQuizLoadedState(input, quiz), context = context)
  }
}

internal fun quizNotFound(quizId: String) =
  UseCaseError.DomainError(QUIZ_NOT_FOUND_CODE, "No quiz found for id $quizId")

/** Gives a quiz deleted between its load and its write the error of an unknown id. */
internal fun missingQuizToNotFound(error: PortError): UseCaseError.DomainError? =
  (error as? QuizMissing)?.let { quizNotFound(it.quizId) }
