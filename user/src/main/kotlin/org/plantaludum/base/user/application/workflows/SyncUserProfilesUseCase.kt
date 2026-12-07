package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.user.UserId
import org.plantaludum.base.user.application.port.`in`.SyncUserProfiles
import org.plantaludum.base.user.application.port.out.DirectoryUser
import org.plantaludum.base.user.application.port.out.KeycloakDirectoryPort
import org.plantaludum.base.user.application.port.out.ProfileSyncStatePort
import org.plantaludum.base.user.application.port.out.UserProfilePort
import org.plantaludum.base.user.domain.ProfileSource
import org.plantaludum.base.user.domain.UserProfile
import org.plantaludum.base.user.domain.Username
import org.plantaludum.common.logging.LoggerDelegate
import org.plantaludum.common.workflow.WorkflowError
import java.time.Clock
import java.time.Duration

/** Outcome of one events poll. */
internal data class CatchUpReport(val touched: Int, val written: Int, val deleted: Int)

/** Outcome of one full scan; [deletionSkipped] = the scan was incomplete or over the deletion guard. */
internal data class ReconcileReport(val seen: Int, val written: Int, val deleted: Int, val deletionSkipped: Boolean)

/**
 * Keycloak catch-up path of the profile mirror (EXP-02C, voie 2), out of the read path.
 *
 * **Catch-up** ([catchUpOnce]): reads the admin `USER` events and the self-service
 * `UPDATE_PROFILE`/`DELETE_ACCOUNT` events since `cursor − overlap`, uses them only as hints (the
 * ids), then **re-reads the current state** of each user: found ⇒ upsert (`KEYCLOAK`, freshness =
 * the time the answer was received), gone ⇒ the row is deleted unless it is a `SEED` row. Applying
 * state rather than event payloads makes the pass idempotent, order-independent and immune to
 * duplicates. The cursor is set to the poll's start time, and only after every user was handled —
 * it also advances on an empty poll, which makes it a liveness witness.
 *
 * **Reconciliation** ([reconcileOnce]): pages every Keycloak user, upserts each one, then deletes
 * the non-`SEED` rows Keycloak no longer knows — **only** when the scan completed without error and
 * the deletion removes at most [maxDeletionRatio] of the non-`SEED` rows (guard against a truncated
 * answer). This also brings in accounts the API never saw: set parity with Keycloak.
 *
 * Several instances may run it concurrently: upserts are conditional and the cursor monotonic, so
 * double work is harmless and no lock is needed.
 */
internal class SyncUserProfilesUseCase(
    private val directory: KeycloakDirectoryPort,
    private val profiles: UserProfilePort,
    private val syncState: ProfileSyncStatePort,
    private val eventsOverlap: Duration,
    private val clock: Clock = Clock.systemUTC(),
    private val scanPageSize: Int = 200,
    private val maxDeletionRatio: Double = 0.5,
) : SyncUserProfiles {

    private val log by LoggerDelegate()

    override suspend fun catchUp() {
        catchUpOnce().fold(
            { log.warn("profile sync: catch-up failed: {}", it.message) },
            { r -> if (r.written + r.deleted > 0) log.info("profile sync: catch-up applied {} (touched {}, written {}, deleted {})", r.written + r.deleted, r.touched, r.written, r.deleted) },
        )
    }

    override suspend fun reconcile() {
        reconcileOnce().fold(
            { log.warn("profile sync: full reconciliation failed: {}", it.message) },
            { r ->
                log.info(
                    "profile sync: full reconciliation done (seen {}, written {}, deleted {}{})",
                    r.seen, r.written, r.deleted, if (r.deletionSkipped) ", deletions skipped by the guard" else "",
                )
            },
        )
    }

    suspend fun catchUpOnce(): Either<WorkflowError, CatchUpReport> = either {
        val pollStart = clock.instant()
        val cursor = syncState.read().bind().eventsCursor ?: pollStart
        val ids = directory.changedUserIdsSince(cursor.minus(eventsOverlap)).bind()
        var written = 0
        var deleted = 0
        for (id in ids) {
            val user = directory.findUser(id).bind()
            val receivedAt = clock.instant()
            if (user == null) {
                if (profiles.deleteUnlessSeed(id).bind()) deleted++
            } else if (upsert(user, receivedAt).bind()) {
                written++
            }
        }
        syncState.advanceEventsCursor(pollStart).bind()
        CatchUpReport(touched = ids.size, written = written, deleted = deleted)
    }

    suspend fun reconcileOnce(): Either<WorkflowError, ReconcileReport> = either {
        val scanStart = clock.instant()
        val seen = mutableSetOf<String>()
        var written = 0
        var first = 0
        var complete = true
        while (true) {
            val page = directory.listUsers(first, scanPageSize).fold(
                { error ->
                    log.warn("profile sync: full scan interrupted at offset {}: {}", first, error.message)
                    complete = false
                    null
                },
                { it },
            ) ?: break
            val receivedAt = clock.instant()
            for (user in page) {
                seen += user.id
                if (upsert(user, receivedAt).bind()) written++
            }
            if (page.size < scanPageSize) break
            first += scanPageSize
        }

        var deleted = 0
        var deletionSkipped = !complete
        if (complete) {
            val existing = profiles.findNonSeedIds().bind()
            val missing = existing - seen
            if (missing.isNotEmpty() && missing.size > existing.size * maxDeletionRatio) {
                log.warn(
                    "profile sync: reconciliation would delete {} of {} non-seed rows (> {}%), deletions skipped",
                    missing.size, existing.size, (maxDeletionRatio * 100).toInt(),
                )
                deletionSkipped = true
            } else {
                for (id in missing) if (profiles.deleteUnlessSeed(id).bind()) deleted++
            }
            syncState.markFullScan(scanStart).bind()
        }
        ReconcileReport(seen = seen.size, written = written, deleted = deleted, deletionSkipped = deletionSkipped)
    }

    /** Invalid identity data from Keycloak is skipped (logged), never fatal for the pass. */
    private suspend fun upsert(user: DirectoryUser, receivedAt: java.time.Instant): Either<WorkflowError, Boolean> {
        val profile = either { UserProfile(UserId.of(user.id), Username.of(user.username)) }.fold(
            { errors ->
                log.warn("profile sync: skipped Keycloak user {}: {}", user.id, errors.map { it.error })
                return Either.Right(false)
            },
            { it },
        )
        return profiles.upsert(profile, ProfileSource.KEYCLOAK, receivedAt)
    }
}
