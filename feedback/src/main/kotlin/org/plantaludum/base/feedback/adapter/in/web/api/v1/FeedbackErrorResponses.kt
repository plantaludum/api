package org.plantaludum.base.feedback.adapter.`in`.web.api.v1

import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.ValidationApplicationError
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity

internal fun ApplicationError.toErrorResponse(): ResponseEntity<ApplicationError> =
    ResponseEntity.status(
        when (this) {
            is ValidationApplicationError -> HttpStatus.BAD_REQUEST
            else -> HttpStatus.INTERNAL_SERVER_ERROR
        }
    ).body(this)
