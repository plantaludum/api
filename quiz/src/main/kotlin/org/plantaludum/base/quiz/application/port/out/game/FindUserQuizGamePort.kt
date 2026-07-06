package org.plantaludum.base.quiz.application.port.out.game

import arrow.core.Either
import org.plantaludum.base.quiz.domain.game.UserQuizGame
import org.plantaludum.common.workflow.WorkflowError

internal interface FindUserQuizGamePort {
    suspend fun findByUser(userId: String): Either<WorkflowError, List<UserQuizGame>>
    suspend fun findByUserAndQuiz(userId: String, quizId: String): Either<WorkflowError, List<UserQuizGame>>
}
