package org.plantaludum.base.quiz.application.port.out

import arrow.core.Either
import org.plantaludum.base.quiz.domain.Quiz
import org.plantaludum.common.application.pagination.PagedResult
import org.plantaludum.common.workflow.WorkflowError

internal interface FindQuizPort {
    suspend fun findById(id: String): Either<WorkflowError, Quiz?>
    suspend fun findByIds(ids: Set<String>): Either<WorkflowError, List<Quiz>>
    suspend fun search(criteria: QuizSearchCriteria): Either<WorkflowError, PagedResult<Quiz>>
}
