package org.plantaludum.base.user.application.port.out

import arrow.core.Either
import org.plantaludum.common.workflow.WorkflowError
import java.time.Instant

/** Single-row state of the Keycloak catch-up (`user_profile_sync_state`). */
internal data class ProfileSyncState(val eventsCursor: Instant?, val lastFullScanAt: Instant?)

internal interface ProfileSyncStatePort {
    suspend fun read(): Either<WorkflowError, ProfileSyncState>

    /** Monotonic: only moves forward (`WHERE events_cursor IS NULL OR events_cursor < :to`). */
    suspend fun advanceEventsCursor(to: Instant): Either<WorkflowError, Unit>

    suspend fun markFullScan(at: Instant): Either<WorkflowError, Unit>
}
