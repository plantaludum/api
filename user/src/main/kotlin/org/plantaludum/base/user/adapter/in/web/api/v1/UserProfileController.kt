package org.plantaludum.base.user.adapter.`in`.web.api.v1

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.plantaludum.base.user.adapter.`in`.web.V1UserProfilePaths
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.base.user.application.port.`in`.GetOwnUserProfile
import org.plantaludum.base.user.application.port.`in`.GetOwnUserProfileQuery
import org.plantaludum.base.user.application.port.`in`.OwnUserProfileDtoOut
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.security.auth.CurrentUser
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@Tag(name = "user-profiles", description = "The authenticated user's own profile.")
@RestController
class UserProfileController(
    private val getOwnUserProfile: GetOwnUserProfile,
) {

    @Operation(
        operationId = "getOwnUserProfile",
        summary = "Get the authenticated user's profile",
        description = "Returns the id, the username and the member-since date of the user bound to the bearer " +
            "token, whatever their roles. The response is a single object and is not paginated. When no profile " +
            "is stored for the user, the username is the one of the token and `memberSince` is null.",
    )
    @ApiResponse(
        responseCode = "200",
        description = "The authenticated user's profile.",
        content = [Content(schema = Schema(implementation = OwnUserProfileDtoOut::class))],
    )
    @ApiResponse(responseCode = "401", description = "The request carries no valid token.", content = [Content()])
    @ApiResponse(
        responseCode = "500",
        description = "The profile could not be read (USER_PROFILE_LOOKUP_FAILED).",
        content = [Content(schema = Schema(implementation = ApplicationError::class))],
    )
    @GetMapping(V1UserProfilePaths.GET_OWN_PROFILE)
    suspend fun getOwnProfile(@CurrentUser user: AuthenticatedUser): ResponseEntity<*> =
        getOwnUserProfile.execute(GetOwnUserProfileQuery(userId = user.id, username = user.username))
            .fold({ it.toErrorResponse() }, { ResponseEntity.ok(it) })
}
