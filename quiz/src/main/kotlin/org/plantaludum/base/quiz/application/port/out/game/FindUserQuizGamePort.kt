package org.plantaludum.base.quiz.application.port.out.game

import arrow.core.Either
import org.plantaludum.base.quiz.domain.game.UserQuizGame
import org.plantaludum.common.application.pagination.PageQuery
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.workflow.WorkflowError

internal interface FindUserQuizGamePort {
    /** The games of [userId], the latest end time first, then by id. [quizId] restricts them to one quiz. */
    suspend fun findPage(userId: String, quizId: String?, page: PageQuery): Either<WorkflowError, PagedResult<UserQuizGame>>
}
