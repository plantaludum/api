package org.plantaludum.base.user.application.port.`in`

import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "The profile and roles of the user bound to the bearer token.")
data class AuthenticatedUser(
    @get:Schema(description = "Stable user id (Keycloak subject).", example = "3f8b1c2d-1e2a-4c3b-9d4e-5f6a7b8c9d0e")
    val id: String,
    @get:Schema(description = "Primary email address.", example = "jane@example.org")
    val email: String,
    @get:Schema(description = "Whether the email has been verified.", example = "true")
    val emailVerified: Boolean,
    @get:Schema(description = "Display username.", example = "jane")
    val username: String,
    @get:Schema(description = "Given (first) name.", example = "Jane")
    val givenName: String,
    @get:Schema(description = "Family (last) name.", example = "Doe")
    val familyName: String,
    @get:Schema(description = "Roles granted to the user.")
    val roles: Set<Role>,
)