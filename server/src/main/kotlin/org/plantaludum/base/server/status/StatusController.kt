package org.plantaludum.base.server.status

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.plantaludum.common.application.error.ApplicationError
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

/**
 * Tells a caller whether the API can serve requests: the process answers and the database
 * answers a read.
 *
 * [DatabaseStatus] must stay its only dependency. The database is checked because no other route
 * works without it. A service that only some routes need, such as the authentication server,
 * must not turn the answer into `503`.
 */
@Tag(name = "Status", description = "Whether the API can serve requests.")
@RestController
class StatusController(private val databaseStatus: DatabaseStatus) {

  @Operation(
    operationId = "getStatus",
    summary = "Check that the API can serve requests",
    description = "Answers 204 without a body when the API process handles requests and the " +
      "database answers a minimal read. Answers 503 when the database cannot be reached or does " +
      "not answer within 2 seconds. The result of the read is reused for at most 2 seconds. " +
      "It calls no other service, so it says nothing about the authentication server. Public: " +
      "no token is needed, and a token that is sent is checked like on any route. No parameter, " +
      "no pagination and no order.",
  )
  @ApiResponse(responseCode = "204", description = "The API and its database answer.", content = [Content()])
  @ApiResponse(responseCode = "401", description = "A bearer token was sent and is not valid.", content = [Content()])
  @ApiResponse(
    responseCode = "503",
    description = "The database does not answer (SERVICE_UNAVAILABLE).",
    content = [Content(schema = Schema(implementation = ApplicationError::class))],
  )
  @GetMapping(STATUS_PATH)
  fun getStatus(): ResponseEntity<ApplicationError> =
    if (databaseStatus.answers()) {
      ResponseEntity.noContent().build()
    } else {
      ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
        .body(ApplicationError.Unexpected(code = "SERVICE_UNAVAILABLE", message = "The database does not answer."))
    }

  companion object {
    const val STATUS_PATH = "/api/v1/status"
  }
}
