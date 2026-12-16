package org.plantaludum.base.quiz.adapter.out.persistence

import org.plantaludum.base.quiz.application.port.out.QuizEnrichmentLease
import org.plantaludum.base.quiz.application.port.out.QuizEnrichmentOutboxPort
import org.plantaludum.common.ext.withContextIO
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import java.util.UUID

/**
 * Intents written in the transaction that creates a quiz, then delivered at least once. The row is
 * deleted only by the current lease holder after the receiver accepted it.
 */
internal class QuizEnrichmentOutboxAdapter(
    private val jdbc: NamedParameterJdbcTemplate,
) : QuizEnrichmentOutboxPort {
    override suspend fun claim(): QuizEnrichmentLease? = withContextIO {
        jdbc.query(
            """
            WITH due AS (
              SELECT quiz_id FROM quiz_enrichment_outbox
              WHERE next_attempt_at <= clock_timestamp()
                AND (lease_until IS NULL OR lease_until <= clock_timestamp())
              ORDER BY next_attempt_at, quiz_id
              FOR UPDATE SKIP LOCKED LIMIT 1
            )
            UPDATE quiz_enrichment_outbox AS outbox
            SET lease_token = :token, lease_until = clock_timestamp() + interval '60 seconds'
            FROM due WHERE outbox.quiz_id = due.quiz_id
            RETURNING outbox.quiz_id, outbox.taxon_ids, outbox.lease_token
            """.trimIndent(),
            mapOf("token" to UUID.randomUUID()),
        ) { row, _ ->
            val array = row.getArray("taxon_ids")
            try {
                QuizEnrichmentLease(
                    row.getString("quiz_id"),
                    (array.array as Array<*>).map { it as String },
                    row.getObject("lease_token", UUID::class.java),
                )
            } finally {
                array.free()
            }
        }.singleOrNull()
    }

    override suspend fun renew(lease: QuizEnrichmentLease): Boolean = withContextIO {
        jdbc.update(
            "$lockOwned UPDATE quiz_enrichment_outbox SET lease_until = clock_timestamp() + interval '60 seconds' WHERE $owned",
            lease.parameters(),
        ) == 1
    }

    override suspend fun acknowledge(lease: QuizEnrichmentLease): Boolean = withContextIO {
        jdbc.update("$lockOwned DELETE FROM quiz_enrichment_outbox WHERE $owned", lease.parameters()) == 1
    }

    override suspend fun retry(lease: QuizEnrichmentLease): Int? = withContextIO {
        jdbc.query(
            """
            $lockOwned
            UPDATE quiz_enrichment_outbox
            SET attempts = least(attempts, 2147483646) + 1,
                next_attempt_at = clock_timestamp() + least(300, 5 * (1 << least(attempts, 6))) * interval '1 second',
                lease_token = NULL, lease_until = NULL
            WHERE $owned RETURNING attempts
            """.trimIndent(),
            lease.parameters(),
        ) { row, _ -> row.getInt("attempts") }.singleOrNull()
    }

    override suspend fun release(lease: QuizEnrichmentLease): Unit = withContextIO {
        jdbc.update(
            "$lockOwned UPDATE quiz_enrichment_outbox SET lease_token = NULL, lease_until = NULL WHERE $owned",
            lease.parameters(),
        )
    }

    private fun QuizEnrichmentLease.parameters() = mapOf("quizId" to quizId, "token" to token)

    private companion object {
        const val lockOwned = """
          WITH locked AS MATERIALIZED (
            SELECT quiz_id, lease_until FROM quiz_enrichment_outbox
            WHERE quiz_id = :quizId AND lease_token = :token FOR UPDATE
          )
        """
        const val owned = "quiz_id IN (SELECT quiz_id FROM locked WHERE lease_until > clock_timestamp())"
    }
}
