package org.plantaludum.base.user.application.port.`in`

data class AuthenticatedUser(
    val id: String,
    val email: String,
    val emailVerified: Boolean,
    val username: String,
    val givenName: String,
    val familyName: String,
    val roles: Set<Role>,
)