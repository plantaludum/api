package org.plantaludum.base.user.application.port.out

import arrow.core.Either
import org.plantaludum.common.workflow.WorkflowError
import java.time.Instant

/**
 * A user as currently stored in the identity provider (state, not an event payload).
 * [registeredAt] is `null` when the identity provider does not state when the account was created.
 */
internal data class DirectoryUser(val id: String, val username: String, val registeredAt: Instant? = null)

/**
 * Read-only view of the identity provider (Keycloak admin API) used by the catch-up path. Never
 * reachable from a read workflow: the search/feed path only reads the local mirror.
 */
internal interface KeycloakDirectoryPort {

    /**
     * Ids of users touched since [since] (admin `USER` events + self-service `UPDATE_PROFILE` /
     * `DELETE_ACCOUNT`). Events are hints only: callers re-read each user's current state.
     */
    suspend fun changedUserIdsSince(since: Instant): Either<WorkflowError, Set<String>>

    /** Current state of one user; `null` when it no longer exists (404). */
    suspend fun findUser(id: String): Either<WorkflowError, DirectoryUser?>

    /** One page of all users (`first`/`max`). A page shorter than [max] is the last one. */
    suspend fun listUsers(first: Int, max: Int): Either<WorkflowError, List<DirectoryUser>>
}
