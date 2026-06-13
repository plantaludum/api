package org.plantaludum.common.ext

import arrow.core.Either
import arrow.core.raise.Raise
import arrow.core.raise.context.bind
import org.plantaludum.common.types.ValidationErrors
import org.plantaludum.common.workflow.WorkflowError
import org.plantaludum.common.workflow.WorkflowValidationError

context(_: Raise<WorkflowError>)
inline fun <A> Either<ValidationErrors, A>.bindValidation(
  crossinline mapError: (ValidationErrors) -> WorkflowError = ::WorkflowValidationError
): A = mapLeft { mapError(it) }.bind()
