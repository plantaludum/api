package org.plantaludum.base.user.adapter.`in`.web

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.common.logging.LoggerDelegate
import org.plantaludum.common.security.auth.CurrentUser
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@Tag(name = "users", description = "The authenticated user's own account.")
@RestController
@RequestMapping("/api/user")
class UserController {
    val log by LoggerDelegate()

    @Operation(
        operationId = "getUserInfo",
        summary = "Get the authenticated user",
        description = "Returns the profile and roles of the user bound to the bearer token.",
    )
    @ApiResponse(
        responseCode = "200",
        description = "The authenticated user's profile.",
        content = [Content(schema = Schema(implementation = AuthenticatedUser::class))],
    )
    @GetMapping("info")
    fun getUserInfo(@CurrentUser user: AuthenticatedUser) = user
}
