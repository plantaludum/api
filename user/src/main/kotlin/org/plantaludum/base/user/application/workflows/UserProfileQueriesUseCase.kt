package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import arrow.core.flatMap
import arrow.core.raise.either
import org.plantaludum.base.user.UserId
import org.plantaludum.base.user.application.port.`in`.FindUserIdsByNameQuery
import org.plantaludum.base.user.application.port.`in`.GetOwnUserProfile
import org.plantaludum.base.user.application.port.`in`.GetOwnUserProfileQuery
import org.plantaludum.base.user.application.port.`in`.GetUserAvatar
import org.plantaludum.base.user.application.port.`in`.GetUserAvatarQuery
import org.plantaludum.base.user.application.port.`in`.GetUserProfile
import org.plantaludum.base.user.application.port.`in`.GetUserProfileQuery
import org.plantaludum.base.user.application.port.`in`.GetUsernamesQuery
import org.plantaludum.base.user.application.port.`in`.OwnUserProfileDtoOut
import org.plantaludum.base.user.application.port.`in`.UserAvatarGenerationFailedError
import org.plantaludum.base.user.application.port.`in`.UserAvatarImage
import org.plantaludum.base.user.application.port.`in`.UserIdsFoundEvent
import org.plantaludum.base.user.application.port.`in`.UserProfileDtoOut
import org.plantaludum.base.user.application.port.`in`.UserProfileLookupFailedError
import org.plantaludum.base.user.application.port.`in`.UserProfileNotFoundError
import org.plantaludum.base.user.application.port.`in`.UsernamesRetrievedEvent
import org.plantaludum.base.user.application.port.out.UserProfilePort
import org.plantaludum.common.application.error.ApplicationError

/**
 * Batch lookup of usernames for a page of quizzes (`includeAuthor=true`). An empty id set returns
 * an empty map without touching the database.
 */
internal class GetUsernamesUseCase(private val userProfilePort: UserProfilePort) {
    suspend fun execute(query: GetUsernamesQuery): Either<ApplicationError, UsernamesRetrievedEvent> {
        if (query.userIds.isEmpty()) return Either.Right(UsernamesRetrievedEvent(emptyMap()))
        return userProfilePort.findUsernames(query.userIds)
            .map { UsernamesRetrievedEvent(it) }
            .mapLeft { UserProfileLookupFailedError("Usernames lookup failed: ${it.message}") }
    }
}

/**
 * Name search on the profile mirror: ids of the users whose username matches the term word by
 * word (same tokenization as quiz titles), capped at the query limit with a truncation flag.
 */
internal class FindUserIdsByNameUseCase(private val userProfilePort: UserProfilePort) {
    suspend fun execute(query: FindUserIdsByNameQuery): Either<ApplicationError, UserIdsFoundEvent> {
        if (query.term.isBlank() || query.limit <= 0) return Either.Right(UserIdsFoundEvent(emptyList(), false))
        return userProfilePort.findIdsByName(query.term, query.limit)
            .map { UserIdsFoundEvent(it.ids, it.truncated) }
            .mapLeft { UserProfileLookupFailedError("Author name search failed: ${it.message}") }
    }
}

/**
 * The caller's own profile, read from the mirror. Without a row, which happens when the caller's
 * token could not be recorded, the answer carries the username of the token, no member-since
 * date, because no date is known, and no avatar, because an avatar is kept for a row only.
 *
 * An avatar that cannot be had never fails the read: the profile is answered without an address.
 */
internal class GetOwnUserProfileUseCase(
    private val userProfilePort: UserProfilePort,
    private val ensureUserAvatar: EnsureUserAvatar,
    private val avatarAddress: AvatarAddress,
) : GetOwnUserProfile {
    override suspend fun execute(query: GetOwnUserProfileQuery): Either<ApplicationError, OwnUserProfileDtoOut> =
        userProfilePort.findRecorded(query.userId)
            .map { recorded ->
                OwnUserProfileDtoOut(
                    id = query.userId,
                    username = recorded?.username ?: query.username,
                    memberSince = recorded?.memberSince,
                    avatarUrl = recorded?.let { ensureUserAvatar.address(it.id, avatarAddress) },
                )
            }
            .mapLeft { UserProfileLookupFailedError("Own profile lookup failed: ${it.message}") }
}

/**
 * The public profile of any account, read from the mirror. An id that is not a valid account id
 * answers not found without a query: no account can have it, and a distinct answer would tell a
 * caller nothing more.
 *
 * An avatar that cannot be had never fails the read: the profile is answered without an address.
 */
internal class GetUserProfileUseCase(
    private val userProfilePort: UserProfilePort,
    private val ensureUserAvatar: EnsureUserAvatar,
    private val avatarAddress: AvatarAddress,
) : GetUserProfile {
    override suspend fun execute(query: GetUserProfileQuery): Either<ApplicationError, UserProfileDtoOut> {
        if (either { UserId.of(query.userId) }.isLeft()) return Either.Left(profileNotFound())
        return userProfilePort.findRecorded(query.userId)
            .mapLeft { UserProfileLookupFailedError("Profile lookup failed: ${it.message}") }
            .flatMap { recorded ->
                recorded?.let {
                    Either.Right(
                        UserProfileDtoOut(it.id, it.username, it.memberSince, ensureUserAvatar.address(it.id, avatarAddress)),
                    )
                } ?: Either.Left(profileNotFound())
            }
    }
}

/**
 * The avatar image of any account, generated first when the account has none. Nothing is
 * generated for an id without a profile: an avatar is kept for a profile only.
 */
internal class GetUserAvatarUseCase(
    private val userProfilePort: UserProfilePort,
    private val ensureUserAvatar: EnsureUserAvatar,
) : GetUserAvatar {
    override suspend fun execute(query: GetUserAvatarQuery): Either<ApplicationError, UserAvatarImage> {
        if (either { UserId.of(query.userId) }.isLeft()) return Either.Left(profileNotFound())
        val recorded = userProfilePort.findRecorded(query.userId)
            .fold({ return Either.Left(UserProfileLookupFailedError("Profile lookup failed: ${it.message}")) }, { it })
            ?: return Either.Left(profileNotFound())
        return ensureUserAvatar.avatar(recorded.id)
            .map { UserAvatarImage(svg = it.svg, revision = it.revision) }
            .mapLeft { unavailable ->
                when (unavailable) {
                    is AvatarUnavailable.ReadFailed ->
                        UserProfileLookupFailedError("Avatar lookup failed: ${unavailable.cause.message}")
                    AvatarUnavailable.GenerationOff,
                    is AvatarUnavailable.GenerationFailed,
                    is AvatarUnavailable.NotKept,
                    -> UserAvatarGenerationFailedError("The user has no avatar and none could be generated.")
                }
            }
    }
}

// The message does not quote the id, because it is free text from the request.
private fun profileNotFound() = UserProfileNotFoundError("No profile is recorded for this user.")
