package org.plantaludum.base.quiz.adapter.out.persistence

import org.plantaludum.base.quiz.application.port.out.QuizTaxonsObservationsEnrichmentLease
import org.plantaludum.base.quiz.application.port.out.QuizTaxonsObservationsEnrichmentOutboxPort
import org.plantaludum.common.ext.withContextIO
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import java.util.UUID

/**
 * Intents written in the transaction that creates or edits a quiz, then delivered at least once. The row is
 * deleted only by the current lease holder after the receiver accepted it.
 */
internal class QuizTaxonsObservationsEnrichmentOutboxAdapter(
    private val jdbc: NamedParameterJdbcTemplate,
) : QuizTaxonsObservationsEnrichmentOutboxPort {
    override suspend fun claim(): QuizTaxonsObservationsEnrichmentLease? = withContextIO {
        jdbc.query(
            """
            WITH due AS (
              SELECT id FROM quiz_taxons_observations_enrichment_outbox
              WHERE next_attempt_at <= clock_timestamp()
                AND (lease_until IS NULL OR lease_until <= clock_timestamp())
              ORDER BY next_attempt_at, id
              FOR UPDATE SKIP LOCKED LIMIT 1
            )
            UPDATE quiz_taxons_observations_enrichment_outbox AS outbox
            SET lease_token = :token, lease_until = clock_timestamp() + interval '60 seconds'
            FROM due WHERE outbox.id = due.id
            RETURNING outbox.id, outbox.quiz_id, coalesce(outbox.source_id, outbox.quiz_id) AS source_id,
              outbox.trigger_type, outbox.taxon_ids, outbox.lease_token
            """.trimIndent(),
            mapOf("token" to UUID.randomUUID()),
        ) { row, _ ->
            val array = row.getArray("taxon_ids")
            try {
                QuizTaxonsObservationsEnrichmentLease(
                    id = row.getLong("id"),
                    quizId = row.getString("quiz_id"),
                    sourceId = row.getString("source_id"),
                    triggerType = row.getString("trigger_type"),
                    taxonIds = (array.array as Array<*>).map { it as String },
                    token = row.getObject("lease_token", UUID::class.java),
                )
            } finally {
                array.free()
            }
        }.singleOrNull()
    }

    override suspend fun renew(lease: QuizTaxonsObservationsEnrichmentLease): Boolean = withContextIO {
        jdbc.update(
            "$lockOwned UPDATE quiz_taxons_observations_enrichment_outbox SET lease_until = clock_timestamp() + interval '60 seconds' WHERE $owned",
            lease.parameters(),
        ) == 1
    }

    override suspend fun acknowledge(lease: QuizTaxonsObservationsEnrichmentLease): Boolean = withContextIO {
        jdbc.update("$lockOwned DELETE FROM quiz_taxons_observations_enrichment_outbox WHERE $owned", lease.parameters()) == 1
    }

    override suspend fun retry(lease: QuizTaxonsObservationsEnrichmentLease): Int? = withContextIO {
        jdbc.query(
            """
            $lockOwned
            UPDATE quiz_taxons_observations_enrichment_outbox
            SET attempts = least(attempts, 2147483646) + 1,
                next_attempt_at = clock_timestamp() + least(300, 5 * (1 << least(attempts, 6))) * interval '1 second',
                lease_token = NULL, lease_until = NULL
            WHERE $owned RETURNING attempts
            """.trimIndent(),
            lease.parameters(),
        ) { row, _ -> row.getInt("attempts") }.singleOrNull()
    }

    override suspend fun release(lease: QuizTaxonsObservationsEnrichmentLease): Unit = withContextIO {
        jdbc.update(
            "$lockOwned UPDATE quiz_taxons_observations_enrichment_outbox SET lease_token = NULL, lease_until = NULL WHERE $owned",
            lease.parameters(),
        )
    }

    private fun QuizTaxonsObservationsEnrichmentLease.parameters() = mapOf("id" to id, "token" to token)

    private companion object {
        const val lockOwned = """
          WITH locked AS MATERIALIZED (
            SELECT id, lease_until FROM quiz_taxons_observations_enrichment_outbox
            WHERE id = :id AND lease_token = :token FOR UPDATE
          )
        """
        const val owned = "id IN (SELECT id FROM locked WHERE lease_until > clock_timestamp())"
    }
}
