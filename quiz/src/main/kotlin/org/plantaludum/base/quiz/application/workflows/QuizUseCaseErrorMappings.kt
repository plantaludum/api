package org.plantaludum.base.quiz.application.workflows

import org.plantaludum.base.quiz.application.port.`in`.QuizNotFoundError
import org.plantaludum.common.application.error.ApplicationError
import io.liquidsoftware.workflow.WorkflowError as UseCaseError

internal fun mapQuizDomainError(domainError: UseCaseError.DomainError): ApplicationError? =
  when (domainError.code) {
    QUIZ_NOT_FOUND_CODE -> QuizNotFoundError(domainError.message)
    else -> null
  }

internal const val QUIZ_NOT_FOUND_CODE = "QUIZ_NOT_FOUND"
