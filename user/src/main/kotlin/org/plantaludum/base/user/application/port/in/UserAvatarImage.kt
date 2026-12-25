package org.plantaludum.base.user.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.InfrastructureApplicationError
import org.plantaludum.common.usecase.Query

/** The avatar image of the account [userId], whoever asks for it. */
data class GetUserAvatarQuery(val userId: String) : Query

/** The avatar of an account as an SVG document, with the [revision] that changes when [svg] does. */
data class UserAvatarImage(val svg: String, val revision: Int)

/** The account has no avatar and none can be generated. */
data class UserAvatarGenerationFailedError(override val message: String) : InfrastructureApplicationError {
    override val code = "USER_AVATAR_GENERATION_FAILED"
    override val metadata: Map<String, String> = emptyMap()
}

/**
 * Incoming port of the avatar image read. It answers [UserProfileNotFoundError] for an id without
 * a profile, [UserProfileLookupFailedError] when the stored data cannot be read, and
 * [UserAvatarGenerationFailedError] when the account has no avatar and none can be generated.
 */
fun interface GetUserAvatar {
    suspend fun execute(query: GetUserAvatarQuery): Either<ApplicationError, UserAvatarImage>
}
