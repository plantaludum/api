package org.plantaludum.base.user.application.workflows

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.user.UserId
import org.plantaludum.base.user.application.port.`in`.SyncUserProfiles
import org.plantaludum.base.user.application.port.out.DirectoryUser
import org.plantaludum.base.user.application.port.out.KeycloakDirectoryPort
import org.plantaludum.base.user.application.port.out.ProfileSyncStatePort
import org.plantaludum.base.user.application.port.out.UsageStatisticsConsentPort
import org.plantaludum.base.user.application.port.out.UserProfilePort
import org.plantaludum.base.user.domain.ProfileSource
import org.plantaludum.base.user.domain.UserProfile
import org.plantaludum.base.user.domain.Username
import org.plantaludum.common.logging.LogFields
import org.plantaludum.common.logging.fields
import org.plantaludum.common.logging.structuredLogger
import org.plantaludum.common.workflow.WorkflowError
import java.time.Clock
import java.time.Duration

/** Outcome of one events poll. */
internal data class CatchUpReport(val touched: Int, val written: Int, val deleted: Int)

/** Outcome of one full scan; [deletionSkipped] = the scan was incomplete or over the deletion guard. */
internal data class ReconcileReport(val seen: Int, val written: Int, val deleted: Int, val deletionSkipped: Boolean)

/**
 * Keycloak catch-up path of the profile mirror, out of the read path.
 *
 * **Catch-up** ([catchUpOnce]): reads the admin `USER` events and the self-service
 * `UPDATE_PROFILE`/`DELETE_ACCOUNT` events since `cursor − overlap`, uses them only as hints (the
 * ids), then **re-reads the current state** of each user: found ⇒ upsert (`KEYCLOAK`, freshness =
 * the time the answer was received, with the registration date of the account), gone ⇒ the row is
 * deleted unless it is a `SEED` row, and the usage statistics consent of the account is removed. Applying
 * state rather than event payloads makes the pass idempotent, order-independent and immune to
 * duplicates. The cursor is set to the poll's start time, and only after every user was handled.
 * It also advances on an empty poll, which makes it a liveness witness.
 *
 * **Reconciliation** ([reconcileOnce]): pages every Keycloak user, upserts each one, then deletes
 * the non-`SEED` rows Keycloak no longer knows, **only** when the scan completed without error and
 * the deletion removes at most [maxDeletionRatio] of the non-`SEED` rows (guard against a truncated
 * answer). The usage statistics consent of each of these accounts is removed with its row. This
 * also brings in accounts the API never saw: set parity with Keycloak.
 *
 * Several instances may run it concurrently: upserts are conditional and the cursor monotonic, so
 * double work is harmless and no lock is needed.
 */
internal class SyncUserProfilesUseCase(
    private val directory: KeycloakDirectoryPort,
    private val profiles: UserProfilePort,
    private val consents: UsageStatisticsConsentPort,
    private val syncState: ProfileSyncStatePort,
    private val eventsOverlap: Duration,
    private val clock: Clock = Clock.systemUTC(),
    private val scanPageSize: Int = 200,
    private val maxDeletionRatio: Double = 0.5,
) : SyncUserProfiles {

    private val log = structuredLogger(SyncUserProfilesUseCase::class)

    override suspend fun catchUp() {
        catchUpOnce().fold(
            {
                log.atWarn {
                    message = "Profile sync catch-up failed"
                    fields(LogFields.ERROR_MESSAGE to it.message)
                }
            },
            { r ->
                if (r.written + r.deleted > 0) {
                    log.atInfo {
                        message = "Profile sync catch-up applied changes"
                        fields("touched" to r.touched, "written" to r.written, "deleted" to r.deleted)
                    }
                }
            },
        )
    }

    override suspend fun reconcile() {
        reconcileOnce().fold(
            {
                log.atWarn {
                    message = "Profile sync full reconciliation failed"
                    fields(LogFields.ERROR_MESSAGE to it.message)
                }
            },
            { r ->
                log.atInfo {
                    message = "Profile sync full reconciliation done"
                    fields(
                        "seen" to r.seen,
                        "written" to r.written,
                        "deleted" to r.deleted,
                        "deletion_skipped" to r.deletionSkipped,
                    )
                }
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
                if (removeAccountData(id).bind()) deleted++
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
                    log.atWarn {
                        message = "Profile sync full scan interrupted"
                        fields("offset" to first, LogFields.ERROR_MESSAGE to error.message)
                    }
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
                log.atWarn {
                    message = "Profile sync reconciliation would delete too many rows, deletions skipped"
                    fields(
                        "missing" to missing.size,
                        "existing" to existing.size,
                        "max_percent" to (maxDeletionRatio * 100).toInt(),
                    )
                }
                deletionSkipped = true
            } else {
                for (id in missing) if (removeAccountData(id).bind()) deleted++
            }
            syncState.markFullScan(scanStart).bind()
        }
        ReconcileReport(seen = seen.size, written = written, deleted = deleted, deletionSkipped = deletionSkipped)
    }

    /**
     * Removes what is kept for an account the directory no longer knows. The consent is removed
     * even when no profile row is, because an answer can exist without a profile. Returns whether
     * the profile row was deleted.
     */
    private suspend fun removeAccountData(id: String): Either<WorkflowError, Boolean> = either {
        val profileDeleted = profiles.deleteUnlessSeed(id).bind()
        consents.delete(id).bind()
        profileDeleted
    }

    /** Invalid identity data from Keycloak is skipped (logged), never fatal for the pass. */
    private suspend fun upsert(user: DirectoryUser, receivedAt: java.time.Instant): Either<WorkflowError, Boolean> {
        val profile = either { UserProfile(UserId.of(user.id), Username.of(user.username)) }.fold(
            { errors ->
                // Only the number of errors: the text of a validation error quotes the rejected name.
                log.atWarn {
                    message = "Profile sync skipped a Keycloak user with invalid identity data"
                    fields(LogFields.USER_ID to user.id, "validation_errors" to errors.size)
                }
                return Either.Right(false)
            },
            { it },
        )
        return profiles.upsert(profile, ProfileSource.KEYCLOAK, receivedAt, user.registeredAt)
    }
}
