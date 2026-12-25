package org.plantaludum.base.user.application.port.`in`

import arrow.core.Either
import io.swagger.v3.oas.annotations.media.Schema
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.usecase.Query
import java.time.Instant

/**
 * The profile of the caller. [username] is the one of the caller's token, returned when the mirror
 * holds nothing for [userId].
 */
data class GetOwnUserProfileQuery(val userId: String, val username: String) : Query

@Schema(description = "The profile of the authenticated user.")
data class OwnUserProfileDtoOut(
    @get:Schema(description = "Stable user id (Keycloak subject).", example = "3f8b1c2d-1e2a-4c3b-9d4e-5f6a7b8c9d0e")
    val id: String,
    @get:Schema(description = "Display username.", example = "jane")
    val username: String,
    @get:Schema(
        description = "Since when the user is a member, as an instant in UTC: the registration date of the " +
            "account when it is known, otherwise the time of the first authenticated request of the user. " +
            "Null when no profile is stored for the user.",
        nullable = true,
        example = "2026-03-14T09:30:00Z",
    )
    val memberSince: Instant?,
    @get:Schema(
        description = "Path of the avatar image of the user, relative to the root of the API. It ends with the " +
            "revision of the image, which changes whenever the image does, so an address already read always " +
            "gives the same image. Null when the user has no avatar and none could be generated, and when no " +
            "profile is stored for the user.",
        nullable = true,
        example = "/api/v1/user-profiles/3f8b1c2d-1e2a-4c3b-9d4e-5f6a7b8c9d0e/avatar?v=1",
    )
    val avatarUrl: String? = null,
)

/**
 * Incoming port of the own-profile read. It lives in the `user` module, not in `user-api`,
 * because no other module needs a profile with its dates. Unlike [GetUserProfile], it answers
 * for the caller only and never with a not-found error.
 */
fun interface GetOwnUserProfile {
    suspend fun execute(query: GetOwnUserProfileQuery): Either<ApplicationError, OwnUserProfileDtoOut>
}
