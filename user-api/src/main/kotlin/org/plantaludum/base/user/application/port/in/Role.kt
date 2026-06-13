package org.plantaludum.base.user.application.port.`in`

enum class Role {
    USER,
    ADMIN,
    MODERATOR;

    val authority: String get() = "ROLE_$name"
}
