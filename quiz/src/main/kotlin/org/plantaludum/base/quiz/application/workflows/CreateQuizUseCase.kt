package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.quiz.application.mappers.parseQuizEnum
import org.plantaludum.base.quiz.application.mappers.toDtoOut
import org.plantaludum.base.quiz.application.port.`in`.CreateQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.CreateQuizDtoIn
import org.plantaludum.base.quiz.application.port.`in`.QuizCreatedEvent
import org.plantaludum.base.quiz.application.port.out.QuizEventPort
import org.plantaludum.base.quiz.domain.QuizLanguage
import org.plantaludum.base.quiz.domain.QuizSpecies
import org.plantaludum.base.quiz.domain.QuizVisibility
import org.plantaludum.base.quiz.domain.UserRegisteredQuiz
import org.plantaludum.base.user.UserId
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.toApplicationUseCaseEither
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.types.toErrString
import org.plantaludum.common.types.toNonEmptyString
import org.plantaludum.common.usecase.Command as UseCaseCommand
import org.plantaludum.common.usecase.Workflow as UseCaseWorkflow
import org.plantaludum.common.usecase.WorkflowContext
import org.plantaludum.common.usecase.WorkflowResult
import org.plantaludum.common.usecase.WorkflowState
import org.plantaludum.common.usecase.toUseCaseEither
import org.plantaludum.common.usecase.useCase
import io.liquidsoftware.workflow.WorkflowError as UseCaseError
import java.time.LocalDateTime

internal class CreateQuizUseCase(
  private val quizEventPort: QuizEventPort,
) {

  private val useCase = useCase<CreateQuizRequest> {
    startWith { request -> Either.Right(CreateQuizState(request.authorId, request.quizDto, request.language)) }
    then(BuildUserRegisteredQuizStep("build-user-registered-quiz"))
    then(PersistQuizCreatedStep("persist-quiz-created", quizEventPort))
  }

  suspend fun execute(command: CreateQuizCommand): Either<ApplicationError, QuizCreatedEvent> =
    useCase.executeProjected(
      CreateQuizRequest(command.authorId, command.quizDto, command.language),
      projector = { result ->
        result.requireState<QuizCreatedPersistedState>("persist-quiz-created").fold(
          { Either.Left(it) },
          { state -> Either.Right(state.event) },
        )
      },
    ).toApplicationUseCaseEither(::mapQuizDomainError)

  private class BuildUserRegisteredQuizStep(
    override val id: String,
  ) : UseCaseWorkflow<CreateQuizState, QuizBuiltState>() {

    override suspend fun executeWorkflow(
      input: CreateQuizState,
      context: WorkflowContext,
    ): Either<UseCaseError, WorkflowResult<QuizBuiltState>> {
      val now = LocalDateTime.now()
      return either<ValidationErrors, UserRegisteredQuiz> {
        UserRegisteredQuiz.of(
          id = QuizId.generate(),
          name = input.quizDto.name.toNonEmptyString(),
          visibility = parseQuizEnum<QuizVisibility>(input.quizDto.visibility),
          author = UserId.of(input.authorId),
          species = input.quizDto.species.map { QuizSpecies.of(it.taxonId, it.observationIds) },
          createdAt = now,
          updatedAt = now,
          language = input.language?.let { QuizLanguage.of(it) },
        )
      }.fold(
        { errors -> Either.Left(UseCaseError.ValidationError(errors.toErrString())) },
        { quiz -> Either.Right(WorkflowResult(state = QuizBuiltState(quiz), context = context)) },
      )
    }
  }

  private class PersistQuizCreatedStep(
    override val id: String,
    private val quizEventPort: QuizEventPort,
  ) : UseCaseWorkflow<QuizBuiltState, QuizCreatedPersistedState>() {

    override suspend fun executeWorkflow(
      input: QuizBuiltState,
      context: WorkflowContext,
    ): Either<UseCaseError, WorkflowResult<QuizCreatedPersistedState>> =
      quizEventPort.handle(QuizCreatedEvent(input.quiz.toDtoOut()))
        .toUseCaseEither()
        .map { event -> WorkflowResult(state = QuizCreatedPersistedState(event), context = context) }
  }
}

private data class CreateQuizRequest(
  val authorId: String,
  val quizDto: CreateQuizDtoIn,
  val language: String?,
) : UseCaseCommand

private data class CreateQuizState(
  val authorId: String,
  val quizDto: CreateQuizDtoIn,
  val language: String?,
) : WorkflowState

private data class QuizBuiltState(
  val quiz: UserRegisteredQuiz,
) : WorkflowState

private data class QuizCreatedPersistedState(
  val event: QuizCreatedEvent,
) : WorkflowState
