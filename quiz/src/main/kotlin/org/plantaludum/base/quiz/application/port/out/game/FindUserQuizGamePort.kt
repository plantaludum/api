package org.plantaludum.base.quiz.application.port.out.game

import arrow.core.Either
import org.plantaludum.base.quiz.domain.game.GameStatus
import org.plantaludum.base.quiz.domain.game.UserQuizGame
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.workflow.WorkflowError

internal interface FindUserQuizGamePort {
    /**
     * The games of [userId], the latest end time first, then by id. [quizId] restricts them to one
     * quiz and [status] to one status; the total counts the games that match both.
     */
    suspend fun findPage(
        userId: String,
        quizId: String?,
        status: GameStatus?,
        page: PageQuery,
    ): Either<WorkflowError, PagedResult<UserQuizGame>>
}
