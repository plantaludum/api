package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import org.plantaludum.base.user.application.port.`in`.FindUserIdsByNameQuery
import org.plantaludum.base.user.application.port.`in`.GetUsernamesQuery
import org.plantaludum.base.user.application.port.`in`.UserIdsFoundEvent
import org.plantaludum.base.user.application.port.`in`.UserProfileLookupFailedError
import org.plantaludum.base.user.application.port.`in`.UsernamesRetrievedEvent
import org.plantaludum.base.user.application.port.out.UserProfilePort
import org.plantaludum.common.application.error.ApplicationError

/**
 * Batch lookup of usernames for a page of quizzes (`includeAuthor=true`, EXP-02C). An empty id set
 * returns an empty map without touching the database.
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
