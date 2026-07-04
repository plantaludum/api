package org.plantaludum.base.observation.application.workflows

import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.workflow.MissingHandler
import org.plantaludum.common.workflow.ServerError
import org.plantaludum.common.workflow.UnauthorizedWorkflowError
import org.plantaludum.common.workflow.WorkflowError
import org.plantaludum.common.workflow.WorkflowValidationError

internal fun WorkflowError.toApplicationError(): ApplicationError = when (this) {
  is WorkflowValidationError -> ApplicationError.Validation(message = message)
  is UnauthorizedWorkflowError -> ApplicationError.Unauthorized(message = message)
  is ServerError -> ApplicationError.Unexpected(message = message)
  is MissingHandler -> ApplicationError.Unexpected(message = message)
  else -> ApplicationError.Unexpected(message = message)
}
