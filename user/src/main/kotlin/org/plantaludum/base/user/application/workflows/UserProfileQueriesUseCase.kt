package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import org.plantaludum.base.user.application.port.`in`.FindUserIdsByNameQuery
import org.plantaludum.base.user.application.port.`in`.GetOwnUserProfile
import org.plantaludum.base.user.application.port.`in`.GetOwnUserProfileQuery
import org.plantaludum.base.user.application.port.`in`.GetUsernamesQuery
import org.plantaludum.base.user.application.port.`in`.OwnUserProfileDtoOut
import org.plantaludum.base.user.application.port.`in`.UserIdsFoundEvent
import org.plantaludum.base.user.application.port.`in`.UserProfileLookupFailedError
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
 * token could not be recorded, the answer carries the username of the token and no member-since
 * date, because no date is known.
 */
internal class GetOwnUserProfileUseCase(private val userProfilePort: UserProfilePort) : GetOwnUserProfile {
    override suspend fun execute(query: GetOwnUserProfileQuery): Either<ApplicationError, OwnUserProfileDtoOut> =
        userProfilePort.findRecorded(query.userId)
            .map { recorded ->
                OwnUserProfileDtoOut(
                    id = query.userId,
                    username = recorded?.username ?: query.username,
                    memberSince = recorded?.memberSince,
                )
            }
            .mapLeft { UserProfileLookupFailedError("Own profile lookup failed: ${it.message}") }
}
