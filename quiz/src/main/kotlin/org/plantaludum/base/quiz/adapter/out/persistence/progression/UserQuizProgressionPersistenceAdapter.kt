package org.plantaludum.base.quiz.adapter.out.persistence.progression

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.quiz.application.port.`in`.UserQuizProgressionDtoOut
import org.plantaludum.base.quiz.application.port.`in`.UserQuizProgressionEvent
import org.plantaludum.base.quiz.application.port.`in`.UserQuizProgressionListRetrievedEvent
import org.plantaludum.base.quiz.application.port.`in`.UserQuizProgressionUpdatedEvent
import org.plantaludum.base.quiz.application.port.out.progression.FindUserQuizProgressionPort
import org.plantaludum.base.quiz.application.port.out.progression.UserQuizProgressionEventPort
import org.plantaludum.base.quiz.domain.progression.UserQuizProgression
import org.plantaludum.base.quiz.domain.progression.UserQuizProgressionId
import org.plantaludum.base.user.UserId
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import org.plantaludum.common.workflow.WorkflowValidationError
import org.springframework.data.jdbc.core.JdbcAggregateOperations

internal class UserQuizProgressionPersistenceAdapter(
    private val quizProgressionRepository: UserQuizProgressionRepository,
    private val jdbcAggregateOperations: JdbcAggregateOperations,
) : FindUserQuizProgressionPort, UserQuizProgressionEventPort {

    override suspend fun findByUserAndQuiz(userId: String, quizId: String): Either<WorkflowError, UserQuizProgression?> = withContextIO {
        either {
            val entity = workflowBoundary { quizProgressionRepository.findByUserIdAndQuizId(userId, quizId) }
                ?: return@either null
            entity.toDomain().bind()
        }
    }

    override suspend fun findByUser(userId: String): Either<WorkflowError, List<UserQuizProgression>> = withContextIO {
        either {
            workflowBoundary { quizProgressionRepository.findByUserId(userId) }.map { it.toDomain().bind() }
        }
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T : UserQuizProgressionEvent> handle(event: T): Either<WorkflowError, T> = withContextIO {
        either {
            when (event) {
                is UserQuizProgressionUpdatedEvent -> {
                    // Assigned id: pick insert vs update explicitly by (userId, quizId) existence, since
                    // save()'s new-vs-existing guess is ambiguous once the id is set up front.
                    workflowBoundary {
                        val existing = quizProgressionRepository
                            .findByUserIdAndQuizId(event.progression.userId, event.progression.quizId)
                        if (existing != null) {
                            jdbcAggregateOperations.update(event.progression.toEntity())
                        } else {
                            jdbcAggregateOperations.insert(event.progression.toEntity())
                        }
                    }
                    event
                }
                is UserQuizProgressionListRetrievedEvent ->
                    raise(ServerError("UserQuizProgressionListRetrievedEvent is not a persistable event"))
            }
        }
    }

    private fun UserQuizProgressionEntity.toDomain(): Either<WorkflowError, UserQuizProgression> =
        either<ValidationErrors, UserQuizProgression> {
            UserQuizProgression.of(
                id = UserQuizProgressionId.of(id),
                userId = UserId.of(userId),
                quizId = QuizId.of(quizId),
                bestScore = bestScore,
                timesPlayed = timesPlayed,
                lastPlayedAt = lastPlayedAt,
            )
        }.mapLeft { WorkflowValidationError(it) }

    private fun UserQuizProgressionDtoOut.toEntity(): UserQuizProgressionEntity = UserQuizProgressionEntity(
        id = id,
        userId = userId,
        quizId = quizId,
        bestScore = bestScore,
        timesPlayed = timesPlayed,
        lastPlayedAt = lastPlayedAt,
    )
}
