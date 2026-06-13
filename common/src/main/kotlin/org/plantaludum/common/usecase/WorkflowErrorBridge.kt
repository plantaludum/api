package org.plantaludum.common.usecase

import arrow.core.Either
import org.plantaludum.common.workflow.MissingHandler
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.UnauthorizedWorkflowError
import org.plantaludum.common.workflow.WorkflowValidationError
import org.plantaludum.common.workflow.WorkflowError as LegacyWorkflowError
import io.liquidsoftware.workflow.WorkflowError as UseCaseError

const val UNAUTHORIZED_DOMAIN_CODE = "UNAUTHORIZED"

fun LegacyWorkflowError.toUseCaseError(
  domainMapper: (LegacyWorkflowError) -> UseCaseError.DomainError? = { null },
): UseCaseError =
  domainMapper(this) ?: when (this) {
    is UnauthorizedWorkflowError -> UseCaseError.DomainError(UNAUTHORIZED_DOMAIN_CODE, message)
    is WorkflowValidationError -> UseCaseError.ValidationError(message)
    is ServerError -> UseCaseError.ExecutionError(msg)
    is MissingHandler -> UseCaseError.ExecutionError(message)
    else -> UseCaseError.ExecutionError(message)
  }

fun <T> Either<LegacyWorkflowError, T>.toUseCaseEither(
  errorMapper: (LegacyWorkflowError) -> UseCaseError.DomainError? = { null },
): Either<UseCaseError, T> = mapLeft { legacyError ->
  legacyError.toUseCaseError(errorMapper)
}
