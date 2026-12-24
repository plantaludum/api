package org.plantaludum.base.user.adapter.`in`.web.api.v1

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.plantaludum.base.user.adapter.`in`.web.V1UserSocialPaths
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.base.user.application.port.`in`.GetUsageStatisticsConsentQuery
import org.plantaludum.base.user.application.port.`in`.RecordUsageStatisticsConsentCommand
import org.plantaludum.base.user.application.port.`in`.RecordUsageStatisticsConsentDtoIn
import org.plantaludum.base.user.application.port.`in`.UsageStatisticsConsentApi
import org.plantaludum.base.user.application.port.`in`.UsageStatisticsConsentDtoOut
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.security.auth.CurrentUser
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import io.swagger.v3.oas.annotations.parameters.RequestBody as RequestBodySchema

// Any authenticated caller, whatever its roles: an account without the USER role must still be
// able to read and record its answer.
@Tag(name = "usage-statistics-consent", description = "The answer of the authenticated account to the usage statistics consent.")
@RestController
@PreAuthorize("isAuthenticated()")
class UsageStatisticsConsentController(
    private val consentApi: UsageStatisticsConsentApi,
) {

    @Operation(
        operationId = "getUsageStatisticsConsent",
        summary = "Get the usage statistics consent of the account",
        description = "Returns the last answer recorded for the account of the bearer token, with its time. " +
            "An account that never answered gets the status NOT_ANSWERED and no time, not a 404. " +
            "Allowed to any authenticated caller, whatever its roles. Single resource: no pagination and no order.",
    )
    @ApiResponse(
        responseCode = "200",
        description = "The answer of the account.",
        content = [Content(schema = Schema(implementation = UsageStatisticsConsentDtoOut::class))],
    )
    @ApiResponse(responseCode = "401", description = "No valid bearer token.", content = [Content()])
    @GetMapping(V1UserSocialPaths.USAGE_STATISTICS_CONSENT)
    suspend fun get(@CurrentUser user: AuthenticatedUser): ResponseEntity<*> =
        consentApi.get(GetUsageStatisticsConsentQuery(user.id))
            .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it) })

    @Operation(
        operationId = "recordUsageStatisticsConsent",
        summary = "Record the usage statistics consent of the account",
        description = "Replaces the answer of the account of the bearer token and sets its time from the server clock. " +
            "Idempotent: the same answer sent again succeeds and only moves the time. Returns the stored answer. " +
            "Allowed to any authenticated caller, whatever its roles.",
    )
    @RequestBodySchema(
        required = true,
        content = [Content(schema = Schema(implementation = RecordUsageStatisticsConsentDtoIn::class))],
    )
    @ApiResponse(
        responseCode = "200",
        description = "The stored answer.",
        content = [Content(schema = Schema(implementation = UsageStatisticsConsentDtoOut::class))],
    )
    @ApiResponse(
        responseCode = "400",
        description = "The body is missing, is not valid JSON, or has no boolean `accepted`. The stored answer is unchanged.",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @ApiResponse(responseCode = "401", description = "No valid bearer token.", content = [Content()])
    @PutMapping(V1UserSocialPaths.USAGE_STATISTICS_CONSENT)
    suspend fun record(
        @CurrentUser user: AuthenticatedUser,
        // Read as a raw JSON object and not as RecordUsageStatisticsConsentDtoIn: binding to the
        // DTO would coerce "true", 1 or a missing property into a boolean instead of refusing them.
        @RequestBody body: Map<String, Any?>,
    ): ResponseEntity<*> {
        val accepted = body["accepted"] as? Boolean
            ?: return ApplicationError.Validation(message = "`accepted` must be a JSON boolean").toErrorResponse()
        return consentApi.record(RecordUsageStatisticsConsentCommand(user.id, accepted))
            .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it) })
    }
}
