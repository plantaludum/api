package org.plantaludum.base.quiz.adapter.out.persistence.game

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameDtoOut
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameEvent
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameHistoryRetrievedEvent
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameRecordedEvent
import org.plantaludum.base.quiz.application.port.out.game.FindUserQuizGamePort
import org.plantaludum.base.quiz.application.port.out.game.UserQuizGameEventPort
import org.plantaludum.base.quiz.domain.game.GameStatus
import org.plantaludum.base.quiz.domain.game.UserQuizGame
import org.plantaludum.base.quiz.domain.game.UserQuizGameError
import org.plantaludum.base.quiz.domain.game.UserQuizGameId
import org.plantaludum.base.user.UserId
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import org.plantaludum.common.workflow.WorkflowValidationError
import org.springframework.data.jdbc.core.JdbcAggregateOperations

internal class UserQuizGamePersistenceAdapter(
    private val quizGameRepository: UserQuizGameRepository,
    private val jdbcAggregateOperations: JdbcAggregateOperations,
) : FindUserQuizGamePort, UserQuizGameEventPort {

    override suspend fun findByUser(userId: String): Either<WorkflowError, List<UserQuizGame>> = withContextIO {
        either {
            workflowBoundary { quizGameRepository.findByUserId(userId) }.map { it.toDomain().bind() }
        }
    }

    override suspend fun findByUserAndQuiz(userId: String, quizId: String): Either<WorkflowError, List<UserQuizGame>> = withContextIO {
        either {
            workflowBoundary { quizGameRepository.findByUserIdAndQuizId(userId, quizId) }.map { it.toDomain().bind() }
        }
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T : UserQuizGameEvent> handle(event: T): Either<WorkflowError, T> = withContextIO {
        either {
            when (event) {
                is UserQuizGameRecordedEvent -> {
                    workflowBoundary { jdbcAggregateOperations.insert(event.game.toEntity()) }
                    event
                }
                is UserQuizGameHistoryRetrievedEvent ->
                    raise(ServerError("UserQuizGameHistoryRetrievedEvent is not a persistable event"))
            }
        }
    }

    private fun UserQuizGameEntity.toDomain(): Either<WorkflowError, UserQuizGame> =
        either<ValidationErrors, UserQuizGame> {
            UserQuizGame.of(
                id = UserQuizGameId.of(id),
                userId = UserId.of(userId),
                quizId = QuizId.of(quizId),
                status = GameStatus.valueOf(status),
                score = score,
                durationSeconds = durationSeconds,
                startedAt = startedAt,
                finishedAt = finishedAt,
                errors = errors.map { UserQuizGameError.of(it.correctTaxonId, it.answeredTaxonId) },
            )
        }.mapLeft { WorkflowValidationError(it) }

    private fun UserQuizGameDtoOut.toEntity(): UserQuizGameEntity = UserQuizGameEntity(
        id = id,
        userId = userId,
        quizId = quizId,
        status = status.name,
        score = score,
        durationSeconds = durationSeconds,
        startedAt = startedAt,
        finishedAt = finishedAt,
        errors = errors.map { UserQuizGameErrorRecord(correctTaxonId = it.correctTaxonId, answeredTaxonId = it.answeredTaxonId) }.toSet(),
    )
}
