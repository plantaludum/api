package org.plantaludum.base.quiz.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.quiz.application.mappers.parseQuizEnum
import org.plantaludum.base.quiz.application.mappers.toDtoOut
import org.plantaludum.base.quiz.application.port.`in`.QuizUpdatedEvent
import org.plantaludum.base.quiz.application.port.`in`.UpdateQuizCommand
import org.plantaludum.base.quiz.application.port.`in`.UpdateQuizDtoIn
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.application.port.out.QuizEventPort
import org.plantaludum.base.quiz.domain.QuizSpecies
import org.plantaludum.base.quiz.domain.QuizVisibility
import org.plantaludum.base.quiz.domain.UserRegisteredQuiz
import org.plantaludum.base.user.application.port.`in`.FriendshipApi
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

internal class UpdateQuizUseCase(
  private val findQuizPort: FindQuizPort,
  private val quizEventPort: QuizEventPort,
  private val friendshipApi: FriendshipApi,
) {

  private val useCase = useCase<UpdateQuizRequest> {
    startWith { request -> Either.Right(UpdateQuizState(request.quizId, request.callerId, request.quizDto)) }
    then(LoadOwnQuizStep("load-own-quiz", UpdateQuizState::class, findQuizPort, friendshipApi))
    then(BuildEditedQuizStep("build-edited-quiz"))
    then(PersistQuizUpdatedStep("persist-quiz-updated", quizEventPort))
  }

  suspend fun execute(command: UpdateQuizCommand): Either<ApplicationError, QuizUpdatedEvent> =
    useCase.executeProjected(
      UpdateQuizRequest(command.quizId, command.callerId, command.quizDto),
      projector = { result ->
        result.requireState<QuizUpdatedState>("persist-quiz-updated").fold(
          { Either.Left(it) },
          { state -> Either.Right(state.event) },
        )
      },
    ).toApplicationUseCaseEither(::mapQuizDomainError)

  private class BuildEditedQuizStep(
    override val id: String,
  ) : UseCaseWorkflow<OwnQuizLoadedState<UpdateQuizState>, QuizEditedState>() {

    override suspend fun executeWorkflow(
      input: OwnQuizLoadedState<UpdateQuizState>,
      context: WorkflowContext,
    ): Either<UseCaseError, WorkflowResult<QuizEditedState>> {
      val stored = input.quiz
      val dto = input.request.quizDto
      return either<ValidationErrors, UserRegisteredQuiz> {
        UserRegisteredQuiz.of(
          id = stored.id,
          name = dto.name.toNonEmptyString(),
          visibility = parseQuizEnum<QuizVisibility>(dto.visibility),
          author = stored.author,
          species = dto.species.map { QuizSpecies.of(it.taxonId, it.observationIds) },
          createdAt = stored.createdAt,
          updatedAt = LocalDateTime.now(),
          language = stored.language,
          speciesChangedAt = stored.speciesChangedAt,
        )
      }.fold(
        { errors -> Either.Left(UseCaseError.ValidationError(errors.toErrString())) },
        { edited -> Either.Right(WorkflowResult(state = QuizEditedState(stored, edited), context = context)) },
      )
    }
  }

  private class PersistQuizUpdatedStep(
    override val id: String,
    private val quizEventPort: QuizEventPort,
  ) : UseCaseWorkflow<QuizEditedState, QuizUpdatedState>() {

    override suspend fun executeWorkflow(
      input: QuizEditedState,
      context: WorkflowContext,
    ): Either<UseCaseError, WorkflowResult<QuizUpdatedState>> {
      val before = input.stored.taxonIds()
      val after = input.edited.taxonIds()
      return quizEventPort.handle(
        QuizUpdatedEvent(
          quizDto = input.edited.toDtoOut(),
          addedTaxonIds = (after - before).toList(),
          speciesChanged = after != before,
        ),
      )
        .toUseCaseEither(::missingQuizToNotFound)
        .map { event -> WorkflowResult(state = QuizUpdatedState(event), context = context) }
    }

    private fun UserRegisteredQuiz.taxonIds(): Set<String> = species.map { it.taxonId.value }.toSet()
  }
}

private data class UpdateQuizRequest(
  val quizId: String,
  val callerId: String,
  val quizDto: UpdateQuizDtoIn,
) : UseCaseCommand

private data class UpdateQuizState(
  override val quizId: String,
  override val callerId: String,
  val quizDto: UpdateQuizDtoIn,
) : OwnQuizRequest

private data class QuizEditedState(
  val stored: UserRegisteredQuiz,
  val edited: UserRegisteredQuiz,
) : WorkflowState

private data class QuizUpdatedState(
  val event: QuizUpdatedEvent,
) : WorkflowState
