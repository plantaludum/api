package org.plantaludum.base.user.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.user.UserId
import org.plantaludum.base.user.application.port.out.UsageStatisticsConsentPort
import org.plantaludum.base.user.domain.UsageStatisticsConsent
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.workflow.WorkflowError
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

internal class UsageStatisticsConsentPersistenceAdapter(
    private val jdbc: NamedParameterJdbcTemplate,
) : UsageStatisticsConsentPort {

    private val answered = RowMapper { rs, _ ->
        UsageStatisticsConsent.answered(
            accepted = rs.getBoolean("accepted"),
            answeredAt = rs.getObject("answered_at", OffsetDateTime::class.java).toInstant(),
        )
    }

    override suspend fun find(userId: UserId): Either<WorkflowError, UsageStatisticsConsent> = withContextIO {
        either {
            workflowBoundary {
                jdbc.query(
                    "SELECT accepted, answered_at FROM usage_statistics_consent WHERE user_id = :userId",
                    mapOf("userId" to userId.value),
                    answered,
                ).firstOrNull() ?: UsageStatisticsConsent.NotAnswered
            }
        }
    }

    override suspend fun record(
        userId: UserId,
        accepted: Boolean,
        at: Instant,
    ): Either<WorkflowError, UsageStatisticsConsent.Answered> = withContextIO {
        either {
            workflowBoundary {
                // RETURNING gives the time as PostgreSQL stores it, in microseconds, so that the
                // answer of a write and of a later read are equal.
                jdbc.query(
                    """
                    INSERT INTO usage_statistics_consent (user_id, accepted, answered_at)
                    VALUES (:userId, :accepted, :at)
                    ON CONFLICT (user_id) DO UPDATE
                      SET accepted = EXCLUDED.accepted, answered_at = EXCLUDED.answered_at
                    RETURNING accepted, answered_at
                    """.trimIndent(),
                    mapOf("userId" to userId.value, "accepted" to accepted, "at" to at.atOffset(ZoneOffset.UTC)),
                    answered,
                ).single()
            }
        }
    }

    override suspend fun delete(userId: String): Either<WorkflowError, Boolean> = withContextIO {
        either {
            workflowBoundary {
                jdbc.update("DELETE FROM usage_statistics_consent WHERE user_id = :userId", mapOf("userId" to userId))
            } > 0
        }
    }
}
