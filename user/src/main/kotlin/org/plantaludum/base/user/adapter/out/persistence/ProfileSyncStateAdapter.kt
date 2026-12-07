package org.plantaludum.base.user.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.user.application.port.out.ProfileSyncState
import org.plantaludum.base.user.application.port.out.ProfileSyncStatePort
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.workflow.WorkflowError
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Single-row `user_profile_sync_state` (id = 1, inserted by `user-profile-4`). UTC timestamps. */
internal class ProfileSyncStateAdapter(
    private val jdbc: NamedParameterJdbcTemplate,
) : ProfileSyncStatePort {

    override suspend fun read(): Either<WorkflowError, ProfileSyncState> = withContextIO {
        either {
            workflowBoundary {
                jdbc.query(
                    "SELECT events_cursor, last_full_scan_at FROM user_profile_sync_state WHERE id = 1",
                    emptyMap<String, Any>(),
                ) { rs, _ ->
                    ProfileSyncState(
                        eventsCursor = rs.getObject("events_cursor", LocalDateTime::class.java)?.toInstant(ZoneOffset.UTC),
                        lastFullScanAt = rs.getObject("last_full_scan_at", LocalDateTime::class.java)?.toInstant(ZoneOffset.UTC),
                    )
                }.firstOrNull() ?: ProfileSyncState(null, null)
            }
        }
    }

    override suspend fun advanceEventsCursor(to: Instant): Either<WorkflowError, Unit> = withContextIO {
        either {
            workflowBoundary {
                // Monotonic: two instances racing can never move the cursor backwards.
                jdbc.update(
                    "UPDATE user_profile_sync_state SET events_cursor = :to " +
                        "WHERE id = 1 AND (events_cursor IS NULL OR events_cursor < :to)",
                    mapOf("to" to LocalDateTime.ofInstant(to, ZoneOffset.UTC)),
                )
            }
            Unit
        }
    }

    override suspend fun markFullScan(at: Instant): Either<WorkflowError, Unit> = withContextIO {
        either {
            workflowBoundary {
                jdbc.update(
                    "UPDATE user_profile_sync_state SET last_full_scan_at = :at WHERE id = 1",
                    mapOf("at" to LocalDateTime.ofInstant(at, ZoneOffset.UTC)),
                )
            }
            Unit
        }
    }
}
