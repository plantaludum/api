package org.plantaludum.base.server

import io.swagger.v3.oas.annotations.Operation
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.common.logging.LoggerDelegate
import org.plantaludum.common.security.auth.CurrentUser
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/user")
class UserController() {
    val log by LoggerDelegate()

    @Operation(summary = "Get information about authenticated user")
    @GetMapping("info")
    fun getUserInfo(@CurrentUser user: AuthenticatedUser) = user

}

