package org.plantaludum.base.quiz.adapter.out.persistence.progression

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.quiz.application.port.out.progression.FindUserQuizProgressionPort
import org.plantaludum.base.quiz.domain.progression.UserQuizProgression
import org.plantaludum.base.quiz.domain.progression.UserQuizProgressionId
import org.plantaludum.base.user.UserId
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.workflow.WorkflowError
import org.plantaludum.common.workflow.WorkflowValidationError

/**
 * Reads the progression. It is written only by the game adapter, in the transaction that records
 * a completed game.
 */
internal class UserQuizProgressionPersistenceAdapter(
    private val quizProgressionRepository: UserQuizProgressionRepository,
) : FindUserQuizProgressionPort {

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

    private fun UserQuizProgressionEntity.toDomain(): Either<WorkflowError, UserQuizProgression> =
        either<ValidationErrors, UserQuizProgression> {
            UserQuizProgression(
                id = UserQuizProgressionId.of(id),
                userId = UserId.of(userId),
                quizId = QuizId.of(quizId),
                timesPlayed = timesPlayed,
                lastPlayedAt = lastPlayedAt,
            )
        }.mapLeft { WorkflowValidationError(it) }
}
