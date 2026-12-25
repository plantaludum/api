package org.plantaludum.base.feedback.adapter.`in`.web.api.v1

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.plantaludum.base.feedback.adapter.`in`.web.V1FeedbackPaths
import org.plantaludum.base.feedback.application.port.`in`.FeedbackApi
import org.plantaludum.base.feedback.application.port.`in`.SubmitFeedbackCommand
import org.plantaludum.base.feedback.application.port.`in`.SubmitFeedbackDtoIn
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.security.auth.CurrentUser
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import io.swagger.v3.oas.annotations.parameters.RequestBody as RequestBodySchema

@Tag(name = "feedback", description = "Feedback about the software.")
@RestController
class FeedbackController(
    private val feedbackApi: FeedbackApi,
) {

    @Operation(
        operationId = "submitFeedback",
        summary = "Send a feedback",
        description = "Stores a feedback, then forwards it to the issue tracker of the project in the background. " +
            "The answer does not wait for the forwarding and returns nothing: a stored feedback cannot be read back. " +
            "Open to every caller, without a token or with a valid one, whatever its roles; an invalid or expired " +
            "token is refused. The account of a token is never kept; its email is kept only when `contactAllowed` " +
            "is true. Limited to 5 requests per hour, per account for a caller with a token and per client address " +
            "otherwise; a refused request counts. Not idempotent: the same body sent twice is two feedbacks. " +
            "No pagination and no order.",
    )
    @RequestBodySchema(
        required = true,
        content = [Content(schema = Schema(implementation = SubmitFeedbackDtoIn::class))],
    )
    @ApiResponse(responseCode = "202", description = "The feedback is stored and will be forwarded.", content = [Content()])
    @ApiResponse(
        responseCode = "400",
        description = "The body is missing, is not a JSON object, lacks a field or holds a value outside the allowed " +
            "ones. The message names every refused field. Nothing is stored.",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @ApiResponse(responseCode = "401", description = "The bearer token is invalid or expired.", content = [Content()])
    @ApiResponse(
        responseCode = "429",
        description = "Too many requests from this account or this client address. Nothing is stored.",
        headers = [Header(name = "Retry-After", description = "Seconds to wait before the next request.", schema = Schema(type = "integer"))],
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @PostMapping(V1FeedbackPaths.FEEDBACK)
    suspend fun submit(
        @CurrentUser user: AuthenticatedUser?,
        // Read as a raw JSON object and not as SubmitFeedbackDtoIn: binding to the DTO would coerce
        // "true" or 1 into a boolean and a number into a text, and would refuse a missing field
        // alone instead of reporting it with the other refused fields.
        @RequestBody body: Map<String, Any?>,
    ): ResponseEntity<*> =
        feedbackApi.submit(
            SubmitFeedbackCommand(
                type = body["type"] as? String,
                message = body["message"] as? String,
                contactAllowed = body["contactAllowed"] as? Boolean,
                appVersion = body["appVersion"] as? String,
                platform = body["platform"] as? String,
                osVersion = body["osVersion"] as? String,
                deviceModel = body["deviceModel"] as? String,
                language = body["language"] as? String,
                environment = body["environment"] as? String,
                // The email is the only part of the caller that leaves this adapter.
                callerEmail = user?.email,
            ),
        ).fold({ it.toErrorResponse() }, { ResponseEntity.accepted().build<Unit>() })
}
