package org.plantaludum.base.quiz.application.port.out.game

import arrow.core.Either
import org.plantaludum.common.workflow.WorkflowError
import java.time.Instant

internal interface ReadUserQuizStatisticsPort {
    /** Number of completed games of [userId], on any quiz and at any time. Abandoned games do not count. */
    suspend fun countCompleted(userId: String): Either<WorkflowError, Int>

    /** End times of the completed games of [userId] that ended in `[from, toExclusive)`, in no particular order. */
    suspend fun findCompletedEndTimes(userId: String, from: Instant, toExclusive: Instant): Either<WorkflowError, List<Instant>>
}
