package org.plantaludum.base.quiz.application.port.out

import arrow.core.Either
import org.plantaludum.base.quiz.application.port.`in`.QuizEvent
import org.plantaludum.common.workflow.WorkflowError

interface QuizEventPort {
    /** An edit or a deletion of a quiz that no longer exists writes nothing and returns [QuizMissing]. */
    suspend fun <T : QuizEvent> handle(event: T): Either<WorkflowError, T>
}

/** The quiz to change was deleted after it was read. */
data class QuizMissing(val quizId: String) : WorkflowError("Quiz $quizId no longer exists")
