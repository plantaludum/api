package org.plantaludum.base.quiz.adapter.out.persistence.like

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.quiz.QuizId
import org.plantaludum.base.quiz.application.port.`in`.LikedQuizzesRetrievedEvent
import org.plantaludum.base.quiz.application.port.`in`.UserQuizLikeDtoOut
import org.plantaludum.base.quiz.application.port.`in`.UserQuizLikeEvent
import org.plantaludum.base.quiz.application.port.`in`.UserQuizLikedEvent
import org.plantaludum.base.quiz.application.port.`in`.QuizUnlikedEvent
import org.plantaludum.base.quiz.application.port.out.like.FindUserQuizLikePort
import org.plantaludum.base.quiz.application.port.out.like.UserQuizLikeEventPort
import org.plantaludum.base.quiz.domain.like.UserQuizLike
import org.plantaludum.base.quiz.domain.like.UserQuizLikeId
import org.plantaludum.base.user.UserId
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.WorkflowError
import org.plantaludum.common.workflow.WorkflowValidationError
import org.springframework.data.jdbc.core.JdbcAggregateOperations

internal class UserQuizLikePersistenceAdapter(
    private val quizLikeRepository: UserQuizLikeRepository,
    private val jdbcAggregateOperations: JdbcAggregateOperations,
) : FindUserQuizLikePort, UserQuizLikeEventPort {

    override suspend fun findByUserAndQuiz(userId: String, quizId: String): Either<WorkflowError, UserQuizLike?> = withContextIO {
        either {
            val entity = workflowBoundary { quizLikeRepository.findByUserIdAndQuizId(userId, quizId) }
                ?: return@either null
            entity.toDomain().bind()
        }
    }

    override suspend fun findByUser(userId: String): Either<WorkflowError, List<UserQuizLike>> = withContextIO {
        either {
            workflowBoundary { quizLikeRepository.findByUserId(userId) }.map { it.toDomain().bind() }
        }
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T : UserQuizLikeEvent> handle(event: T): Either<WorkflowError, T> = withContextIO {
        either {
            when (event) {
                is UserQuizLikedEvent -> {
                    workflowBoundary { jdbcAggregateOperations.insert(event.like.toEntity()) }
                    event
                }
                is QuizUnlikedEvent -> {
                    workflowBoundary {
                        quizLikeRepository.findByUserIdAndQuizId(event.userId, event.quizId)
                            ?.let { quizLikeRepository.deleteById(it.id) }
                    }
                    event
                }
                is LikedQuizzesRetrievedEvent ->
                    raise(ServerError("LikedQuizzesRetrievedEvent is not a persistable event"))
            }
        }
    }

    private fun UserQuizLikeEntity.toDomain(): Either<WorkflowError, UserQuizLike> =
        either<ValidationErrors, UserQuizLike> {
            UserQuizLike(UserQuizLikeId.of(id), UserId.of(userId), QuizId.of(quizId), likedAt)
        }.mapLeft { WorkflowValidationError(it) }

    private fun UserQuizLikeDtoOut.toEntity(): UserQuizLikeEntity = UserQuizLikeEntity(
        id = id,
        userId = userId,
        quizId = quizId,
        likedAt = likedAt,
    )
}
