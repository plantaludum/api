package org.plantaludum.base.quiz.application.workflows.game

import org.plantaludum.base.quiz.application.workflows.mapQuizDomainError
import org.plantaludum.base.quiz.application.workflows.QUIZ_NOT_FOUND_CODE
import org.plantaludum.base.quiz.application.workflows.INVALID_GAME_ERRORS_CODE
import org.plantaludum.base.quiz.application.workflows.UNKNOWN_QUIZ_SPECIES_CODE
import org.plantaludum.base.quiz.application.workflows.INVALID_GAME_CODE

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.raise.ensure
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.quiz.application.mappers.toDomain
import org.plantaludum.base.quiz.application.mappers.toDtoOut
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameRecordedEvent
import org.plantaludum.base.quiz.application.port.`in`.UserQuizProgressionUpdatedEvent
import org.plantaludum.base.quiz.application.port.`in`.RecordUserQuizGameCommand
import org.plantaludum.base.quiz.application.port.`in`.RecordUserQuizGameDtoIn
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.application.port.out.progression.FindUserQuizProgressionPort
import org.plantaludum.base.quiz.application.port.out.game.UserQuizGameEventPort
import org.plantaludum.base.quiz.application.port.out.progression.UserQuizProgressionEventPort
import org.plantaludum.base.quiz.domain.game.GameStatus
import org.plantaludum.base.quiz.domain.game.UserQuizGame
import org.plantaludum.base.quiz.domain.game.UserQuizGameError
import org.plantaludum.base.quiz.domain.game.UserQuizGameId
import org.plantaludum.base.quiz.domain.progression.UserQuizProgression
import org.plantaludum.base.user.UserId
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

internal class RecordUserQuizGameUseCase(
    private val findQuizPort: FindQuizPort,
    private val quizGameEventPort: UserQuizGameEventPort,
    private val findUserQuizProgressionPort: FindUserQuizProgressionPort,
    private val quizProgressionEventPort: UserQuizProgressionEventPort,
) {

    private val useCase = useCase<RecordUserQuizGameRequest> {
        startWith { request -> Either.Right(RecordGameState(request.userId, request.game)) }
        then(BuildGameStep("build-game", findQuizPort))
        then(PersistGameStep("persist-game", quizGameEventPort))
        then(UpdateProgressionStep("update-progression", findUserQuizProgressionPort, quizProgressionEventPort))
    }

    suspend fun execute(command: RecordUserQuizGameCommand): Either<ApplicationError, UserQuizGameRecordedEvent> =
        useCase.executeProjected(
            RecordUserQuizGameRequest(command.userId, command.game),
            projector = { result ->
                result.requireState<GameRecordedState>("update-progression").fold(
                    { Either.Left(it) },
                    { state -> Either.Right(state.event) },
                )
            },
        ).toApplicationUseCaseEither(::mapQuizDomainError)

    private class BuildGameStep(
        override val id: String,
        private val findQuizPort: FindQuizPort,
    ) : UseCaseWorkflow<RecordGameState, GameBuiltState>() {

        override suspend fun executeWorkflow(
            input: RecordGameState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<GameBuiltState>> = either {
            val dto = input.game
            val quiz = findQuizPort.findById(dto.quizId).toUseCaseEither().bind()
                ?: raise(UseCaseError.DomainError(QUIZ_NOT_FOUND_CODE, "No quiz found for id ${dto.quizId}"))

            val speciesTaxonIds = quiz.species.map { it.taxonId.value }.toSet()
            ensure(dto.errors.size <= quiz.species.size) {
                UseCaseError.DomainError(
                    INVALID_GAME_ERRORS_CODE,
                    "A game cannot have more errors (${dto.errors.size}) than the quiz has species (${quiz.species.size})",
                )
            }
            dto.errors.forEach { e ->
                ensure(e.correctTaxonId in speciesTaxonIds) {
                    UseCaseError.DomainError(
                        UNKNOWN_QUIZ_SPECIES_CODE,
                        "Taxon ${e.correctTaxonId} is not part of quiz ${dto.quizId}",
                    )
                }
            }

            val gameErrors = either<ValidationErrors, List<UserQuizGameError>> {
                dto.errors.map { UserQuizGameError.of(it.correctTaxonId, it.answeredTaxonId) }
            }.mapLeft { UseCaseError.DomainError(INVALID_GAME_ERRORS_CODE, it.toErrString()) }.bind()

            val game = either<ValidationErrors, UserQuizGame> {
                UserQuizGame.of(
                    id = UserQuizGameId.generate(),
                    userId = UserId.of(input.userId),
                    quizId = QuizId.of(dto.quizId),
                    status = dto.status.toDomain(),
                    score = dto.score,
                    durationSeconds = dto.durationSeconds,
                    startedAt = dto.startedAt,
                    finishedAt = dto.finishedAt,
                    errors = gameErrors,
                )
            }.mapLeft { UseCaseError.DomainError(INVALID_GAME_CODE, it.toErrString()) }.bind()

            WorkflowResult(state = GameBuiltState(game), context = context)
        }
    }

    private class PersistGameStep(
        override val id: String,
        private val quizGameEventPort: UserQuizGameEventPort,
    ) : UseCaseWorkflow<GameBuiltState, GamePersistedState>() {

        override suspend fun executeWorkflow(
            input: GameBuiltState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<GamePersistedState>> =
            quizGameEventPort.handle(UserQuizGameRecordedEvent(input.game.toDtoOut()))
                .toUseCaseEither()
                .map { event -> WorkflowResult(state = GamePersistedState(event, input.game), context = context) }
    }

    // Progression is derived from completions only: ABANDONED games are recorded but leave stats untouched.
    private class UpdateProgressionStep(
        override val id: String,
        private val findUserQuizProgressionPort: FindUserQuizProgressionPort,
        private val quizProgressionEventPort: UserQuizProgressionEventPort,
    ) : UseCaseWorkflow<GamePersistedState, GameRecordedState>() {

        override suspend fun executeWorkflow(
            input: GamePersistedState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<GameRecordedState>> = either {
            val game = input.game
            if (game.status == GameStatus.COMPLETED) {
                val existing = findUserQuizProgressionPort
                    .findByUserAndQuiz(game.userId.value, game.quizId.value)
                    .toUseCaseEither()
                    .bind()
                val updated = existing?.recordCompletion(game.score, game.finishedAt)
                    ?: UserQuizProgression.firstCompletion(game.userId, game.quizId, game.score, game.finishedAt)
                quizProgressionEventPort.handle(UserQuizProgressionUpdatedEvent(updated.toDtoOut()))
                    .toUseCaseEither()
                    .bind()
            }
            WorkflowResult(state = GameRecordedState(input.event), context = context)
        }
    }
}

private data class RecordUserQuizGameRequest(val userId: String, val game: RecordUserQuizGameDtoIn) : UseCaseCommand

private data class RecordGameState(val userId: String, val game: RecordUserQuizGameDtoIn) : WorkflowState

private data class GameBuiltState(val game: UserQuizGame) : WorkflowState

private data class GamePersistedState(val event: UserQuizGameRecordedEvent, val game: UserQuizGame) : WorkflowState

private data class GameRecordedState(val event: UserQuizGameRecordedEvent) : WorkflowState
