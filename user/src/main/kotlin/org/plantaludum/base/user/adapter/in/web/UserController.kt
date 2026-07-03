package org.plantaludum.base.user.adapter.`in`.web

import io.swagger.v3.oas.annotations.Operation
import org.plantaludum.base.user.application.port.`in`.AuthenticatedUser
import org.plantaludum.common.logging.LoggerDelegate
import org.plantaludum.common.security.auth.CurrentUser
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/user")
class UserController {
    val log by LoggerDelegate()

    @Operation(summary = "Get information about the authenticated user")
    @GetMapping("info")
    fun getUserInfo(@CurrentUser user: AuthenticatedUser) = user
}
