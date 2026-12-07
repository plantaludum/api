package org.plantaludum.base.user.application.port.out

import arrow.core.Either
import org.plantaludum.base.user.domain.ProfileSource
import org.plantaludum.base.user.domain.UserProfile
import org.plantaludum.common.workflow.WorkflowError
import java.time.Instant

/** Ids matched by a name search, in `(username, id)` order; [truncated] = more than the limit matched. */
internal data class MatchedUserIds(val ids: List<String>, val truncated: Boolean)

/** Persistence of the `user_profile` mirror (EXP-02C). */
internal interface UserProfilePort {

    /** `id -> username` for the known ids, in one query; unknown ids are absent. */
    suspend fun findUsernames(ids: Set<String>): Either<WorkflowError, Map<String, String>>

    /** Word-prefix full-text search on usernames (shared tokenization), capped at [limit]. */
    suspend fun findIdsByName(term: String, limit: Int): Either<WorkflowError, MatchedUserIds>

    /**
     * Conditional upsert: writes only when the username differs **and** the stored value is not
     * fresher than [asOf] (`source_as_of <= asOf`). Returns whether a row was written.
     */
    suspend fun upsert(profile: UserProfile, source: ProfileSource, asOf: Instant): Either<WorkflowError, Boolean>

    /** Deletes the row unless it is a SEED row. Returns whether a row was deleted. */
    suspend fun deleteUnlessSeed(id: String): Either<WorkflowError, Boolean>

    /** Ids of every non-SEED row (reconciliation). */
    suspend fun findNonSeedIds(): Either<WorkflowError, Set<String>>
}
