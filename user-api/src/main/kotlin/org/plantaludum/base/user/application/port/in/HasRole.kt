package org.plantaludum.base.user.application.port.`in`

/**
 * Raw Spring Security SpEL expressions for gating endpoints by [Role].
 *
 * Use these directly with `@PreAuthorize` from any module that already depends on `user-api`,
 * e.g. `@PreAuthorize(HasRole.ADMIN)`. Modules inside `user` itself can reach for the
 * `@AdminOnly`/`@UserOnly`/`@CanModerate` convenience annotations instead
 * (`user/adapter/in/web/security/Annotations.kt`) — those wrap the same expressions but can't
 * live here since they depend on Spring, which `user-api` must not.
 */
object HasRole {
    const val ADMIN = "hasRole('ADMIN')"
    const val USER = "hasRole('USER')"
    const val MODERATOR = "hasRole('MODERATOR')"
    const val ADMIN_OR_MODERATOR = "hasRole('ADMIN') or hasRole('MODERATOR')"
}
