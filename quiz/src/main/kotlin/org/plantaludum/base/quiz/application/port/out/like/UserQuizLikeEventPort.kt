package org.plantaludum.base.quiz.application.port.out.like

import arrow.core.Either
import org.plantaludum.base.quiz.application.port.`in`.UserQuizLikeEvent
import org.plantaludum.common.workflow.WorkflowError

interface UserQuizLikeEventPort {
    suspend fun <T : UserQuizLikeEvent> handle(event: T): Either<WorkflowError, T>
}
