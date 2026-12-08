package org.plantaludum.base.user.application.port.`in`

import arrow.core.Either
import org.plantaludum.common.application.error.ApplicationError
import org.plantaludum.common.application.error.InfrastructureApplicationError
import org.plantaludum.common.usecase.AppEvent
import org.plantaludum.common.usecase.Query

// Queries

/** Usernames of the given user ids, resolved in one batch against the local profile mirror. */
data class GetUsernamesQuery(val userIds: Set<String>) : Query

/**
 * Ids of the users whose username matches [term] word by word (prefix, case- and
 * accent-insensitive, same tokenization as quiz titles), capped at [limit].
 */
data class FindUserIdsByNameQuery(val term: String, val limit: Int = DEFAULT_LIMIT) : Query {
    companion object {
        /** MVP cap (< 1 000 profiles); beyond it the result is truncated and flagged. */
        const val DEFAULT_LIMIT = 500
    }
}

// Events

/** `id -> username`; ids absent from the map are unknown to the mirror. */
data class UsernamesRetrievedEvent(val usernames: Map<String, String>) : AppEvent()

/** Matching ids ordered by `(username, id)`; [truncated] = the cap was reached. */
data class UserIdsFoundEvent(val userIds: List<String>, val truncated: Boolean) : AppEvent()

// Errors

sealed interface UserProfileError : ApplicationError

/** The profile mirror could not be read (database failure). */
data class UserProfileLookupFailedError(override val message: String) : UserProfileError, InfrastructureApplicationError {
    override val code = "USER_PROFILE_LOOKUP_FAILED"
    override val metadata: Map<String, String> = emptyMap()
}

/**
 * Read-only contract over the `user` module's mirror of Keycloak profiles. Other modules resolve
 * author names and name searches **only** through this contract, never through the `user_profile`
 * table, and Keycloak itself is never called on this path. No write operation is exposed because
 * the mirror is maintained inside `user` (JWT path, Keycloak catch-up, seeders).
 */
interface UserProfileApi {
    suspend fun getUsernames(query: GetUsernamesQuery): Either<ApplicationError, UsernamesRetrievedEvent>
    suspend fun findUserIdsByName(query: FindUserIdsByNameQuery): Either<ApplicationError, UserIdsFoundEvent>
}
