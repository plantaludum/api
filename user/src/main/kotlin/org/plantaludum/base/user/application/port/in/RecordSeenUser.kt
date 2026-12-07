package org.plantaludum.base.user.application.port.`in`

import java.time.Instant

/**
 * Incoming port of the JWT path (EXP-02C): every authenticated request reports the caller's
 * `(sub, preferred_username)` as of the token's `iat`. Best-effort and blocking — it never fails
 * the authentication.
 *
 * Lives in the `user` module, not in `user-api`: no other module may write the profile mirror
 * (the Maven boundary makes it unreachable from `quiz`/`feed`). Public only so the public JWT
 * converter can receive it by injection.
 */
fun interface RecordSeenUser {
    fun record(id: String, username: String, asOf: Instant)
}

/** Incoming port of the Keycloak catch-up path, driven by the scheduler (EXP-02C, voie 2). */
interface SyncUserProfiles {
    /** Polls Keycloak events since the cursor and re-reads every touched user. */
    suspend fun catchUp()

    /** Full scan of Keycloak users: inserts, corrects and (guarded) deletes mirror rows. */
    suspend fun reconcile()
}
