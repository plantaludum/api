package org.plantaludum.base.quiz.application.port.out.progression

import arrow.core.Either
import org.plantaludum.base.quiz.domain.progression.UserQuizProgression
import org.plantaludum.common.workflow.WorkflowError

internal interface FindUserQuizProgressionPort {
    suspend fun findByUserAndQuiz(userId: String, quizId: String): Either<WorkflowError, UserQuizProgression?>
    suspend fun findByUser(userId: String): Either<WorkflowError, List<UserQuizProgression>>
}
