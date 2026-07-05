package org.plantaludum.base.quiz.application.port.out

import arrow.core.Either
import org.plantaludum.base.quiz.application.port.`in`.QuizEvent
import org.plantaludum.common.workflow.WorkflowError

interface QuizEventPort {
    suspend fun <T : QuizEvent> handle(event: T): Either<WorkflowError, T>
}
