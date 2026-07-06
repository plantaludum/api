package org.plantaludum.base.quiz.application.port.out.game

import arrow.core.Either
import org.plantaludum.base.quiz.application.port.`in`.UserQuizGameEvent
import org.plantaludum.common.workflow.WorkflowError

interface UserQuizGameEventPort {
    suspend fun <T : UserQuizGameEvent> handle(event: T): Either<WorkflowError, T>
}
