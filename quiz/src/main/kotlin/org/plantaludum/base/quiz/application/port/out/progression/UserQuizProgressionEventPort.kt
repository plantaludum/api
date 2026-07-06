package org.plantaludum.base.quiz.application.port.out.progression

import arrow.core.Either
import org.plantaludum.base.quiz.application.port.`in`.UserQuizProgressionEvent
import org.plantaludum.common.workflow.WorkflowError

interface UserQuizProgressionEventPort {
    suspend fun <T : UserQuizProgressionEvent> handle(event: T): Either<WorkflowError, T>
}
