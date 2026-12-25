package org.plantaludum.base.user.application.port.`in`

import arrow.core.Either
import io.swagger.v3.oas.annotations.media.Schema
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.NotFoundApplicationError
import org.plantaludum.common.usecase.Query
import java.time.Instant

/** The public profile of the account [userId], whoever asks for it. */
data class GetUserProfileQuery(val userId: String) : Query

/**
 * Kept apart from [OwnUserProfileDtoOut] although the fields are the same: a field added to the
 * own profile must not become public because the two answers share a type.
 */
@Schema(description = "The public profile of a user: what any caller may read about an account.")
data class UserProfileDtoOut(
    @get:Schema(description = "Stable user id (Keycloak subject).", example = "3f8b1c2d-1e2a-4c3b-9d4e-5f6a7b8c9d0e")
    val id: String,
    @get:Schema(description = "Display username.", example = "jane")
    val username: String,
    @get:Schema(
        description = "Since when the user is a member, as an instant in UTC: the registration date of the " +
            "account when it is known, otherwise the time the account was first recorded.",
        nullable = true,
        example = "2026-03-14T09:30:00Z",
    )
    val memberSince: Instant?,
    @get:Schema(
        description = "Path of the avatar image of the user, relative to the root of the API. It ends with the " +
            "revision of the image, which changes whenever the image does, so an address already read always " +
            "gives the same image. Null when the user has no avatar and none could be generated.",
        nullable = true,
        example = "/api/v1/user-profiles/3f8b1c2d-1e2a-4c3b-9d4e-5f6a7b8c9d0e/avatar?v=1",
    )
    val avatarUrl: String? = null,
)

/** No profile is stored for the id: an id never seen, a deleted account, or a malformed id. */
data class UserProfileNotFoundError(override val message: String) : NotFoundApplicationError {
    override val code = "USER_PROFILE_NOT_FOUND"
    override val metadata: Map<String, String> = emptyMap()
}

/**
 * Incoming port of the public profile read. It lives in the `user` module, not in `user-api`,
 * because no other module needs a profile with its dates.
 */
fun interface GetUserProfile {
    suspend fun execute(query: GetUserProfileQuery): Either<ApplicationError, UserProfileDtoOut>
}
