package org.plantaludum.base.quiz.application.port.out.like

import arrow.core.Either
import org.plantaludum.base.quiz.domain.like.UserQuizLike
import org.plantaludum.common.workflow.WorkflowError

internal interface FindUserQuizLikePort {
    suspend fun findByUserAndQuiz(userId: String, quizId: String): Either<WorkflowError, UserQuizLike?>
    suspend fun findByUser(userId: String): Either<WorkflowError, List<UserQuizLike>>
}
