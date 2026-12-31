package org.plantaludum.base.speciesdescription.application.workflows

import org.plantaludum.base.speciesdescription.application.port.out.DescriptionFailure
import org.plantaludum.common.application.error.ApplicationError

internal fun DescriptionFailure.toApplicationError(): ApplicationError = when (this) {
    is DescriptionFailure.InvalidInput -> ApplicationError.Validation(message = message)
    is DescriptionFailure.Unavailable -> ApplicationError.Unexpected(message = message)
}
