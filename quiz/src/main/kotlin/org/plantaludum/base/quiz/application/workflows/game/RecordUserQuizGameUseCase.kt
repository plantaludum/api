package org.plantaludum.base.quiz.application.workflows.game

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.raise.ensure
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.quiz.application.mappers.toDomain
import org.plantaludum.base.quiz.application.mappers.toDtoOut
import org.plantaludum.base.quiz.application.port.`in`.RecordUserQuizGameCommand
import org.plantaludum.base.quiz.application.port.`in`.RecordUserQuizGameDtoIn
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameRecordedEvent
import org.plantaludum.base.quiz.application.port.out.FindQuizPort
import org.plantaludum.base.quiz.application.port.out.game.GameRecording
import org.plantaludum.base.quiz.application.port.out.game.RecordUserQuizGamePort
import org.plantaludum.base.quiz.application.workflows.GAME_ID_CONFLICT_CODE
import org.plantaludum.base.quiz.application.workflows.INVALID_GAME_CODE
import org.plantaludum.base.quiz.application.workflows.INVALID_GAME_ERRORS_CODE
import org.plantaludum.base.quiz.application.workflows.QUIZ_NOT_FOUND_CODE
import org.plantaludum.base.quiz.application.workflows.UNKNOWN_QUIZ_SPECIES_CODE
import org.plantaludum.base.quiz.application.workflows.mapQuizDomainError
import org.plantaludum.base.quiz.domain.MAX_SPECIES
import org.plantaludum.base.quiz.domain.game.GameSettings
import org.plantaludum.base.quiz.domain.game.UserQuizGame
import org.plantaludum.base.quiz.domain.game.UserQuizGameError
import org.plantaludum.base.quiz.domain.game.UserQuizGameId
import org.plantaludum.base.quiz.domain.game.ensureWithinQuestionsPerPlant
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
import java.time.temporal.ChronoUnit

/**
 * Records a finished game. The checks run in this order: the quiz exists, the content is valid,
 * then the id of the game. A game sent a second time is therefore checked like the first one
 * before the stored game is returned.
 *
 * A game that started before the species of its quiz changed was played on species the server no
 * longer knows. It is not compared with the present ones: its correct species only have to be
 * well-formed ids, and its plants only have to fit the largest possible quiz.
 */
internal class RecordUserQuizGameUseCase(
    private val findQuizPort: FindQuizPort,
    private val recordUserQuizGamePort: RecordUserQuizGamePort,
) {

    private val useCase = useCase<RecordUserQuizGameRequest> {
        startWith { request -> Either.Right(RecordGameState(request.userId, request.game)) }
        then(BuildGameStep("build-game", findQuizPort))
        then(RecordGameStep("record-game", recordUserQuizGamePort))
    }

    suspend fun execute(command: RecordUserQuizGameCommand): Either<ApplicationError, UserQuizGameRecordedEvent> =
        useCase.executeProjected(
            RecordUserQuizGameRequest(command.userId, command.game),
            projector = { result ->
                result.requireState<GameRecordedState>("record-game").fold(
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

            val gameErrors = either<ValidationErrors, List<UserQuizGameError>> {
                dto.errors
                    .map { UserQuizGameError.of(it.correctTaxonId, it.reason.toDomain(), it.answeredTaxonId) }
                    .also { it.ensureWithinQuestionsPerPlant() }
            }.mapLeft { UseCaseError.DomainError(INVALID_GAME_ERRORS_CODE, it.toErrString()) }.bind()

            val playedOnFormerSpecies = quiz.speciesChangedAt?.let { dto.startedAt < it } ?: false
            val speciesTaxonIds = quiz.species.map { it.taxonId }.toSet()
            gameErrors.forEach { error ->
                ensure(playedOnFormerSpecies || error.correctTaxonId in speciesTaxonIds) {
                    UseCaseError.DomainError(
                        UNKNOWN_QUIZ_SPECIES_CODE,
                        "Taxon ${error.correctTaxonId.value} is not part of quiz ${dto.quizId}",
                    )
                }
            }

            val game = either<ValidationErrors, UserQuizGame> {
                val settings = GameSettings.of(
                    level = dto.settings.level.toDomain(),
                    plantCount = dto.settings.plantCount,
                    photosPerQuestion = dto.settings.photosPerQuestion,
                    names = dto.settings.names.toDomain(),
                    timeLimitSeconds = dto.settings.timeLimitSeconds,
                )
                settings.ensureFits(if (playedOnFormerSpecies) MAX_SPECIES else quiz.species.size)
                UserQuizGame.of(
                    id = UserQuizGameId.of(dto.id),
                    userId = UserId.of(input.userId),
                    quizId = QuizId.of(dto.quizId),
                    status = dto.status.toDomain(),
                    settings = settings,
                    questionCount = dto.questionCount,
                    rightAnswerCount = dto.rightAnswerCount,
                    durationSeconds = dto.durationSeconds,
                    // The database keeps microseconds. Without this, the first answer would carry
                    // nanoseconds that a second sending of the same game does not return.
                    startedAt = dto.startedAt.truncatedTo(ChronoUnit.MICROS),
                    finishedAt = dto.finishedAt.truncatedTo(ChronoUnit.MICROS),
                    errors = gameErrors,
                )
            }.mapLeft { UseCaseError.DomainError(INVALID_GAME_CODE, it.toErrString()) }.bind()

            WorkflowResult(state = GameBuiltState(game), context = context)
        }
    }

    private class RecordGameStep(
        override val id: String,
        private val recordUserQuizGamePort: RecordUserQuizGamePort,
    ) : UseCaseWorkflow<GameBuiltState, GameRecordedState>() {

        override suspend fun executeWorkflow(
            input: GameBuiltState,
            context: WorkflowContext,
        ): Either<UseCaseError, WorkflowResult<GameRecordedState>> = either {
            val event = when (val recording = recordUserQuizGamePort.record(input.game).toUseCaseEither().bind()) {
                is GameRecording.Created -> UserQuizGameRecordedEvent(recording.game.toDtoOut(), created = true)
                is GameRecording.AlreadyRecorded -> UserQuizGameRecordedEvent(recording.game.toDtoOut(), created = false)
                // The message names the id that the caller sent and nothing of the stored game.
                GameRecording.IdOwnedByAnotherUser -> raise(
                    UseCaseError.DomainError(GAME_ID_CONFLICT_CODE, "The game id ${input.game.id.value} is already used"),
                )
            }
            WorkflowResult(state = GameRecordedState(event), context = context)
        }
    }
}

private data class RecordUserQuizGameRequest(val userId: String, val game: RecordUserQuizGameDtoIn) : UseCaseCommand

private data class RecordGameState(val userId: String, val game: RecordUserQuizGameDtoIn) : WorkflowState

private data class GameBuiltState(val game: UserQuizGame) : WorkflowState

private data class GameRecordedState(val event: UserQuizGameRecordedEvent) : WorkflowState
