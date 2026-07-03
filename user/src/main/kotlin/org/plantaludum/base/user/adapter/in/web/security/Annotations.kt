package org.plantaludum.base.user.adapter.`in`.web.security

import org.plantaludum.base.user.application.port.`in`.HasRole
import org.springframework.security.access.prepost.PreAuthorize

/** Requires the `ADMIN` role. Usage: `@AdminOnly fun deleteUser(...)`. */
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@PreAuthorize(HasRole.ADMIN)
annotation class AdminOnly

/** Requires the `USER` role. Usage: `@UserOnly fun updateOwnProfile(...)`. */
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@PreAuthorize(HasRole.USER)
annotation class UserOnly

/** Requires the `ADMIN` or `MODERATOR` role. Usage: `@CanModerate fun hideComment(...)`. */
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@PreAuthorize(HasRole.ADMIN_OR_MODERATOR)
annotation class CanModerate
