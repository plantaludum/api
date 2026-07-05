package org.plantaludum.base.user.adapter.`in`.web.api.v1

import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.AuthorizationApplicationError
import org.plantaludum.common.application.error.ConflictApplicationError
import org.plantaludum.common.application.error.NotFoundApplicationError
import org.plantaludum.common.application.error.ValidationApplicationError
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity

internal fun ApplicationError.toErrorResponse(): ResponseEntity<ApplicationError> =
    ResponseEntity.status(
        when (this) {
            is NotFoundApplicationError -> HttpStatus.NOT_FOUND
            is ConflictApplicationError -> HttpStatus.CONFLICT
            is ValidationApplicationError -> HttpStatus.BAD_REQUEST
            is AuthorizationApplicationError -> HttpStatus.FORBIDDEN
            else -> HttpStatus.INTERNAL_SERVER_ERROR
        }
    ).body(this)
