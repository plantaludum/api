package org.plantaludum.base.feedback.adapter.out.persistence

import arrow.core.Either
import arrow.core.raise.either
import org.plantaludum.base.feedback.application.port.out.FeedbackLease
import org.plantaludum.base.feedback.application.port.out.FeedbackStorePort
import org.plantaludum.base.feedback.domain.Feedback
import org.plantaludum.base.feedback.domain.PendingFeedback
import org.plantaludum.common.ext.withContextIO
import org.plantaludum.common.ext.workflowBoundary
import org.plantaludum.common.workflow.WorkflowError
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import java.sql.ResultSet
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

/**
 * One table is the record of the feedbacks and the queue of their forwarding. Leases are timed by
 * the clock of the database, so that every instance of the API agrees on when one is over.
 */
internal class FeedbackStoreAdapter(
    private val jdbc: NamedParameterJdbcTemplate,
) : FeedbackStorePort {

    override suspend fun insert(feedback: PendingFeedback): Either<WorkflowError, Unit> = withContextIO {
        either {
            workflowBoundary {
                val content = feedback.content
                jdbc.update(
                    """
                    INSERT INTO feedback (
                      id, type, status, message, contact_email, app_version, platform, os_version,
                      device_model, language, environment, created_at, next_attempt_at
                    ) VALUES (
                      :id, :type, 'pending', :message, :contactEmail, :appVersion, :platform, :osVersion,
                      :deviceModel, :language, :environment, :createdAt, :createdAt
                    )
                    """.trimIndent(),
                    mapOf(
                        "id" to feedback.id,
                        "type" to content.type.code,
                        "message" to content.message.value,
                        "contactEmail" to feedback.contactEmail,
                        "appVersion" to content.appVersion.value,
                        "platform" to content.platform.code,
                        "osVersion" to content.osVersion.value,
                        "deviceModel" to content.deviceModel.value,
                        "language" to content.language.value,
                        "environment" to content.environment.code,
                        "createdAt" to feedback.createdAt.atOffset(ZoneOffset.UTC),
                    ),
                )
                Unit
            }
        }
    }

    override suspend fun claim(): FeedbackLease? = withContextIO {
        jdbc.query(
            """
            WITH due AS (
              SELECT id FROM feedback
              WHERE status = 'pending'
                AND next_attempt_at <= clock_timestamp()
                AND (lease_until IS NULL OR lease_until <= clock_timestamp())
              ORDER BY next_attempt_at, id
              FOR UPDATE SKIP LOCKED LIMIT 1
            )
            UPDATE feedback
            SET lease_token = :token, lease_until = clock_timestamp() + interval '60 seconds'
            FROM due WHERE feedback.id = due.id
            RETURNING feedback.id, feedback.type, feedback.message, feedback.contact_email, feedback.app_version,
                      feedback.platform, feedback.os_version, feedback.device_model, feedback.language,
                      feedback.environment, feedback.created_at, feedback.lease_token
            """.trimIndent(),
            mapOf("token" to UUID.randomUUID()),
        ) { row, _ -> FeedbackLease(row.toPendingFeedback(), row.getObject("lease_token", UUID::class.java)) }
            .singleOrNull()
    }

    override suspend fun markForwarded(lease: FeedbackLease, issueIdentifier: String, at: Instant): Boolean =
        withContextIO {
            jdbc.update(
                """
                $LOCK_OWNED
                UPDATE feedback
                SET status = 'forwarded', forwarded_at = :at, tracker_issue_id = :issueIdentifier,
                    message = NULL, contact_email = NULL, app_version = NULL, platform = NULL, os_version = NULL,
                    device_model = NULL, language = NULL, environment = NULL,
                    lease_token = NULL, lease_until = NULL
                WHERE $OWNED
                """.trimIndent(),
                lease.parameters() + mapOf("at" to at.atOffset(ZoneOffset.UTC), "issueIdentifier" to issueIdentifier),
            ) == 1
        }

    override suspend fun retry(lease: FeedbackLease, minimumDelay: Duration?): Int? = withContextIO {
        jdbc.query(
            """
            $LOCK_OWNED
            UPDATE feedback
            SET attempts = least(attempts, 2147483646) + 1,
                next_attempt_at = clock_timestamp()
                  + greatest(:minimumSeconds, least(3600, 30 * (1 << least(attempts, 7)))) * interval '1 second',
                lease_token = NULL, lease_until = NULL
            WHERE $OWNED RETURNING attempts
            """.trimIndent(),
            lease.parameters() + ("minimumSeconds" to (minimumDelay?.seconds ?: 0L).coerceIn(0L, MAX_ASKED_DELAY_SECONDS)),
        ) { row, _ -> row.getInt("attempts") }.singleOrNull()
    }

    override suspend fun reject(lease: FeedbackLease): Boolean = withContextIO {
        jdbc.update(
            "$LOCK_OWNED UPDATE feedback SET status = 'rejected', lease_token = NULL, lease_until = NULL WHERE $OWNED",
            lease.parameters(),
        ) == 1
    }

    private fun FeedbackLease.parameters(): Map<String, Any> = mapOf("id" to feedback.id, "token" to token)

    // A pending row holds what the domain accepted when it was stored, so a refusal here means the
    // row was changed by hand.
    private fun ResultSet.toPendingFeedback(): PendingFeedback {
        val id = getString("id")
        val feedback = Feedback.of(
            type = getString("type"),
            message = getString("message"),
            contactAllowed = getString("contact_email") != null,
            appVersion = getString("app_version"),
            platform = getString("platform"),
            osVersion = getString("os_version"),
            deviceModel = getString("device_model"),
            language = getString("language"),
            environment = getString("environment"),
        ).fold({ error("The stored feedback $id is not a valid feedback") }, { it })
        return PendingFeedback(
            id = id,
            content = feedback.content,
            contactEmail = getString("contact_email"),
            createdAt = getObject("created_at", OffsetDateTime::class.java).toInstant(),
        )
    }

    private companion object {
        const val LOCK_OWNED = """
          WITH locked AS MATERIALIZED (
            SELECT id, lease_until FROM feedback WHERE id = :id AND lease_token = :token FOR UPDATE
          )
        """
        const val OWNED = "id IN (SELECT id FROM locked WHERE lease_until > clock_timestamp())"

        /** Bounds a delay asked by the issue tracker, so that one answer cannot park a feedback for good. */
        const val MAX_ASKED_DELAY_SECONDS = 86_400L
    }
}
